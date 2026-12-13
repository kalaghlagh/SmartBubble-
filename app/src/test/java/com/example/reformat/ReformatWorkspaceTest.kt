package com.example.reformat

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.agent.OfficeFilesTest
import com.example.agent.files.OoxmlReader
import com.example.agent.thesis.SourceExtractor
import com.example.data.db.SmartBubbleDatabase
import com.example.data.model.DocumentEntity
import com.example.data.model.TemplateEntity
import com.example.extraction.ExtractedBlock
import com.example.extraction.ExtractedDocument
import com.example.extraction.ExtractedPage
import com.example.extraction.PageSource
import com.example.extraction.PdfTextExtraction
import com.example.extraction.RegionMeta
import com.example.extraction.Script
import com.example.library.LibraryTemplateRepository
import com.example.template.domain.TemplateProfile
import com.example.template.pdf.PdfDocumentReader
import com.example.template.pdf.TestPdf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipFile
import javax.xml.parsers.DocumentBuilderFactory
import javax.xml.transform.OutputKeys
import javax.xml.transform.TransformerFactory
import javax.xml.transform.dom.DOMSource
import javax.xml.transform.stream.StreamResult

/**
 * The Reformatting workspace on real files, a real Room database and the app's engines: golden
 * Word documents (Arabic, French, English, mixed text with Latin dates and references, runs with
 * different formatting, a table, header, footer, an image part, page setup), a text PDF, a photo
 * (OCR stand-in: PaddleOCR runs on devices only), Library templates, errors and recovery.
 * Untouched parts and paragraphs are compared with the original package.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ReformatWorkspaceTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var db: SmartBubbleDatabase
    private lateinit var scope: CoroutineScope
    private lateinit var workDir: File
    private lateinit var libraryDir: File
    private var ocrPages: List<ExtractedPage> = emptyList()

    private val extract: SourceExtractor = { file, isPdf, pages ->
        if (isPdf) {
            val read = PdfTextExtraction.readPages(PdfDocumentReader.open(file))
            ExtractedDocument(read.filter { pages == null || it.first in pages }.mapIndexedNotNull { i, (p, page) -> page?.copy(index = i, sourcePage = p) })
        } else ExtractedDocument(ocrPages) // the OCR engine's result for a photo (PaddleOCR runs on devices)
    }

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(context, SmartBubbleDatabase::class.java).allowMainThreadQueries().build()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        workDir = tmp.newFolder("reformat")
        libraryDir = tmp.newFolder("generated_docs")
    }

    @After
    fun tearDown() { scope.cancel(); db.close() }

    private fun controller() = ReformatController(scope, db, LibraryTemplateRepository(db.templateDao()), workDir, libraryDir, extract, { "$it (reformatted)" })

    private fun ReformatController.awaitIdle() = runBlocking {
        withTimeout(30_000) { while (state.value.busy) delay(10) }
    }

    // ------------------------------------------------------------------ golden documents

    private val ar1 = "طلب ترخيص رقم REF-2026-015 بتاريخ 15/10/2026"
    private val frRuns = listOf("Le rapport est " to false, "validé" to true, " par la direction." to false)
    private val en1 = "The annual budget was approved."

    private fun run(text: String, bold: Boolean = false, rtl: Boolean = false) =
        "<w:r><w:rPr>${if (bold) "<w:b/>" else ""}${if (rtl) "<w:rtl/>" else ""}</w:rPr><w:t xml:space=\"preserve\">$text</w:t></w:r>"

    private fun goldenDocx(): ByteArray {
        val f = File(tmp.root, "golden_${System.nanoTime()}.docx")
        val body = OfficeFilesTest.p("Rapport annuel", "Heading1") +
            "<w:p><w:pPr><w:bidi/><w:jc w:val=\"right\"/></w:pPr>${run(ar1, rtl = true)}</w:p>" +
            "<w:p>" + frRuns.joinToString("") { (t, b) -> run(t, bold = b) } + "</w:p>" +
            "<w:p><w:pPr><w:jc w:val=\"center\"/></w:pPr>${run(en1)}</w:p>" +
            "<w:tbl><w:tr><w:tc><w:p>${run("Région")}</w:p></w:tc><w:tc><w:p>${run("Ventes")}</w:p></w:tc></w:tr>" +
            "<w:tr><w:tc><w:p>${run("الشمال", rtl = true)}</w:p></w:tc><w:tc><w:p>${run("120")}</w:p></w:tc></w:tr></w:tbl>" +
            "<w:p>${run("Signature")}</w:p>" +
            "<w:sectPr><w:headerReference w:type=\"default\" r:id=\"rId9\" xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\"/>" +
            "<w:pgSz w:w=\"16838\" w:h=\"11906\" w:orient=\"landscape\"/><w:pgMar w:top=\"720\" w:right=\"900\" w:bottom=\"720\" w:left=\"900\"/></w:sectPr>"
        OfficeFilesTest.docx(f, body, mapOf(
            "word/header1.xml" to "<w:hdr xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:p><w:r><w:t>ACME — En-tête</w:t></w:r></w:p></w:hdr>",
            "word/footer1.xml" to "<w:ftr xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:p><w:r><w:t>Page</w:t></w:r></w:p></w:ftr>",
            "word/media/logo.png" to "PNG-LOGO-BYTES",
            "word/_rels/document.xml.rels" to "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\"/>"
        ))
        return f.readBytes()
    }

    private fun paragraphsXml(bytes: ByteArray): List<String> {
        val doc = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder().parse(bytes.inputStream())
        val ps = doc.getElementsByTagNameNS("http://schemas.openxmlformats.org/wordprocessingml/2006/main", "p")
        val t = TransformerFactory.newInstance().newTransformer().apply { setOutputProperty(OutputKeys.OMIT_XML_DECLARATION, "yes") }
        return (0 until ps.length).map { i -> ByteArrayOutputStream().also { t.transform(DOMSource(ps.item(i)), StreamResult(it)) }.toString("UTF-8") }
    }

    private fun entries(f: File) = ZipFile(f).use { z -> z.entries().toList().associate { it.name to z.getInputStream(it).readBytes() } }

    private fun ReformatController.importBytes(name: String, bytes: ByteArray) { importFile(name) { bytes.inputStream() }; awaitIdle() }

    /** A paragraph of the workspace document: its text item, its index in the item, the paragraph. */
    private data class At(val item: Int, val index: Int, val para: RichPara) {
        val text: String get() = para.text
        val origin: Int get() = para.origin!!
    }

    private fun paraWith(c: ReformatController, text: String): At {
        c.state.value.doc.items.forEachIndexed { i, it ->
            (it as? DocItem.Text)?.paras?.forEachIndexed { k, p -> if (p.text.contains(text)) return At(i, k, p) }
        }
        throw AssertionError("no paragraph with $text")
    }

    private fun ReformatController.setText(at: At, text: String) = editParagraph(at.item, at.index, text)

    /** Offset of the paragraph's first character in its text item. */
    private fun ReformatController.startOf(at: At): Int = RichEditing.starts(state.value.doc.items[at.item] as DocItem.Text)[at.index]

    // ------------------------------------------------------------------ DOCX, Keep Source Formatting

    @Test
    fun docx_keepSource_changeAcrossRuns_onlyThatParagraphChanges_everyOtherPartIdentical() {
        val bytes = goldenDocx()
        val c = controller()
        c.importBytes("Rapport.docx", bytes)
        val s = c.state.value
        assertNull(s.error)
        assertEquals(SourceKind.DOCX, s.source!!.kind)
        assertTrue(s.doc.tables.isNotEmpty())
        // The change spans the plain run and the bold run.
        val fr = paraWith(c, "rapport est")
        c.setText(fr, "Le document est approuvé par la direction.")
        assertTrue(c.state.value.hasEdits)
        c.create(ExportFormat.DOCX); c.awaitIdle()
        val p = c.state.value.preview!!
        assertTrue("${p.issues} ${p.notes}", p.valid)
        val out = File(p.path)
        // Every part but the body is byte for byte the source's (header, footer, image, styles, relationships).
        val before = entries(File(c.state.value.source!!.path))
        val after = entries(out)
        assertEquals(before.keys, after.keys)
        for (name in before.keys - "word/document.xml") assertArrayEquals(name, before.getValue(name), after.getValue(name))
        // In the body only the edited paragraph differs; its text is exactly the new text.
        val pb = paragraphsXml(before.getValue("word/document.xml"))
        val pa = paragraphsXml(after.getValue("word/document.xml"))
        assertEquals(pb.size, pa.size)
        val changed = pb.indices.filter { pb[it] != pa[it] }
        assertEquals(1, changed.size)
        assertEquals("Le document est approuvé par la direction.", OoxmlReader.read(out).paragraphs.toMap().getValue(fr.origin))
        // Page setup (landscape, margins) and the header reference are the source's.
        val xml = String(after.getValue("word/document.xml"))
        assertTrue(xml.contains("w:orient=\"landscape\"") && xml.contains("rId9"))
        // The source copy is unchanged.
        assertArrayEquals(bytes, File(c.state.value.source!!.path).readBytes())
    }

    @Test
    fun arabic_mixedLatinDateEdit_exactUnicode_directionKept_andLatinParagraphTurnedArabicBecomesRtl() {
        val c = controller()
        c.importBytes("طلب.docx", goldenDocx())
        val ar = paraWith(c, "طلب ترخيص")
        c.setText(ar, ar.text.replace("15/10/2026", "20/10/2026"))
        val en = paraWith(c, "annual budget")
        c.setText(en, "تمت المصادقة على الميزانية السنوية.")
        c.create(ExportFormat.DOCX); c.awaitIdle()
        val p = c.state.value.preview!!
        assertTrue("${p.issues} ${p.notes}", p.valid)
        val out = File(p.path)
        val paragraphs = OoxmlReader.read(out).paragraphs.toMap()
        // Exact code points, never reversed or reordered.
        assertEquals("طلب ترخيص رقم REF-2026-015 بتاريخ 20/10/2026", paragraphs.getValue(ar.origin))
        assertEquals("تمت المصادقة على الميزانية السنوية.", paragraphs.getValue(en.origin))
        assertFalse(p.text.any { ReformatCore.isPresentationForm(it) })
        val xml = paragraphsXml(entries(out).getValue("word/document.xml"))
        val enXml = xml.first { it.contains("الميزانية") }
        assertTrue(enXml, enXml.contains("bidi") && enXml.contains("rtl"))
        assertTrue(enXml, enXml.contains("w:jc w:val=\"center\"")) // its own alignment is kept
        val arXml = xml.first { it.contains("REF-2026-015") }
        assertTrue(arXml, arXml.contains("bidi") && arXml.contains("rtl"))
        assertEquals(0, RtlCheck.wrongParagraphs(out))
    }

    @Test
    fun docxTables_readOnlyWithSource_resetDropsEdits_andSaveToLibraryOnce() = runBlocking {
        val c = controller()
        c.importBytes("Rapport.docx", goldenDocx())
        val en = paraWith(c, "annual budget")
        c.setText(en, "The annual budget was approved in June.")
        c.resetEdits()
        assertFalse(c.state.value.hasEdits)
        c.setText(en, "The annual budget was approved in June.")
        c.create(ExportFormat.DOCX); c.awaitIdle()
        assertTrue(c.state.value.preview!!.valid)
        c.saveToLibrary(); c.awaitIdle()
        val id = c.state.value.preview!!.savedDocumentId!!
        c.saveToLibrary(); c.awaitIdle()
        val docs = db.documentDao().getAllDocuments().first()
        assertEquals(1, docs.size)
        assertEquals(id, docs.single().id)
        assertEquals("Rapport (reformatted).docx", docs.single().title)
        assertTrue(File(docs.single().filePath).canonicalPath.startsWith(libraryDir.canonicalPath))
        // Nothing of the source was added to the Library or to the templates.
        assertEquals(0, db.templateDao().getAllTemplates().first().size)
    }

    // ------------------------------------------------------------------ templates from the Library

    private fun templateDocx(): File {
        val f = File(tmp.root, "official_${System.nanoTime()}.docx")
        OfficeFilesTest.docx(f, OfficeFilesTest.p("Sample", "Heading1") +
            "<w:sectPr><w:pgSz w:w=\"11906\" w:h=\"16838\"/><w:pgMar w:top=\"1440\" w:right=\"1134\" w:bottom=\"1440\" w:left=\"1134\"/></w:sectPr>",
            mapOf("word/header1.xml" to "<w:hdr xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:p><w:r><w:t>MINISTRY HEADER</w:t></w:r></w:p></w:hdr>"))
        return f
    }

    @Test
    fun libraryTemplate_contentGoesIntoACopyOfTheTemplate_itsPartsAndPageSetupKept() = runBlocking {
        val tf = templateDocx()
        val templateBytes = tf.readBytes()
        val template = TemplateEntity("tpl-1", "Official Letter", "DOCX", tf.path, TemplateProfile.defaultProfile().toJson())
        db.templateDao().insertTemplate(template)
        val c = controller()
        c.importBytes("Rapport.docx", goldenDocx())
        c.setFormatting(template.id)
        c.create(ExportFormat.DOCX); c.awaitIdle()
        val p = c.state.value.preview!!
        assertTrue("${p.issues} ${p.notes}", p.valid)
        assertEquals("Official Letter", p.templateName)
        assertTrue(p.notes.contains("template_applied"))
        val out = entries(File(p.path))
        val tpl = entries(tf)
        // The template's own parts come with it; its page setup is the document's.
        assertArrayEquals(tpl.getValue("word/header1.xml"), out.getValue("word/header1.xml"))
        assertArrayEquals(tpl.getValue("word/styles.xml"), out.getValue("word/styles.xml"))
        val xml = String(out.getValue("word/document.xml"))
        assertTrue(xml.contains("w:left=\"1134\""))
        // All the content is there, once, with the Arabic paragraph right to left.
        val text = OoxmlReader.read(File(p.path)).toText()
        assertEquals(1, Regex(Regex.escape("REF-2026-015")).findAll(text).count())
        assertTrue(text.contains("validé") && text.contains(en1))
        assertEquals(0, RtlCheck.wrongParagraphs(File(p.path)))
        // The template file itself is unchanged.
        assertArrayEquals(templateBytes, tf.readBytes())
    }

    @Test
    fun deletedTemplate_backToSourceFormatting_withAMessage() = runBlocking {
        val tf = templateDocx()
        db.templateDao().insertTemplate(TemplateEntity("tpl-2", "Report", "DOCX", tf.path, TemplateProfile.defaultProfile().toJson()))
        val c = controller()
        c.importBytes("Rapport.docx", goldenDocx())
        c.setFormatting("tpl-2")
        tf.delete()
        c.create(ExportFormat.DOCX); c.awaitIdle()
        assertEquals("template_missing", c.state.value.error)
        assertNull(c.state.value.templateId)
        assertNull(c.state.value.preview)
    }

    // ------------------------------------------------------------------ PDF and image

    @Test
    fun textPdf_import_edit_rebuiltWord_notedAsReconstructed() {
        val pdf = TestPdf()
        fun t(y: Int, s: String) = "BT /F1 12 Tf 0 0 0 rg 72 $y Td ${TestPdf.lit(s)} Tj ET\n"
        pdf.page(t(760, "Annual report") + t(720, "Sales grew by ten percent this year.") + t(680, "Signed in Paris on 12/05/2026."))
        val c = controller()
        c.importBytes("report.pdf", pdf.build())
        assertNull(c.state.value.error)
        assertEquals(SourceKind.PDF, c.state.value.source!!.kind)
        val b = paraWith(c, "12/05/2026")
        c.setText(b, b.text.replace("12/05/2026", "20/05/2026"))
        c.create(ExportFormat.DOCX); c.awaitIdle()
        val p = c.state.value.preview!!
        assertTrue("${p.issues} ${p.notes}", p.valid)
        assertTrue(p.notes.contains("reconstructed"))
        assertTrue(p.text.contains("20/05/2026") && p.text.contains("Sales grew"))
    }

    @Test
    fun image_ocrResult_uncertainReadingsMarked_editedThenCreated() {
        ocrPages = listOf(ExtractedPage(0, PageSource.IMAGE_OCR, listOf(
            ExtractedBlock.Paragraph("الموضوع: طلب عطلة", true),
            ExtractedBlock.Paragraph("Date : 3O/10/2026", false, region = RegionMeta("r", null, Script.LATIN, 0.4f, needsReview = true))
        ), confidence = 0.6f))
        val c = controller()
        c.importFile("photo.png") { ByteArray(64).also { b -> byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A).copyInto(b) }.inputStream() }
        c.awaitIdle()
        // Insert File accepts documents only; a photo goes through Image.
        assertEquals("unsupported_format", c.state.value.error)
        c.clearError()
        c.importImage("photo.png") { ByteArray(64).also { b -> byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A).copyInto(b) }.inputStream() }
        c.awaitIdle()
        assertNull(c.state.value.error)
        assertEquals(SourceKind.IMAGE, c.state.value.source!!.kind)
        assertEquals(1, c.state.value.uncertainBlocks)
        val d = paraWith(c, "3O/10")
        c.setText(d, "Date : 30/10/2026")
        assertEquals(0, c.state.value.uncertainBlocks)
        c.create(ExportFormat.DOCX); c.awaitIdle()
        val p = c.state.value.preview!!
        assertTrue("${p.issues} ${p.notes}", p.valid)
        assertTrue(p.text.contains("30/10/2026") && p.text.contains("طلب عطلة"))
        assertEquals(0, RtlCheck.wrongParagraphs(File(p.path)))
    }

    @Test
    fun pdfExport_opensWithPages() {
        val c = controller()
        c.importBytes("Rapport.docx", goldenDocx())
        c.create(ExportFormat.PDF); c.awaitIdle()
        val p = c.state.value.preview
        if (p == null || p.issues.contains("output_unreadable") || p.issues.contains("output_missing")) {
            Assume.assumeTrue("PDF drawing is not available in this test runtime (${c.state.value.error})", false)
        }
        assertTrue("${p!!.issues} ${p.notes}", p.valid)
        assertTrue(PdfDocumentReader.open(File(p.path)).pages().isNotEmpty())
    }

    // ------------------------------------------------------------------ errors and recovery

    @Test
    fun errors_unavailableEmptyUnsupported_sourceChanged() {
        val c = controller()
        c.importFile("gone.docx") { null }; c.awaitIdle()
        assertEquals("source_unavailable", c.state.value.error)
        c.importFile("revoked.docx") { throw SecurityException("permission revoked") }; c.awaitIdle()
        assertEquals("source_unavailable", c.state.value.error)
        c.importFile("empty.docx") { ByteArray(0).inputStream() }; c.awaitIdle()
        assertEquals("document_empty", c.state.value.error)
        c.importFile("notes.txt") { "plain text".byteInputStream() }; c.awaitIdle()
        assertEquals("unsupported_format", c.state.value.error)
        assertNull(c.state.value.source)
        assertTrue(File(workDir, "source").listFiles().orEmpty().isEmpty())
        c.importBytes("Rapport.docx", goldenDocx())
        File(c.state.value.source!!.path).appendBytes(byteArrayOf(1))
        c.create(ExportFormat.DOCX); c.awaitIdle()
        assertEquals("source_changed", c.state.value.error)
    }

    @Test
    fun restart_restoresSourceEditsAndFormatting() = runBlocking {
        val c = controller()
        c.importBytes("Rapport.docx", goldenDocx())
        val en = paraWith(c, "annual budget")
        c.setText(en, "Edited after import.")
        // Formatting is part of the workspace: it survives the restart too.
        val at = c.startOf(en)
        c.formatChars(en.item, at, at + "Edited".length) { it.copy(bold = true, color = 0xC00000) }
        c.formatParas(en.item, at, at) { it.copy(style = ParaStyle.HEADING2, lineSpacing = 1.37f) }
        c.setFormatting("tpl-x")
        val expected = c.state.value.doc
        // "Edited" is now its own (bold) run: the file holds "Edited" and " after import." apart.
        withTimeout(10_000) {
            while (File(workDir, "workspace.json").readTextOrEmpty().let { j -> !j.contains("after import.") || !j.contains("tpl-x") || !j.contains("HEADING2") }) delay(10)
        }
        val again = controller()
        again.restore()
        val s = again.state.value
        assertNotNull(s.source)
        assertEquals(expected, s.doc)
        assertTrue(s.hasEdits)
        val restored = paraWith(again, "Edited after import.").para
        assertEquals(ParaStyle.HEADING2, restored.fmt.style)
        assertEquals(1.37f, restored.fmt.lineSpacing)
        assertEquals(CharFormat(bold = true, color = 0xC00000), restored.runs.first().fmt)
        assertEquals("tpl-x", s.templateId)
        // Removing the source clears the workspace and its private copy.
        again.removeSource()
        withTimeout(10_000) { while (File(workDir, "workspace.json").exists()) delay(10) }
        assertNull(again.state.value.source)
    }

    private fun File.readTextOrEmpty() = runCatching { readText() }.getOrDefault("")

    @Test
    fun minimalReplacement_keepsCommonStartAndEnd_neverSplitsSurrogates() {
        val r = ReformatCore.minimalReplacement(3, "Le rapport est validé.", "Le rapport est approuvé.")!!
        assertEquals(3, r.index)
        // The common end ("é.") stays in its run: only the changed middle is replaced.
        assertEquals("valid", r.oldText)
        assertEquals("approuv", r.newText)
        assertEquals("Le rapport est approuvé.", "Le rapport est validé.".replaceFirst(r.oldText, r.newText))
        val ins = ReformatCore.minimalReplacement(0, "AB", "AxB")!!
        assertEquals("A" to "Ax", ins.oldText to ins.newText)
        val again = ReformatCore.minimalReplacement(0, "x 15 y 15", "x 15 y 16")!!
        assertEquals(1, again.occurrence)
        assertNull(ReformatCore.minimalReplacement(0, "same", "same"))
        val emoji = ReformatCore.minimalReplacement(0, "a😀b", "a😁b")!!
        assertEquals("😀", emoji.oldText)
    }

    @Test
    fun libraryTemplates_onlyTemplateRecords_notOrdinaryDocuments() = runBlocking {
        val tf = templateDocx()
        db.templateDao().insertTemplate(TemplateEntity("tpl-3", "Business Report", "DOCX", tf.path, TemplateProfile.defaultProfile().toJson()))
        db.documentDao().insertDocument(DocumentEntity("doc-1", "Invoice.docx", "DOCX", tf.path, 1, 0, 0, providerUsed = "Import"))
        val repo = LibraryTemplateRepository(db.templateDao())
        assertEquals(listOf("tpl-3"), repo.observe().first().map { it.id })
        assertEquals(listOf(true), repo.refs(repo.observe().first()).map { it.available })
        assertNotNull(repo.resolve("tpl-3"))
        assertNull(repo.resolve("doc-1"))
        db.templateDao().getTemplateById("tpl-3")?.let { db.templateDao().deleteTemplate(it) }
        assertNull(repo.resolve("tpl-3"))
    }

    // ------------------------------------------------------------------ rich text formatting survives export

    private val rich = CharFormat(bold = true, italic = true, underline = true, strike = true, font = "Times New Roman", sizePt = 14f, color = 0x0070C0, highlight = 0xFFFF00)

    /** Formats a word, a paragraph, adds a numbered list continued on a new line; returns the paragraphs touched. */
    private fun formatGolden(c: ReformatController): Triple<At, At, At> {
        val fr = paraWith(c, "rapport est")
        val frStart = c.startOf(fr)
        c.formatChars(fr.item, frStart + 3, frStart + 10, { rich }) // "rapport"
        val sig = paraWith(c, "Signature")
        val sigStart = c.startOf(sig)
        c.formatParas(sig.item, sigStart, sigStart) { it.copy(style = ParaStyle.HEADING2, lineSpacing = 1.5f, beforePt = 12, afterPt = 6, align = ParaAlign.END) }
        val en = paraWith(c, "annual budget")
        val enStart = c.startOf(en)
        c.formatParas(en.item, enStart, enStart) { it.copy(list = ListKind.NUMBER, align = ParaAlign.JUSTIFY) }
        // Enter at the end of the paragraph and a second item typed (it continues the list).
        val item = c.state.value.doc.items[en.item] as DocItem.Text
        val text = RichEditing.text(item)
        val end = enStart + en.text.length
        c.editText(en.item, text.substring(0, end) + "\nSecond point." + text.substring(end), null)
        return Triple(fr, sig, en)
    }

    @Test
    fun keepSource_richFormatting_writtenAsWordProperties_untouchedParagraphsIdentical() {
        val bytes = goldenDocx()
        val c = controller()
        c.importBytes("Rapport.docx", bytes)
        formatGolden(c)
        c.create(ExportFormat.DOCX); c.awaitIdle()
        val p = c.state.value.preview!!
        // Valid means read back paragraph by paragraph: same text AND same formatting as the workspace.
        assertTrue("${p.issues} ${p.notes}", p.valid)
        val out = File(p.path)
        val back = RichDocx.read(out).doc
        val frBack = back.paragraphs.first { it.text.contains("rapport est") }
        assertEquals(rich, frBack.runs.first { it.text == "rapport" }.fmt)
        assertEquals(CharFormat(), frBack.runs.first().fmt) // "Le " stays plain
        val sigBack = back.paragraphs.first { it.text == "Signature" }
        assertEquals(ParaStyle.HEADING2, sigBack.fmt.style)
        assertEquals(1.5f, sigBack.fmt.lineSpacing)
        assertEquals(12, sigBack.fmt.beforePt); assertEquals(6, sigBack.fmt.afterPt)
        assertEquals(ParaAlign.END, sigBack.fmt.align)
        val list = back.paragraphs.filter { it.fmt.list == ListKind.NUMBER }.map { it.text }
        assertEquals(listOf("The annual budget was approved.", "Second point."), list)
        val e = entries(out)
        val xml = String(e.getValue("word/document.xml"))
        assertTrue(xml.contains("w:numPr"))
        assertTrue(String(e.getValue("word/numbering.xml")).contains("decimal"))
        assertTrue(String(e.getValue("[Content_Types].xml")).contains("numbering+xml"))
        assertTrue(String(e.getValue("word/_rels/document.xml.rels")).contains("numbering.xml"))
        // Heading 2 was not in the file: Word's built-in style was added (not bigger text only).
        assertTrue(String(e.getValue("word/styles.xml")).contains("heading 2"))
        val frXml = paragraphsXml(e.getValue("word/document.xml")).first { it.contains("rapport") }
        listOf("<w:b/>", "<w:i/>", "<w:u w:val=\"single\"/>", "<w:strike/>", "w:ascii=\"Times New Roman\"", "<w:sz w:val=\"28\"/>", "<w:color w:val=\"0070C0\"/>", "<w:highlight w:val=\"yellow\"/>")
            .forEach { assertTrue("$it in $frXml", frXml.contains(it)) }
        // Untouched: the header, footer, image, and the paragraphs the user did not change.
        val before = entries(File(c.state.value.source!!.path))
        for (name in listOf("word/header1.xml", "word/footer1.xml", "word/media/logo.png")) assertArrayEquals(name, before.getValue(name), e.getValue(name))
        val pb = paragraphsXml(before.getValue("word/document.xml"))
        val pa = paragraphsXml(e.getValue("word/document.xml"))
        for (keep in listOf("Rapport annuel", "REF-2026-015", "Région", "120")) assertTrue(keep, pb.first { it.contains(keep) } in pa)
        assertEquals(0, RtlCheck.wrongParagraphs(out))
    }

    @Test
    fun libraryTemplate_richFormatting_keptInTheTemplateCopy() = runBlocking {
        val tf = templateDocx()
        db.templateDao().insertTemplate(TemplateEntity("tpl-r", "Report", "DOCX", tf.path, TemplateProfile.defaultProfile().copy(lineSpacing = 2.5f).toJson()))
        val c = controller()
        c.importBytes("Rapport.docx", goldenDocx())
        formatGolden(c)
        val formatted = c.state.value.doc
        c.setFormatting("tpl-r")
        // Choosing a template keeps the text and its formatting.
        assertEquals(formatted, c.state.value.doc)
        c.create(ExportFormat.DOCX); c.awaitIdle()
        val p = c.state.value.preview!!
        assertTrue("${p.issues} ${p.notes}", p.valid)
        val back = RichDocx.read(File(p.path)).doc
        assertEquals(rich, back.paragraphs.first { it.text.contains("rapport est") }.runs.first { it.text == "rapport" }.fmt)
        assertEquals(2.5f, back.paragraphs.first { it.text == "Rapport annuel" }.fmt.lineSpacing)
        assertEquals(1.5f, back.paragraphs.first { it.text == "Signature" }.fmt.lineSpacing)
        assertEquals(ParaStyle.HEADING1, back.paragraphs.first { it.text == "Rapport annuel" }.fmt.style)
        assertEquals(ParaStyle.HEADING2, back.paragraphs.first { it.text == "Signature" }.fmt.style)
        // The template's own Heading 1 style is used (found by name), Heading 2 is added.
        val xml = String(entries(File(p.path)).getValue("word/document.xml"))
        assertTrue(xml.contains("w:pStyle w:val=\"Heading1\"") && xml.contains("w:left=\"1134\""))
        assertEquals(0, RtlCheck.wrongParagraphs(File(p.path)))
    }

    @Test
    fun mixedArabicFrenchEnglish_directionsTablesAndBreaks_fromAPhoto() {
        ocrPages = listOf(ExtractedPage(0, PageSource.IMAGE_OCR, listOf(
            ExtractedBlock.Paragraph("طلب منحة دراسية رقم 2026/45 بتاريخ 03/11/2026", true),
            ExtractedBlock.Paragraph("Objet : demande de bourse – voir l’annexe A", false),
            ExtractedBlock.Paragraph("للتواصل: contact@univ.example", true),
            ExtractedBlock.Paragraph("Signed by the dean.", false)
        ), confidence = 0.9f))
        val c = controller()
        c.importImage("scan.png") { ByteArray(64).also { b -> byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A).copyInto(b) }.inputStream() }
        c.awaitIdle()
        assertNull(c.state.value.error)
        val ar = paraWith(c, "طلب منحة")
        assertTrue(ar.para.rtl)
        assertFalse(paraWith(c, "Objet").para.rtl)
        // Arabic selection made bold; the French paragraph centered; the mixed Arabic/email paragraph forced left to right.
        val arStart = c.startOf(ar)
        c.formatChars(ar.item, arStart, arStart + 3) { it.copy(bold = true) }
        val fr = paraWith(c, "Objet")
        c.formatParas(fr.item, c.startOf(fr), c.startOf(fr)) { it.copy(align = ParaAlign.CENTER) }
        val mixed = paraWith(c, "contact@")
        c.formatParas(mixed.item, c.startOf(mixed), c.startOf(mixed)) { it.copy(dir = ParaDir.LTR) }
        // A table after the Arabic paragraph, its cells in Arabic and Latin, and a page break before the signature.
        val afterAr = c.startOf(paraWith(c, "طلب منحة")) + ar.text.length
        c.insertTable(ar.item, afterAr, 2, 2)
        val tableIndex = c.state.value.doc.items.indexOfFirst { it is DocItem.Table }
        c.editCell(tableIndex, 0, 0, "الاسم"); c.editCell(tableIndex, 0, 1, "Nom")
        c.editCell(tableIndex, 1, 0, "سارة"); c.editCell(tableIndex, 1, 1, "Sarah")
        val sig = paraWith(c, "Signed by")
        c.insertBreak(sig.item, c.startOf(sig), BreakKind.PAGE)
        c.create(ExportFormat.DOCX); c.awaitIdle()
        val p = c.state.value.preview!!
        assertTrue("${p.issues} ${p.notes}", p.valid)
        val out = File(p.path)
        val back = RichDocx.read(out).doc
        assertEquals("طلب منحة دراسية رقم 2026/45 بتاريخ 03/11/2026", back.paragraphs.first { it.text.startsWith("طلب") }.text)
        assertTrue(back.paragraphs.first { it.text.startsWith("طلب") }.runs.first().fmt.bold)
        assertEquals(ParaDir.LTR, back.paragraphs.first { it.text.contains("contact@") }.fmt.dir)
        assertEquals(listOf(listOf("الاسم", "Nom"), listOf("سارة", "Sarah")), back.tables.single().rows)
        val xml = String(entries(out).getValue("word/document.xml"))
        assertTrue(xml.contains("w:bidiVisual"))       // an Arabic table reads from the right
        assertTrue(xml.contains("w:type=\"page\""))    // the page break
        assertTrue(xml.contains("<w:bidi w:val=\"0\"/>")) // the mixed paragraph kept left to right on purpose
        assertFalse(p.text.any { ReformatCore.isPresentationForm(it) })
        assertEquals(0, RtlCheck.wrongParagraphs(out))
    }

    @Test
    fun undoRedo_formatting_typingMerged_unsavedStateFollows() {
        val c = controller()
        c.importBytes("Rapport.docx", goldenDocx())
        assertFalse(c.state.value.canUndo)
        val en = paraWith(c, "annual budget")
        val at = c.startOf(en)
        c.formatChars(en.item, at, at + 3) { it.copy(bold = true) }
        assertTrue(c.state.value.hasEdits && c.state.value.canUndo)
        val text = RichEditing.text(c.state.value.doc.items[en.item] as DocItem.Text)
        // Three keystrokes: one undo step.
        c.editText(en.item, text + "a", null); c.editText(en.item, text + "ab", null); c.editText(en.item, text + "abc", null)
        c.undo()
        assertEquals(text, RichEditing.text(c.state.value.doc.items[en.item] as DocItem.Text))
        assertTrue(paraWith(c, "annual budget").para.runs.first().fmt.bold)
        c.undo()
        assertFalse(paraWith(c, "annual budget").para.runs.first().fmt.bold)
        assertFalse(c.state.value.hasEdits)
        c.redo()
        assertTrue(paraWith(c, "annual budget").para.runs.first().fmt.bold)
        assertTrue(c.state.value.canRedo)
        // Reset is undoable too.
        c.resetEdits()
        assertFalse(c.state.value.hasEdits)
        c.undo()
        assertTrue(c.state.value.hasEdits)
    }

    @Test
    fun pdfExport_withFormatting_opensWithPages() {
        val c = controller()
        c.importBytes("Rapport.docx", goldenDocx())
        formatGolden(c)
        c.create(ExportFormat.PDF); c.awaitIdle()
        val p = c.state.value.preview
        if (p == null || p.issues.contains("output_unreadable") || p.issues.contains("output_missing")) {
            Assume.assumeTrue("PDF drawing is not available in this test runtime (${c.state.value.error})", false)
        }
        assertTrue("${p!!.issues} ${p.notes}", p.valid)
        assertTrue(PdfDocumentReader.open(File(p.path)).pages().isNotEmpty())
    }

    @Test
    fun pdfSpacing_increasesWrappedParagraphPageCount() {
        val text = "Rapport annuel طلب REF 2026 ".repeat(500)
        val doc = RichDoc(listOf(DocItem.Text(listOf(RichText.para(text)))))
        fun pages(value: Float): Int {
            // SDK 34 Robolectric has no native PdfDocument writer. Exercise real StaticLayout,
            // drawing and page boundaries here. RichPdfDeviceTest reopens the actual PDF.
            var count = 0
            val output = object : RichPdf.Pages {
                val picture = android.graphics.Picture()
                override fun start(info: android.graphics.pdf.PdfDocument.PageInfo) =
                    picture.beginRecording(info.pageWidth, info.pageHeight)
                override fun finish() {
                    picture.endRecording()
                    count++
                }
            }
            RichPdf(TemplateProfile.defaultProfile(), decorate = false)
                .renderPages(RichEditing.lineSpacing(doc, value), output)
            return count
        }
        val single = pages(1f)
        assertTrue(single > 0)
        assertTrue(pages(3f) > single)
    }
}
