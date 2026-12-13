package com.example.research

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.example.MainActivity
import org.junit.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
class BrainAndroidTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    @Test @Config(qualifiers = "ar-w320dp-h640dp")
    fun researchIsInsideThesisOnly() {
        ui.onNodeWithTag("nav_chat").performClick()
        ui.onNodeWithTag("research_open").assertDoesNotExist()
        ui.onNodeWithTag("nav_thesis").performClick()
        ui.onNodeWithTag("research_open").performScrollTo().performClick()
        ui.waitUntil(10000) { ui.onAllNodes(hasTestTag("research_new") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithTag("research_new").performClick()
        for (i in listOf(1,2,0)) {
            ui.onNodeWithTag("research_tab_$i").performClick().assertIsSelected()
        }
        ui.onNodeWithTag("research_rb_request").assertIsDisplayed().performTextInput("بحث Study")
        ui.onNodeWithTag("research_rb_request").assertTextContains("بحث Study")
    }

    @OptIn(ExperimentalTestApi::class)
    @Test @Config(qualifiers = "fr-w740dp-h360dp-land")
    fun offlineSession_allowsSelectingAnExcerpt_withoutSending() {
        val vm = androidx.lifecycle.ViewModelProvider(ui.activity)[com.example.ui.SmartBubbleViewModel::class.java]
        val b = vm.research
        val net = ui.activity.getSystemService(android.net.ConnectivityManager::class.java)!!
        val msg = "Étude بحث bilingue"
        ui.runOnUiThread { org.robolectric.Shadows.shadowOf(net).setActiveNetworkInfo(null) }
        ui.onNodeWithTag("nav_thesis").performClick()
        ui.onNodeWithTag("research_open").performScrollTo().performClick()
        ui.waitUntil(10000) { ui.onAllNodes(hasTestTag("research_new") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithTag("research_new").performClick()
        ui.runOnIdle {
            val s = b.current!!
            b.edit(s.copy(turns = listOf(Turn("Review",msg))))
        }
        ui.onNodeWithText(ui.activity.getString(com.example.R.string.rb_offline)).assertExists()
        ui.onNodeWithTag("research_select").performScrollTo().performTextInputSelection(androidx.compose.ui.text.TextRange(0,5))
        ui.onNodeWithText(ui.activity.getString(com.example.R.string.rb_summary)).performScrollTo().performClick()
        ui.runOnIdle {
            Assert.assertEquals("Étude",b.current!!.selection)
            Assert.assertNull(b.plan)
        }
        // The composer is now pinned outside the list, including after selecting an excerpt.
        ui.onNodeWithTag("research_send").assertIsDisplayed().assertIsNotEnabled()
    }

    private fun preview(name: String) {
        ui.waitForIdle()
        ui.activityRule.scenario.onActivity { activity ->
            val view = activity.window.decorView
            val bitmap = android.graphics.Bitmap.createBitmap(view.width,view.height,android.graphics.Bitmap.Config.ARGB_8888)
            view.draw(android.graphics.Canvas(bitmap))
            val dir = java.io.File("build/thesis-screenshots").apply { mkdirs() }
            java.io.File(dir,"research-$name.png").outputStream().use {
                bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it)
            }
            bitmap.recycle()
        }
    }

    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    @Test @Config(qualifiers = "en-w360dp-h720dp-xhdpi",fontScale = 1.3f)
    fun secondaryControlsAndProviderSettingsPreserveSession() {
        val vm = androidx.lifecycle.ViewModelProvider(ui.activity)[com.example.ui.SmartBubbleViewModel::class.java]
        ui.onNodeWithTag("nav_thesis").performClick().assertIsSelected()
        ui.onNodeWithTag("nav_chat").assertIsNotSelected()
        ui.onNodeWithTag("research_open").performScrollTo().performClick()
        ui.waitUntil(10000) { ui.onAllNodes(hasTestTag("research_new") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithTag("research_new").performClick()
        ui.onNodeWithTag("research_rb_search").assertDoesNotExist()
        ui.onNodeWithTag("research_rb_topic").assertDoesNotExist()
        ui.onNodeWithTag("research_attach").assertIsDisplayed()
        preview("chat")
        ui.onNodeWithTag("research_rb_request").performTextInput("Study")
        ui.onNodeWithTag("research_providers").performScrollTo().performClick()
        ui.onNodeWithTag("ai_routing_header").assertIsDisplayed()
        ui.onNodeWithTag("settings_back_button").performClick()
        ui.onNodeWithTag("research_rb_request").assertTextContains("Study")
        ui.onNodeWithTag("research_tab_1").performClick()
        ui.onNodeWithTag("research_rb_search").assertIsDisplayed()
        ui.onNodeWithTag("research_rb_author").assertDoesNotExist()
        preview("sources")
        ui.onNodeWithTag("research_filters").performClick()
        ui.onNodeWithTag("research_rb_author").assertExists()
        ui.runOnIdle {
            vm.research.edit(vm.research.current!!.copy(outline = listOf(Branch("Parent",0),Branch("Child",1))))
        }
        ui.onNodeWithTag("research_tab_2").performClick()
        preview("outline")
        ui.onNodeWithTag("research_fold_0").performScrollTo().performClick()
        ui.onNodeWithText("Child").assertDoesNotExist()
        ui.onNodeWithTag("research_fold_0").performClick()
        ui.onNodeWithText("Child").performScrollTo().assertIsDisplayed()
    }
}
