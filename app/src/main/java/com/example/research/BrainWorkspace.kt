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
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.style.TextOverflow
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
    val dismiss = LocalDismiss.current
    TextButton(onClick = { dismiss(); click() }, enabled = enabled) { Text(str(label)) }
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
    var online by remember { mutableStateOf(false) }
    LaunchedEffect(net) {
        while (true) {
            online = !com.example.academic.NetworkBoundary.offline && net?.getNetworkCapabilities(net.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
            delay(3000)
        }
    }
    fun back() { if (s == null) b.close() else b.list() }
    BackHandler { back() }
    Surface(Modifier.fillMaxSize().imePadding().testTag("research_workspace")) {
        BoxWithConstraints {
            val tight = maxHeight < 240.dp
            Column(Modifier.padding(horizontal = 12.dp)) {
                var profile by rememberSaveable(s?.id) { mutableStateOf(false) }
                var clear by remember { mutableStateOf(false) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton({ back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack,str(R.string.rb_back)) }
                    if (tight && s != null) BrainTabs(b,Modifier.weight(1f),true)
                    else Text(str(R.string.rb_title),Modifier.weight(1f),style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,overflow = TextOverflow.Ellipsis)
                    if (b.busy && (s == null || b.tab != 0)) Stop(b)
                    if (s != null) {
                        Options {
                            Action(R.string.rb_profile) { profile = true }
                            Action(R.string.settings_ai_providers) { b.openProviders() }
                            Action(R.string.rb_clear,!b.busy) { clear = true }
                        }
                        if (profile) AlertDialog(onDismissRequest = { profile = false },
                            title = { Text(str(R.string.rb_profile)) },
                            text = { Column(Modifier.verticalScroll(rememberScrollState())) { Profile(b,s) } },
                            confirmButton = { Action(R.string.rb_back) { profile = false } })
                        if (clear) AlertDialog(onDismissRequest = { clear = false },title = { Text(str(R.string.rb_clear)) },
                            confirmButton = { Action(R.string.rb_clear) {
                                b.edit(s.copy(turns = emptyList(),draft = "",selection = ""))
                                b.retry = null
                                b.status = ""
                                clear = false
                            } },dismissButton = { Action(R.string.rb_cancel) { clear = false } })
                    }
                }
                if (b.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (!online && (!tight || b.tab != 0)) Text(str(R.string.rb_offline),style = MaterialTheme.typography.labelMedium)
                if (b.status.isNotBlank() && (!tight || b.tab != 0)) Text(b.status, color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall, modifier = Modifier.heightIn(max = 48.dp).verticalScroll(rememberScrollState()))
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
                    if (!tight) BrainTabs(b,Modifier,false)
                    when (b.tab) {
                        0 -> ResearchChat(b, s, online, tight)
                        1 -> Sources(b, s, online)
                        2 -> Outline(b, s, online)
                    }
                }
            }
        }
    }
}

