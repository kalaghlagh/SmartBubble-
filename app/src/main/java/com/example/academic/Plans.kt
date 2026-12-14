package com.example.academic

import androidx.room.withTransaction
import com.example.agent.core.*
import com.example.data.db.SmartBubbleDatabase
import com.squareup.moshi.JsonClass
import com.squareup.moshi.Moshi
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first

@JsonClass(generateAdapter=true)
data class StudyPlan(val goal: Int, val objective: String, val output: List<String> = emptyList(),
                     val keys: List<String> = emptyList()) {
    val steps get() = when(goal) {
        0 -> listOf(5,2,1,4)
        1 -> listOf(0,2,1,4)
        2 -> listOf(1,0,5,4)
        3 -> listOf(0,1,3)
        4 -> listOf(0,3,2,6)
        5 -> listOf(0,6,4)
        else -> error("Unsupported goal")
    }
    val complete get() = steps.size == output.size
    init { require(goal in 0..5 && objective.length<=200 && output.size<=steps.size) }
}

object Plans {
    private val codec = Moshi.Builder().build().adapter(StudyPlan::class.java)
    fun read(row: Record): StudyPlan {
        require(row.kind=="PLAN")
        return requireNotNull(codec.fromJson(row.body))
    }
    suspend fun start(dao: AcademicDao, subject: String, goal: Int, objective: String): String {
        val row = Record(subjectId=subject,kind="PLAN",body=codec.toJson(StudyPlan(goal,objective)))
        dao.save(row)
        return row.id
    }

    /**
     * Room is authoritative for completed results. A fresh Agent Core execution
     * reconstructs the completed prefix without reviving any saved tool names.
     * The only capability of this run is the subject-bound local study step.
     */
    suspend fun resume(db: SmartBubbleDatabase, row: Record, labels: List<String>, prompts: List<String>, empty: String) {
        val plan = read(row)
        val tool = object : AgentTool {
            override val spec = ToolSpec("academic.study", "Study", "Read subject evidence",
                requiredInputs=setOf("step"),permissions=setOf(ToolPermission.READ_LIBRARY))
            override suspend fun execute(call: ToolCall): Map<String,String> {
                val current = requireNotNull(db.academicDao().get(row.id))
                val state = read(current)
                check(current.subjectId == row.subjectId && state.goal == plan.goal && state.objective == plan.objective)
                check(call.step.input.getValue("step").toInt() == state.output.size)
                advance(db,current,labels,prompts,empty)
                return emptyMap()
            }
        }
        val steps = plan.steps.indices.map { index ->
            AgentStep(index.toString(),tool.spec.id,input=mapOf("step" to index.toString()),
                dependsOn=if (index==0) emptyList() else listOf((index-1).toString()),
                status=if (index<plan.output.size) StepStatus.COMPLETED else StepStatus.PENDING,
                executionId=row.id+"-"+index)
        }
        val task = AgentTask(row.id,row.subjectId,plan.objective,row.updated,AgentMode.AGENT,TaskStatus.PENDING,steps)
        val registry = ToolRegistry(setOf(ToolPermission.READ_LIBRARY)).register(tool)
        val result = AgentEngine(registry,InMemoryAgentTaskStore()).run(task)
        check(result.status == TaskStatus.COMPLETED)
    }

    suspend fun advance(db: SmartBubbleDatabase, row: Record, labels: List<String>, prompts: List<String>, empty: String) =
        withContext(Dispatchers.Default) {
            val dao = db.academicDao()
            val plan = read(row)
            val step = plan.steps[plan.output.size]
            val facts = Reasoning(dao.facts(row.subjectId)).evidence
            require(facts.isNotEmpty())
            val history = dao.exposures(row.subjectId).first()
            val weak = Memory.progress(history).filter { it.mastery<.6 }.map { it.concept }.toSet()
            val relevant = facts.filter { normalize(it.excerpt).contains(normalize(plan.objective)) }
            require(relevant.isNotEmpty())
            val selected = when(step) {
                2 -> facts.filter { f -> f.relation=="REQUIRES" && relevant.any { it.concept==f.concept } }.take(8)
                3 -> relevant.groupBy { it.documentId }.values.takeIf { it.size>=2 }?.take(5)?.flatMap { it.take(2) }.orEmpty()
                5 -> relevant.filter { it.concept in weak }.take(8)
                else -> Learning.compose(relevant,Length.STANDARD,weak=weak).passages
            }
            val keys = selected.map { it.key }.toMutableList()
            val names = selected.map { it.documentId }.distinct().associateWith { dao.membership(row.subjectId,it)?.chapter.orEmpty() +
                " " + db.documentDao().getDocumentById(it)?.title.orEmpty() }
            val text = when(step) {
                0,6 -> selected.map { it.concept }.filter { it.isNotBlank() }.distinct().mapIndexed { i,s -> "${i+1}. $s" }.joinToString("\n")
                4 -> {
                    val exam = Assessment(labels).compose(relevant,history,ExamSpec(5,seed=row.updated))
                    keys.addAll(exam.selected.flatMap { it.keys })
                    exam.selected.joinToString("\n\n") { prompts[it.family.ordinal]+"\n"+it.context+"\n"+it.options.joinToString(" · ")+"\n→ "+it.answer }
                }
                else -> selected.joinToString("\n\n") { "["+names[it.documentId]+" "+it.locator+"] "+it.excerpt.take(600) }
            }
            val next = plan.copy(output=plan.output+text.ifBlank { empty },keys=(plan.keys+keys).distinct())
            currentCoroutineContext().ensureActive()
            db.withTransaction {
                check(dao.get(row.id)==row && dao.owned(row.subjectId,next.keys)==next.keys.size)
                dao.save(row.copy(body=codec.toJson(next),updated=System.currentTimeMillis()))
                dao.link(next.keys.map { Dependency(row.id,it) })
            }
        }
}

@JsonClass(generateAdapter=true)
data class Handout(val title: String, val body: String, val answers: String, val rubric: String, val keys: List<String>, val lesson: String = "")

object Teaching {
    val codec = Moshi.Builder().build().adapter(Handout::class.java)
    suspend fun draft(facts: List<Fact>, history: List<Exposure>, objective: String, prompts: List<String>,
                      boolean: List<String>, count: Int, seed: Long, prepared:List<Question>?=null): Handout {
        val lesson = Learning.compose(facts,Length.STANDARD)
        require(lesson.passages.isNotEmpty())
        val questions = prepared ?: Assessment(boolean).compose(facts,history,ExamSpec(count,seed=seed,mode=ExamMode.COVERAGE)).selected
        val notes = lesson.passages.joinToString("\n") { it.excerpt }
        val body = questions.mapIndexed { i,q ->
                "${i+1}. "+prompts[q.family.ordinal]+"\n"+q.context+"\n"+q.options.joinToString(" · ")
            }.joinToString("\n\n")
        val answers = questions.mapIndexed { i,q -> "${i+1}. "+q.answer+"\n"+q.steps+"\n"+q.evidence.joinToString(" · ") }.joinToString("\n")
        val keys = (lesson.passages.map { it.key }+questions.flatMap { it.keys }).distinct()
        return Handout(objective,body,answers,questions.mapIndexed { i,q ->
            "${i+1}. "+q.concepts.joinToString(" + ")+" — 0 / 1"
        }.joinToString("\n"),keys,notes)
    }
}
