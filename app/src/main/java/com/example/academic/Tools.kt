package com.example.academic

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource as str
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.room.withTransaction
import com.example.R
import com.example.ui.SmartBubbleViewModel
import kotlinx.coroutines.*
import java.io.File

@Composable
fun SubjectTools(vm: SmartBubbleViewModel, subject: Subject) {
    var open by rememberSaveable(subject.id) { mutableStateOf(false) }
    var tool by rememberSaveable(subject.id) { mutableIntStateOf(-1) }
    val role by vm.academicRole.collectAsState()
    val names = listOf(R.string.study_lecture,R.string.study_studio,R.string.study_lab,R.string.study_pilot)
    Box {
        IconButton({ open = true }, Modifier.testTag("subject_tools")) { Icon(Icons.Default.MoreVert,str(R.string.study_tools)) }
        DropdownMenu(open,{ open = false }) {
            names.indices.sortedBy { if (it == role.ordinal) 0 else 1 }.forEach { index ->
                DropdownMenuItem({ Text(str(names[index])) },{ open=false; tool=index },Modifier.testTag("study_tool_$index"))
            }
        }
    }
    if (tool !in names.indices) return
    Dialog({ tool = -1 },properties=DialogProperties(usePlatformDefaultWidth=false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.safeDrawingPadding().imePadding().padding(horizontal=16.dp)) {
                Row {
                    Text(str(names[tool]),Modifier.weight(1f).padding(vertical=12.dp),style=MaterialTheme.typography.titleLarge)
                    TextButton({ tool = -1 }) { Text(str(R.string.ac_back)) }
                }
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(10.dp)) {
                    Text(subject.name,style=MaterialTheme.typography.titleMedium)
                    when(tool) {
                        0 -> Lecture(vm,subject)
                        1 -> Studio(vm,subject)
                        2 -> Lab()
                        3 -> Autopilot(vm,subject)
                    }
                    Spacer(Modifier.height(32.dp))
                }
            }
        }
    }
}

@Composable
private fun Export(title: String, body: String) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var status by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    Actions {
        for (pdf in listOf(true,false)) key(pdf) {
            val type = if (pdf) "application/pdf" else "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
            val ext = if (pdf) "pdf" else "docx"
            val launcher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(type)) { uri ->
                if (uri != null) scope.launch {
                    busy = true
                    try {
                        withContext(Dispatchers.IO) {
                            val out = File.createTempFile("academic-","." + ext,ctx.cacheDir)
                            try {
                                if (pdf) com.example.document.pdf.PdfEngine().generatePdf(word(title,body),out)
                                else com.example.document.docx.DocxEngine().generateDocx(word(title,body),out)
                                ensureActive()
                                requireNotNull(ctx.contentResolver.openOutputStream(uri,"wt")).use { target ->
                                    out.inputStream().use { it.copyTo(target) }
                                }
                            } finally { out.delete() }
                        }
                        status=R.string.ac_saved
                    } catch (e: CancellationException) { throw e }
                    catch (_: Exception) { status=R.string.ac_error }
                    finally { busy=false }
                }
            }
            OutlinedButton(enabled=!busy && body.isNotBlank(),onClick={ launcher.launch("SmartBubble.$ext") }) {
                Text(str(R.string.study_export)+" "+ext.uppercase())
            }
        }
    }
    if (status!=0) Text(str(status))
}

