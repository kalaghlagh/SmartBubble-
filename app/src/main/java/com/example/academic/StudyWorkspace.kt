package com.example.academic

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.room.withTransaction
import com.example.R
import com.example.ui.SmartBubbleViewModel
import kotlinx.coroutines.*
import java.text.DateFormat
import java.util.Date

@Composable
fun labels(id: Int) = stringResource(id).split(" · ")

@Composable
fun Choose(values: List<String>, position: Int, update: (Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { open = true }) { Text(values.getOrElse(position) { values.first() }) }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            values.forEachIndexed { i, v -> DropdownMenuItem(text = { Text(v) }, onClick = { update(i); open = false }) }
        }
    }
}

@Composable
fun StudyActions(vm: SmartBubbleViewModel, subject: Subject) {
    var tool by rememberSaveable(subject.id) { mutableIntStateOf(-1) }
    StudyCards(false){tool=listOf(0,2,3)[it]}
    if (tool >= 0) StudyWorkspace(vm,subject,tool) { tool = -1 }
}

internal fun pageFilter(raw: String): Set<Int>? {
    if (raw.isBlank()) return emptySet()
    val pages = mutableSetOf<Int>()
    for (part in raw.replace('–','-').replace('—','-').replace('،',',').split(',')) {
        val ends = part.trim().split('-')
        val start = ends.first().toIntOrNull() ?: return null
        val end = ends.last().toIntOrNull() ?: return null
        if (ends.size > 2 || start !in 1..10000 || end !in start..10000 || end-start > 500) return null
        pages.addAll(start..end)
    }
    return pages
}