@Composable
private fun BrainTabs(b: BrainController, modifier: Modifier, compact: Boolean) {
    TabRow(b.tab,modifier) {
        listOf(R.string.rb_chat,R.string.rb_sources,R.string.rb_outline).forEachIndexed { i,title ->
            Tab(b.tab == i,{ b.tab = i },
                selectedContentColor = MaterialTheme.colorScheme.secondary,
                unselectedContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.heightIn(min = 48.dp).testTag("research_tab_$i")) {
                if (compact || LocalDensity.current.fontScale > 1.5f)
                    Icon(listOf(Icons.Default.ChatBubbleOutline,Icons.Default.Search,Icons.Default.List)[i],str(title))
                else Text(str(title),maxLines = 1,overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun Stop(b: BrainController) {
    IconButton({ b.stop() }) { Icon(Icons.Default.Stop,str(R.string.rb_stop)) }
}

@Composable
private fun Options(content: @Composable ColumnScope.() -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton({ open = true },Modifier.testTag("research_more")) { Icon(Icons.Default.MoreVert,str(R.string.rb_more)) }
        DropdownMenu(open,{ open = false }) {
            CompositionLocalProvider(LocalDismiss provides { open = false }) { content() }
        }
    }
}

private val LocalDismiss = staticCompositionLocalOf<() -> Unit> { {} }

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
    var menu by remember { mutableStateOf(false) }
    Box {
        IconButton({ menu = true },enabled = !b.busy,modifier = Modifier.testTag("research_attach")) {
            Icon(Icons.Default.AttachFile,str(R.string.rb_attach))
        }
        DropdownMenu(menu,{ menu = false }) {
            DropdownMenuItem({ Text(str(R.string.chat_attach_file)) },{
                menu = false
                pick.launch(arrayOf("application/pdf","application/vnd.openxmlformats-officedocument.wordprocessingml.document"))
            })
            DropdownMenuItem({ Text(str(R.string.chat_select_image)) },{ menu = false; pick.launch(arrayOf("image/*")) })
            DropdownMenuItem({ Text(str(R.string.rb_library)) },{
                menu = false
                b.run { library = b.agent.files.listAccessibleFiles() }
            })
        }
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
    var advanced by rememberSaveable { mutableStateOf(false) }
    var filters by rememberSaveable { mutableStateOf(false) }
    var sort by rememberSaveable { mutableIntStateOf(0) }
    var tools by rememberSaveable { mutableStateOf(false) }
    var find by rememberSaveable { mutableStateOf("") }
    val search = Search(query.trim(), author, since.toIntOrNull(), until.toIntOrNull(), oa, type)
    val can = online && !b.busy
    val sorts = listOf(str(R.string.rb_relevance),str(R.string.rb_year),str(R.string.rb_count),str(R.string.rb_name))
    val ctx = LocalContext.current
    val list = rememberLazyListState()
    LaunchedEffect(b.lastSearch) { if (b.lastSearch != null) list.scrollToItem(0) }
    LazyColumn(Modifier.fillMaxSize(), state = list, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { Field(R.string.rb_search,query) { query = it.take(300) } }
                IconButton({ filters = !filters },Modifier.testTag("research_filters")) {
                    Icon(Icons.Default.Tune,str(R.string.rb_filters))
                }
                FilledIconButton({ b.search(search) },enabled = can && (query.isNotBlank() || author.isNotBlank()) &&
                    listOf(since,until).all { it.isEmpty() || (it.toIntOrNull() ?: 0) in 1000..2100 } &&
                    (search.since ?: 0) <= (search.until ?: 2100)) { Icon(Icons.Default.Search,str(R.string.rb_go)) }
            }
            Text(str(R.string.rb_search_notice), style = MaterialTheme.typography.bodySmall)
            if (filters) {
                Pick(sorts.indices.toList(), sort, { sorts[it] }) { sort = it }
                Field(R.string.rb_author,author) { author = it.take(120) }
                Field(R.string.rb_since,since) { since = it }
                Field(R.string.rb_until,until) { until = it }
                Field(R.string.rb_type,type) { type = it }
                FilterChip(oa,{ oa = !oa },label = { Text(str(R.string.rb_oa)) })
                Text(str(R.string.rb_rank))
                Action(R.string.rb_advanced) { advanced = !advanced }
                if (advanced) for (alex in listOf(true,false)) {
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
            Row(verticalAlignment = Alignment.CenterVertically) {
                Attach(b)
                if (s.papers.isNotEmpty()) Action(R.string.rb_saved) { tools = !tools }
                else Text(str(R.string.rb_attach),style = MaterialTheme.typography.labelMedium)
            }
            if (tools) {
                Field(R.string.rb_find,find) { find = it }
                EvidenceMatrix(s)
                ReferenceTools(b,s)
            }
        }
        for (saved in listOf(false,true)) {
            val rows = (if (saved) s.papers else s.cache).filter { p ->
                find.isBlank() || (p.title + p.authors.joinToString() + p.doi).contains(find,true)
            }
            val sorted = when(sort) {
                1 -> rows.sortedByDescending { it.year }
                2 -> rows.sortedByDescending { it.citations }
                3 -> rows.sortedBy { it.title }
                else -> rows.sortedByDescending { (b.lastSearch ?: Search(s.topic)).score(it) }
            }
            if (rows.isNotEmpty() || find.isNotBlank()) item { Text(str(if (saved) R.string.rb_saved else R.string.rb_cache) + " · " + rows.size,style = MaterialTheme.typography.titleMedium) }
            items(sorted, key = { "$saved-${it.id}" }) { p ->
                var details by remember { mutableStateOf(false) }
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp)) {
                        SelectionContainer { Text(p.title,style = MaterialTheme.typography.titleMedium) }
                        if (p.authors.isNotEmpty()) Text(p.authors.joinToString(),maxLines = 1,
                            overflow = TextOverflow.Ellipsis,style = MaterialTheme.typography.bodySmall)
                        Text(listOfNotNull(p.provider,p.type,p.year?.toString(),p.venue,p.citations?.let { "$it " + str(R.string.rb_count) })
                            .filter { it.isNotBlank() }.joinToString(" · "),style = MaterialTheme.typography.labelMedium)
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
                                if (details) Action(R.string.rb_remove) { b.edit(s.copy(papers = s.papers - p, evidence = s.evidence - p.id)) }
                                if (details && p.open == true && p.openUrl.startsWith("https://") && p.excerpt.isBlank()) Action(R.string.rb_pdf,can) { b.loadPaper(p) }
                                if (details && validDoi(p.doi)) Action(R.string.rb_verify,can) { b.verify(p) }
                                Action(R.string.rb_analyze) {
                                    b.edit(s.copy(evidence = listOf(p.id), draft = ctx.getString(R.string.rb_study)))
                                    b.tab = 0
                                }
                                CiteActions(b,s,p)
                                if (details) MetadataEditor(b,s,p)
                            } else {
                                val merged = remember(s.papers,p) { Papers.merge(s.papers + p) }
                                val source = merged.first { it.id == p.id || p.id in it.aliases }
                                Action(R.string.rb_save,source.id !in s.papers.map { it.id }) { b.edit(s.copy(papers = merged)) }
                                Action(R.string.rb_analyze) {
                                    b.edit(s.copy(papers = merged,evidence = listOf(source.id),draft = ctx.getString(R.string.rb_study)))
                                    b.tab = 0
                                }
                                CiteActions(b,s,source)
                            }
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
        val entries by b.agent.priorityEntries.collectAsState(initial = null)
        if (entries?.none { it.usable } == true) {
            AlertDialog(onDismissRequest = { b.plan = null },text = { Text(str(R.string.rb_setup)) },
                confirmButton = { Action(R.string.settings_ai_providers) { b.openProviders() } },
                dismissButton = { Action(R.string.rb_cancel) { b.plan = null } })
        } else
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
    BasicTextField(v,{ v = it },readOnly = true,maxLines = 10,
        modifier = Modifier.fillMaxWidth().testTag("research_select"),
        textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface,textDirection = TextDirection.Content))
    var more by remember { mutableStateOf(false) }
    FlowRow {
        Action(R.string.rb_copy) { clipboard.setText(AnnotatedString(selected)) }
        if (v.selection.collapsed) Action(R.string.rb_more) { more = !more }
        if (!v.selection.collapsed || more) for (op in listOf(R.string.rb_analyze,R.string.rb_summary,R.string.rb_translate,R.string.rb_improve)) {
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
    val index = s.papers.indexOfFirst { it.id == p.id }
    val position = if (index >= 0) index + 1 else s.papers.size + 1
    var show by remember { mutableStateOf(false) }
    Action(R.string.rb_cite) { show = !show }
    if (show) {
        val entry = Citations.entry(p,s.style,position)
        Column {
            if (Citations.missing(p)) Text(str(R.string.rb_missing))
            SelectionContainer { Text(entry) }
            val cite = Citations.inline(p,s.style,position)
            SelectionContainer { Text(cite) }
            if (s.project != null) Action(R.string.rb_insert) {
                if (index < 0) b.edit(s.copy(papers = Papers.merge(s.papers + p)))
                b.insert(cite,cite = p.id)
            }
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
            override fun onVoiceError(error: VoiceError) { b.status = ctx.getString(R.string.rb_error) }
        })
    }
    DisposableEffect(voice) { onDispose { voice.shutdown() } }
    val state by voice.state.collectAsState()
    val mic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) voice.startListening(VoiceText.recognitionTag(s.language,java.util.Locale.getDefault()))
    }
    if (state == VoiceState.IDLE) IconButton({ mic.launch(android.Manifest.permission.RECORD_AUDIO) },enabled = !b.busy) {
        Icon(Icons.Default.Mic,str(R.string.rb_voice))
    } else IconButton({ voice.cancelListening() }) { Icon(Icons.Default.Stop,str(R.string.rb_stop)) }
}

@Composable
private fun ResearchChat(b: BrainController, s: ResearchSession, online: Boolean, tight: Boolean) {
    val state by b.thesis.state.collectAsState()
    val doc = state.snapshot.takeIf { s.project != null && s.project == state.projectId }
    val entries by b.agent.priorityEntries.collectAsState(initial = null)
    val missing = entries?.none { it.usable } == true
    var showText by rememberSaveable { mutableStateOf(false) }
    var goal by rememberSaveable { mutableStateOf(Goal.ASK) }
    val labels = listOf(R.string.rb_ask,R.string.rb_topics,R.string.rb_problem,R.string.rb_review_goal,
        R.string.rb_gap,R.string.rb_method,R.string.rb_write).map { str(it) }
    val scroll = rememberLazyListState()
    val colors = MaterialTheme.colorScheme
    LaunchedEffect(s.turns.size, s.turns.lastOrNull()?.answer) {
        if (s.turns.isNotEmpty()) scroll.scrollToItem(s.turns.size)
    }
    Column(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.weight(1f).fillMaxWidth().testTag("research_feed"),state = scroll,
            verticalArrangement = Arrangement.spacedBy(10.dp),contentPadding = PaddingValues(vertical = 8.dp)) {
            item {
                if (doc != null) {
                    FlowRow {
                        Target(doc,s.target) { b.edit(s.copy(target = it)) }
                        if (s.target != null) Action(R.string.rb_section) { showText = !showText }
                    }
                    if (showText && s.target != null)
                        Selectable(b,s,doc.elementsOf(s.target).joinToString("\n\n") { it.text })
                }
                if (s.turns.isEmpty()) {
                    Text(s.topic.ifBlank { str(R.string.rb_start) },style = MaterialTheme.typography.titleMedium)
                    Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(Goal.TOPIC,Goal.PROBLEM,Goal.METHOD).forEach { option ->
                            SuggestionChip({ goal = option },{ Text(labels[option.ordinal]) })
                        }
                    }
                }
            }
            itemsIndexed(s.turns) { index,turn ->
                Column(Modifier.fillMaxWidth(),verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Surface(Modifier.align(Alignment.End).padding(start = 28.dp),
                        shape = MaterialTheme.shapes.large,color = colors.primaryContainer) {
                        SelectionContainer { Text(turn.question,Modifier.padding(12.dp),
                            style = MaterialTheme.typography.bodyMedium.copy(textDirection = TextDirection.Content)) }
                    }
                    if (turn.failed) {
                        if (!b.busy && index == s.turns.lastIndex) {
                            IconButton({
                                val retry = b.retry
                                if (retry != null) b.plan = retry else b.edit(s.copy(draft = turn.question))
                            },enabled = online && !missing) { Icon(Icons.Default.Refresh,str(R.string.rb_retry)) }
                        }
                    } else {
                        if (turn.warning.isNotEmpty()) Text(str(if (turn.warning == "language") R.string.rb_language else R.string.rb_need_evidence),
                            color = colors.error)
                        Selectable(b,s,turn.answer,target = turn.target,ids = turn.sources,allow = turn.warning != "evidence")
                        var citations by remember { mutableStateOf(false) }
                        FlowRow {
                            Action(R.string.rb_decide) { b.edit(s.copy(decisions = (s.decisions + "\n" + turn.answer).trim())) }
                            if (turn.sources.isNotEmpty()) Action(R.string.rb_sources) { citations = !citations }
                        }
                        if (citations) turn.sources.forEachIndexed { i,id ->
                            Text("[S${i+1}] " + (s.papers.find { it.id == id }?.title ?: str(R.string.rb_invalid)),
                                style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
            item {
                if (b.stream.isNotEmpty()) SelectionContainer { Text(b.stream.takeLast(1200)) }
                if (missing) {
                    Text(str(R.string.rb_setup),style = MaterialTheme.typography.bodySmall)
                    TextButton(b.openProviders,Modifier.testTag("research_providers")) { Text(str(R.string.settings_ai_providers)) }
                }
                if (tight && !online) Text(str(R.string.rb_offline))
                if (tight && b.status.isNotBlank()) Text(b.status,color = colors.error)
            }
        }
        if (s.evidence.isNotEmpty() || s.selection.isNotBlank() || goal != Goal.ASK) {
            Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (goal != Goal.ASK) ContextChip(labels[goal.ordinal]) { goal = Goal.ASK }
                if (s.selection.isNotBlank()) ContextChip(s.selection) { b.edit(s.copy(selection = "")) }
                s.papers.filter { it.id in s.evidence }.forEach { paper ->
                    ContextChip(paper.title) { b.edit(s.copy(evidence = s.evidence - paper.id)) }
                }
            }
        }
        Surface(shape = MaterialTheme.shapes.large,color = colors.surfaceContainerHigh,modifier = Modifier.padding(vertical = 4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Attach(b)
                BasicTextField(s.draft,{ b.edit(s.copy(draft = it.take(12000))) },
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("research_rb_request"),
                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = colors.onSurface,textDirection = TextDirection.Content),
                    cursorBrush = androidx.compose.ui.graphics.SolidColor(colors.secondary),maxLines = if (tight) 1 else 4,
                    decorationBox = { input ->
                        Box(contentAlignment = Alignment.CenterStart) {
                            if (s.draft.isEmpty()) Text(str(R.string.rb_prompt),style = MaterialTheme.typography.bodyMedium,
                                color = colors.onSurfaceVariant,maxLines = 1,overflow = TextOverflow.Ellipsis)
                            input()
                        }
                    })
                var goals by remember { mutableStateOf(false) }
                Box {
                    IconButton({ goals = true }) { Icon(Icons.Default.AutoAwesome,str(R.string.rb_goal)) }
                    DropdownMenu(goals,{ goals = false }) {
                        Goal.entries.dropLast(1).forEach { option ->
                            DropdownMenuItem({ Text(labels[option.ordinal]) },{ goals = false; goal = option })
                        }
                    }
                }
                if (b.busy) Stop(b) else {
                    Dictate(b,s)
                    FilledIconButton({
                        b.route(goal,s.draft.ifBlank { labels[goal.ordinal] })
                    }, modifier = Modifier.testTag("research_send"),
                        enabled = online && (goal != Goal.ASK || s.draft.isNotBlank())) {
                        Icon(Icons.AutoMirrored.Filled.Send,str(R.string.rb_prepare))
                    }
                }
            }
        }
    }
}

@Composable
private fun ContextChip(text: String, remove: () -> Unit) {
    InputChip(false,remove,label = {
        Text(text,Modifier.widthIn(max = 156.dp),maxLines = 1,overflow = TextOverflow.Ellipsis)
    },trailingIcon = { Icon(Icons.Default.Close,str(R.string.rb_remove)) })
}

@Composable
private fun Outline(b: BrainController,s: ResearchSession,online: Boolean) {
    val state by b.thesis.state.collectAsState()
    val doc = state.snapshot.takeIf { s.project != null && s.project == state.projectId }
    val rows = s.outline
    val collapsed = s.collapsed
    val numbering = remember(rows) { numbers(rows) }
    var requirements by rememberSaveable(s.id) { mutableStateOf(false) }
    val visible = remember(rows,collapsed) {
        var hiddenBelow = Int.MAX_VALUE
        rows.indices.filter { index ->
            val node = rows[index]
            if (node.depth > hiddenBelow) false else {
                hiddenBelow = if (node.id in collapsed) node.depth else Int.MAX_VALUE
                true
            }
        }
    }
    var title by rememberSaveable { mutableStateOf("") }
    var confirm by remember { mutableStateOf(false) }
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
            if (s.topic.isNotBlank()) Text(s.topic,style = MaterialTheme.typography.titleMedium)
            Text(listOf(s.level.name,s.language,s.discipline).filter(String::isNotBlank).joinToString(" · "))
            FlowRow {
                Action(R.string.rb_rules) { requirements = !requirements }
                Action(R.string.thesis_undo,b.canUndo && !b.busy) { b.restoreOutline(false) }
                Action(R.string.thesis_redo,b.canRedo && !b.busy) { b.restoreOutline(true) }
            }
            if (requirements) Field(R.string.rb_rules,s.requirements) { b.edit(s.copy(requirements=it)) }
            if (doc != null) {
                val numbers = ThesisStructure.numbering(doc)
                Text(doc.outline(false).joinToString("\n") { ThesisStructure.displayTitle(it.first,numbers,doc.meta.language) })
            }

            FlowRow {
                Action(R.string.rb_generate,online && !b.busy) { b.prepare(Goal.OUTLINE,s.topic) }
                Action(R.string.rb_template,rows.isEmpty()) {
                    val chapters = ThesisStructure.defaultSections(s.language,s.level).filter { it.kind == SectionKind.CHAPTER }
                    b.edit(s.copy(outline = chapters.mapIndexed { i,_ -> Branch(ThesisLabels.get(s.language,"chapter") + " " + (i+1),0) }))
                }
            }
            Button({ confirm = true },enabled = !b.busy && Transfer.valid(rows) && (doc != null || s.project == null)) {
                Text(str(R.string.rb_transfer))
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
        if (rows.isNotEmpty()) item {
            Text(str(R.string.rb_accepted),style = MaterialTheme.typography.titleSmall,color = MaterialTheme.colorScheme.secondary)
        }
        items(visible,key = { rows[it].id }) { i ->
            val row = rows[i]
            val range = Transfer.range(rows,i)
            var editing by remember { mutableStateOf(false) }
            var draft by remember(row.title) { mutableStateOf(row.title) }
            Row(Modifier.fillMaxWidth().padding(start = (row.depth*16).dp),verticalAlignment = Alignment.CenterVertically) {
                if (range.last > i) {
                    val folded = row.id in collapsed
                    IconButton({ b.edit(s.copy(collapsed = if (folded) collapsed - row.id else collapsed + row.id)) },
                        Modifier.testTag("research_fold_$i")) {
                        Icon(if (folded) Icons.Default.ExpandMore else Icons.Default.ExpandLess,
                            str(if (folded) R.string.thesis_expand else R.string.thesis_collapse))
                    }
                } else Spacer(Modifier.width(12.dp))
                Text(numbering[i], Modifier.padding(end = 8.dp),style = MaterialTheme.typography.labelLarge)
                Box(Modifier.weight(1f)) {
                    if (editing) Field(listOf(R.string.rb_chapter,R.string.rb_section,R.string.rb_sub)[row.depth],draft) { name ->
                        draft = name.take(220)
                    } else Text(row.title,style = if (row.depth == 0) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyLarge)
                }
                if (editing) IconButton({
                    b.edit(s.copy(outline = rows.map { if (it.id == row.id) it.copy(title=draft.trim()) else it }))
                    editing = false
                },enabled=draft.isNotBlank()) { Icon(Icons.Default.Check,str(R.string.rb_save)) }
                else Options {
                    Action(R.string.rb_edit) { editing = true }
                    Action(R.string.rb_up) { b.edit(s.copy(outline = Transfer.move(rows,i,false))) }
                    Action(R.string.rb_down) { b.edit(s.copy(outline = Transfer.move(rows,i,true))) }
                    if (row.depth < 2) Action(R.string.rb_child) {
                        val heading = when(s.language) { "ar" -> "قسم"; else -> "Section" }
                        b.edit(s.copy(collapsed = collapsed - row.id,outline = rows.toMutableList().apply {
                            add(range.last+1,Branch(heading,row.depth+1))
                        }))
                    }
                    Action(R.string.rb_generate,online && !b.busy) { b.prepare(Goal.OUTLINE,row.title,row.id) }
                    Action(R.string.rb_remove) { b.edit(s.copy(outline = rows.filterIndexed { j,_ -> j !in range })) }
                }
            }
        }
        item {
            Field(R.string.rb_chapter,title) { title = it }
            Action(R.string.rb_add,title.isNotBlank()) { b.edit(s.copy(outline = rows + Branch(title,0))); title = "" }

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
