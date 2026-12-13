package com.example.academic

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.example.data.db.SmartBubbleDatabase
import com.example.data.model.DocumentEntity
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.system.measureNanoTime

@RunWith(RobolectricTestRunner::class)
class WorkflowTest {
    @Test fun sharingIsReadOnlyAndExplicit() {
        val text=Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_TEXT,"/delete")
        assertFalse(AcademicAgent.accepts(SharedMaterial.from(text,"private")!!.text))
        for (url in listOf("file:///etc/data","content://private/data","https://example.invalid")) {
            assertNull(SharedMaterial.from(Intent(Intent.ACTION_VIEW,Uri.parse(url)),"private"))
        }
        val file=Uri.parse("content://public/data")
        assertEquals(file,SharedMaterial.from(Intent(Intent.ACTION_VIEW,file),"private")!!.uri)
        for (role in AcademicRole.entries) assertEquals((0..5).toList(),role.actions.sorted())
    }

    @Test fun plansResumeAndExpireWhenEvidenceRemoved() = runBlocking {
        val ctx=ApplicationProvider.getApplicationContext<Context>()
        val name="plan-store"
        ctx.deleteDatabase(name)
        val link=Membership("s","d")
        val prompts=Family.entries.map { it.name }
        val answers=listOf("Y","N")
        var db=SmartBubbleDatabase.build(ctx,name)
        try {
            val dao=db.academicDao()
            dao.create(Subject("s","Data"))
            assertTrue(dao.active("s"))
            dao.edit(Subject("s","Data",archived=true))
            assertFalse(dao.active("s"))
            dao.edit(Subject("s","Data"))
            db.documentDao().insertDocument(DocumentEntity("d","Notes","DOCX","sample",20,1,1,providerUsed=""))
            dao.attach(link)
            val input=(1..300).joinToString("\n") { "Variable $it is measurement $it." }
            fun footprint() = listOf("","-wal","-shm").sumOf { ctx.getDatabasePath(name+it).length() }
            val before=footprint()
            val index=measureNanoTime {
                dao.replace(link,"1",Knowledge.extract(link,"1",listOf(Page("2",input)),"en"))
            }
            val lookup=measureNanoTime { assertTrue(dao.search("s",searchTerms("measurement")).isNotEmpty()) }
            val facts=dao.facts("s")
            assertEquals(300,facts.size)
            val lesson=measureNanoTime { assertEquals(8,Learning.compose(facts,Length.STANDARD).passages.size) }
            val exam=measureNanoTime {
                val draft=Teaching.draft(facts,emptyList(),"Data",prompts,answers,12,25)
                assertTrue(draft.answers.isNotBlank())
                assertTrue(draft.lesson.isNotBlank())
                assertFalse(draft.body.contains(draft.lesson))
                assertEquals(draft,Teaching.codec.fromJson(Teaching.codec.toJson(draft)))
                assertEquals(draft.keys.size,dao.owned("s",draft.keys))
            }
            val cancelled=launch(start=CoroutineStart.LAZY) { Assessment(answers).compose(facts,emptyList(),ExamSpec(),5000) }
            val cancel=measureNanoTime { cancelled.start(); cancelled.cancelAndJoin() }
            assertTrue(cancelled.isCancelled)
            val size=footprint()
            println("WORKLOAD facts=300 indexNs=$index lookupNs=$lookup lessonNs=$lesson handoutNs=$exam queuedCancelNs=$cancel databaseBytes=$size growthBytes=${size-before}")
            val id=Plans.start(dao,"s",1,"Variable")
            val original=dao.get(id)!!
            Plans.advance(db,original,answers,prompts,"missing")
            assertTrue(runCatching { Plans.advance(db,original,answers,prompts,"missing") }.isFailure)
            db.close()
            db=SmartBubbleDatabase.build(ctx,name)
            val next=db.academicDao()
            assertEquals(1,Plans.read(next.get(id)!!).output.size)
            Plans.resume(db,next.get(id)!!,answers,prompts,"missing")
            val finished=next.get(id)!!
            Plans.resume(db,finished,answers,prompts,"missing")
            assertEquals(finished,next.get(id))
            assertTrue(Plans.read(next.get(id)!!).complete)
            next.detach(link)
            assertNull(next.get(id))
            assertTrue(next.facts("s").isEmpty())
        } finally { db.close(); ctx.deleteDatabase(name) }
        Unit
    }
}
