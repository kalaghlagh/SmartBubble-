package com.example.reformat

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextInputSelection
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.test.core.app.ApplicationProvider
import com.example.R
import com.example.data.model.TemplateEntity
import com.example.template.domain.TemplateProfile
import com.example.ui.screens.ReformatWorkspace
import com.example.ui.screens.RichEditorHolder
import com.example.ui.screens.RichVisual
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The Reformatting screen with the real string resources: Insert File and Image, the rich text
 * editor and its toolbar (character and paragraph formatting on the user's selection, which the
 * toolbar keeps; typing format; undo and redo; the Text, Paragraph and Edit panels), the Formatting
 * dropdown kept apart from text formatting, Create, the preview and errors; in English, French
 * and Arabic, at 320dp, in landscape and at font scale 2. The editor is a stand-in that applies
 * the workspace's own editing operations (the controller's are tested with real files).
 */
@OptIn(androidx.compose.ui.test.ExperimentalTestApi::class) // performTextInputSelection
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ReformatWorkspaceUiTest {

    @get:Rule
    val compose = createComposeRule()

    private val ctx get() = ApplicationProvider.getApplicationContext<android.content.Context>()

    /** The workspace's editing operations on an in-memory state (as the controller does, without files). */
    private class FakeEditor(initial: ReformatState) : ReformatEditor {
        var state by mutableStateOf(initial)
        val history = RichHistory()
        private fun change(key: String? = null, f: (RichDoc) -> RichDoc) {
            val next = f(state.doc)
            if (next == state.doc) return
            history.record(state.doc, key, System.currentTimeMillis())
            state = state.copy(doc = next, canUndo = history.canUndo, canRedo = history.canRedo)
        }
        private fun RichDoc.text(i: Int, f: (DocItem.Text) -> DocItem.Text) = copy(items = items.toMutableList().also { it[i] = f(it[i] as DocItem.Text) })
        override fun editText(item: Int, text: String, insertion: CharFormat?) = change("t$item") { it.text(item) { t -> RichEditing.applyText(t, text, insertion) } }
        override fun formatChars(item: Int, start: Int, end: Int, f: (CharFormat) -> CharFormat) = change { it.text(item) { t -> RichEditing.formatChars(t, start, end, f) } }
        override fun spaceDocument(value: Float) = change { RichEditing.lineSpacing(it, value) }
        override fun formatParas(item: Int, start: Int, end: Int, f: (ParaFormat) -> ParaFormat) = change { it.text(item) { t -> RichEditing.formatParas(t, start, end, f) } }
        override fun clearFormatting(item: Int, start: Int, end: Int) = change { it.text(item) { t -> RichEditing.clearFormatting(t, start, end) } }
        override fun editCell(item: Int, row: Int, column: Int, text: String) = change { d ->
            val t = d.items[item] as DocItem.Table
            d.copy(items = d.items.toMutableList().also { it[item] = t.copy(rows = t.rows.mapIndexed { r, cells -> if (r != row) cells else cells.mapIndexed { c, v -> if (c == column) text else v } }) })
        }
        override fun insertTable(item: Int, at: Int, rows: Int, columns: Int) = change { RichEditing.insertAt(it, item, at, RichEditing.newTable(rows, columns, false)) }
        override fun insertBreak(item: Int, at: Int, kind: BreakKind) = change { RichEditing.insertAt(it, item, at, DocItem.Break(kind)) }
        override fun removeItem(item: Int) = change { RichEditing.removeItem(it, item) }
        override fun undo() { history.undo(state.doc)?.let { state = state.copy(doc = it, canUndo = history.canUndo, canRedo = history.canRedo) } }
        override fun redo() { history.redo(state.doc)?.let { state = state.copy(doc = it, canUndo = history.canUndo, canRedo = history.canRedo) } }
    }

    private val doc = RichDoc(listOf(
        DocItem.Text(listOf(
            RichPara(listOf(RichRun("Rapport annuel")), ParaFormat(style = ParaStyle.HEADING1)),
            RichPara(listOf(RichRun("طلب ترخيص رقم REF-2026-015")), ParaFormat(dir = ParaDir.RTL)),
            RichPara(listOf(RichRun("Date : 3O/10/2026")), uncertain = true)
        )),
        DocItem.Table(listOf(listOf("Région", "Ventes"), listOf("الشمال", "120")), block = 3, editable = true)
    ))
    private val templates = listOf(TemplateEntity("tpl-1", "Official Letter", "DOCX", "/x.docx", TemplateProfile.defaultProfile().toJson()))
    private fun loaded(kind: SourceKind = SourceKind.IMAGE) = ReformatState(
        source = WorkSource("scan.png", kind, 1, kind != SourceKind.DOCX, "sha", "/w/scan.png"), doc = doc, baseDoc = doc
    )

    private class Calls { var insert = 0; var image = 0; var created: ExportFormat? = null; var formatting: String? = "unset"; var saved = 0; var reset = 0 }

    private fun show(initial: ReformatState, holder: RichEditorHolder = RichEditorHolder(), calls: Calls = Calls()): Pair<FakeEditor, Calls> {
        val editor = FakeEditor(initial)
        compose.setContent {
            ReformatWorkspace(
                state = editor.state, templates = templates, editor = editor,
                onInsertFile = { calls.insert++ }, onImage = { calls.image++ },
                onReset = { calls.reset++; editor.state = editor.state.copy(doc = editor.state.baseDoc) },
                onRemoveSource = { editor.state = ReformatState() },
                onFormatting = { calls.formatting = it; editor.state = editor.state.copy(templateId = it) },
                onCreate = { calls.created = it },
                onClosePreview = { editor.state = editor.state.copy(preview = null) },
                onSave = { calls.saved++; editor.state = editor.state.copy(preview = editor.state.preview?.copy(savedDocumentId = "doc-9")) },
                onOpenSaved = {},
                onDismissError = { editor.state = editor.state.copy(error = null) },
                holder = holder
            )
        }
        compose.waitForIdle()
        return editor to calls
    }

    private fun scrollTo(tag: String) = compose.onNodeWithTag("reformat_list").performScrollToNode(hasTestTag(tag))
    private fun para(e: FakeEditor, i: Int) = (e.state.doc.items[0] as DocItem.Text).paras[i]
    private fun bounds(tag: String): Rect = compose.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
    private fun isSelected(tag: String) = SemanticsMatcher.expectValue(SemanticsProperties.Selected, true).let { compose.onNodeWithTag(tag).fetchSemanticsNode().config.let { c -> c.contains(SemanticsProperties.Selected) && c[SemanticsProperties.Selected] } }

    /** Focuses the text item and selects [start, end) in it. */
    private fun select(start: Int, end: Int) {
        scrollTo("reformat_text_0")
        compose.onNodeWithTag("reformat_text_0").performClick()
        compose.onNodeWithTag("reformat_text_0").performTextInputSelection(TextRange(start, end))
        compose.waitForIdle()
    }

    private fun tool(tag: String) {
        compose.onNodeWithTag(tag).performScrollTo().performClick()
        compose.waitForIdle()
    }

    private fun openPanel(tab: Int) {
        if (compose.onAllNodes(hasTestTag("rt_tabs")).fetchSemanticsNodes().isEmpty()) tool("rt_more")
        // The tabs fill the panel's width (no scroll container): click them directly.
        compose.onNodeWithTag("rt_tab_$tab").performClick()
        compose.waitForIdle()
    }

    @Test
    @Config(qualifiers = "en-w320dp-h640dp")
    fun empty_insertFileAndImage_noToolbar() {
        val (_, c) = show(ReformatState())
        compose.onNodeWithTag("reformat_insert_file").assertIsDisplayed().performClick()
        compose.onNodeWithTag("reformat_image").assertIsDisplayed().performClick()
        assertEquals(1, c.insert); assertEquals(1, c.image)
        assertTrue(compose.onAllNodes(hasTestTag("reformat_create")).fetchSemanticsNodes().isEmpty())
        assertTrue(compose.onAllNodes(hasTestTag("rt_toolbar")).fetchSemanticsNodes().isEmpty())
    }

    @Test
    @Config(qualifiers = "en-w360dp-h740dp")
    fun bold_appliesToTheSelectedWordOnly_selectionKept_toolbarReflectsIt() {
        val holder = RichEditorHolder()
        val (e, _) = show(loaded(), holder)
        compose.onNodeWithTag("rt_no_focus").assertExists()
        select(0, 7) // "Rapport"
        tool("rt_bold")
        assertEquals(listOf(RichRun("Rapport", CharFormat(bold = true)), RichRun(" annuel")), para(e, 0).runs)
        // The selection is still the word: the next command applies to it too.
        assertEquals(TextRange(0, 7), holder.selection(0))
        assertTrue(isSelected("rt_bold"))
        tool("rt_italic")
        tool("rt_underline")
        assertEquals(CharFormat(bold = true, italic = true, underline = true), para(e, 0).runs[0].fmt)
        assertEquals(CharFormat(), para(e, 0).runs[1].fmt)
        // Bold again on the same selection removes it (toggle), the rest stays.
        tool("rt_bold")
        assertEquals(CharFormat(italic = true, underline = true), para(e, 0).runs[0].fmt)
        compose.onNodeWithTag("reformat_edit_state").assertTextContains(ctx.getString(R.string.reformat_unsaved_edits))
        // Undo and redo the last command.
        tool("rt_undo")
        assertEquals(CharFormat(bold = true, italic = true, underline = true), para(e, 0).runs[0].fmt)
        tool("rt_redo")
        assertEquals(CharFormat(italic = true, underline = true), para(e, 0).runs[0].fmt)
    }

    @Test
    @Config(qualifiers = "en-w360dp-h740dp")
    fun nothingSelected_boldSetsTheTypingFormat_thenTypedTextIsBold() {
        val holder = RichEditorHolder()
        val (e, _) = show(loaded(), holder)
        select(14, 14) // end of "Rapport annuel"
        tool("rt_bold")
        assertTrue(isSelected("rt_bold"))
        assertEquals(listOf(RichRun("Rapport annuel")), para(e, 0).runs) // nothing changed yet
        compose.onNodeWithTag("reformat_text_0").performTextInput(" 2026")
        compose.waitForIdle()
        assertEquals(listOf(RichRun("Rapport annuel"), RichRun(" 2026", CharFormat(bold = true))), para(e, 0).runs)
    }

    @Test
    @Config(qualifiers = "fr-w360dp-h740dp")
    fun textPanel_fontSizeColorHighlightStrike_onASelectionAcrossParagraphs() {
        val (e, _) = show(loaded())
        val text = RichEditing.text(e.state.doc.items[0] as DocItem.Text)
        val from = text.indexOf("annuel")
        val to = text.indexOf("REF") // spans the end of paragraph 1 and the start of paragraph 2
        select(from, to)
        openPanel(0)
        tool("rt_strike")
        tool("rt_font_Times_New_Roman")
        tool("rt_size_18")
        tool("rt_color_C00000")
        tool("rt_highlight_FFFF00")
        val want = CharFormat(strike = true, font = "Times New Roman", sizePt = 18f, color = 0xC00000, highlight = 0xFFFF00)
        assertEquals(want, para(e, 0).runs.last().fmt)
        assertEquals("annuel", para(e, 0).runs.last().text)
        assertEquals(want, para(e, 1).runs.first().fmt)
        assertEquals(CharFormat(), para(e, 1).runs.last().fmt) // "REF-2026-015" untouched
        // The toolbar reflects the selection; Clear formatting empties it.
        assertTrue(isSelected("rt_strike"))
        compose.onNodeWithTag("rt_size_value").assertTextContains("18")
        tool("rt_clear_format")
        assertEquals(CharFormat(), para(e, 0).runs.last().fmt)
    }

    @Test
    @Config(qualifiers = "ar-w360dp-h740dp")
    fun paragraphPanel_styleDirectionListsIndentSpacing_arabic() {
        val (e, _) = show(loaded())
        val text = RichEditing.text(e.state.doc.items[0] as DocItem.Text)
        select(text.indexOf("طلب") + 2, text.indexOf("طلب") + 2)
        openPanel(1)
        tool("rt_style_HEADING2")
        tool("rt_dir_ltr")
        tool("rt_indent_more")
        tool("rt_line_1.5")
        tool("rt_before_12")
        tool("rt_after_6")
        val f = para(e, 1).fmt
        assertEquals(ParaFormat(style = ParaStyle.HEADING2, dir = ParaDir.LTR, level = 1, lineSpacing = 1.5f, beforePt = 12, afterPt = 6), f)
        assertEquals(ParaFormat(style = ParaStyle.HEADING1), para(e, 0).fmt) // the paragraph above is untouched
        tool("rt_dir_rtl")
        assertTrue(para(e, 1).rtl)
        // Align right on a right-to-left paragraph is its start.
        tool("rt_align_right")
        assertEquals(ParaAlign.START, para(e, 1).fmt.align)
        tool("rt_bullets")
        assertEquals(ListKind.BULLET, para(e, 1).fmt.list)
        tool("rt_numbers")
        assertEquals(ListKind.NUMBER, para(e, 1).fmt.list)
        assertTrue(isSelected("rt_numbers"))
    }

    @Test
    @Config(qualifiers = "en-w360dp-h740dp")
    fun editPanel_selectAllCopyPaste_insertTableAndBreak_findText() {
        val holder = RichEditorHolder()
        val (e, _) = show(loaded(), holder)
        select(0, 7)
        openPanel(2)
        tool("rt_copy")
        val text = RichEditing.text(e.state.doc.items[0] as DocItem.Text)
        select(text.length, text.length)
        tool("rt_paste")
        assertTrue(RichEditing.text(e.state.doc.items[0] as DocItem.Text).endsWith("2026Rapport"))
        tool("rt_select_all")
        assertEquals(TextRange(0, RichEditing.text(e.state.doc.items[0] as DocItem.Text).length), holder.selection(0))
        // Find moves the selection to the match.
        compose.onNodeWithTag("rt_find_query").performScrollTo().performTextInput("REF")
        tool("rt_find_next")
        val at = RichEditing.text(e.state.doc.items[0] as DocItem.Text).indexOf("REF")
        assertEquals(TextRange(at, at + 3), holder.selection(0))
        // Insert a 2 x 2 table and a page break at the cursor.
        select(14, 14)
        openPanel(2)
        tool("rt_insert_table")
        assertTrue(e.state.doc.items.any { it is DocItem.Table && it.block == null && it.rows.size == 2 })
        compose.waitForIdle()
        select(0, 0)
        openPanel(2)
        tool("rt_insert_page_break")
        assertTrue(e.state.doc.items.any { it is DocItem.Break })
        val breakIndex = e.state.doc.items.indexOfFirst { it is DocItem.Break }
        scrollTo("reformat_remove_$breakIndex")
        compose.onNodeWithTag("reformat_remove_$breakIndex").performClick()
        compose.waitForIdle()
        assertTrue(e.state.doc.items.none { it is DocItem.Break })
    }

    @Test
    @Config(qualifiers = "fr-w320dp-h640dp")
    fun formattingDropdown_isTheDocumentDesign_textFormattingKeepsTheTemplateChoice() {
        val (e, c) = show(loaded(SourceKind.DOCX))
        scrollTo("reformat_formatting_trigger")
        compose.onNodeWithTag("reformat_formatting_trigger").assertTextContains(ctx.getString(R.string.reformat_keep_source))
        compose.onNodeWithTag("reformat_formatting_trigger").performClick()
        scrollTo("reformat_format_tpl-1")
        compose.onNodeWithTag("reformat_format_tpl-1").performClick()
        compose.waitForIdle()
        assertEquals("tpl-1", c.formatting)
        // Choosing a template did not touch the text; formatting the text does not change the template.
        assertEquals(doc, e.state.doc)
        select(0, 7)
        tool("rt_bold")
        assertEquals("tpl-1", e.state.templateId)
        compose.onNodeWithTag("reformat_create").performClick()
        compose.onNodeWithTag("reformat_create_docx").performClick()
        assertEquals(ExportFormat.DOCX, c.created)
    }

    @Test
    @Config(qualifiers = "ar-w320dp-h640dp")
    fun arabic_rtl_previewSaveOnce_andErrorText() {
        var direction: LayoutDirection? = null
        val preview = ExportPreview("/w/out.docx", ExportFormat.DOCX, null, "طلب ترخيص رقم REF-2026-015", emptyList(), listOf("reconstructed", "fonts_substituted"))
        val editor = FakeEditor(loaded().copy(preview = preview))
        val c = Calls()
        compose.setContent {
            direction = LocalLayoutDirection.current
            ReformatWorkspace(
                state = editor.state, templates = templates, editor = editor, onInsertFile = {}, onImage = {}, onReset = {}, onRemoveSource = {},
                onFormatting = {}, onCreate = {}, onClosePreview = { editor.state = editor.state.copy(preview = null) },
                onSave = { c.saved++; editor.state = editor.state.copy(preview = editor.state.preview?.copy(savedDocumentId = "doc-9")) },
                onOpenSaved = {}, onDismissError = { editor.state = editor.state.copy(error = null) }
            )
        }
        assertEquals(LayoutDirection.Rtl, direction)
        compose.onNodeWithTag("reformat_preview").assertIsDisplayed()
        compose.onNodeWithTag("reformat_note_reconstructed", useUnmergedTree = true).assertExists()
        compose.onNodeWithTag("reformat_note_fonts_substituted", useUnmergedTree = true).assertExists()
        compose.onNodeWithTag("reformat_save").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("reformat_saved", useUnmergedTree = true).assertExists()
        assertTrue(compose.onAllNodes(hasTestTag("reformat_save")).fetchSemanticsNodes().isEmpty())
        assertEquals(1, c.saved)
        compose.onNodeWithTag("reformat_back_to_edit").performClick()
        editor.state = editor.state.copy(error = "template_missing")
        compose.waitForIdle()
        compose.onNode(hasText(ctx.getString(R.string.reformat_error_template_missing))).assertIsDisplayed()
        compose.onNode(hasText(ctx.getString(R.string.action_ok))).performClick()
        compose.waitForIdle()
        assertTrue(compose.onAllNodes(hasTestTag("reformat_error")).fetchSemanticsNodes().isEmpty())
    }

    private fun assertToolbarUsable() {
        val root = compose.onRoot().fetchSemanticsNode().boundsInRoot
        // Every primary tool can be reached (the row scrolls sideways) and is at least 48dp.
        for (tag in listOf("rt_undo", "rt_redo", "rt_bold", "rt_italic", "rt_underline", "rt_align_left", "rt_align_center", "rt_align_right", "rt_align_justify", "rt_bullets", "rt_numbers", "rt_more")) {
            compose.onNodeWithTag(tag).performScrollTo().assertIsDisplayed()
            val b = bounds(tag)
            assertTrue("$tag outside: $b in $root", b.left >= root.left - 1 && b.right <= root.right + 1)
            assertTrue("$tag too small: $b", b.height >= 47f)
        }
        // The editing area stays above the toolbar, the toolbar above Create: nothing covers the text.
        val list = bounds("reformat_list")
        val bar = bounds("rt_toolbar")
        val create = bounds("reformat_create")
        assertTrue("list $list toolbar $bar", list.bottom <= bar.top + 1)
        assertTrue("toolbar $bar create $create", bar.bottom <= create.top + 1)
        assertTrue("editing area too small: $list", list.height >= 120f)
    }

    @Test
    @Config(qualifiers = "en-w640dp-h320dp-land")
    fun landscape_toolbarAndCreateReachable_editingAreaKept() {
        show(loaded())
        assertToolbarUsable()
        tool("rt_more")
        // With the panel open the editing area is still there (the panel scrolls within its own height).
        assertTrue(bounds("reformat_list").height >= 40f)
        compose.onNodeWithTag("reformat_create").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "fr-w320dp-h640dp", fontScale = 2.0f)
    fun fontScale2_french_320dp_allControlsReachable() {
        show(loaded())
        assertToolbarUsable()
        for (tag in listOf("reformat_insert_file", "reformat_image", "reformat_remove_source", "reformat_formatting_trigger", "reformat_text_0", "reformat_table_1")) {
            scrollTo(tag)
            compose.onNodeWithTag(tag).assertIsDisplayed()
        }
        openPanel(0)
        compose.onNodeWithTag("rt_panel").assertIsDisplayed()
        compose.onNodeWithTag("rt_font_Arial").performScrollTo().assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "ar-w320dp-h640dp")
    fun arabic_320dp_toolbarInsideTheWindow() {
        show(loaded())
        assertToolbarUsable()
        compose.onNodeWithTag("rt_undo").assertIsNotEnabled()
        select(0, 3)
        tool("rt_bold")
        compose.onNodeWithTag("rt_undo").assertIsEnabled()
    }

    @Test
    @Config(qualifiers = "en-w360dp-h740dp")
    fun richVisual_drawsFormatsAndListMarkers_offsetsStayOnTheText() {
        val paras = listOf(
            RichPara(listOf(RichRun("One", CharFormat(bold = true))), ParaFormat(list = ListKind.NUMBER)),
            RichPara(listOf(RichRun("Two")), ParaFormat(list = ListKind.NUMBER)),
            RichPara(listOf(RichRun("نص عربي")), ParaFormat(dir = ParaDir.RTL, align = ParaAlign.CENTER))
        )
        val text = paras.joinToString("\n") { it.text }
        val t = RichVisual(paras, androidx.compose.ui.graphics.Color.Red, androidx.compose.ui.graphics.Color.Blue).filter(AnnotatedString(text))
        assertEquals("1. One\n2. Two\nنص عربي", t.text.text)
        // The cursor never lands inside a marker; every original offset maps back to itself.
        for (o in 0..text.length) assertEquals(o, t.offsetMapping.transformedToOriginal(t.offsetMapping.originalToTransformed(o)))
        assertEquals(0, t.offsetMapping.transformedToOriginal(1))
        assertEquals(3, t.offsetMapping.originalToTransformed(0))
        assertTrue(t.text.spanStyles.any { it.item.fontWeight == androidx.compose.ui.text.font.FontWeight.Bold && t.text.text.substring(it.start, it.end) == "One" })
        assertTrue(t.text.paragraphStyles.any { it.item.textDirection == TextDirection.Rtl && t.text.text.substring(it.start, it.end) == "نص عربي" })
        // A field briefly ahead of the document is drawn plain (no wrong offsets).
        assertEquals("x", RichVisual(paras, androidx.compose.ui.graphics.Color.Red, androidx.compose.ui.graphics.Color.Blue).filter(AnnotatedString("x")).text.text)
        assertNull(null)
        assertFalse(false)
    }

    @Test
    @Config(qualifiers = "fr-w360dp-h740dp")
    fun customSpacing_preservesSelection_wholeDocumentIsOneStep() {
        val holder = RichEditorHolder()
        val (e, _) = show(loaded(), holder)
        select(0, 7)
        openPanel(1)
        compose.onNodeWithTag("rt_line_custom").performScrollTo().performTextInput("1,37")
        tool("rt_line_apply")
        assertEquals(TextRange(0, 7), holder.selection(0))
        assertEquals(1.37f, para(e, 0).fmt.lineSpacing)
        val before = e.state.doc
        tool("rt_line_all")
        tool("rt_line_3.0")
        assertTrue(e.state.doc.paragraphs.all { it.fmt.lineSpacing == 3f })
        tool("rt_undo")
        assertEquals(before, e.state.doc)
        tool("rt_redo")
        assertTrue(e.state.doc.paragraphs.all { it.fmt.lineSpacing == 3f })
    }
}
