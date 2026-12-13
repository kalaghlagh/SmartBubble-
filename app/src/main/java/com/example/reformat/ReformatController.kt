package com.example.reformat

import com.example.agent.files.FileKind
import com.example.agent.files.FileSniffer
import com.example.agent.files.ImportStatus
import com.example.agent.files.LibraryImporter
import com.example.agent.files.OfficeReadException
import com.example.agent.files.OoxmlReader
import com.example.agent.office.OfficeOutput
import com.example.agent.office.blocksOf
import com.example.agent.thesis.SourceExtractor
import com.example.core.storage.DocumentFileNames
import com.example.data.db.SmartBubbleDatabase
import com.example.data.model.DocumentEntity
import com.example.data.model.TemplateEntity
import com.example.document.model.WordDocumentModel
import com.example.extraction.ExtractedDocument
import com.example.extraction.PageSource
import com.example.library.LibraryTemplateRepository
import com.example.template.domain.TemplateProfile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream

/** A workspace failure with a stable code (shown localized). */
class ReformatException(val code: String) : Exception(code)

/**
 * The Reformatting workspace: imports a document (Word, text or scanned PDF) or a photo, keeps
 * its content editable as formatted text (character and paragraph formatting, lists, headings,
 * tables, breaks, with undo and redo), and creates a NEW document (PDF or DOCX) either with the
 * source's own formatting or with a Library template's layout. The source is never written: it
 * is read into a private copy (not into the Library), checked by fingerprint before every
 * export, and the workspace (content, formatting, chosen template) is saved after every change so
 * it survives a restart. Agent Chat's Document Reformatting shortcut and the Reformatting tab
 * open this same workspace. Everything runs locally with the app's engines; no AI request is made.
 */