@Composable
private fun Studio(vm: SmartBubbleViewModel, subject: Subject) {
    val dao = vm.database.academicDao()
    val scope = rememberCoroutineScope()
    val boolean = labels(R.string.ac_boolean)
    val prompts = labels(R.string.ac_prompts)
    val records by remember { dao.records(subject.id) }.collectAsState(emptyList())
    val history by remember { dao.exposures(subject.id) }.collectAsState(emptyList())
    var title by rememberSaveable { mutableStateOf(subject.name) }
    var count by rememberSaveable { mutableStateOf("8") }
    var draft by remember { mutableStateOf<Handout?>(null) }
    var includeLesson by remember { mutableStateOf(false) }
    var includeKey by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableIntStateOf(0) }
    var remove by remember { mutableStateOf<Record?>(null) }
    fun work(block:suspend ()->Unit) {
        busy=true
        scope.launch {
            try { status=0; block() }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { status=R.string.ac_error }
            finally { busy=false }
        }
    }
    Field(title,R.string.study_objective) { title=it.take(200) }
    Field(count,R.string.ac_number) { count=it.take(2) }
    val intelligence by vm.intelligenceMode.collectAsState()
    var ask by remember(intelligence){mutableStateOf(false)}
    var origin by remember { mutableStateOf<Origin?>(null) }
    fun generate(allowed:Boolean) {
        ask=false
        val size=count.toIntOrNull()?.takeIf { it in 1..40 } ?: return
        work {
            includeKey=false
            includeLesson=false
            val facts=dao.facts(subject.id)
            val spec=ExamSpec(size,seed=System.currentTimeMillis(),mode=ExamMode.COVERAGE)
            val outcome=vm.studyPlanner(intelligence).run(StudyPlanInput(intelligence,vm.appLanguage.value,"",spec),facts,history,boolean,allowed)
            origin=outcome.origin
            draft=withContext(Dispatchers.Default) {
                Teaching.draft(facts,history,title,prompts,boolean,size,spec.seed,outcome.questions)
            }
            status=outcome.issue?.let(::issueMessage) ?: if(outcome.questions.isEmpty()) R.string.ai_sparse else 0
        }
    }
    if(ask) AlertDialog(onDismissRequest={ask=false},text={Text(str(R.string.ai_permission))},
        confirmButton={TextButton({generate(true)}){Text(str(R.string.ac_allow))}},
        dismissButton={TextButton({generate(false)}){Text(str(R.string.ac_stay_local))}})
    Button(enabled=!busy && (count.toIntOrNull() ?: 0) in 1..40,onClick={
        if(intelligence==IntelligenceMode.OFFLINE) generate(false) else ask=true
    }) { Text(str(R.string.ac_start)+" · "+str(intelligence.label())) }
    origin?.let { Text(str(it.label())) }
    if (status!=0) Text(str(status))
    draft?.let { sheet ->
        OutlinedTextField(sheet.lesson,{ draft=sheet.copy(lesson=it.take(60000)) },Modifier.fillMaxWidth(),
            label={ Text(str(R.string.ac_learn)) },maxLines=8)
        OutlinedTextField(sheet.body,{ draft=sheet.copy(body=it.take(60000)) },Modifier.fillMaxWidth(),
            label={ Text(str(R.string.study_draft)) },maxLines=12)
        OutlinedTextField(sheet.answers,{ draft=sheet.copy(answers=it.take(60000)) },Modifier.fillMaxWidth(),
            label={ Text(str(R.string.study_key)) },maxLines=6)
        OutlinedTextField(sheet.rubric,{ draft=sheet.copy(rubric=it.take(6000)) },Modifier.fillMaxWidth(),
            label={ Text(str(R.string.study_rubric)) },maxLines=6)
        Button(enabled=!busy,onClick={
            work {
                val row=Record(subjectId=subject.id,kind="BANK",body=Teaching.codec.toJson(sheet.copy(title=title)))
                vm.database.withTransaction {
                    require(dao.owned(subject.id,sheet.keys)==sheet.keys.size)
                    dao.save(row)
                    dao.link(sheet.keys.map { Dependency(row.id,it) })
                }
                status=R.string.ac_saved
            }
        }) { Text(str(R.string.ac_save)) }
        FilterChip(includeLesson,{ includeLesson=!includeLesson },{ Text("+ "+str(R.string.ac_learn)) })
        FilterChip(includeKey,{ includeKey=!includeKey },{ Text("+ "+str(R.string.study_key)) })
        Export(title,(if (includeLesson) sheet.lesson+"\n\n" else "") + sheet.body + if (includeKey) "\n\n"+str(R.string.study_key)+"\n"+sheet.answers+"\n"+sheet.rubric else "")
    }
    Text(str(R.string.study_bank),style=MaterialTheme.typography.titleMedium)
    records.filter { it.kind=="BANK" }.forEach { row ->
        val loaded=remember(row) { Teaching.codec.fromJson(row.body) } ?: return@forEach
        Actions {
            OutlinedButton({ draft=loaded; title=loaded.title; includeKey=false; includeLesson=false }) { Text(loaded.title) }
            Action(R.string.ac_delete) { remove=row }
        }
    }
    remove?.let { row -> ConfirmAction(R.string.ac_delete,{ remove=null }) { scope.launch { dao.remove(row) } } }
}

