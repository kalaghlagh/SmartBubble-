package com.example.academic

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.clickable
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.ui.SmartBubbleViewModel
import com.example.ui.screens.ImportResultsDialog
import kotlinx.coroutines.launch

enum class SourceKind { LECTURE, BOOK, ARTICLE, TD, TP, EXAM, NOTE, REFERENCE }

@Composable
fun Field(value: String, label: Int, update: (String) -> Unit) {
    OutlinedTextField(value, update, label = { Text(stringResource(label)) },
        modifier = Modifier.fillMaxWidth(), singleLine = true)
}

@Composable
fun ConfirmAction(title: Int, close: () -> Unit, confirm: () -> Unit) {
    AlertDialog(onDismissRequest = close, text = { Text(stringResource(title)) },
        confirmButton = { TextButton(onClick = { confirm(); close() }) { Text(stringResource(R.string.action_ok)) } },
        dismissButton = { TextButton(onClick = close) { Text(stringResource(R.string.ac_cancel)) } })
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun Actions(content: @Composable () -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { content() }
}

@Composable
fun Action(label: Int, click: () -> Unit) {
    OutlinedButton(onClick = click) { Text(stringResource(label)) }
}

@Composable
fun Subjects(vm: SmartBubbleViewModel) {
    val dao = vm.database.academicDao()
    val subjects by remember { dao.subjects() }.collectAsState(emptyList())
    var selected by rememberSaveable { mutableStateOf("") }
    var edit by remember { mutableStateOf<Subject?>(null) }
    var delete by remember { mutableStateOf<Subject?>(null) }
    val scope = rememberCoroutineScope()
    val active = subjects.find { it.id == selected }
    if (active != null) {
        BackHandler { selected = "" }
        key(active.id) { SubjectPage(vm, active) { selected = "" } }
        return
    }
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item { Button(onClick = { edit = Subject(name = "") }, Modifier.testTag("new_subject")) {
            Text("+ " + stringResource(R.string.ac_name))
        } }
        items(subjects, key = { it.id }) { item ->
            OutlinedCard(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp)) {
                    Column(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable { selected = item.id }) {
                        Text(item.name, style = MaterialTheme.typography.titleMedium)
                        Text(listOf(item.year, item.semester).filter(String::isNotBlank).joinToString(" · "))
                    }
                    Actions {
                        Action(R.string.ac_edit) { edit = item }
                        Action(if (item.archived) R.string.ac_restore else R.string.ac_archive) {
                            scope.launch { dao.edit(item.copy(archived = !item.archived)) }
                        }
                        Action(R.string.ac_delete) { delete = item }
                    }
                }
            }
        }
    }
    delete?.let { subject -> ConfirmAction(R.string.ac_remove_subject, { delete = null }) {
        scope.launch { dao.remove(subject) }
    } }
    edit?.let { item ->
        var draft by remember { mutableStateOf(item) }
        AlertDialog(onDismissRequest = { edit = null }, text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Field(draft.name, R.string.ac_name) { draft = draft.copy(name = it.take(120)) }
                Field(draft.year, R.string.ac_year) { draft = draft.copy(year = it.take(24)) }
                Field(draft.semester, R.string.ac_semester) { draft = draft.copy(semester = it.take(32)) }
            }
        }, confirmButton = {
            TextButton(enabled = draft.name.isNotBlank(), onClick = {
                scope.launch { if (item.name.isEmpty()) dao.create(draft) else dao.edit(draft) }
                edit = null
            }) { Text(stringResource(R.string.ac_save)) }
        })
    }
}

