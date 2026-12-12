package com.example.reformat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The workspace's editing operations (pure JVM): typing, paragraphs, character and paragraph formatting, undo. */
class RichEditingTest {

    private val bold = CharFormat(bold = true)
    private fun item(vararg paras: RichPara) = DocItem.Text(paras.toList())
    private fun p(vararg runs: RichRun, fmt: ParaFormat = ParaFormat(), origin: Int? = null) = RichPara(runs.toList(), fmt, origin)

    @Test
    fun typing_takesTheFormatBeforeIt_orTheChosenOne_andNeverReordersArabic() {
        val t = item(p(RichRun("Hello ", CharFormat()), RichRun("world", bold), origin = 0))
        val typed = RichEditing.applyText(t, "Hello worlds")
        assertEquals(listOf(RichRun("Hello ", CharFormat()), RichRun("worlds", bold)), typed.paras[0].runs)
        val chosen = RichEditing.applyText(t, "Hello !world", insertion = CharFormat(italic = true))
        assertEquals(RichRun("!", CharFormat(italic = true)), chosen.paras[0].runs[1])
        val ar = item(p(RichRun("طلب رقم 15", CharFormat()), origin = 3))
        val edited = RichEditing.applyText(ar, "طلب رقم 15 بتاريخ 20/10/2026")
        assertEquals("طلب رقم 15 بتاريخ 20/10/2026", edited.paras[0].text)
        assertEquals(3, edited.paras[0].origin)
    }

    @Test
    fun enter_splitsParagraph_listContinues_headingFollowedByNormal_backspaceJoins() {
        val list = ParaFormat(list = ListKind.NUMBER)
        val t = item(p(RichRun("One"), fmt = list, origin = 4))
        val split = RichEditing.applyText(t, "One\nTwo")
        assertEquals(listOf("One", "Two"), split.paras.map { it.text })
        assertEquals(4, split.paras[0].origin)
        assertNull(split.paras[1].origin)
        assertEquals(ListKind.NUMBER, split.paras[1].fmt.list)
        val h = item(p(RichRun("Title"), fmt = ParaFormat(style = ParaStyle.HEADING1, align = ParaAlign.CENTER), origin = 0))
        val after = RichEditing.applyText(h, "Title\nBody")
        assertEquals(ParaStyle.NORMAL, after.paras[1].fmt.style)
        assertEquals(ParaAlign.CENTER, after.paras[1].fmt.align)
        // Enter at the start: the paragraph (and its place in the source file) moves down.
        val down = RichEditing.applyText(t, "\nOne")
        assertNull(down.paras[0].origin)
        assertEquals(4, down.paras[1].origin)
        // Backspace at the start of the second paragraph: one paragraph, the first one's format and source.
        val joined = RichEditing.applyText(split, "OneTwo")
        assertEquals(1, joined.paras.size)
        assertEquals(4, joined.paras[0].origin)
        assertEquals(ListKind.NUMBER, joined.paras[0].fmt.list)
    }

    @Test
    fun formatChars_onlyTheSelection_acrossParagraphs_selectionStateIsMixedAware() {
        val t = item(p(RichRun("abc def")), p(RichRun("ghi")))
        // "def\ngh": the end of the first paragraph and the start of the second.
        val f = RichEditing.formatChars(t, 4, 10) { it.copy(bold = true, font = "Arial") }
        assertEquals(listOf(RichRun("abc "), RichRun("def", CharFormat(bold = true, font = "Arial"))), f.paras[0].runs)
        assertEquals(listOf(RichRun("gh", CharFormat(bold = true, font = "Arial")), RichRun("i")), f.paras[1].runs)
        assertTrue(RichEditing.selection(f, 4, 7).bold)
        val mixed = RichEditing.selection(f, 2, 7)
        assertFalse(mixed.bold)
        assertNull(mixed.font)
        assertEquals("Arial", RichEditing.selection(f, 5, 6).font)
        // Nothing selected: the typing format (the toolbar's pending choice when there is one).
        assertTrue(RichEditing.selection(f, 6, 6).bold)
        assertFalse(RichEditing.selection(f, 6, 6, pending = CharFormat()).bold)
    }

