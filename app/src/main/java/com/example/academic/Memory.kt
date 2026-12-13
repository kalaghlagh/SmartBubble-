package com.example.academic

import androidx.room.withTransaction
import com.example.data.db.SmartBubbleDatabase
import com.squareup.moshi.JsonClass
import com.squareup.moshi.Moshi
import kotlin.math.roundToInt
import java.util.UUID

@JsonClass(generateAdapter = true)
data class Exam(
    val questions: List<Question>, val mode: ExamMode, val deadline: Long,
    val responses: Map<Int,String> = emptyMap(), val position: Int = 0,
    val submitted: Boolean = false, val revealed: List<Int> = emptyList()
) {
    fun answer(value: String, now: Long): Exam {
        if (submitted || position in revealed || deadline in 1..now) return this
        return copy(responses = responses + (position to value.take(1500)))
    }

    fun score(index: Int) = questions[index].grade(responses[index].orEmpty())
    fun reveal(): Exam = if (mode == ExamMode.EXAMINATION || submitted) this else
        copy(revealed = (revealed + position).distinct())
    fun finish() = copy(submitted = true)
}

data class Progress(val concept: String, val attempts: Int, val mastery: Double, val due: Long)

object Memory {
    /** Uniform beta prior. Partial credit counts as fractional success. */
    fun progress(history: List<Exposure>): List<Progress> = history.filter { it.grade != null }
        .groupBy { it.concept }.map { (concept, attempts) ->
            Progress(concept,attempts.size,(1 + attempts.sumOf { it.grade!! }) / (2 + attempts.size),
                attempts.maxBy { it.seen }.due ?: 0L)
        }.sortedBy { it.mastery }

    /** SM-2 with bounded intervals. Only completed assessments change scheduling. */
    fun schedule(item: Exposure, prior: Exposure?, response: String, grade: Double, now: Long): Exposure {
        require(grade in 0.0..1.0)
        val quality = (grade * 5).roundToInt()
        val priorEase = prior?.ease ?: 2.5
        val ease = (priorEase + .1 - (5-quality)*(.08 + (5-quality)*.02)).coerceIn(1.3,3.0)
        val previous = prior?.intervalDays ?: 0
        val days = when {
            quality < 3 || (prior?.grade ?: 0.0) < .6 -> 1
            previous == 0 -> 1
            previous == 1 -> 6
            else -> (previous * priorEase).roundToInt().coerceIn(1,365)
        }
        return item.copy(response = response, grade = grade, due = now + days * 86400000L,
            intervalDays = days, ease = ease, seen = now)
    }
}

class ExamStore(private val database: SmartBubbleDatabase) {
    private val dao = database.academicDao()
    private val codec = Moshi.Builder().build().adapter(Exam::class.java)

    fun decode(record: Record): Exam? = runCatching {
        require(record.kind == "EXAM")
        codec.fromJson(record.body)?.takeIf { it.position in it.questions.indices }
    }.getOrNull()

    suspend fun create(subject: String, questions: List<Question>, mode: ExamMode, minutes: Int): String {
        require(questions.size in 1..100 && minutes in 0..360)
        val now = System.currentTimeMillis()
        val exam = Exam(questions,mode,if (minutes == 0) 0 else now + minutes * 60000L)
        val id = UUID.randomUUID().toString()
        val record = Record(id,subject,"EXAM",codec.toJson(exam))
        database.withTransaction {
            val keys = questions.flatMap { it.keys }.distinct()
            require(keys.chunked(500).sumOf { dao.owned(subject,it) } == keys.size)
            dao.save(record)
            dao.link(keys.map { Dependency(id,it) })
            dao.log(questions.mapIndexed { i,q ->
                Exposure("$id:$i",subject,q.keys.first(),q.concepts.first(),q.fingerprint,normalize(q.context),
                    q.family.name,q.options.sorted().joinToString("|"),now,mode == ExamMode.REVIEW)
            })
        }
        return id
    }

    suspend fun update(id: String, transform: (Exam) -> Exam) = database.withTransaction {
        val record = dao.get(id) ?: return@withTransaction
        val exam = decode(record) ?: return@withTransaction
        if (exam.submitted) {
            val position = transform(exam).position
            if (position in exam.questions.indices && position != exam.position)
                dao.save(record.copy(body = codec.toJson(exam.copy(position = position))))
            return@withTransaction
        }
        val now = System.currentTimeMillis()
        val next = if (exam.deadline in 1..now) exam.finish() else transform(exam)
        require(next.questions == exam.questions && next.position in exam.questions.indices)
        if (next.submitted) {
            val graded = next.questions.mapIndexed { i,q ->
                val item = checkNotNull(dao.exposure("$id:$i"))
                val previous = dao.last(record.subjectId,q.concepts.first())
                Memory.schedule(item,previous,next.responses[i].orEmpty(),next.score(i),now+i)
            }
            dao.log(graded)
        }
        dao.save(record.copy(body = codec.toJson(next),updated = now))
    }
}
