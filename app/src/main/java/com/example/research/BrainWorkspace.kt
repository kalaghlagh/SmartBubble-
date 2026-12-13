@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
package com.example.research

import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.*
import androidx.compose.ui.res.stringResource as str
import androidx.compose.ui.text.*
import androidx.compose.ui.text.input.*
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.voice.*
import com.example.thesis.model.*
import com.example.thesis.core.*
import kotlinx.coroutines.delay

@Composable
fun BrainEntry(open: () -> Unit) {
    OutlinedButton(onClick = open, modifier = Modifier.padding(horizontal = 16.dp).fillMaxWidth().testTag("research_open")) {
        Text(str(R.string.rb_title))
    }
}

@Composable
private fun Field(label: Int, value: String, change: (String) -> Unit) {
    OutlinedTextField(value, { change(it.take(12000)) }, label = { Text(str(label)) },
        textStyle = MaterialTheme.typography.bodyLarge.copy(textDirection = TextDirection.Content),
        maxLines = 6, modifier = Modifier.fillMaxWidth().testTag("research_" + LocalContext.current.resources.getResourceEntryName(label)))
}

@Composable
private fun Action(label: Int, enabled: Boolean = true, click: () -> Unit) {
    TextButton(onClick = click, enabled = enabled) { Text(str(label)) }
}

@Composable
private fun <T> Pick(values: List<T>, current: T?, label: (T) -> String = { it.toString() }, choose: (T) -> Unit) {
    var show by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { show = true }, enabled = values.isNotEmpty()) {
            Text(current?.let(label) ?: str(R.string.rb_target))
        }
        DropdownMenu(show, { show = false }) {
            values.forEach { item -> DropdownMenuItem(text = { Text(label(item)) }, onClick = { show = false; choose(item) }) }
        }
    }
}