@Composable
private fun SubjectPage(vm: SmartBubbleViewModel, subject: Subject, back: () -> Unit) {
    val dao = vm.database.academicDao()
    val id = subject.id
    val documents by vm.allDocuments.collectAsState()
    val links by remember(id) { dao.documents(id) }.collectAsState(emptyList())
    val proposals by remember(id) { dao.proposals(id) }.collectAsState(emptyList())
    val count by remember(id) { dao.count(id) }.collectAsState(0)
    val types = stringResource(R.string.ac_types).split(" · ")
    val scope = rememberCoroutineScope()
    var add by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var remove by remember { mutableStateOf<Membership?>(null) }
    var editing by remember { mutableStateOf<Membership?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) {
        vm.importFilesToLibrary(it, subjectId = id)
    }
    vm.importResults.collectAsState().value?.let { ImportResultsDialog(it, vm::dismissImportResults) }
    val byId = remember(links) { links.associateBy { it.documentId } }
    val indexing by vm.indexing.collectAsState()
    val found by produceState<List<Fact>>(emptyList(), query, count, links) {
        value = emptyList()
        kotlinx.coroutines.delay(250)
        val terms = searchTerms(query)
        if (terms.isNotEmpty()) value = dao.search(id, terms)
    }
    val visible = documents.filter { doc ->
        val item = byId[doc.id]
        (add == (item == null)) && (doc.title.contains(query, true) || item?.chapter?.contains(query, true) == true)
    }
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            TextButton(onClick = back) { Text(stringResource(R.string.ac_back)) }
            Text(subject.name, style = MaterialTheme.typography.titleLarge)
            Text(stringResource(R.string.ac_count, count))
            StudyActions(vm,subject)
            SubjectTools(vm,subject)
            Actions {
                Action(if (add) R.string.ac_cancel else R.string.ac_add) { add = !add; query = "" }
                Action(R.string.ac_import) { picker.launch(arrayOf("*/*")) }
            }
            Field(query, R.string.ac_search) { query = it }
        }
        items(proposals,key = { it.key }) { f ->
            OutlinedCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp)) {
                    Text(stringResource(if (f.status == "CONFLICT") R.string.ac_conflict else R.string.ac_pending))
                    Text(f.excerpt)
                    Text(f.concept + " → " + f.relation + " → " + f.value)
                    Actions {
                        if (f.status != "CONFLICT") Action(R.string.ac_verify) {
                            scope.launch { dao.review(f.copy(status="VERIFIED",confidence=1.0)) }
                        }
                        Action(R.string.ac_remove) { scope.launch { dao.remove(f) } }
                    }
                }
            }
        }
        if (!add) items(found, key = { "fact" + it.key }) { fact ->
            OutlinedCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp)) {
                    Text(fact.excerpt)
                    Text(listOfNotNull(documents.find { it.id == fact.documentId }?.title, fact.locator)
                        .joinToString(" · "), style = MaterialTheme.typography.labelMedium)

                }
            }
        }
        items(visible, key = { it.id }) { doc ->
            OutlinedCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp)) {
                    Text(doc.title, style = MaterialTheme.typography.titleMedium)
                    val link = byId[doc.id]
                    if (link == null) Action(R.string.ac_add) {
                        scope.launch { dao.attach(Membership(id, doc.id)); add = false }
                    } else {
                        Text(types[SourceKind.valueOf(link.kind).ordinal] + " · " + link.chapter)
                        Actions {
                            if (indexing == link.documentId) {
                                CircularProgressIndicator()
                                Action(R.string.ac_cancel, vm::cancelIndex)
                            } else if (indexing == null) Action(if (link.version.isEmpty()) R.string.ac_index else R.string.ac_reindex) {
                                vm.indexSource(link)
                            }
                            Action(R.string.ac_edit) { editing = link }
                            Action(R.string.ac_remove) { remove = link }
                        }
                    }
                }
            }
        }
    }
    remove?.let { item -> ConfirmAction(R.string.ac_remove_link, { remove = null }) {
        scope.launch { dao.detach(item) }
    } }
    editing?.let { link ->
        var draft by remember { mutableStateOf(link) }
        AlertDialog(onDismissRequest = { editing = null }, text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Field(draft.chapter, R.string.ac_chapter) { draft = draft.copy(chapter = it.take(120)) }
                Actions {
                    SourceKind.entries.forEach {
                        FilterChip(draft.kind == it.name, { draft = draft.copy(kind = it.name) },
                            { Text(types[it.ordinal]) })
                    }
                }
            }
        }, confirmButton = { TextButton(onClick = {
            scope.launch { dao.describe(id, link.documentId, draft.chapter, draft.kind) }
            editing = null
        }) { Text(stringResource(R.string.ac_save)) } })
    }
}
