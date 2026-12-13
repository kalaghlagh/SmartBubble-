package com.example.agent

import com.example.agent.core.AgentTask
import com.example.agent.core.AgentTaskCodec
import com.example.agent.core.AgentTaskStore
import com.example.agent.core.LibraryRef
import com.example.agent.core.ToolPermission
import com.example.agent.core.ToolRegistry
import com.example.agent.routing.ModelSupport
import com.example.agent.routing.PriorityEntry
import com.example.agent.routing.PriorityList
import com.example.agent.routing.RoutedAiClient
import com.example.agent.routing.RoutingEvent
import com.example.agent.routing.RoutingPolicy
import com.example.agent.routing.RoutingSession
import com.example.ai.providers.AiErrorKind
import com.example.ai.providers.AiException
import com.example.ai.providers.ModelCatalogCache
import com.example.ai.providers.ProviderManager
import com.example.core.storage.PreferencesManager
import com.example.data.db.AgentTaskDao
import com.example.data.db.SmartBubbleDatabase
import com.example.data.model.AgentTaskEntity
import com.example.data.model.ProviderEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.withLock
import java.io.File

/** What the Agent screen shows about provider routing for the running request. */
data class RoutingStatus(
    val providerName: String? = null,
    val model: String? = null,
    val cycle: Int = 1,
    /** Recent switching/skip events (newest last, at most [MAX_EVENTS]). */
    val events: List<RoutingEvent> = emptyList(),
    /** A pause before another pass over the list, in ms; null when not waiting. */
    val waitingMs: Long? = null
) {
    companion object {
        const val MAX_EVENTS = 4
    }
}

data class AgentUiState(
    val routing: RoutingStatus? = null,
    val selected: List<LibraryRef> = emptyList()
)

/** Room-backed checkpoints (agent_tasks). */
class RoomAgentTaskStore(private val dao: AgentTaskDao) : AgentTaskStore {
    private val lock = kotlinx.coroutines.sync.Mutex()

    private suspend fun write(task: AgentTask) = withContext(Dispatchers.IO) {
        dao.upsert(AgentTaskEntity(task.id, task.sessionId, task.status.name, AgentTaskCodec.encode(task), task.createdAt, task.updatedAt))
    }

    override suspend fun save(task: AgentTask) = lock.withLock { write(task) }

    override suspend fun update(id: String, fallback: AgentTask?, transform: (AgentTask) -> AgentTask): AgentTask? = lock.withLock {
        val current = withContext(Dispatchers.IO) { dao.byId(id)?.let { AgentTaskCodec.decode(it.snapshotJson) } } ?: fallback
        current?.let(transform)?.also { write(it) }
    }

    override suspend fun load(id: String) = withContext(Dispatchers.IO) { dao.byId(id)?.let { AgentTaskCodec.decode(it.snapshotJson) } }
    override suspend fun forSession(sessionId: String) = withContext(Dispatchers.IO) {
        dao.forSession(sessionId).mapNotNull { AgentTaskCodec.decode(it.snapshotJson) }
    }

    override suspend fun unfinished() = withContext(Dispatchers.IO) { dao.unfinished().mapNotNull { AgentTaskCodec.decode(it.snapshotJson) } }
}