@Composable
fun BrainWorkspace(b: BrainController) {
    val s = b.current
    val context = LocalContext.current
    val thesisState by b.thesis.state.collectAsState()
    if (s?.project != null && thesisState.projectId != s.project) {
        LaunchedEffect(s.id) { b.close() }
        return
    }
    val net = remember { context.getSystemService(ConnectivityManager::class.java) }
    var online by remember { mutableStateOf(true) }
    LaunchedEffect(net) {
        while (true) {
            online = net?.getNetworkCapabilities(net.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
            delay(3000)
        }
    }
    fun back() { if (s == null) b.close() else b.list() }
    BackHandler { back() }
    Surface(Modifier.fillMaxSize().imePadding().testTag("research_workspace")) {
        Column(Modifier.padding(horizontal = 12.dp)) {
            FlowRow {
                Action(R.string.rb_back) { back() }
                Text(str(R.string.rb_title), Modifier.padding(10.dp), style = MaterialTheme.typography.titleLarge)
                if (b.busy) Action(R.string.rb_stop) { b.stop() }
            }
            if (b.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (!online) Text(str(R.string.rb_offline))
            if (b.status.isNotBlank()) Text(b.status, color = MaterialTheme.colorScheme.error, maxLines = 4)
            if (s == null) {
                Button({ b.resume() }, enabled = !b.busy, modifier = Modifier.testTag("research_new")) { Text(str(R.string.rb_new)) }
                LazyColumn {
                    items(b.sessions, key = { it.id }) { item ->
                        OutlinedButton({ b.resume(item) }, Modifier.fillMaxWidth()) {
                            Text(item.topic.ifBlank { str(R.string.rb_new) } + " · " + java.text.DateFormat.getDateInstance().format(java.util.Date(item.updated)))
                        }
                    }
                }
            } else key(s.id) {
                Dialogs(b,s,online)
                TabRow(b.tab) {
                    listOf(R.string.rb_chat, R.string.rb_sources, R.string.rb_outline).forEachIndexed { i, title ->
                        Tab(b.tab == i, { b.tab = i }, modifier = Modifier.testTag("research_tab_$i"), text = { Text(str(title)) })
                    }
                }
                when (b.tab) {
                    0 -> ResearchChat(b, s, online)
                    1 -> Sources(b, s, online)
                    2 -> Outline(b, s, online)
                }
            }
        }
    }
}

@Composable
private fun Profile(b: BrainController, s: ResearchSession) {
    Field(R.string.rb_topic, s.topic) { b.edit(s.copy(topic = it)) }
    FlowRow {
        val degrees = listOf(str(R.string.thesis_degree_bachelor),str(R.string.thesis_degree_master),str(R.string.thesis_degree_phd))
        Pick(AcademicLevel.entries, s.level, { degrees[it.ordinal] }) { b.edit(s.copy(level = it)) }
        Pick(listOf("ar","fr","en"), s.language) { b.edit(s.copy(language = it)) }
    }
    Field(R.string.rb_discipline, s.discipline) { b.edit(s.copy(discipline = it)) }
    Field(R.string.rb_special, s.specialization) { b.edit(s.copy(specialization = it)) }
    Field(R.string.rb_questions, s.questions) { b.edit(s.copy(questions = it)) }
    Field(R.string.rb_objectives, s.objectives) { b.edit(s.copy(objectives = it)) }
    Field(R.string.rb_method, s.method) { b.edit(s.copy(method = it)) }
    Field(R.string.rb_rules, s.requirements) { b.edit(s.copy(requirements = it)) }
    Field(R.string.rb_decisions, s.decisions) { b.edit(s.copy(decisions = it)) }
    Field(R.string.rb_data, s.data) { b.edit(s.copy(data = it)) }
}

@Composable
private fun Attach(b: BrainController) {
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { b.attach(it) } }
    var library by remember { mutableStateOf<List<com.example.agent.core.LibraryRef>>(emptyList()) }
    Action(R.string.rb_attach, !b.busy) {
        pick.launch(arrayOf("application/pdf","image/*","application/vnd.openxmlformats-officedocument.wordprocessingml.document"))
    }
    Action(R.string.rb_library, !b.busy) {
        b.run { library = b.agent.files.listAccessibleFiles() }
    }
    if (library.isNotEmpty()) AlertDialog(onDismissRequest = { library = emptyList() },
        text = { LazyColumn { items(library) { f -> TextButton({
            library = emptyList()
            b.attach(libraryId = f.fileId)
        }) { Text(f.title) } } } }, confirmButton = { Action(R.string.rb_back) { library = emptyList() } })
}

@Composable
private fun Sources(b: BrainController, s: ResearchSession, online: Boolean) {
    var query by rememberSaveable(s.query) { mutableStateOf(s.query) }
    var author by rememberSaveable { mutableStateOf("") }
    var since by rememberSaveable { mutableStateOf("") }
    var until by rememberSaveable { mutableStateOf("") }
    var type by rememberSaveable { mutableStateOf("") }
    var oa by rememberSaveable { mutableStateOf(false) }
    var filters by rememberSaveable { mutableStateOf(false) }
    var sort by rememberSaveable { mutableIntStateOf(0) }
    var find by rememberSaveable { mutableStateOf("") }
    val search = Search(query.trim(), author, since.toIntOrNull(), until.toIntOrNull(), oa, type)
    val can = online && !b.busy
    val sorts = listOf(str(R.string.rb_relevance),str(R.string.rb_year),str(R.string.rb_count),str(R.string.rb_name))
    val ctx = LocalContext.current
    val list = rememberLazyListState()
    LaunchedEffect(b.lastSearch) { if (b.lastSearch != null) list.scrollToItem(0) }
    LazyColumn(Modifier.fillMaxSize(), state = list, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Field(R.string.rb_search,query) { query = it.take(300) }
            FlowRow {
                Button({ b.search(search) }, enabled = can && (query.isNotBlank() || author.isNotBlank()) &&
                    listOf(since,until).all { it.isEmpty() || (it.toIntOrNull() ?: 0) in 1000..2100 } &&
                    (search.since ?: 0) <= (search.until ?: 2100)) { Text(str(R.string.rb_go)) }
                Action(R.string.rb_filters) { filters = !filters }
                Pick(sorts.indices.toList(), sort, { sorts[it] }) { sort = it }
            }
            Text(str(R.string.rb_search_notice), style = MaterialTheme.typography.bodySmall)
            if (filters) {
                Field(R.string.rb_author,author) { author = it.take(120) }
                Field(R.string.rb_since,since) { since = it }
                Field(R.string.rb_until,until) { until = it }
                Field(R.string.rb_type,type) { type = it }
                FilterChip(oa,{ oa = !oa },label = { Text(str(R.string.rb_oa)) })
                Text(str(R.string.rb_rank))
                for (alex in listOf(true,false)) {
                    var key by remember { mutableStateOf(if (alex) b.alexKey else b.scholarKey) }
                    OutlinedTextField(key, { key = it; if (alex) b.alexKey = it else b.scholarKey = it },
                        visualTransformation = PasswordVisualTransformation(), singleLine = true,
                        label = { Text((if (alex) "OpenAlex" else "Semantic Scholar") + " · " + str(R.string.rb_key)) })
                }
            }
            b.lastSearch?.let { q ->
                FlowRow {
                    Action(R.string.rb_previous, can && q.page > 1) { b.search(q.copy(page = q.page-1)) }
                    Text(q.page.toString(), Modifier.padding(12.dp))
                    Action(R.string.rb_next,can && q.page < 100 && !validDoi(q.query) && s.cache.isNotEmpty()) {
                        b.search(q.copy(page = q.page+1))
                    }
                }
            }
            Field(R.string.rb_find,find) { find = it }
            FlowRow { Attach(b) }
            ReferenceTools(b,s)
        }
        for (saved in listOf(true,false)) {
            val rows = (if (saved) s.papers else s.cache).filter { p ->
                find.isBlank() || (p.title + p.authors.joinToString() + p.doi).contains(find,true)
            }
            val sorted = when(sort) {
                1 -> rows.sortedByDescending { it.year }
                2 -> rows.sortedByDescending { it.citations }
                3 -> rows.sortedBy { it.title }
                else -> rows.sortedByDescending { (b.lastSearch ?: Search(s.topic)).score(it) }
            }
            item { Text(str(if (saved) R.string.rb_saved else R.string.rb_cache) + " · " + rows.size,style = MaterialTheme.typography.titleMedium) }
            items(sorted, key = { "$saved-${it.id}" }) { p ->
                var details by remember { mutableStateOf(false) }
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp)) {
                        SelectionContainer { Text(p.title,style = MaterialTheme.typography.titleMedium) }
                        Text(listOfNotNull(p.provider,p.type,p.year?.toString(),p.venue,p.citations?.let { "$it " + str(R.string.rb_count) })
                            .filter { it.isNotBlank() }.joinToString(" · "))
                        Text(str(when {
                            p.excerpt.isNotBlank() -> R.string.rb_excerpt
                            p.abstractText.isNotBlank() -> R.string.rb_abstract
                            else -> R.string.rb_metadata
                        }) + " · " + str(if (p.conflict) R.string.rb_conflict else if (p.verified) R.string.rb_verified else R.string.rb_unverified))
                        if (p.open == true) Text(str(R.string.rb_oa))
                        FlowRow {
                            Action(R.string.rb_details) { details = !details }
                            if (saved) {
                                FilterChip(p.id in s.evidence, {
                                    b.edit(s.copy(evidence = if (p.id in s.evidence) s.evidence - p.id else (s.evidence + p.id).takeLast(5)))
                                }, label = { Text(str(R.string.rb_evidence)) })
                                Action(R.string.rb_remove) { b.edit(s.copy(papers = s.papers - p, evidence = s.evidence - p.id)) }
                                if (p.open == true && p.openUrl.startsWith("https://") && p.excerpt.isBlank()) Action(R.string.rb_pdf,can) { b.loadPaper(p) }
                                if (validDoi(p.doi)) Action(R.string.rb_verify,can) { b.verify(p) }
                                Action(R.string.rb_analyze) {
                                    b.edit(s.copy(evidence = listOf(p.id), draft = ctx.getString(R.string.rb_study)))
                                    b.tab = 0
                                }
                                CiteActions(b,s,p)
                                MetadataEditor(b,s,p)
                            } else Action(R.string.rb_save) { b.edit(s.copy(papers = Papers.merge(s.papers + p))) }
                        }
                        if (details) {
                            SelectionContainer { Text(listOf(p.authors.joinToString(),p.doi,p.keywords.joinToString(),
                                java.text.DateFormat.getDateInstance().format(java.util.Date(p.retrieved))).filter { it.isNotBlank() }.joinToString("\n")) }
                            FlowRow {
                                for ((label,url) in listOf(R.string.rb_link to p.url, R.string.rb_oa to p.openUrl,
                                    R.string.rb_doi to if (validDoi(p.doi)) "https://doi.org/${p.doi}" else "")) {
                                    if (url.startsWith("https://")) Action(label) {
                                        runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(url))) }
                                    }
                                }
                                if (p.provider != "Local") listOf("citations" to R.string.rb_citing,"references" to R.string.rb_refs,"related" to R.string.rb_related).forEach { (rel,label) ->
                                    Action(label,can) { b.search(Search("",relation = rel,seed = p)) }
                                }
                            }
                            val content = p.excerpt.ifBlank { p.abstractText }
                            if (content.isNotBlank()) Selectable(b,s,content,p)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Target(doc: ThesisSnapshot, id: String?, change: (String?) -> Unit) {
    val numbers = remember(doc) { ThesisStructure.numbering(doc) }
    val options = doc.outline(false).map { it.first }.filter { it.kind.writable }
    Pick(options,options.find { it.id == id }, { ThesisStructure.displayTitle(it,numbers,doc.meta.language) }) { change(it.id) }
}

@Composable
private fun Dialogs(b: BrainController,s: ResearchSession,online: Boolean) {
    val state by b.thesis.state.collectAsState()
    val doc = state.snapshot.takeIf { s.project != null && state.projectId == s.project }
    b.plan?.let { plan ->
        AlertDialog(onDismissRequest = { b.plan = null }, title = { Text(str(R.string.rb_consent)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(str(R.string.rb_privacy))
                    SelectionContainer { Text(plan.request.messages.single().text,style = MaterialTheme.typography.bodySmall) }
                }
            },confirmButton = { Action(R.string.rb_send,online && !b.busy) { b.approve(plan) } },
            dismissButton = { Action(R.string.rb_cancel) { b.plan = null } })
    }
    b.transfer?.let { initial ->
        if (doc == null) return@let
        var text by remember(initial) { mutableStateOf(initial) }
        var table by remember { mutableStateOf(b.asTable) }
        var replace by remember { mutableStateOf<ThesisElement?>(null) }
        val paragraphs = b.target?.let { doc.elementsOf(it).filter { el -> el.type == ElementType.PARAGRAPH } }.orEmpty()
        AlertDialog(onDismissRequest = { b.transfer = null }, title = { Text(str(R.string.rb_insert)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Target(doc,b.target) { b.target = it; replace = null }
                    Field(R.string.rb_content,text) { text = it }
                    FilterChip(table,{ table = !table; replace = null },label = { Text(str(R.string.rb_table)) })
                    if (!table && paragraphs.isNotEmpty()) {
                        Text(str(R.string.rb_replace))
                        Pick(paragraphs,replace,{ it.text.take(80) }) { replace = it }
                        if (replace != null) Action(R.string.rb_append) { replace = null }
                    }
                    if (table) Text(str(R.string.rb_cells))
                    if (b.status.isNotEmpty()) Text(b.status, color = MaterialTheme.colorScheme.error)
                    Text(str(R.string.rb_approval))
                }
            },confirmButton = {
                Action(R.string.rb_review,b.target != null && text.isNotBlank() && !b.busy) {
                    runCatching { Transfer.insert(state.projectId,s,doc,b.target,text,table,replace?.id,b.citationId.takeIf { text == initial }) }
                        .onSuccess { b.review(it) }.onFailure { b.status = b.validationError() }
                }
            },dismissButton = { Action(R.string.rb_cancel) { b.transfer = null } })
    }
}

@Composable
private fun Selectable(b: BrainController,s: ResearchSession,text: String,paper: Paper? = null,
                       target: String? = null,ids: List<String> = emptyList(),allow: Boolean = true) {
    var v by remember(text) { mutableStateOf(TextFieldValue(text)) }
    val selected = if (v.selection.collapsed) text else v.getSelectedText().text
    val clipboard = LocalClipboardManager.current
    val ctx = LocalContext.current
    OutlinedTextField(v,{ v = it },readOnly = true,maxLines = 10,
        modifier = Modifier.fillMaxWidth().testTag("research_select"),
        textStyle = MaterialTheme.typography.bodyLarge.copy(textDirection = TextDirection.Content))
    FlowRow {
        Action(R.string.rb_copy) { clipboard.setText(AnnotatedString(selected)) }
        for (op in listOf(R.string.rb_analyze,R.string.rb_summary,R.string.rb_translate,R.string.rb_improve)) {
            Action(op) {
                val saved = if (paper == null) s.papers else Papers.merge(s.papers + paper)
                val source = saved.find { it.id == paper?.id || paper?.id in it.aliases }
                b.edit(s.copy(draft = ctx.getString(op),selection = selected.take(6000),papers = saved,
                    evidence = source?.let { listOf(it.id) } ?: s.evidence))
                b.tab = 0
            }
        }
        if (s.project != null && allow) Action(R.string.rb_insert,!b.busy) {
            val attributed = if (paper == null) runCatching { Citations.resolve(selected,ids,s) }.getOrNull()
                else s.papers.indexOfFirst { it.id == paper.id }.takeIf { it >= 0 }?.let {
                    selected + " " + Citations.inline(paper,s.style,it+1)
                }
            if (attributed == null) b.status = ctx.getString(R.string.rb_invalid) else b.insert(attributed,target)
        }
    }
}

@Composable
private fun ReferenceTools(b: BrainController,s: ResearchSession) {
    if (s.papers.isEmpty()) return
    val ctx = LocalContext.current
    var ris by rememberSaveable { mutableStateOf(false) }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri != null) b.run {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                requireNotNull(ctx.contentResolver.openOutputStream(uri)).bufferedWriter().use { it.write(Citations.export(s,ris)) }
            }
        }
    }
    val state by b.thesis.state.collectAsState()
    FlowRow {
        Pick(Citations.styles,s.style) { b.edit(s.copy(style = it)) }
        for (format in listOf("RIS","BibTeX")) TextButton({
            ris = format == "RIS"
            export.launch(if (ris) "references.ris" else "references.bib")
        }) { Text(format) }
        val doc = state.snapshot
        if (s.project != null && s.project == state.projectId && doc != null) Action(R.string.rb_biblio,!b.busy) {
            runCatching { Citations.bibliography(s,doc) }.onSuccess { b.review(it) }
                .onFailure { b.status = ctx.getString(R.string.rb_target) }
        }
    }
    state.snapshot?.takeIf { s.project != null && s.project == state.projectId }?.let { snapshot ->
        val issues = remember(snapshot,s.papers,s.style) { Citations.inconsistencies(s,snapshot) }
        if (issues > 0) Text(str(R.string.rb_inconsistent) + " · " + issues, color = MaterialTheme.colorScheme.error)
    }
    Text(str(R.string.rb_check),style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun CiteActions(b: BrainController,s: ResearchSession,p: Paper) {
    val position = s.papers.indexOf(p)+1
    var show by remember { mutableStateOf(false) }
    Action(R.string.rb_cite) { show = !show }
    if (show) {
        val entry = Citations.entry(p,s.style,position)
        Column {
            if (Citations.missing(p)) Text(str(R.string.rb_missing))
            SelectionContainer { Text(entry) }
            val cite = Citations.inline(p,s.style,position)
            SelectionContainer { Text(cite) }
            if (s.project != null) Action(R.string.rb_insert) { b.insert(cite,cite = p.id) }
        }
    }
}

@Composable
private fun Dictate(b: BrainController,s: ResearchSession) {
    val ctx = LocalContext.current
    val voice = remember(s.id) {
        VoiceAssistantManager(ctx,object : VoiceAssistantManager.Listener {
            override fun onTranscription(text: String) {
                b.current?.takeIf { it.id == s.id }?.let { b.edit(it.copy(draft = (it.draft + " " + text).trim())) }
            }
            override fun onSpeechCompleted(messageId: String) = Unit
            override fun onVoiceError(error: VoiceError) { b.status = ctx.getString(R.string.rb_voice) + " · " + error.name }
        })
    }
    DisposableEffect(voice) { onDispose { voice.shutdown() } }
    val state by voice.state.collectAsState()
    val mic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) voice.startListening(VoiceText.recognitionTag(s.language,java.util.Locale.getDefault()))
    }
    if (state == VoiceState.IDLE) Action(R.string.rb_voice,!b.busy) { mic.launch(android.Manifest.permission.RECORD_AUDIO) }
    else Action(R.string.rb_stop) { voice.cancelListening() }
}

