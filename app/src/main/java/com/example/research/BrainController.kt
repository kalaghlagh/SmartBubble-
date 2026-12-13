package com.example.research

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.*
import com.example.R
import com.example.agent.AgentService
import com.example.agent.routing.RoutedAiClient
import com.example.ai.providers.AiException
import com.example.thesis.ThesisController
import com.example.thesis.model.*
import java.io.File
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.channels.Channel

class BrainController(private val context: Context, private val scope: CoroutineScope,
                      val agent: AgentService, val thesis: ThesisController, val openProviders: () -> Unit) {
    private val store = ResearchStore(File(context.noBackupFilesDir, "research"))
    val visible = MutableStateFlow(false)
    var current by mutableStateOf<ResearchSession?>(null)
        private set
    var sessions by mutableStateOf<List<ResearchSession>>(emptyList())
        private set
    private var seed = ResearchSession()
    var tab by mutableIntStateOf(0)
    var status by mutableStateOf("")
    var busy by mutableStateOf(false)
        private set
    var stream by mutableStateOf("")
    private var job: Job? = null
    private val writes = Channel<Unit>(Channel.CONFLATED)
    private val pending = mutableMapOf<String, ResearchSession>()

    init {
        scope.launch {
            for (signal in writes) for (entry in pending.values.toList()) {
                if (pending[entry.id] !== entry) continue
                try {
                    store.save(entry)
                    if (pending[entry.id] === entry) pending.remove(entry.id)
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { status = context.getString(R.string.rb_save_error) }
            }
        }
    }

    fun open(project: String?, meta: ThesisMeta) {
        lastSearch = null
        seed = ResearchSession.start(project, meta).copy(target = if (project != null) thesis.state.value.selectedSectionId else null)
        visible.value = true
        list()
    }

    fun list() {
        stop()
        current = null
        sessions = emptyList()
        status = ""
        run {
            val saved = store.sessions(seed.project)
            sessions = (pending.values.filter { it.project == seed.project } + saved)
                .distinctBy { it.id }.sortedByDescending { it.updated }
        }
    }

    fun resume(entry: ResearchSession? = null) {
        lastSearch = null
        if (busy || (entry != null && entry.project != seed.project)) return
        tab = 0
        status = ""
        edit(entry ?: seed.copy(id = java.util.UUID.randomUUID().toString()))
    }

    private data class OutlineState(val rows: List<Branch>, val proposals: List<Branch>, val branch: String?)
    private fun ResearchSession.outlineState() = OutlineState(outline,proposed,branchId)
    private val past = androidx.compose.runtime.mutableStateListOf<OutlineState>()
    private val future = androidx.compose.runtime.mutableStateListOf<OutlineState>()
    val canUndo get() = past.isNotEmpty()
    val canRedo get() = future.isNotEmpty()

    fun restoreOutline(redo: Boolean) {
        val s = current ?: return
        if (busy) return
        val from = if (redo) future else past
        val to = if (redo) past else future
        if (from.isEmpty()) return
        val frame = from.removeAt(from.lastIndex)
        to.add(s.outlineState())
        edit(s.copy(outline=frame.rows,proposed=frame.proposals,branchId=frame.branch),false)
    }

    fun edit(next: ResearchSession, record: Boolean = true) {
        if (next.project != seed.project || (current != null && current?.id != next.id)) return
        val before = current
        if (before?.id != next.id) {
            past.clear()
            future.clear()
        } else if (record && before.outlineState() != next.outlineState()) {
            past.add(before.outlineState())
            if (past.size > 40) past.removeAt(0)
            future.clear()
        }
        val updated = next.copy(updated = System.currentTimeMillis())
        if (updated.id == current?.id && updated.evidence != current?.evidence) retry = null
        current = updated
        pending[next.id] = updated
        writes.trySend(Unit)
    }

    fun stop() {
        transfer = null
        target = null
        plan = null
        retry = null
        job?.cancel()
        job = null
        busy = false
        stream = ""
    }

    fun close() {
        alexKey = ""
        scholarKey = ""
        stop()
        visible.value = false
        current = null
        sessions = emptyList()
    }

    fun run(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        status = ""
        job = scope.launch(start = CoroutineStart.LAZY) {
            try { block() }
            catch (e: CancellationException) { throw e }
            catch (e: AiException) { status = context.getString(com.example.ui.aiErrorStringRes(e.kind)) }
            catch (_: Exception) { status = context.getString(R.string.rb_error) }
            finally {
                if (job == coroutineContext[Job]) {
                    busy = false
                    stream = ""
                }
            }
        }
        job?.start()
    }
    private val discovery = Discovery()
    var alexKey = ""
    var scholarKey = ""
    var lastSearch by mutableStateOf<Search?>(null)
    fun search(query: Search) = run {
        val result = withContext(Dispatchers.IO) { discovery.search(query, alexKey.trim(), scholarKey.trim()) }
        val issues = result.errors.joinToString(" · ") { error ->
            error.substringBefore(" · ") + " · " + context.getString(when (error.substringAfterLast(" ")) {
                "429" -> R.string.rb_rate
                "401", "403" -> R.string.rb_key
                else -> R.string.rb_error
            })
        }
        if (result.papers.isEmpty() && result.errors.isNotEmpty()) {
            status = issues
            return@run
        }
        lastSearch = query
        current?.let { edit(it.copy(cache = result.papers, query = query.query)) }
        status = issues.ifBlank {
            if (result.papers.isEmpty()) context.getString(R.string.rb_empty) else ""
        }
    }

    fun verify(paper: Paper) = run {
        val checked = withContext(Dispatchers.IO) { discovery.verify(paper) }
        current?.let { s -> edit(s.copy(papers = s.papers.map { if (it.id == checked.id) checked else it })) }
    }

    fun attach(uri: Uri? = null, libraryId: String? = null) = run {
        val p = withContext(Dispatchers.IO) {
            val files = agent.files
            val temp = uri?.let {
                val name = context.contentResolver.query(it, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
                    ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null } ?: "Document"
                files.stageDeviceSource(name) { context.contentResolver.openInputStream(it) }
            }
            try {
                val id = temp?.fileId ?: requireNotNull(libraryId)
                val file = files.resolve(id)
                val text = files.read(file, 60000).text
                require(text.isNotBlank())
                Paper(id, temp?.title ?: file.file.name, "Local", excerpt = text)
            } finally {
                if (temp != null) withContext(NonCancellable) { files.discardDeviceSource(temp.id) }
            }
        }
        current?.let { edit(it.copy(papers = Papers.merge(it.papers + p), evidence = (it.evidence + p.id).distinct().takeLast(5))) }
    }
    var plan by mutableStateOf<Plan?>(null)
    var retry by mutableStateOf<Plan?>(null)
    fun route(goal: Goal, request: String) {
        val s = current ?: return
        val state = thesis.state.value
        val doc = state.snapshot.takeIf { state.projectId == s.project && s.project != null }
        val action = if (goal == Goal.ASK) AcademicCommands.interpret(request,s,doc) else AcademicAction.Generate(goal)
        when (action) {
            is AcademicAction.Find -> {
                edit(s.copy(query = action.terms.take(300)))
                tab = 1 // the search form discloses the external providers before transmission
            }
            is AcademicAction.Generate -> prepare(action.goal,request)
            is AcademicAction.Insert -> {
                if (doc == null) status = context.getString(R.string.rb_target)
                else insert(action.text,action.section,action.table)
            }
            AcademicAction.References -> {
                if (doc == null) status = context.getString(R.string.rb_target)
                else runCatching { Citations.bibliography(s,doc,verifiedOnly = true) }
                    .onSuccess { review(it) }.onFailure { status = context.getString(R.string.rb_target) }
            }
            AcademicAction.Missing -> status = context.getString(R.string.rb_no_changes)
        }
    }

    fun prepare(goal: Goal, question: String, branch: String? = null) {
        val s = current ?: return
        val state = thesis.state.value
        if (busy || (s.project != null && s.project != state.projectId)) return
        status = ""
        try {
            plan = ResearchPlan.build(s, state.snapshot.takeIf { s.project != null }, goal, question, branch)
        } catch (e: ResearchIssue) { explain(e) }
    }

    private fun explain(e: ResearchIssue) {
        status = context.getString(when(e.code) {
            "data" -> R.string.rb_need_data
            "evidence" -> R.string.rb_need_evidence
            "citation" -> R.string.rb_invalid
            else -> R.string.rb_error
        })
    }

    fun approve(p: Plan) {
        if (p !== plan || busy) return
        val s = current ?: return
        if (s.project != null && thesis.state.value.projectId != s.project) return
        plan = null
        retry = p
        val turn = Turn(p.question, target = p.target, failed = true)
        val history = (s.turns + turn).takeLast(150)
        edit(s.copy(turns = history, draft = "", selection = ""))
        run {
            try {
                val buffer = StringBuilder()
                val session = agent.newRoutingSession(reportToChat = false).first
                val client = RoutedAiClient(session) { synchronized(buffer) { buffer.clear() } }
                val active = currentCoroutineContext()[Job]
                val answer = ResearchPlan.generate(client,p,true) { part ->
                    val text = synchronized(buffer) { buffer.append(part).takeLast(1200).toString() }
                    scope.launch(Dispatchers.Main) { if (job == active && active?.isActive == true) stream = text }
                }
                currentCoroutineContext().ensureActive()
                val latest = current ?: return@run
                if (latest.id != s.id) return@run
                if (p.goal == Goal.OUTLINE) {
                    val rows = ResearchPlan.parseOutline(answer.answer)
                    edit(latest.copy(turns = history.dropLast(1), proposed = rows, branchId = p.branch))
                    tab = 2
                } else {
                    edit(latest.copy(turns = history.dropLast(1) + answer))
                    tab = 0
                }
                retry = null
            } catch (e: ResearchIssue) { explain(e) }
        }
    }

    fun link(original: ResearchSession, project: String, meta: ThesisMeta) {
        val linked = original.copy(id = java.util.UUID.randomUUID().toString(), project = project,
            level = meta.level, language = meta.language, topic = meta.title, target = null)
        pending[linked.id] = linked
        writes.trySend(Unit)
    }

    fun validationError() = context.getString(R.string.rb_no_changes)

    fun review(ops: List<com.example.thesis.core.ThesisOp>) {
        val project = current?.project ?: return
        val state = thesis.state.value
        if (project != state.projectId || state.busy != null || ops.isEmpty() || busy) {
            status = context.getString(R.string.rb_no_changes)
            return
        }
        thesis.reviewResearch(project,ops,context.getString(R.string.rb_title))
        close()
    }

    var transfer by mutableStateOf<String?>(null)
    var target by mutableStateOf<String?>(null)
    var citationId: String? = null
    var asTable = false
    fun insert(text: String, section: String? = null, table: Boolean = false, cite: String? = null) {
        citationId = cite
        asTable = table
        target = section ?: current?.target
        transfer = text
    }

    fun loadPaper(p: Paper) = run {
        val text = withContext(Dispatchers.IO) {
            val bytes = OpenAccess.download(p)
            val files = agent.files
            val staged = files.stageDeviceSource("article.pdf") { bytes.inputStream() }
            try {
                val source = files.resolve(staged.fileId)
                require(source.kind == com.example.agent.files.FileKind.PDF)
                files.read(source,60000).text.also { require(it.isNotBlank()) }
            } finally { withContext(NonCancellable) { files.discardDeviceSource(staged.id) } }
        }
        current?.let { s -> edit(s.copy(papers = s.papers.map { if (it.id == p.id) it.copy(excerpt = text) else it })) }
    }
}