@Composable
private fun Autopilot(vm: SmartBubbleViewModel,subject: Subject) {
    val dao=vm.database.academicDao()
    val records by remember { dao.records(subject.id) }.collectAsState(emptyList())
    val goals=labels(R.string.study_goals)
    val steps=labels(R.string.study_steps)
    val boolean=labels(R.string.ac_boolean)
    val prompts=labels(R.string.ac_prompts)
    val empty=str(R.string.ac_no_evidence)
    val scope=rememberCoroutineScope()
    var goal by rememberSaveable { mutableIntStateOf(0) }
    var objective by rememberSaveable { mutableStateOf("") }
    var selected by rememberSaveable { mutableStateOf("") }
    var job by remember { mutableStateOf<Job?>(null) }
    var failed by remember { mutableStateOf(false) }
    var cancel by remember { mutableStateOf(false) }
    val row=records.firstOrNull { it.kind=="PLAN" && it.id==selected }
    if (row==null) {
        Choose(goals,goal) { goal=it }
        Field(objective,R.string.ac_topic) { objective=it.take(200) }
        Text(StudyPlan(goal,objective).steps.joinToString(" → ") { steps[it] })
        Action(R.string.ac_start) { scope.launch { selected=Plans.start(dao,subject.id,goal,objective) } }
        records.filter { it.kind=="PLAN" }.forEach { record ->
            val plan=remember(record) { Plans.read(record) }
            OutlinedButton({ selected=record.id }) { Text(goals[plan.goal]+" · "+plan.objective+" "+plan.output.size+"/"+plan.steps.size) }
        }
        return
    }
    val plan=remember(row) { Plans.read(row) }
    Text(goals[plan.goal]+" · "+plan.objective)
    LinearProgressIndicator(progress={ plan.output.size.toFloat()/plan.steps.size },modifier=Modifier.fillMaxWidth())
    if (failed) Text(empty)
    Actions {
        if (job!=null) Action(R.string.study_pause) { job?.cancel() }
        else {
            if (!plan.complete) Action(R.string.ac_resume) {
                failed=false
                job=scope.launch {
                    try {
                        Plans.resume(vm.database,row,boolean,prompts,empty)
                    } catch (e: CancellationException) { throw e }
                    catch (_: Exception) { failed=true }
                    finally { job=null }
                }
            }
            Action(R.string.ac_back) { selected=""; failed=false }
        }
        Action(R.string.ac_delete) { cancel=true }
    }
    if (cancel) ConfirmAction(R.string.ac_delete,{ cancel=false }) {
        scope.launch { job?.cancelAndJoin(); dao.remove(row); selected="" }
    }
    plan.steps.forEachIndexed { index,step ->
        Text("${index+1}. "+steps[step],style=MaterialTheme.typography.titleSmall)
        plan.output.getOrNull(index)?.let { Text(it) }
    }
    if (plan.complete) Export(goals[plan.goal],plan.output.joinToString("\n\n"))
}