@Composable
private fun ResearchChat(b: BrainController,s: ResearchSession,online: Boolean) {
    val state by b.thesis.state.collectAsState()
    val doc = state.snapshot.takeIf { s.project != null && s.project == state.projectId }
    var profile by rememberSaveable { mutableStateOf(false) }
    var showText by rememberSaveable { mutableStateOf(false) }
    var clear by remember { mutableStateOf(false) }
    var goal by rememberSaveable { mutableStateOf(Goal.ASK) }
    val labels = listOf(R.string.rb_ask,R.string.rb_topics,R.string.rb_problem,R.string.rb_review_goal,R.string.rb_gap,R.string.rb_method,R.string.rb_write)
        .map { str(it) }
    val scroll = rememberLazyListState()
    LaunchedEffect(s.turns.size,s.turns.lastOrNull()?.answer) {
        if (s.turns.isNotEmpty()) scroll.scrollToItem(s.turns.size)
    }
    if (clear) AlertDialog(onDismissRequest = { clear = false },title = { Text(str(R.string.rb_clear)) },
        confirmButton = { Action(R.string.rb_clear) { b.edit(s.copy(turns = emptyList(),draft = "",selection = "")); b.retry = null; clear = false } },
        dismissButton = { Action(R.string.rb_cancel) { clear = false } })
    LazyColumn(Modifier.fillMaxSize(), state = scroll,verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            FlowRow {
                Action(R.string.rb_profile) { profile = !profile }
                Action(R.string.rb_clear,!b.busy) { clear = true }
            }
            if (profile) Profile(b,s) else Text(s.topic.ifBlank { str(R.string.rb_start) },style = MaterialTheme.typography.titleMedium)
            if (doc != null) {
                Target(doc,s.target) { b.edit(s.copy(target = it)) }
                if (s.target != null) {
                    Action(R.string.rb_section) { showText = !showText }
                    if (showText) Selectable(b,s,doc.elementsOf(s.target).joinToString("\n\n") { it.text })
                }
            }
        }
        items(s.turns) { turn ->
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(10.dp)) {
                    SelectionContainer { Text(turn.question,style = MaterialTheme.typography.titleSmall) }
                    if (turn.failed) {
                        if (!b.busy) Action(R.string.rb_retry) { b.edit(s.copy(draft = turn.question)) }
                    } else {
                        if (turn.warning.isNotEmpty()) Text(str(if (turn.warning == "language") R.string.rb_language else R.string.rb_need_evidence),
                            color = MaterialTheme.colorScheme.error)
                        Selectable(b,s,turn.answer,target = turn.target,ids = turn.sources,allow = turn.warning != "evidence")
                        turn.sources.forEachIndexed { i,id ->
                            Text("[S${i+1}] " + (s.papers.find { it.id == id }?.title ?: str(R.string.rb_invalid)),
                                style = MaterialTheme.typography.bodySmall)
                        }
                        Action(R.string.rb_decide) { b.edit(s.copy(decisions = (s.decisions + "\n" + turn.answer).trim())) }
                    }
                }
            }
        }
        item {
            if (b.stream.isNotEmpty()) Text(b.stream.takeLast(1200))
            Text(str(R.string.rb_evidence) + " · " + s.evidence.size)
            s.papers.filter { it.id in s.evidence }.forEach { p -> Text(p.title,style = MaterialTheme.typography.bodySmall) }
            FlowRow {
                Pick(Goal.entries.dropLast(1),goal,{ labels[it.ordinal] }) { goal = it }
                Dictate(b,s)
                Attach(b)
            }
            if (s.selection.isNotBlank()) {
                Text(s.selection.take(250), maxLines = 4)
                Action(R.string.rb_remove) { b.edit(s.copy(selection = "")) }
            }
            Field(R.string.rb_request,s.draft) { b.edit(s.copy(draft = it)) }
            FlowRow {
                Button({ b.route(goal,s.draft.ifBlank { labels[goal.ordinal] }) },
                    enabled = !b.busy && online && (goal != Goal.ASK || s.draft.isNotBlank()),
                    modifier = Modifier.testTag("research_send")) { Text(str(R.string.rb_prepare)) }
                b.retry?.let { p -> Action(R.string.rb_retry,!b.busy && online) { b.plan = p } }
                Action(R.string.rb_search, s.draft.isNotBlank()) { b.edit(s.copy(query = s.draft.take(300))); b.tab = 1 }
            }
            Text(str(R.string.rb_check),style = MaterialTheme.typography.bodySmall)
            Spacer(Modifier.height(28.dp))
        }
    }
}