    @Test
    fun formatParas_selectionEndingAtTheNextParagraphStart_doesNotTakeIt() {
        val t = item(p(RichRun("a")), p(RichRun("b")), p(RichRun("c")))
        // "a\n" selected (0..2): only the first paragraph.
        assertEquals(0..0, RichEditing.parasIn(t, 0, 2))
        assertEquals(0..1, RichEditing.parasIn(t, 0, 3))
        val r = RichEditing.formatParas(t, 2, 2) { it.copy(dir = ParaDir.RTL) }
        assertEquals(listOf(ParaDir.AUTO, ParaDir.RTL, ParaDir.AUTO), r.paras.map { it.fmt.dir })
        val cleared = RichEditing.clearFormatting(RichEditing.formatChars(r, 0, 5) { bold }, 0, 5)
        assertTrue(cleared.paras.all { p -> p.runs.all { it.fmt == CharFormat() } })
        assertEquals(ParaDir.RTL, cleared.paras[1].fmt.dir) // direction is not "formatting" to clear
    }

    @Test
    fun alignmentButtons_followTheParagraphDirection() {
        assertEquals(ParaAlign.START, RichEditing.alignFor(visualLeft = true, rtl = false))
        assertEquals(ParaAlign.END, RichEditing.alignFor(visualLeft = true, rtl = true))
        assertEquals(ParaAlign.START, RichEditing.alignFor(visualLeft = false, rtl = true))
        assertTrue(RichPara(listOf(RichRun("مرحبا بكم Hello"))).rtl)
        assertFalse(RichPara(listOf(RichRun("مرحبا بكم Hello")), ParaFormat(dir = ParaDir.LTR)).rtl)
    }

    @Test
    fun insertTableOrBreak_splitsTheText_removeJoinsItBack() {
        val doc = RichDoc(listOf(item(p(RichRun("first"), origin = 0), p(RichRun("second"), origin = 1))))
        val at = "first\nsec".length
        val withTable = RichEditing.insertAt(doc, 0, at, RichEditing.newTable(2, 3, rtl = false))
        assertEquals(3, withTable.items.size)
        assertEquals(listOf("first", "sec"), (withTable.items[0] as DocItem.Text).paras.map { it.text })
        assertEquals(listOf("ond"), (withTable.items[2] as DocItem.Text).paras.map { it.text })
        assertEquals(1, (withTable.items[0] as DocItem.Text).paras[1].origin) // the cut paragraph keeps its source in its first part
        assertNull((withTable.items[2] as DocItem.Text).paras[0].origin)
        assertEquals(2, (withTable.items[1] as DocItem.Table).rows.size)
        val removed = RichEditing.removeItem(withTable, 1)
        assertEquals(1, removed.items.size)
        assertEquals(listOf("first", "sec", "ond"), removed.paragraphs.map { it.text })
    }

    @Test
    fun history_mergesTyping_separatesCommands_redoClearedByANewChange() {
        val h = RichHistory(mergeMs = 1000)
        val d0 = RichDoc(listOf(item(p(RichRun("a")))))
        val d1 = RichDoc(listOf(item(p(RichRun("ab")))))
        val d2 = RichDoc(listOf(item(p(RichRun("abc")))))
        h.record(d0, "t0", 0); h.record(d1, "t0", 300)
        assertEquals(d0, h.undo(d2))
        assertEquals(d2, h.redo(d0))
        h.record(d2, null, 5000)
        assertFalse(h.canRedo)
        assertEquals(d2, h.undo(d1))
    }

    @Test
    fun codec_roundTrip_keepsEveryFormat() {
        val doc = RichDoc(listOf(
            item(p(RichRun("Titre", CharFormat(bold = true, italic = true, underline = true, strike = true, font = "Times New Roman", sizePt = 14.5f, color = 0x0070C0, highlight = 0xFFFF00)),
                fmt = ParaFormat(ParaStyle.TITLE, ParaAlign.CENTER, ParaDir.LTR, ListKind.BULLET, 2, 1.15f, 6, 12), origin = 7)),
            DocItem.Table(listOf(listOf("الاسم", "Nom")), block = 0, rtl = true, editable = false),
            DocItem.Break(BreakKind.PAGE, origin = 9),
            item(RichPara(listOf(RichRun("طلب")), ParaFormat(dir = ParaDir.RTL), block = 3, uncertain = true))
        ))
        assertEquals(doc, RichText.decode(RichText.encode(doc)))
        val state = ReformatState(source = WorkSource("a.docx", SourceKind.DOCX, 1, false, "sha", "/w/a.docx"), doc = doc, baseDoc = doc, templateId = "tpl")
        val (back, _) = ReformatCore.decode(ReformatCore.encode(state))!!
        assertEquals(doc, back.doc)
        assertEquals("tpl", back.templateId)
    }