@Composable
private fun Lab() {
    val ctx=LocalContext.current
    val scope=rememberCoroutineScope()
    var table by remember { mutableStateOf<Dataset?>(null) }
    var failed by remember { mutableStateOf(false) }
    var job by remember { mutableStateOf<Job?>(null) }
    val picker=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri!=null) job=scope.launch {
            try {
                failed=false
                table=null
                table=withContext(Dispatchers.IO) {
                    val bytes=requireNotNull(ctx.contentResolver.openInputStream(uri)).use { it.limited(4*1024*1024) }
                    ensureActive()
                    if (bytes.size>2 && bytes[0]==80.toByte() && bytes[1]==75.toByte()) {
                        val file=File.createTempFile("dataset-",".xlsx",ctx.cacheDir)
                        try { file.writeBytes(bytes); Dataset.xlsx(file) } finally { file.delete() }
                    } else Dataset.csv(bytes.decodeToString(throwOnInvalidSequence=true))
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { failed=true }
            finally { job=null }
        }
    }
    if (job==null) Action(R.string.study_data_open) {
        picker.launch(arrayOf("text/csv","text/plain","application/vnd.ms-excel","application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
    } else Action(R.string.ac_cancel) { job?.cancel() }
    val assumptions=str(R.string.study_assumptions)
    Text(assumptions,style=MaterialTheme.typography.bodySmall)
    if (failed) Text(str(R.string.ac_error))
    val data=table ?: return
    var x by remember(data) { mutableIntStateOf(0) }
    var y by remember(data) { mutableIntStateOf(data.header.lastIndex) }
    var chart by remember { mutableIntStateOf(0) }
    Text(str(R.string.study_columns))
    Actions {
        Choose(data.header,x) { x=it }
        Choose(data.header,y) { y=it }
    }
    val stats by produceState<DataSummary?>(null,data,x,y) {
        value=null
        value=withContext(Dispatchers.Default) { data.summary(x,y) }
    }
    val result=stats ?: return
    val metrics=labels(R.string.study_metrics)
    val description=result.metrics.mapIndexed { i,value ->
        metrics[i]+" · "+(value?.let { String.format(java.util.Locale.ROOT,"%.7g",it.toDouble()) } ?: "—")
    }.joinToString("\n")
    Text(description)
    Choose(labels(R.string.study_plots),chart) { chart=it }
    val tint=MaterialTheme.colorScheme.secondary
    when(chart) {
        0,1 -> {
            val bars=if (chart==0) result.histogram else result.frequencies.take(30)
            val peak=bars.maxOfOrNull { it.second } ?: 1
            if (bars.isEmpty()) Text("—")
            bars.forEach { (name,n) ->
                Text(name.take(100)+" · "+n)
                LinearProgressIndicator(progress={ n.toFloat()/peak },modifier=Modifier.fillMaxWidth())
            }
        }
        2 -> {
            val pairs=result.pairs.take(500)
            if (pairs.isEmpty()) Text("—") else {
                val left=pairs.minOf { it.first }
                val bottom=pairs.minOf { it.second }
                val width=(pairs.maxOf { it.first }-left).takeIf { it>0 } ?: 1.0
                val height=(pairs.maxOf { it.second }-bottom).takeIf { it>0 } ?: 1.0
                Text(data.header[y]+" ↑ "+data.header[x]+" →")
                Canvas(Modifier.fillMaxWidth().height(200.dp).padding(6.dp)) {
                    drawLine(tint,Offset.Zero,Offset(0f,size.height))
                    drawLine(tint,Offset(0f,size.height),Offset(size.width,size.height))
                    pairs.forEach { (a,b) ->
                        drawCircle(tint,3.dp.toPx(),Offset(((a-left)/width*size.width).toFloat(),
                            (size.height*(1-(b-bottom)/height)).toFloat()))
                    }
                }
            }
        }
        else -> {
            var start by remember(data) { mutableIntStateOf(0) }
            Actions {
                if (start>0) Action(R.string.ac_previous) { start-=20 }
                if (start+20<data.rows.size) Action(R.string.ac_next) { start+=20 }
            }
            Column(Modifier.horizontalScroll(rememberScrollState())) {
                (listOf(data.header)+data.rows.drop(start).take(20)).forEach { cells ->
                    Row { cells.forEach { Text(it,Modifier.width(124.dp).padding(4.dp),maxLines=4) } }
                }
            }
        }
    }
    Export(data.header[x]+" · "+data.header[y],description+"\n"+assumptions+"\n"+
        result.frequencies.take(100).joinToString("\n") { it.first.take(100)+" · "+it.second })
}