@Composable
private fun Outline(b: BrainController,s: ResearchSession,online: Boolean) {
    val state by b.thesis.state.collectAsState()
    val doc = state.snapshot.takeIf { s.project != null && s.project == state.projectId }
    val rows = s.outline
    var title by rememberSaveable { mutableStateOf("") }
    var confirm by remember { mutableStateOf(false) }
    val ctx = LocalContext.current
    if (confirm) AlertDialog(onDismissRequest = { confirm = false },title = { Text(str(R.string.rb_transfer)) },
        text = { Column(Modifier.verticalScroll(rememberScrollState())) {
            Text(str(if (doc == null) R.string.rb_new_hint else R.string.rb_append_hint))
            rows.forEach { Text("+ " + "    ".repeat(it.depth) + it.title) }
        } }, confirmButton = { Action(R.string.rb_review) {
            confirm = false
            if (doc != null) b.review(Transfer.append(doc,rows))
            else if (s.project == null) { b.thesis.startResearchThesis(s); b.close() }
        } }, dismissButton = { Action(R.string.rb_cancel) { confirm = false } })
    LazyColumn(Modifier.fillMaxSize(),verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Text(s.topic,style = MaterialTheme.typography.titleMedium)
            if (doc != null) {
                val numbers = ThesisStructure.numbering(doc)
                Text(doc.outline(false).joinToString("\n") { ThesisStructure.displayTitle(it.first,numbers,doc.meta.language) })
            }
            Field(R.string.rb_rules,s.requirements) { b.edit(s.copy(requirements = it)) }
            FlowRow {
                Action(R.string.rb_generate,online && !b.busy) { b.prepare(Goal.OUTLINE,s.topic) }
                Action(R.string.rb_template,rows.isEmpty()) {
                    val chapters = ThesisStructure.defaultSections(s.language,s.level).filter { it.kind == SectionKind.CHAPTER }
                    b.edit(s.copy(outline = chapters.mapIndexed { i,_ -> Branch(ThesisLabels.get(s.language,"chapter") + " " + (i+1),0) }))
                }
            }
            if (s.proposed.isNotEmpty()) {
                Text(str(R.string.rb_proposals))
                FlowRow {
                    val accepted = runCatching { Transfer.accept(rows,s.proposed,s.branchId) }.getOrNull()
                    Action(if (s.branchId == null) R.string.rb_accept_all else R.string.rb_branch, accepted != null) {
                        b.edit(s.copy(outline = accepted.orEmpty(), proposed = emptyList(),branchId = null))
                    }
                    Action(R.string.rb_reject) { b.edit(s.copy(proposed = emptyList())) }
                }
            }
        }
        itemsIndexed(s.proposed,key = { _,row -> row.id }) { i,row ->
            val block = Transfer.range(s.proposed,i)
            Card(Modifier.fillMaxWidth().padding(start = (row.depth*14).dp)) {
                Text(row.title,Modifier.padding(8.dp))
                FlowRow {
                    Action(R.string.rb_accept, s.branchId == null && Transfer.valid(rows + row)) {
                        b.edit(s.copy(outline = rows + row,proposed = s.proposed - row))
                    }
                    Action(R.string.rb_reject) {
                        b.edit(s.copy(proposed = s.proposed.filterIndexed { j,_ -> j !in block }))
                    }
                }
            }
        }
        itemsIndexed(rows,key = { _,row -> row.id }) { i,row ->
            val range = Transfer.range(rows,i)
            Column(Modifier.padding(start = (row.depth*14).dp)) {
                Field(listOf(R.string.rb_chapter,R.string.rb_section,R.string.rb_sub)[row.depth],row.title) { name ->
                    b.edit(s.copy(outline = rows.map { if (it.id == row.id) it.copy(title = name.take(220)) else it }))
                }
                FlowRow {
                    Action(R.string.rb_up) { b.edit(s.copy(outline = Transfer.move(rows,i,false))) }
                    Action(R.string.rb_down) { b.edit(s.copy(outline = Transfer.move(rows,i,true))) }
                    if (row.depth < 2) Action(R.string.rb_child) {
                        b.edit(s.copy(outline = rows.toMutableList().apply { add(range.last+1,Branch(ctx.getString(R.string.rb_section),row.depth+1)) }))
                    }
                    Action(R.string.rb_generate,online && !b.busy) { b.prepare(Goal.OUTLINE,row.title,row.id) }
                    Action(R.string.rb_remove) { b.edit(s.copy(outline = rows.filterIndexed { j,_ -> j !in range })) }
                }
            }
        }
        item {
            Field(R.string.rb_chapter,title) { title = it }
            Action(R.string.rb_add,title.isNotBlank()) { b.edit(s.copy(outline = rows + Branch(title,0))); title = "" }
            Button({ confirm = true },enabled = !b.busy && Transfer.valid(rows) && (doc != null || s.project == null)) {
                Text(str(R.string.rb_transfer))
            }
        }
    }
}