    @Test
    fun customSpacing_localizedAndBounded() {
        listOf("1.37", "1,37", "١٫٣٧").forEach { assertEquals(1.37f, RichEditing.parseLine(it)) }
        listOf("", "0", "-1", "0.49", "10.1", "NaN", "Infinity", "1e2", "1.123").forEach {
            assertNull(RichEditing.parseLine(it))
        }
    }

    @Test
    fun spacing_scopeHistoryAndTemplatePrecedence() {
        val imported = ParaFormat(lineSpacing = 1.15f, importedLine = true, beforePt = 6, afterPt = 8)
        val first = p(RichRun("طلب A", bold), fmt = imported)
        val t = item(first, RichText.para("Français"), RichText.para("English"))
        val end = RichEditing.starts(t)[2]
        assertTrue(RichEditing.selection(t, end, 0).mixedLine)
        val changed = RichEditing.formatParas(t, end, 0) { it.copy(lineSpacing = 2f, importedLine = false) }
        assertFalse(RichEditing.selection(changed, 0, end).mixedLine)
        assertTrue(changed.paras.last() === t.paras.last())
        assertEquals(first.copy(fmt = imported.copy(lineSpacing = 2f, importedLine = false)), changed.paras.first())
        val table = DocItem.Table(listOf(listOf("A")))
        val doc = RichDoc(listOf(changed, table, item(first)))
        val template = RichEditing.lineSpacing(doc, 3f, defaultsOnly = true)
        assertEquals(listOf(2f, 2f, 3f, 3f), template.paragraphs.map { it.fmt.lineSpacing })
        val history = RichHistory()
        history.record(doc, null, 1)
        val all = RichEditing.lineSpacing(doc, 1.37f)
        assertTrue(all.paragraphs.all { it.fmt.lineSpacing == 1.37f })
        assertTrue(all.items[1] === table)
        assertEquals(doc, history.undo(all))
        assertEquals(all, history.redo(doc))
        assertEquals(doc, RichText.decode(RichText.encode(doc)))
    }

    @Test
    fun everyPresetAndCustom_roundTripsInWordWithoutChangingParagraphGaps() {
        assertEquals(listOf(1f, 1.15f, 1.5f, 2f, 2.5f, 3f), RichEditing.linePresets)
        val source = java.io.File.createTempFile("source", ".docx")
        val out = java.io.File.createTempFile("result", ".docx")
        try {
            java.util.zip.ZipOutputStream(source.outputStream()).use {
                it.putNextEntry(java.util.zip.ZipEntry("word/document.xml"))
                it.write("""<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:body><w:p><w:pPr><w:spacing w:before="120" w:after="80"/></w:pPr><w:r><w:t>Test</w:t></w:r></w:p></w:body></w:document>""".toByteArray())
            }
            val base = RichDocx.read(source)
            for (value in RichEditing.linePresets + 1.37f) {
                RichDocx.writeKeepSource(source, out, base, RichEditing.lineSpacing(base.doc, value))
                val xml = java.util.zip.ZipFile(out).use { it.getInputStream(it.getEntry("word/document.xml")).reader().readText() }
                assertTrue(xml.contains("w:lineRule=\"auto\""))
                assertTrue(xml.contains("w:line=\"${Math.round(value * 240)}\""))
                val fmt = RichDocx.read(out).doc.paragraphs.single().fmt
                assertEquals(value, fmt.lineSpacing)
                assertEquals(6, fmt.beforePt)
                assertEquals(4, fmt.afterPt)
            }
        } finally {
            source.delete()
            out.delete()
        }
    }
}