class ReformatController(
    private val scope: CoroutineScope,
    private val database: SmartBubbleDatabase,
    private val templates: LibraryTemplateRepository,
    /** Private folder of the workspace (source copy, state, previews). */
    private val workDir: File,
    /** The Library's folder (saved results). */
    private val libraryDir: File,
    /** The existing extraction engine: PDF text layer, PaddleOCR for scanned pages and photos. Pages 0-based. */
    private val extract: SourceExtractor,
    /** Localized "<name> (reformatted)". */
    private val resultLabel: (String) -> String,
    private val io: kotlinx.coroutines.CoroutineDispatcher = Dispatchers.IO,
    private val clock: () -> Long = System::currentTimeMillis
) : ReformatEditor {
    companion object {
        const val MAX_SOURCE_BYTES = 50L * 1024 * 1024
        const val MAX_PDF_PAGES = 40
        const val MAX_CHARS = 200_000
    }

    private val _state = MutableStateFlow(ReformatState())
    val state: StateFlow<ReformatState> = _state.asStateFlow()
    private var job: Job? = null
    private val history = RichHistory()

    private val sourceDir get() = File(workDir, "source")
    private val previewDir get() = File(workDir, "preview")
    private val stateFile get() = File(workDir, "workspace.json")

    private fun update(f: (ReformatState) -> ReformatState) {
        _state.value = f(_state.value)
        persist()
    }

    /** Writes of the workspace file run one at a time (they share one temporary file). */
    private val persistLock = Mutex()

    /**
     * Saves the workspace. Each write takes the state as it is when the write runs, under
     * [persistLock]: writes started for older changes can finish late, but never leave an older
     * state on disk after a newer one. An empty workspace removes the file.
     */
    private fun persist() {
        scope.launch(io) {
            persistLock.withLock {
                runCatching {
                    val current = _state.value
                    if (current.source == null) { stateFile.delete(); return@runCatching }
                    workDir.mkdirs()
                    val tmp = File(workDir, "workspace.json.part")
                    tmp.writeText(ReformatCore.encode(current.copy(preview = current.preview?.takeIf { it.savedDocumentId != null })).let { json ->
                        // The signature of the last saved result travels with the workspace (no duplicate after a restart).
                        lastSaved?.let { (id, sig) -> json.dropLast(1) + ",\"savedId\":\"$id\",\"savedSig\":\"$sig\"}" } ?: json
                    })
                    if (!tmp.renameTo(stateFile)) { stateFile.delete(); tmp.renameTo(stateFile) }
                }
            }
        }
    }

    private fun launch(block: suspend () -> Unit) {
        if (_state.value.busy) return
        _state.value = _state.value.copy(busy = true, error = null)
        job = scope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: ReformatException) {
                _state.value = _state.value.copy(error = e.code)
            } catch (e: Exception) {
                _state.value = _state.value.copy(error = "failed:${e.javaClass.simpleName}")
            } finally {
                _state.value = _state.value.copy(busy = false)
            }
        }
    }

    /** The Library document saved last, with the signature of what it was made from (document, template, format). */
    private var lastSaved: Pair<String, String>? = null

    /** After a restart: the last workspace (source copy, text and formatting, template) when its source copy is still there. */
    suspend fun restore() = withContext(io) {
        val text = runCatching { stateFile.readText() }.getOrNull() ?: return@withContext
        val (restored, _) = ReformatCore.decode(text) ?: return@withContext
        val src = restored.source
        if (src != null && !File(src.path).isFile) return@withContext
        val m = com.example.ai.providers.Json.obj(com.example.ai.providers.Json.parse(text))
        val id = m?.get("savedId") as? String
        val sig = m?.get("savedSig") as? String
        lastSaved = if (id != null && sig != null) id to sig else null
        history.clear()
        _state.value = restored.copy(preview = null, error = null, canUndo = false, canRedo = false)
    }

    fun clearError() { _state.value = _state.value.copy(error = null) }

    // ------------------------------------------------------------------ import

    /** Insert File: a document picked from the phone (Word or PDF); [name] is its display name. */
    fun importFile(name: String, open: () -> InputStream?) = launch { load(name, open, image = false) }

    /** Image: a photo or a scanned page, read by the existing OCR engine (PaddleOCR). */
    fun importImage(name: String, open: () -> InputStream?) = launch { load(name, open, image = true) }

    private suspend fun load(name: String, open: () -> InputStream?, image: Boolean) {
        val staged = stage(name, open)
        try {
            val kind = (FileSniffer.sniff(staged) as? FileSniffer.Result.Supported)?.kind
                ?: (FileSniffer.sniff(staged) as? FileSniffer.Result.Refused)?.let {
                    throw ReformatException(if (it.status == ImportStatus.ENCRYPTED_PDF) "encrypted_pdf" else "unsupported_format")
                } ?: throw ReformatException("unsupported_format")
            if (image && !kind.isImage) throw ReformatException("not_an_image")
            if (!image && kind != FileKind.DOCX && kind != FileKind.PDF) throw ReformatException("unsupported_format")
            val r = read(staged, kind)
            if (r.doc.plainText().isBlank()) throw ReformatException("document_empty")
            if (r.doc.plainText().length > MAX_CHARS) throw ReformatException("document_too_large")
            val sha = withContext(io) { LibraryImporter.sha256(staged) }
            // The new source replaces the previous one (its private copy is removed).
            val previous = _state.value.source?.path
            if (previous != null && previous != staged.absolutePath) withContext(io) { File(previous).parentFile?.deleteRecursively() }
            lastSaved = null
            history.clear()
            update { ReformatState(busy = true, source = WorkSource(name, r.kind, r.pages, r.scanned, sha, staged.absolutePath), doc = r.doc, baseDoc = r.doc, templateId = it.templateId) }
        } catch (e: Exception) {
            withContext(NonCancellable + io) { staged.parentFile?.deleteRecursively() }
            throw e
        }
    }

    private suspend fun stage(name: String, open: () -> InputStream?): File = withContext(io) {
        val dir = File(sourceDir, java.util.UUID.randomUUID().toString()).apply { mkdirs() }
        val safe = name.map { c -> if (c == '/' || c == '\\' || c == ':' || c.code < 32) '_' else c }.joinToString("").trim().take(120)
            .ifBlank { "document" }.let { if (it == "." || it == "..") "document" else it }
        val target = File(dir, safe)
        try {
            val input = try { open() } catch (e: SecurityException) { null } ?: throw ReformatException("source_unavailable")
            input.use { inp ->
                target.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        val n = inp.read(buf)
                        if (n < 0) break
                        total += n
                        if (total > MAX_SOURCE_BYTES) throw ReformatException("file_too_large")
                        out.write(buf, 0, n)
                    }
                }
            }
            if (target.length() == 0L) throw ReformatException("document_empty")
            target
        } catch (e: Exception) {
            dir.deleteRecursively()
            if (e is ReformatException) throw e
            throw ReformatException("source_unavailable")
        }
    }

    private data class Loaded(val kind: SourceKind, val pages: Int, val doc: RichDoc, val scanned: Boolean)

    private suspend fun read(file: File, kind: FileKind): Loaded = when (kind) {
        FileKind.DOCX -> withContext(io) {
            val read = try { RichDocx.read(file) } catch (e: OfficeReadException) { throw ReformatException("file_damaged") } catch (e: java.util.zip.ZipException) {
                throw ReformatException("file_damaged")
            } catch (e: org.xml.sax.SAXException) { throw ReformatException("file_damaged") }
            Loaded(SourceKind.DOCX, 1, read.doc, false)
        }
        else -> {
            val isPdf = kind == FileKind.PDF
            val doc = try { extract(file, isPdf, if (isPdf) (0 until MAX_PDF_PAGES).toSet() else null) } catch (e: CancellationException) { throw e } catch (e: Exception) {
                throw ReformatException("extraction_failed")
            }
            val pages = doc.pages.filter { it.error == null }
            if (pages.isEmpty()) throw ReformatException("document_empty")
            Loaded(if (isPdf) SourceKind.PDF else SourceKind.IMAGE, pages.size, RichText.fromBlocks(blocksOf(ExtractedDocument(pages))), pages.any { it.source != PageSource.PDF_TEXT })
        }
    }

    // ------------------------------------------------------------------ editing

    /** A change of the document, recorded for undo ([typing]: consecutive keystrokes in one text item are one step). */
    private fun change(typing: String? = null, f: (RichDoc) -> RichDoc) {
        val s = _state.value
        if (s.source == null || s.busy) return
        val next = f(s.doc)
        if (next == s.doc) return
        history.record(s.doc, typing, clock())
        update { it.copy(doc = next, preview = null, canUndo = history.canUndo, canRedo = history.canRedo) }
    }

    private fun RichDoc.withText(item: Int, f: (DocItem.Text) -> DocItem.Text): RichDoc {
        val t = items.getOrNull(item) as? DocItem.Text ?: return this
        return copy(items = items.toMutableList().also { it[item] = f(t) })
    }

    /** The editor's new text for text item [item] (typing, cut, paste); [insertion]: the format chosen for typed text. */
    override fun editText(item: Int, text: String, insertion: CharFormat?) = change(typing = "t$item") { d ->
        d.withText(item) { RichEditing.applyText(it, text, insertion) }
    }

    /** Replaces the text of paragraph [para] of text item [item] (its formatting kept where the text is unchanged). */
    fun editParagraph(item: Int, para: Int, text: String) {
        val t = _state.value.doc.items.getOrNull(item) as? DocItem.Text ?: return
        if (para !in t.paras.indices || '\n' in text) return
        val lines = t.paras.map { it.text }.toMutableList().also { it[para] = text }
        change { d -> d.withText(item) { RichEditing.applyText(it, lines.joinToString("\n")) } }
    }

    override fun formatChars(item: Int, start: Int, end: Int, f: (CharFormat) -> CharFormat) = change { d ->
        d.withText(item) { RichEditing.formatChars(it, start, end, f) }
    }

    override fun spaceDocument(value: Float) = change { RichEditing.lineSpacing(it, value) }

    override fun formatParas(item: Int, start: Int, end: Int, f: (ParaFormat) -> ParaFormat) = change { d ->
        d.withText(item) { RichEditing.formatParas(it, start, end, f) }
    }

    override fun clearFormatting(item: Int, start: Int, end: Int) = change { d -> d.withText(item) { RichEditing.clearFormatting(it, start, end) } }

    override fun editCell(item: Int, row: Int, column: Int, text: String) = change(typing = "c$item.$row.$column") { d ->
        val t = d.items.getOrNull(item) as? DocItem.Table
        if (t == null || !t.editable) d
        else d.copy(items = d.items.toMutableList().also { list ->
            list[item] = t.copy(rows = t.rows.mapIndexed { r, cells -> if (r != row) cells else cells.mapIndexed { c, v -> if (c == column) text else v } })
        })
    }

    override fun insertTable(item: Int, at: Int, rows: Int, columns: Int) = change { d ->
        val t = d.items.getOrNull(item) as? DocItem.Text ?: return@change d
        val rtl = t.paras[RichEditing.paraAt(t, at)].rtl
        RichEditing.insertAt(d, item, at, RichEditing.newTable(rows, columns, rtl))
    }

    override fun insertBreak(item: Int, at: Int, kind: BreakKind) = change { d ->
        if (d.items.getOrNull(item) !is DocItem.Text) d else RichEditing.insertAt(d, item, at, DocItem.Break(kind))
    }

    /** Removes a table or a break the user inserted (the source's own tables are kept). */
    override fun removeItem(item: Int) = change { d ->
        val i = d.items.getOrNull(item)
        if (i is DocItem.Break || (i is DocItem.Table && i.block == null)) RichEditing.removeItem(d, item) else d
    }

    override fun undo() {
        val s = _state.value
        if (s.busy) return
        val d = history.undo(s.doc) ?: return
        update { it.copy(doc = d, preview = null, canUndo = history.canUndo, canRedo = history.canRedo) }
    }

    override fun redo() {
        val s = _state.value
        if (s.busy) return
        val d = history.redo(s.doc) ?: return
        update { it.copy(doc = d, preview = null, canUndo = history.canUndo, canRedo = history.canRedo) }
    }

    /** Back to the imported content (every edit and formatting change is dropped; Undo brings them back). */
    fun resetEdits() = change { _state.value.baseDoc }

    /** Closes the source: the private copy and the workspace are removed (the original was never changed). */
    fun removeSource() {
        val path = _state.value.source?.path
        lastSaved = null
        history.clear()
        _state.value = ReformatState(templateId = _state.value.templateId)
        scope.launch(io) {
            persistLock.withLock {
                path?.let { File(it).parentFile?.deleteRecursively() }
                // Only when no new source was imported meanwhile.
                if (_state.value.source == null) stateFile.delete()
                previewDir.deleteRecursively()
            }
        }
    }

    /** null: Keep Source Formatting; else a Library template. The text and its formatting are kept. */
    fun setFormatting(templateId: String?) = update { it.copy(templateId = templateId, preview = null) }

    fun closePreview() { _state.value = _state.value.copy(preview = null) }

    // ------------------------------------------------------------------ create

    fun create(format: ExportFormat) = launch {
        val s = _state.value
        val src = s.source ?: throw ReformatException("no_source")
        val file = File(src.path)
        if (!file.isFile) throw ReformatException("source_unavailable")
        if (withContext(io) { LibraryImporter.sha256(file) } != src.sha) throw ReformatException("source_changed")
        val template = s.templateId?.let { id ->
            templates.resolve(id) ?: run {
                // The template was deleted or its file is gone: back to the source's formatting (the text is kept).
                update { it.copy(templateId = null) }
                throw ReformatException("template_missing")
            }
        }
        if (template != null && !templates.usableForDocuments(template)) throw ReformatException("template_unsupported")
        val out = withContext(io) {
            previewDir.deleteRecursively(); previewDir.mkdirs()
            File(previewDir, "result." + format.extension)
        }
        val effective = template?.templateSpacing()?.let { s.copy(doc = RichEditing.lineSpacing(s.doc, it, defaultsOnly = true)) } ?: s
        val notes = ArrayList<String>()
        val skip = withContext(io) { render(src, effective, template, format, file, out, notes) }
        val text = withContext(io) { OfficeOutput.text(out, if (format == ExportFormat.PDF) "PDF" else "DOCX") }
        val (issues, checkNotes) = ReformatCore.check(ReformatCore.expectedTexts(s.doc), text, exact = format == ExportFormat.DOCX)
        val structure = withContext(io) { structureIssues(out, format, src, template, effective.doc, skip) }
        _state.value = _state.value.copy(
            preview = ExportPreview(out.absolutePath, format, template?.name, text.take(20_000), issues + structure, notes + checkNotes)
        )
    }

    /** A Word package made by the app's Word engine with [profile]'s page setup and styles (its body is then replaced). */
    private fun enginePackage(profile: TemplateProfile, templateFile: File?): File {
        val base = File(previewDir, "base.docx")
        com.example.document.docx.DocxEngine().generateDocxDetailed(WordDocumentModel(title = ""), base, profile, templateFile)
        return base
    }

    /** Writes [out]; returns the source paragraphs whose formatting could not be written (their text was). */
    private fun render(src: WorkSource, s: ReformatState, template: TemplateEntity?, format: ExportFormat, source: File, out: File, notes: MutableList<String>): Set<Int> {
        val doc = s.doc
        if (template != null) {
            // A copy of the template receives the content: its styles, page setup, headers and footers are kept.
            val profile = runCatching { TemplateProfile.fromJson(template.profileJson) }.getOrDefault(TemplateProfile.defaultProfile())
            val templateFile = File(template.originalFilePath)
            if (format == ExportFormat.DOCX) {
                val base = if (template.fileType.equals("DOCX", true)) templateFile else enginePackage(profile, null)
                RichDocx.writeIntoPackage(base, out, doc)
            } else {
                val pdf = RichPdf(profile, decorate = true)
                pdf.render(doc, out)
                if (pdf.substitutedFonts.isNotEmpty()) notes += "fonts_substituted"
            }
            notes += "template_applied"
            return emptySet()
        }
        if (src.kind == SourceKind.DOCX && format == ExportFormat.DOCX) {
            // Keep Source Formatting: a copy of the original package where only changed paragraphs are edited.
            if (!s.hasEdits) { source.copyTo(out, overwrite = true); return emptySet() }
            val base = RichDocx.read(source)
            val r = RichDocx.writeKeepSource(source, out, base, doc)
            if (r.formatNotApplied > 0) {
                notes += "format_not_applied:${r.formatNotApplied}"
                return base.complex
            }
            return emptySet()
        }
        // A PDF, a photo, or a PDF made from a Word source: rebuilt with the source's measured layout.
        notes += "reconstructed"
        val analyzed = when (src.kind) {
            SourceKind.PDF -> if (!src.scanned) runCatching { com.example.template.pdf.PdfTemplateAnalyzer.analyze(source).toProfile("reformat", "source", source.name) }.getOrNull() else null
            SourceKind.DOCX -> runCatching { com.example.template.docx.DocxTemplateAnalyzer.analyze(source, "reformat", "source") }.getOrNull()
            SourceKind.IMAGE -> null
        }
        val profile = (analyzed ?: TemplateProfile.defaultProfile().copy(headerText = "", footerText = "", showPageNumbers = false))
            .copy(rtl = doc.paragraphs.count { it.rtl } * 2 > doc.paragraphs.size)
        if (format == ExportFormat.DOCX) RichDocx.writeIntoPackage(enginePackage(profile, null), out, doc)
        else {
            val pdf = RichPdf(profile, decorate = analyzed != null)
            pdf.render(doc, out)
            if (pdf.substitutedFonts.isNotEmpty()) notes += "fonts_substituted"
        }
        return emptySet()
    }

    /**
     * Structure checks of the generated file: a Word file is a valid package whose untouched parts
     * are the source's (Keep Source Formatting); read back, its paragraphs have the workspace's text
     * AND formatting (character and paragraph properties, lists, styles), Arabic paragraphs carry
     * right-to-left properties; a PDF opens and has pages.
     */
    private fun structureIssues(out: File, format: ExportFormat, src: WorkSource, template: TemplateEntity?, doc: RichDoc, skip: Set<Int>): List<String> {
        if (!out.isFile || out.length() == 0L) return listOf("output_missing")
        return if (format == ExportFormat.PDF) {
            if (runCatching { com.example.template.pdf.PdfDocumentReader.open(out).pages().isNotEmpty() }.getOrDefault(false)) emptyList() else listOf("output_unreadable")
        } else {
            val issues = ArrayList<String>()
            val parts = runCatching { java.util.zip.ZipFile(out).use { z -> z.entries().toList().map { it.name } } }.getOrNull() ?: return listOf("output_unreadable")
            if ("word/document.xml" !in parts) return listOf("output_unreadable")
            val keepSource = template == null && src.kind == SourceKind.DOCX
            if (keepSource) {
                val before = java.util.zip.ZipFile(File(src.path)).use { z -> z.entries().toList().map { it.name }.toSet() }
                if (!parts.toSet().containsAll(before)) issues += "parts_lost"
            }
            val back = runCatching { RichDocx.read(out).doc }.getOrNull() ?: return issues + "output_unreadable"
            val wrongFormat = RichDocx.mismatches(doc, back, skip)
            if (wrongFormat > 0) issues += "format_mismatch:$wrongFormat"
            // Only direction problems the export introduced (a source's own paragraphs are kept as they were).
            val baseline = if (keepSource) RtlCheck.wrongParagraphs(File(src.path)) else 0
            val wrong = RtlCheck.wrongParagraphs(out)
            if (wrong < 0) issues += "output_unreadable" else if (wrong > baseline) issues += "arabic_direction:${wrong - baseline}"
            issues
        }
    }

    // ------------------------------------------------------------------ save

    private fun signature(s: ReformatState, format: ExportFormat) = (RichText.encode(s.doc).hashCode() * 31 + (s.templateId ?: "").hashCode()).toString() + format.name

    /**
     * Saves the checked result as a NEW Library document, once: a second tap, or the same
     * document created again after a restart, reuses the document already saved.
     */
    fun saveToLibrary() = launch {
        val p = _state.value.preview ?: throw ReformatException("no_preview")
        if (!p.valid) throw ReformatException("invalid_result")
        p.savedDocumentId?.let { return@launch }
        val s = _state.value
        val src = s.source ?: throw ReformatException("no_source")
        val sig = signature(s, p.format)
        lastSaved?.takeIf { it.second == sig }?.first?.let { id ->
            if (withContext(io) { database.documentDao().getDocumentById(id) } != null) {
                _state.value = _state.value.copy(preview = p.copy(savedDocumentId = id))
                return@launch
            }
        }
        val doc = withContext(io) {
            val base = resultLabel(DocumentFileNames.stripDocumentExtension(src.name))
            val target = DocumentFileNames.createUniqueFile(libraryDir, base, p.format.extension)
            try {
                File(p.path).copyTo(target, overwrite = true)
                val entity = DocumentEntity(
                    id = java.util.UUID.randomUUID().toString(), title = "$base.${p.format.extension}", fileType = p.format.name,
                    filePath = target.absolutePath, fileSize = target.length(),
                    wordCount = p.text.split(Regex("\\s+")).count { it.isNotBlank() }, pageOrSlideCount = 0,
                    providerUsed = "Reformatting", summary = "Reformatting • ${(target.length() + 1023) / 1024} KB",
                    textContent = p.text.take(LibraryImporter.MAX_TEXT_CHARS), isOrchestratorVerified = false
                )
                withContext(NonCancellable) { database.documentDao().insertDocument(entity) }
                entity
            } catch (e: Exception) {
                withContext(NonCancellable) { target.delete() }
                throw e
            }
        }
        lastSaved = doc.id to sig
        _state.value = _state.value.copy(preview = p.copy(savedDocumentId = doc.id))
        persist()
    }
}