/** Academic chat has read-only source access. Provider replies are data, never tool plans. */
class AgentService(
    private val database: SmartBubbleDatabase,
    private val preferences: PreferencesManager,
    private val providerManager: ProviderManager,
    /** Library folder (imported files and edited copies) and a private work folder. */
    libraryDir: File,
    workDir: File,
    /** Existing extraction engine: PDF text layer / PaddleOCR for scans, OCR for images; plain text. */
    extract: suspend (file: File, isPdf: Boolean) -> String,
) {
    val store: AgentTaskStore = RoomAgentTaskStore(database.agentTaskDao())

    /** The Agent's only access to user files (Library and My Templates, by app-managed id). */
    val files = com.example.agent.files.AgentFileAccess(database, libraryDir, workDir, extract, store)

    private val _state = MutableStateFlow(AgentUiState())
    val state: StateFlow<AgentUiState> = _state.asStateFlow()

    /** The priority list as Settings shows it. */
    val priorityEntries: Flow<List<PriorityEntry>> = combine(
        providerManager.providers, preferences.agentProviderOrder, preferences.agentDisabledProviders
    ) { providers, order, disabled -> PriorityList.arrange(providers, order, disabled, providerManager::hasKey) }

    val maxCycles: Flow<Int> get() = preferences.agentMaxCycles

    // ------------------------------------------------------------------ routing

    private fun supportOf(p: ProviderEntity): ModelSupport {
        val info = ModelCatalogCache.get(p.baseUrl, p.modelName) ?: return ModelSupport.UNKNOWN
        return ModelSupport(
            structuredOutput = info.capabilities.jsonOutput,
            imageInput = info.capabilities.vision,
            toolCalling = info.capabilities.toolCalling,
            contextTokens = info.contextLength
        )
    }

    /** A routing session over the user's current priority list. */
    suspend fun newRoutingSession(reportToChat: Boolean = true): Pair<RoutingSession, ProviderEntity> {
        val providers = withContext(Dispatchers.IO) { providerManager.providers.first() }
        if (providers.isEmpty()) throw AiException(AiErrorKind.NO_DEFAULT_PROVIDER)
        val entries = PriorityList.arrange(providers, preferences.agentProviderOrder.first(), preferences.agentDisabledProviders.first(), providerManager::hasKey)
        val candidates = PriorityList.candidates(entries, ::supportOf)
        if (candidates.isEmpty()) {
            // Every model is switched off or has no key: say which, as before.
            throw AiException(if (entries.none { it.hasKey }) AiErrorKind.MISSING_API_KEY else AiErrorKind.NO_COMPATIBLE_MODEL)
        }
        val byId = providers.associateBy { it.id }
        val policy = RoutingPolicy(maxCycles = preferences.agentMaxCycles.first())
        if (reportToChat) _state.update { it.copy(routing = RoutingStatus(candidates.first().name, candidates.first().model)) }
        val session = RoutingSession(
            candidates = candidates,
            policy = policy,
            clientFor = { c -> providerManager.clientFor(byId.getValue(c.id)) },
            onEvent = { if (reportToChat) onRoutingEvent(it) }
        )
        return session to byId.getValue(candidates.first().id)
    }

    /** Client for one chat turn: the orchestrator uses it like the default provider's client. */
    suspend fun turnClient(onRestart: () -> Unit): Pair<ProviderEntity, RoutedAiClient> {
        val (session, first) = newRoutingSession()
        currentSession = session
        return first to RoutedAiClient(session, onRestart)
    }

    /** The routing session of the request running now (to read who answered and every attempt). */
    @Volatile
    var currentSession: RoutingSession? = null
        private set

    private fun onRoutingEvent(event: RoutingEvent) {
        _state.update { s ->
            val r = s.routing ?: RoutingStatus()
            // The list keeps what the user needs to see: failures, skipped models and pauses.
            fun withEvent() = (r.events + event).takeLast(RoutingStatus.MAX_EVENTS)
            val routing = when (event) {
                is RoutingEvent.Attempt -> r.copy(providerName = event.candidate.name, model = event.candidate.model, cycle = event.cycle, waitingMs = null)
                is RoutingEvent.Served -> r.copy(providerName = event.candidate.name, model = event.candidate.model, waitingMs = null)
                is RoutingEvent.Waiting -> r.copy(waitingMs = event.delayMs, cycle = event.nextCycle, events = withEvent())
                is RoutingEvent.Failed, is RoutingEvent.Skipped -> r.copy(events = withEvent())
            }
            s.copy(routing = routing)
        }
    }

    /** Clears the routing line once nothing is running. */
    fun clearRouting() {
        currentSession = null
        _state.update { it.copy(routing = null) }
    }

    // ------------------------------------------------------------------ settings

    suspend fun moveProvider(from: Int, to: Int) {
        val ids = priorityEntries.first().map { it.provider.id }
        preferences.setAgentProviderOrder(PriorityList.move(ids, from, to))
    }

    suspend fun setProviderEnabled(id: String, enabled: Boolean) = preferences.setAgentProviderEnabled(id, enabled)
    suspend fun setMaxCycles(cycles: Int) = preferences.setAgentMaxCycles(cycles)


    // Only files explicitly selected for this turn are read. Legacy task snapshots are
    // retained for history; there is no approval, replay or mutation API in this service.
    fun select(ref: LibraryRef) = _state.update { state ->
        if (state.selected.any { it.fileId == ref.fileId } || state.selected.size >= 8) state
        else state.copy(selected = state.selected + ref)
    }

    fun unselect(fileId: String) = _state.update { state ->
        state.copy(selected = state.selected.filterNot { it.fileId == fileId })
    }

    fun clearSelection() = _state.update { it.copy(selected = emptyList()) }

    val registry = ToolRegistry(setOf(ToolPermission.READ_LIBRARY))
        .register(com.example.agent.files.FileReadTool(files))
}