@Composable
fun StudyWorkspace(vm: SmartBubbleViewModel, subject: Subject, initial: Int, request:StudyRequest?=null, close: () -> Unit) {
    val dao = vm.database.academicDao()
    val store = remember { ExamStore(vm.database) }
    val scope = rememberCoroutineScope()
    val id = subject.id
    val links by remember(id) { dao.documents(id) }.collectAsState(emptyList())
    val docs by vm.allDocuments.collectAsState()
    val history by remember(id) { dao.exposures(id) }.collectAsState(emptyList())
    val records by remember(id) { dao.records(id) }.collectAsState(emptyList())
    val progress = remember(history) { Memory.progress(history) }
    val names = remember(docs) { docs.associate { it.id to it.title } }
    val prefs = vm.academicPrefs
    var doc by rememberSaveable { mutableStateOf("") }
    var chapter by rememberSaveable { mutableStateOf("") }
    var pages by rememberSaveable { mutableStateOf("") }
    var topic by rememberSaveable { mutableStateOf(request?.topic.orEmpty()) }
    var tool by rememberSaveable { mutableIntStateOf(initial) }
    var strategy by rememberSaveable { mutableIntStateOf(if(request?.compare==true) Strategy.COMPARE.ordinal+1 else 0) }
    var length by rememberSaveable { mutableIntStateOf(prefs.getInt("length",1)) }
    var mode by rememberSaveable { mutableIntStateOf(if (initial == 3) ExamMode.WEAK.ordinal else 0) }
    var count by rememberSaveable { mutableStateOf(request?.count?.toString() ?: prefs.getString("count","20") ?: "20") }
    var minutes by rememberSaveable { mutableStateOf("0") }
    var level by rememberSaveable { mutableIntStateOf(0) }
    var families by rememberSaveable { mutableStateOf(if (initial == 4) listOf(Family.CARD.ordinal) else emptyList<Int>()) }
    var familyMenu by rememberSaveable { mutableStateOf(false) }
    var lesson by remember { mutableStateOf<Lesson?>(null) }
    var examId by rememberSaveable { mutableStateOf("") }
    var notice by remember { mutableIntStateOf(0) }
    var reset by remember { mutableStateOf(false) }
    var job by remember { mutableStateOf<Job?>(null) }
    val booleans = labels(R.string.ac_boolean)
    val intelligence by vm.intelligenceMode.collectAsState()
    var scopeType by rememberSaveable { mutableIntStateOf(if(request?.chapter.isNullOrBlank()) 0 else 2) }
    var advanced by rememberSaveable { mutableStateOf(false) }
    var diagnostics by remember { mutableStateOf(false) }
    var output by remember { mutableStateOf<StudyResult?>(null) }
    var confirm by remember(intelligence) { mutableStateOf(false) }
    var partial by remember { mutableStateOf<List<Question>>(emptyList()) }
    val cloud = intelligence!=IntelligenceMode.OFFLINE
    val examRecord = records.find { it.id == examId }
    val exam = remember(examRecord) { examRecord?.let(store::decode) }
    val chapters = links.map { it.chapter }.filter(String::isNotBlank).distinct()
    val date = remember { DateFormat.getDateTimeInstance(DateFormat.SHORT,DateFormat.SHORT) }
    val learning = tool in 0..1
    LaunchedEffect(chapters) {
        val wanted=request?.chapter.orEmpty()
        val number=if(wanted in listOf("three","trois","الثالث")) "3" else wanted
        if(number.isNotEmpty() && chapter.isEmpty()) chapter=chapters.singleOrNull { number in normalize(it).split(" ") }.orEmpty()
    }
    fun launchStudy(allowed:Boolean) {
        confirm=false
        notice=0
        job=scope.launch {
            yield()
            try {
                val ids=links.filter { when(scopeType) {
                    1,3 -> it.documentId==doc
                    2 -> it.chapter==chapter
                    else -> true
                } }.map { it.documentId }.toSet()
                val filter=if(scopeType==3) requireNotNull(pageFilter(pages)) else emptySet()
                val rows=withContext(Dispatchers.Default) {
                    val all=when {
                        filter.isNotEmpty()->filter.map { it.toString() }.chunked(500).flatMap { dao.pages(id,doc,it) }
                        else->{
                            val slice=(6000/ids.size.coerceAtLeast(1)).coerceIn(1,1500)
                            ids.flatMap { key->
                                ensureActive()
                                val group=dao.facts(id,key)
                                if(group.size<=slice) group else List(slice){ group[it*group.size/slice] }
                            }
                        }
                    }
                    scoped(all,id,ids,filter,topic)
                }
                val spec=if(learning) null else ExamSpec(count.toInt(),Family.entries.filter { families.isEmpty() || it.ordinal in families }.toSet(),
                    Level.entries.getOrNull(level-1),ExamMode.entries[mode],System.currentTimeMillis())
                val plan=StudyPlanInput(intelligence,vm.appLanguage.value,topic,spec,Length.entries[length],Strategy.entries.getOrNull(strategy-1),
                    progress.filter { it.mastery<.6 }.map { it.concept }.toSet(),
                    progress.filter { it.due<=System.currentTimeMillis() }.map { it.concept }.toSet())
                val result=vm.studyPlanner(intelligence).run(plan,rows,history,booleans,allowed)
                ensureActive()
                output=result
                if(learning) {
                    val material=requireNotNull(result.lesson)
                    if(material.passages.isEmpty()) notice=R.string.ac_no_evidence
                    else {
                        vm.database.withTransaction {
                            val activity=Record(subjectId=id,kind="LESSON",body=material.strategy.name)
                            dao.save(activity)
                            dao.link(material.passages.map { Dependency(activity.id,it.key) })
                        }
                        lesson=material
                    }
                } else {
                    partial=result.questions
                    if(partial.size==count.toInt()) {
                        examId=store.create(id,partial,ExamMode.entries[mode],minutes.toInt())
                        partial=emptyList()
                    } else if(partial.isEmpty()) notice=if(rows.isEmpty()) R.string.ac_no_evidence else R.string.ai_sparse
                }
            } catch(e:CancellationException){ throw e }
            catch(_:Exception){ notice=R.string.ac_error }
            finally { job=null }
        }
    }
    LaunchedEffect(links) { lesson=null;partial=emptyList() }
    LaunchedEffect(scopeType,doc,chapter,pages,topic,count,level,families,mode,minutes) {
        partial=emptyList();output=null;notice=0
    }
    if(confirm) AlertDialog(onDismissRequest={confirm=false},text={Text(stringResource(R.string.ai_permission))},
        confirmButton={TextButton({launchStudy(true)}) { Text(stringResource(R.string.ac_allow)) }},
        dismissButton={TextButton({launchStudy(false)}) { Text(stringResource(R.string.ac_stay_local)) }})
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.safeDrawingPadding().imePadding().padding(horizontal = 16.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Text(subject.name, Modifier.weight(1f),style = MaterialTheme.typography.titleMedium,maxLines=2)
                    TextButton(onClick = close) { Text(stringResource(R.string.ac_back)) }
                }
                key(examId,tool,lesson,exam?.position,exam?.submitted) {
                    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        output?.let { result ->
                            TextButton({ diagnostics=!diagnostics }) { Text(stringResource(result.origin.label())+" · "+stringResource(R.string.ai_details)) }
                            if(diagnostics) Text(result.diagnostics,style=MaterialTheme.typography.bodySmall)
                            result.issue?.let { Text(stringResource(issueMessage(it))) }
                        }
                        if (notice != 0) Text(stringResource(notice),color=MaterialTheme.colorScheme.error)
                        if (exam != null) {
                            ExamPanel(exam,examId,store,scope,names,dao) { examId = ""; notice = 0; tool = 3 }
                            if(exam.submitted) TextButton({examId="";output=null;tool=2}) { Text(stringResource(R.string.ai_generate)) }
                        } else if (tool == 3) {
                            Actions {
                                Action(R.string.ac_practice) { mode = 2; tool = 2 }
                                Action(R.string.ac_learn) { strategy = Strategy.SPACED.ordinal+1; tool = 0 }
                            }
                            Text(stringResource(R.string.ac_confidence))
                            val graded = history.filter { it.grade != null }
                            if (graded.isNotEmpty()) {
                                Text(stringResource(R.string.study_history)+" · "+graded.size+
                                    " · "+(graded.sumOf { it.grade!! }*100/graded.size).toInt()+"%")
                                val due = progress.filter { it.due <= System.currentTimeMillis() }
                                Text(stringResource(R.string.study_due)+" · "+due.size)
                                if (due.isNotEmpty()) Action(R.string.ac_start) { tool=2; mode=ExamMode.REVIEW.ordinal }
                            }
                            val lessons = records.filter { it.kind == "LESSON" }
                            if (lessons.isNotEmpty()) {
                                Text(stringResource(R.string.ac_learn)+" · "+lessons.size)
                                val strategies = labels(R.string.ac_strategies)
                                lessons.take(5).forEach { record ->
                                    Strategy.entries.find { it.name == record.body }?.let { strategy ->
                                        Text(strategies[strategy.ordinal]+" · "+date.format(Date(record.updated)),
                                            style=MaterialTheme.typography.labelMedium)
                                    }
                                }
                            }
                            progress.take(80).forEach {
                                Text(it.concept + " · " + (100*it.mastery).toInt() + "% (" + it.attempts + ")")
                                LinearProgressIndicator(progress = { it.mastery.toFloat() },modifier=Modifier.fillMaxWidth())
                                Text(stringResource(R.string.ac_due)+" · "+date.format(Date(it.due)))
                            }
                            records.filter { it.kind == "EXAM" }.forEach { record ->
                                val finished = remember(record) { store.decode(record)?.submitted == true }
                                OutlinedButton(onClick = { examId = record.id },modifier=Modifier.testTag("exam_${record.id}")) {
                                    Text(stringResource(if (finished) R.string.ac_submitted else R.string.ac_resume) +
                                        " · " + date.format(Date(record.updated)))
                                }
                            }
                            Action(R.string.ac_reset_label) { reset = true }
                            if (reset) ConfirmAction(R.string.ac_reset,{ reset = false }) {
                                scope.launch { vm.database.withTransaction { dao.forget(id); dao.clearActivity(id) } }
                            }
                        } else if (lesson != null) {
                            Action(R.string.ac_back) { lesson = null }
                            LessonPanel(lesson!!,names,vm)
                            Reflection(vm,lesson!!,names)
                            Actions {
                                Action(R.string.ac_practice) { lesson=null; tool=2;output=null }
                                Action(R.string.ai_cards) { lesson=null;tool=2;families=listOf(Family.CARD.ordinal);output=null }
                            }
                        } else {
                            if(job!=null) {
                                LinearProgressIndicator(Modifier.fillMaxWidth())
                                Text(stringResource(R.string.ai_working))
                                Action(R.string.ac_cancel){ job?.cancel() }
                            } else {
                                Text(stringResource(intelligence.label()),color=MaterialTheme.colorScheme.primary)
                                if(partial.isNotEmpty()) {
                                    Text(stringResource(R.string.ai_partial,partial.size,count.toInt()))
                                    Button({
                                        job=scope.launch {
                                            try { examId=store.create(id,partial,ExamMode.entries[mode],minutes.toInt());partial=emptyList() }
                                            catch(e:CancellationException){throw e}
                                            catch(_:Exception){notice=R.string.ac_error}
                                            finally {job=null}
                                        }
                                    }) { Text(stringResource(R.string.ac_start)+" · "+partial.size) }
                                }
                                if((partial.isNotEmpty() || notice!=0) && families.isNotEmpty()) TextButton({families=emptyList()}) { Text(stringResource(R.string.ai_mix)) }
                                Text(stringResource(R.string.ai_scope),style=MaterialTheme.typography.titleMedium)
                                Choose(labels(R.string.ai_scopes),scopeType){ scopeType=it }
                                if(scopeType==1 || scopeType==3) {
                                    Choose(listOf(stringResource(R.string.ac_choose))+links.map { names[it.documentId].orEmpty() },
                                        links.indexOfFirst { it.documentId==doc }+1){ doc=links.getOrNull(it-1)?.documentId.orEmpty();pages="" }
                                    if(scopeType==3) Field(pages,R.string.ac_pages){ pages=it.take(80) }
                                }
                                if(scopeType==2) Choose(listOf(stringResource(R.string.ac_chapter))+chapters,
                                    chapters.indexOf(chapter)+1){chapter=chapters.getOrNull(it-1).orEmpty()}
                                if(learning) Choose(labels(R.string.ac_length),length){length=it}
                                else {
                                    Text(stringResource(R.string.ac_number),style=MaterialTheme.typography.titleMedium)
                                    Actions { listOf("10","20","30","50").forEach { n->FilterChip(count==n,{count=n},{Text(n)}) } }
                                    Actions {
                                        Choose(labels(R.string.ai_levels),level){level=it}
                                        Choose(labels(R.string.ac_modes),mode){mode=it}
                                    }
                                    val types=labels(R.string.ac_families)
                                    Choose(listOf(stringResource(R.string.ai_mix))+types,if(families.size==1) families.first()+1 else 0){
                                        families=if(it==0) emptyList() else listOf(it-1)
                                    }
                                    if(families.size>1) Text(families.joinToString(" · "){types[it]})
                                }
                                TextButton({advanced=!advanced}){Text(stringResource(R.string.ai_advanced)+if(advanced)" −" else " +")}
                                if(advanced || topic.isNotBlank()) Field(topic,R.string.ac_topic){topic=it.take(120)}
                                if(advanced) {
                                    if(learning) Choose(listOf(stringResource(R.string.ac_automatic))+labels(R.string.ac_strategies),strategy){strategy=it}
                                    else {
                                        Field(count,R.string.ac_number){count=it.take(3)}
                                        Field(minutes,R.string.ac_minutes){minutes=it.take(3)}
                                        TextButton({familyMenu=!familyMenu}){Text(stringResource(R.string.ac_practice)+" +")}
                                        if(familyMenu) Actions { labels(R.string.ac_families).forEachIndexed { i,label->
                                            FilterChip(i in families,{families=if(i in families) families-i else families+i},{Text(label)})
                                        }}
                                        Text(stringResource(R.string.ac_limit))
                                    }
                                }
                                val valid=when(scopeType){
                                    1->links.any { it.documentId==doc }
                                    2->chapter in chapters
                                    3->links.any { it.documentId==doc } && !pageFilter(pages).isNullOrEmpty()
                                    else->true
                                }
                                Button(modifier=Modifier.fillMaxWidth().testTag("start_study"),
                                    enabled=valid && (learning || ((count.toIntOrNull() ?: 0) in 1..100 && (minutes.toIntOrNull() ?: -1) in 0..360)),
                                    onClick={if(cloud && (intelligence==IntelligenceMode.ONLINE || !learning || strategy!=0 || output!=null)) confirm=true else launchStudy(false)}) {
                                    Text(stringResource(if(learning) R.string.ac_start else R.string.ai_generate))
                                }
                                if(cloud && learning && intelligence==IntelligenceMode.HYBRID) TextButton({confirm=true}){Text(stringResource(R.string.ai_enhance))}
                            }
                        }
                        Spacer(Modifier.height(16.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun LessonPanel(lesson: Lesson, names: Map<String,String>, vm: SmartBubbleViewModel) {
    Text(labels(R.string.ac_strategies)[lesson.strategy.ordinal],style=MaterialTheme.typography.titleLarge)
    if(lesson.explanation.isNotEmpty()) { Text(stringResource(R.string.ac_remote));Text(lesson.explanation) }
    if(lesson.concepts.isNotEmpty()) {
        Text(stringResource(R.string.study_objective),style=MaterialTheme.typography.labelLarge)
        Text(lesson.concepts.joinToString(" · "))
    }
    if (lesson.map.isNotEmpty()) {
        Text(stringResource(R.string.ac_map),style=MaterialTheme.typography.titleMedium)
        lesson.map.forEach { path -> Text(path.path.joinToString(" → ") { it.concept }+" → "+path.end) }
    }
    var send by remember { mutableStateOf<Fact?>(null) }
    val mode by vm.intelligenceMode.collectAsState()
    lesson.passages.forEachIndexed { i,f ->
        if(i==0 || lesson.passages[i-1].documentId!=f.documentId || lesson.passages[i-1].locator!=f.locator) {
            Text(listOf(names[f.documentId].orEmpty(),f.locator).filter(String::isNotBlank).joinToString(" · "),
                style=MaterialTheme.typography.titleSmall,color=MaterialTheme.colorScheme.primary)
        }
        var open by remember(f.key) { mutableStateOf(true) }
        OutlinedCard(onClick = { open = !open },modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp)) {
                Text(f.concept.ifBlank { stringResource(R.string.ac_source) },style=MaterialTheme.typography.titleSmall)
                if (open) {
                    if (f.relation == "TABLE") Row { f.value.split('|').take(4).forEach { Text(it,Modifier.weight(1f)) } }
                    else Text(f.excerpt)
                    Text(names[f.documentId].orEmpty()+" · "+f.locator,style=MaterialTheme.typography.labelSmall)
                    if (mode != IntelligenceMode.OFFLINE && f.status == "EXTRACTED" && vm.academicPrefs.getBoolean("enrich",false))
                        Action(R.string.ac_enrich) { send = f }
                }
            }
        }
    }
    send?.let { fact -> ConfirmAction(R.string.ac_permit,{ send = null }) { vm.propose(fact,true) } }
}

@Composable
private fun ExamPanel(exam: Exam, id: String, store: ExamStore, scope: CoroutineScope,
                      names: Map<String,String>, dao: AcademicDao, back: () -> Unit) {
    val pos = exam.position
    val q = exam.questions[pos]
    val revealed = exam.submitted || pos in exam.revealed
    var value by remember(id,pos) { mutableStateOf(exam.responses[pos].orEmpty()) }
    fun update(change: (Exam) -> Exam) { scope.launch { store.update(id,change) } }
    if (exam.deadline > 0 && !exam.submitted) {
        var seconds by remember { mutableLongStateOf(0) }
        LaunchedEffect(id,pos) {
            while (isActive) {
                seconds = ((exam.deadline-System.currentTimeMillis())/1000).coerceAtLeast(0)
                if (System.currentTimeMillis() >= exam.deadline) { store.update(id) { it.finish() }; break }
                delay(500)
            }
        }
        Text((seconds/60).toString()+":"+(seconds%60).toString().padStart(2,'0'))
    }
    Text((pos+1).toString()+" / "+exam.questions.size)
    LinearProgressIndicator(progress = { (pos+1f)/exam.questions.size },modifier = Modifier.fillMaxWidth())
    if (exam.submitted) {
        val score = exam.questions.indices.sumOf(exam::score)
        Text(stringResource(R.string.ac_submitted)+" · "+(score*100/exam.questions.size).toInt()+"%",
            style=MaterialTheme.typography.titleLarge)
    }
    if(exam.submitted) {
        val mistakes=exam.questions.indices.filter { exam.score(it)<1.0 }
        if(mistakes.isNotEmpty()) {
            Text(mistakes.map { exam.questions[it].concepts.first() }.distinct().take(8).joinToString(" · "))
            TextButton({ update { it.copy(position=mistakes.firstOrNull { n->n>pos } ?: mistakes.first()) } }) {
                Text(labels(R.string.ac_actions)[3])
            }
        }
    }
    OutlinedCard(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp)) {
            Text(labels(R.string.ac_prompts)[q.family.ordinal],style=MaterialTheme.typography.titleMedium)
            Text(q.context)
            if (!revealed) {
                if (q.options.isEmpty()) Field(value,R.string.ac_answer) {
                    value = it.take(1500)
                    val answer = value
                    update { e -> e.answer(answer,System.currentTimeMillis()) }
                } else q.options.forEach { option ->
                    FilterChip(value == option,{ value = option; update { it.answer(option,System.currentTimeMillis()) } },{ Text(option) },modifier=Modifier.fillMaxWidth())
                }
                if (exam.mode != ExamMode.EXAMINATION) Action(R.string.ac_check) { update { it.reveal() } }
            } else {
                Text(stringResource(R.string.ac_answer)+" · "+exam.responses[pos].orEmpty()+" · "+(exam.score(pos)*100).toInt()+"%")
                Text(q.answer,style=MaterialTheme.typography.titleMedium)
                if (q.steps.isNotEmpty()) Text(q.steps)
                val sources by produceState<List<Fact>>(emptyList(),q.keys) { this.value = dao.byKeys(q.keys) }
                sources.forEach {
                    Text(names[it.documentId].orEmpty()+" · "+it.locator,style=MaterialTheme.typography.labelSmall)
                    Text(it.excerpt)
                }
            }
        }
    }
    Actions {
        if (pos > 0) Action(R.string.ac_previous) { update { it.copy(position=pos-1) } }
        if (pos < exam.questions.lastIndex) Action(R.string.ac_next) { update { it.copy(position=pos+1) } }
        if (!exam.submitted) OutlinedButton(onClick = { update { it.finish() } },modifier=Modifier.testTag("submit_exam")) {
            Text(stringResource(R.string.ac_submit))
        }
        Action(R.string.ac_progress,back)
    }
}
