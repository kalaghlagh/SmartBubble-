package com.example

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.academic.*
import com.example.data.model.DocumentEntity
import com.example.ui.AppNavTab
import com.example.ui.SmartBubbleViewModel
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class AcademicDeviceTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    private fun capture(name: String) {
        ui.waitForIdle()
        val instrument = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
        val dir = java.io.File(instrument.targetContext.getExternalFilesDir(null), "thesis-device").apply { mkdirs() }
        val image = instrument.uiAutomation.takeScreenshot() ?: return
        java.io.File(dir, "$name.png").outputStream().use { image.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        image.recycle()
    }

    @Test fun resumeExamHidesAnswerUntilSubmission() {
        val vm = ViewModelProvider(ui.activity)[SmartBubbleViewModel::class.java]
        val dao = vm.database.academicDao()
        val subject = Subject(name = "Exam-" + UUID.randomUUID().toString().take(6))
        val doc = DocumentEntity(subject.id,"Lecture","DOCX","test",1,4,1,providerUsed="")
        val source = Membership(subject.id,doc.id)
        val answer = "distance per unit time"
        val store = ExamStore(vm.database)
        val id = runBlocking {
            vm.database.documentDao().insertDocument(doc)
            dao.create(subject)
            dao.attach(source)
            val facts = Knowledge.extract(source,"v1",listOf(Page("1","Speed is $answer.")),"en")
            dao.replace(source,"v1",facts)
            val quiz = Assessment(listOf("Yes","No")).compose(facts,emptyList(),ExamSpec(1,setOf(Family.GAP)))
            store.create(subject.id,quiz.selected,ExamMode.EXAMINATION,0)
        }
        try {
            ui.runOnIdle { vm.setNavTab(AppNavTab.LIBRARY) }
            ui.onNodeWithTag("library_tab_subjects").performClick()
            ui.waitUntil(10000) { ui.onAllNodesWithText(subject.name).fetchSemanticsNodes().isNotEmpty() }
            ui.onNodeWithText(subject.name).performScrollTo().performClick()
            fun click(tag: String) {
                ui.waitUntil(10000) { ui.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }
                ui.onNodeWithTag(tag).performScrollTo().performClick()
            }
            click("subject_progress")
            click("exam_$id")
            ui.waitUntil(10000) { ui.onAllNodesWithTag("submit_exam").fetchSemanticsNodes().isNotEmpty() }
            ui.onNodeWithText(answer,substring=true).assertDoesNotExist()
            capture("academic-exam")
            click("submit_exam")
            ui.waitUntil(10000) { ui.onAllNodesWithText(answer).fetchSemanticsNodes().isNotEmpty() }
            ui.onNodeWithText(answer).performScrollTo().assertIsDisplayed()
            capture("academic-results")
            check(runBlocking { store.decode(dao.get(id)!!)!!.submitted })
        } finally {
            runBlocking {
                dao.remove(subject)
                vm.database.documentDao().deleteDocument(doc)
            }
        }
    }

    @Test fun libraryLessonUsesSourceAndRetainsNavigation() {
        val vm = ViewModelProvider(ui.activity)[SmartBubbleViewModel::class.java]
        val dao = vm.database.academicDao()
        val subject = Subject(name = "Physics-" + UUID.randomUUID().toString().take(6))
        val doc = DocumentEntity(subject.id,"Lecture 1","DOCX","test",1,4,1,providerUsed="")
        val source = Membership(subject.id,doc.id)
        val content = "Speed is distance per unit time."
        runBlocking {
            vm.database.documentDao().insertDocument(doc)
            dao.create(subject)
            dao.attach(source)
            dao.replace(source,"v1",Knowledge.extract(source,"v1",listOf(Page("1",content)),"en"))
        }
        try {
            ui.runOnIdle { vm.setNavTab(AppNavTab.LIBRARY) }
            ui.onNodeWithTag("library_tab_subjects").performClick()
            ui.waitUntil(10000) { ui.onAllNodesWithText(subject.name).fetchSemanticsNodes().isNotEmpty() }
            ui.onNodeWithText(subject.name).performScrollTo().performClick()
            ui.waitUntil(10000) { ui.onAllNodesWithTag("subject_learn").fetchSemanticsNodes().isNotEmpty() }
            ui.onNodeWithTag("subject_tools").performScrollTo().assertIsDisplayed()
            capture("academic-subject")
            ui.onNodeWithTag("subject_learn").performScrollTo().performClick()
            ui.onNodeWithTag("start_study").performScrollTo().performClick()
            ui.waitUntil(10000) { ui.onAllNodesWithText(content).fetchSemanticsNodes().isNotEmpty() }
            ui.onNodeWithText(content).performScrollTo().assertIsDisplayed()
            capture("academic-lesson")
        } finally {
            runBlocking {
                dao.remove(subject)
                vm.database.documentDao().deleteDocument(doc)
            }
        }
    }
}
