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
        ui.onNodeWithTag("research_rb_request").performScrollTo().performTextInput("بحث Study")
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
        ui.onNode(hasScrollToIndexAction() and hasAnyAncestor(hasTestTag("research_workspace")))
            .performScrollToNode(hasTestTag("research_send"))
        ui.onNodeWithTag("research_send").performScrollTo().assertIsNotEnabled()
    }
}