/** Right-to-left properties of Word paragraphs whose text is Arabic. */
object RtlCheck {
    private val W = "http://schemas.openxmlformats.org/wordprocessingml/2006/main"

    /** Paragraphs mostly in Arabic without right-to-left properties (w:bidi or w:rtl runs); -1 when the file cannot be read. */
    fun wrongParagraphs(file: File): Int = try {
        java.util.zip.ZipFile(file).use { z ->
            val xml = z.getInputStream(z.getEntry("word/document.xml")).use { it.readBytes() }
            val doc = OoxmlReader.parse(xml)
            val paragraphs = doc.getElementsByTagNameNS(W, "p")
            var wrong = 0
            for (i in 0 until paragraphs.length) {
                val p = paragraphs.item(i) as org.w3c.dom.Element
                val text = p.getElementsByTagNameNS(W, "t").let { ts -> (0 until ts.length).joinToString("") { ts.item(it).textContent } }
                val arabic = text.count { it in '؀'..'ۿ' }
                val latin = text.count { it in 'A'..'Z' || it in 'a'..'z' }
                if (arabic == 0 || arabic <= latin) continue
                val bidi = p.getElementsByTagNameNS(W, "bidi").length > 0
                val rtlRuns = p.getElementsByTagNameNS(W, "rtl").length > 0
                if (!bidi && !rtlRuns) wrong++
            }
            wrong
        }
    } catch (e: Exception) { -1 }
}

internal fun TemplateEntity.templateSpacing(): Float? {
    val value = TemplateProfile.fromJson(profileJson).lineSpacing
    // Match the precision of the Word reader used for post-export validation.
    return value.takeIf { it.isFinite() && it > 0f }?.let { Math.round(it * 100) / 100f }?.takeIf { it > 0f }
}
