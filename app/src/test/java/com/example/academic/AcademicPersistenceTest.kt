package com.example.academic

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.db.SmartBubbleDatabase
import com.example.data.model.DocumentEntity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class AcademicPersistenceTest {
    private inline fun <T> SmartBubbleDatabase.opened(action: (SmartBubbleDatabase) -> T): T =
        try { action(this) } finally { close() }
    @Test fun interruptedExamRestoresAndGradesOnce() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Context>()
        val name = "academic-resume"
        app.deleteDatabase(name)
        val item = Membership("s","d")
        val facts = Knowledge.extract(item,"v",listOf(Page("8","Power is energy per unit time. Speed is distance per unit time.")),"en")
        val questions = Assessment(listOf("Y","N")).compose(facts,emptyList(),ExamSpec(2,setOf(Family.GAP)),40).selected
        val id = SmartBubbleDatabase.build(app,name).opened { db ->
            val dao = db.academicDao()
            db.documentDao().insertDocument(DocumentEntity("d","Test","PDF","test",123,2,1,providerUsed=""))
            dao.create(Subject("s","Physics"))
            dao.attach(item)
            dao.replace(item,"v",facts)
            val store = ExamStore(db)
            val id = store.create("s",questions,ExamMode.EXAMINATION,0)
            store.update(id) { it.answer(questions[0].answer,1).copy(position=1) }
            assertEquals(2,dao.exposures("s").first().size)
            assertTrue(dao.exposures("s").first().all { it.grade==null })
            id
        }
        SmartBubbleDatabase.build(app,name).opened { db ->
            val store = ExamStore(db)
            val dao = db.academicDao()
            val exam = store.decode(dao.get(id)!!)!!
            assertEquals(1,exam.position)
            assertFalse(exam.submitted)
            assertEquals(1.0,exam.score(0),0.0)
            store.update(id) { it.finish() }
            store.update(id) { it.finish() }
            store.update(id) { it.copy(position=0) }
            assertEquals(0,store.decode(dao.get(id)!!)!!.position)
            assertEquals(listOf(0.0,1.0),dao.exposures("s").first().mapNotNull { it.grade }.sorted())
            assertTrue(Assessment(listOf("Y","N")).compose(facts,dao.exposures("s").first(),
                ExamSpec(2,setOf(Family.CARD)),40).selected.isEmpty())
            dao.detach(item)
            assertNull(dao.get(id))
            assertTrue(dao.exposures("s").first().isEmpty())
        }
        assertTrue(app.deleteDatabase(name))
    }
}
