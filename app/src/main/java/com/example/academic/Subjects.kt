package com.example.academic

import androidx.activity.compose.BackHandler
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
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

@OptIn(ExperimentalMaterial3Api::class)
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
    val stages by vm.indexStages.collectAsState()
    var sheet by remember { mutableStateOf(false) }
    var search by remember { mutableStateOf(false) }
    var details by remember { mutableStateOf<Membership?>(null) }
    val attempts by remember(id){dao.exposures(id)}.collectAsState(emptyList())
    if(sheet) ModalBottomSheet({sheet=false}) {
        ListItem(headlineContent={ Text(stringResource(R.string.ac_import)) },modifier=Modifier.clickable {sheet=false;picker.launch(arrayOf("*/*"))})
        ListItem(headlineContent={ Text(stringResource(R.string.ac_add)) },modifier=Modifier.clickable {sheet=false;add=true;query=""})
    }
    details?.let { link->
        val facts by produceState<List<Fact>>(emptyList(),link) { value=dao.facts(id,link.documentId) }
        AlertDialog(onDismissRequest={details=null},title={Text(stringResource(R.string.ai_details))},
            text={Text(stringResource(R.string.ac_count,facts.size)+" · "+facts.filter { it.supported && it.concept.isNotBlank() }.map { it.concept }.distinct().size+" "+stringResource(R.string.ac_topic)+"\n"+facts.groupingBy{it.relation}.eachCount().toList().joinToString(" · "))},
            confirmButton={TextButton({details=null}){Text(stringResource(R.string.action_ok))}})
    }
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
            Row(verticalAlignment=androidx.compose.ui.Alignment.CenterVertically) {
                TextButton(onClick=back){Text(stringResource(R.string.ac_back))}
                Text(subject.name,Modifier.weight(1f),style=MaterialTheme.typography.titleLarge)
                SubjectTools(vm,subject)
            }
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp)) {
                    Text(listOf(subject.year,subject.semester).filter { it.isNotBlank() }.joinToString(" · "))
                    Text("${links.size} "+stringResource(R.string.ai_materials)+" · "+stringResource(R.string.ac_count,count))
                    val graded=attempts.mapNotNull { it.grade }
                    if(graded.isNotEmpty()) Text(stringResource(R.string.study_history)+" · "+(graded.average()*100).toInt()+"%")
                }
            }
            Spacer(Modifier.height(8.dp))
            StudyActions(vm,subject)
            TextButton({vm.academicSubject.value=id;vm.setNavTab(com.example.ui.AppNavTab.CHAT)}) {Text(stringResource(R.string.ac_agent)+" →")}
            Row(verticalAlignment=androidx.compose.ui.Alignment.CenterVertically){
                Text(stringResource(R.string.ai_materials),Modifier.weight(1f),style=MaterialTheme.typography.titleMedium)
                IconButton({search=!search;query=""}){Icon(Icons.Default.Search,stringResource(R.string.ac_search))}
                FilledTonalButton({if(add) {add=false;query=""} else sheet=true}){Text(stringResource(if(add) R.string.ac_cancel else R.string.ai_add))}
            }
            if(search || add) Field(query,R.string.ac_search){query=it}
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
                        val key=id+"/"+link.documentId
                        val phase=stages[key] ?: if(link.version.isBlank()) 0 else vm.academicPrefs.getInt("index:$key",4)
                        var menu by remember {mutableStateOf(false)}
                        Row(verticalAlignment=androidx.compose.ui.Alignment.CenterVertically){
                            Icon(Icons.Default.Description,null,tint=MaterialTheme.colorScheme.primary)
                            Text(labels(R.string.ai_index)[phase],Modifier.weight(1f).padding(8.dp))
                            if(indexing==key) {
                                CircularProgressIndicator(Modifier.size(24.dp))
                                TextButton(vm::cancelIndex){Text(stringResource(R.string.ac_cancel))}
                            } else {
                                if(phase==0 && indexing==null) TextButton({vm.indexSource(link)}){Text(stringResource(R.string.ac_index))}
                                Box {
                                    IconButton({menu=true}){Icon(Icons.Default.MoreVert,stringResource(R.string.ai_details))}
                                    DropdownMenu(menu,{menu=false}){
                                        DropdownMenuItem({Text(stringResource(R.string.ai_details))},{menu=false;details=link})
                                        DropdownMenuItem({Text(stringResource(R.string.ac_edit))},{menu=false;editing=link})
                                        DropdownMenuItem({Text(stringResource(R.string.ac_reindex))},{menu=false;vm.indexSource(link)},enabled=indexing==null)
                                        DropdownMenuItem({Text(stringResource(R.string.ac_remove))},{menu=false;remove=link})
                                    }
                                }
                            }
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