@Composable
private fun MetadataEditor(b: BrainController,s: ResearchSession,p: Paper) {
    var editing by remember { mutableStateOf(false) }
    Action(R.string.rb_edit) { editing = true }
    if (!editing) return
    var item by remember(p) { mutableStateOf(p) }
    var year by remember(p) { mutableStateOf(p.year?.toString().orEmpty()) }
    var names by remember(p) { mutableStateOf(p.authors.joinToString("\n")) }
    val formatted = item.copy(authors = names.lines().map(String::trim).filter(String::isNotBlank),
        year = year.toIntOrNull(),doi = doiKey(item.doi),verified = false)
    val merged = Papers.merge(s.papers.map { if (it.id == p.id) formatted else it })
    val valid = formatted.title.isNotBlank() && (year.isBlank() || (year.toIntOrNull() ?: 0) in 1000..2100) &&
        (item.doi.isBlank() || validDoi(item.doi)) && merged.size == s.papers.size
    AlertDialog(onDismissRequest = { editing = false },title = { Text(str(R.string.rb_edit)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Field(R.string.rb_name,item.title) { item = item.copy(title = it) }
                Field(R.string.rb_authors,names) { names = it }
                Field(R.string.rb_year,year) { year = it }
                Field(R.string.rb_journal,item.venue) { item = item.copy(venue = it) }
                Field(R.string.rb_doi,item.doi) { item = item.copy(doi = it) }
                Field(R.string.rb_volume,item.volume) { item = item.copy(volume = it) }
                Field(R.string.rb_issue,item.issue) { item = item.copy(issue = it) }
                Field(R.string.rb_pages,item.pages) { item = item.copy(pages = it) }
                if (!valid) Text(str(R.string.rb_conflict))
            }
        },confirmButton = { Action(R.string.rb_save,valid && !b.busy) {
            b.edit(s.copy(papers = merged))
            editing = false
        } },dismissButton = { Action(R.string.rb_cancel) { editing = false } })
}
