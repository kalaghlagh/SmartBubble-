package com.example.reformat

import com.example.agent.files.TextReplacement
import com.example.ai.providers.Json

/** Where the workspace content came from. DOCX keeps its own package; PDF and IMAGE are reconstructed. */
enum class SourceKind { DOCX, PDF, IMAGE }

enum class ExportFormat(val extension: String) { PDF("pdf"), DOCX("docx") }

data class WorkSource(val name: String, val kind: SourceKind, val pages: Int, val scanned: Boolean, val sha: String, val path: String)

/** The result of Create, before it is saved: the generated file read back and checked. */
data class ExportPreview(
    val path: String,
    val format: ExportFormat,
    val templateName: String?,
    val text: String,
    /** Problems that make the file unusable: it cannot be saved. */
    val issues: List<String>,
    /** Things the user should know (reconstruction, PDF text not verifiable word for word...). */
    val notes: List<String>,
    val savedDocumentId: String? = null
) {
    val valid: Boolean get() = issues.isEmpty()
}

data class ReformatState(
    val source: WorkSource? = null,
    /** The document being edited (text and formatting). */
    val doc: RichDoc = RichDoc(emptyList()),
    /** The document as imported (to reset, and to know what changed). */
    val baseDoc: RichDoc = RichDoc(emptyList()),
    /** null: Keep Source Formatting; else the id of a Library template. */
    val templateId: String? = null,
    val busy: Boolean = false,
    /** Stable code of the last error, shown localized. */
    val error: String? = null,
    val preview: ExportPreview? = null,
    val canUndo: Boolean = false,
    val canRedo: Boolean = false
) {
    val hasEdits: Boolean get() = doc != baseDoc
    val uncertainBlocks: Int get() = doc.paragraphs.count { it.uncertain }
}

object ReformatCore {
    private fun isArabic(c: Char) = c in '\u0600'..'\u06FF' || c in '\u0750'..'\u077F' || c in '\u08A0'..'\u08FF'

    /** Arabic presentation forms: glyph codes that look disconnected when written back as text. */
    fun isPresentationForm(c: Char) = c in '\uFB50'..'\uFDFF' || c in '\uFE70'..'\uFEFF'

    fun arabicLetters(s: String) = s.filter { isArabic(it) }

    /**
     * The smallest replacement that turns [old] into [new] inside paragraph [paragraphIndex]: the
     * common beginning and end are left untouched (their runs and formatting stay as they are);
     * only the changed middle is replaced. A pure insertion is anchored on the neighbouring
     * character. Surrogate pairs are never split. Null when nothing changed or [old] is empty.
     */
    fun minimalReplacement(paragraphIndex: Int, old: String, new: String): TextReplacement? {
        if (old == new || old.isEmpty()) return null
        var p = 0
        while (p < old.length && p < new.length && old[p] == new[p]) p++
        var s = 0
        while (s < old.length - p && s < new.length - p && old[old.length - 1 - s] == new[new.length - 1 - s]) s++
        var start = p
        var endOld = old.length - s
        if (start == endOld) {
            if (start > 0) start -= 1 else endOld += 1
        }
        if (start > 0 && old[start - 1].isHighSurrogate()) start -= 1
        if (endOld < old.length && old[endOld].isLowSurrogate()) endOld += 1
        val tail = old.length - endOld
        val oldMid = old.substring(start, endOld)
        val newMid = new.substring(start, new.length - tail)
        var occurrence = 0
        var at = old.indexOf(oldMid)
        while (at in 0 until start) { occurrence++; at = old.indexOf(oldMid, at + 1) }
        return TextReplacement(paragraphIndex, oldMid, newMid, occurrence)
    }

    /** How the content is placed in a template: which kinds of paragraphs go to which template styles (shown before creation). */
    data class Mapping(val headings: Int, val paragraphs: Int, val listItems: Int, val tables: Int)

    fun mapping(doc: RichDoc): Mapping {
        val ps = doc.paragraphs.filter { it.text.isNotBlank() }
        return Mapping(
            headings = ps.count { it.fmt.style.isHeading },
            paragraphs = ps.count { !it.fmt.style.isHeading && it.fmt.list == ListKind.NONE },
            listItems = ps.count { it.fmt.list != ListKind.NONE },
            tables = doc.tables.size
        )
    }

    private fun squash(s: String) = s.replace('\u2028', ' ').replace(Regex("\\s+"), " ").trim()

    /**
     * The texts the output must contain: every paragraph and every table cell, in document order
     * (the Arabic order check compares their letters with the output read from start to end).
     */
    fun expectedTexts(doc: RichDoc): List<String> = doc.items.flatMap { item ->
        when (item) {
            is DocItem.Text -> item.paras.map { it.text }
            is DocItem.Table -> item.rows.flatten()
            is DocItem.Break -> emptyList()
        }
    }

    /**
     * Checks the text read back from a generated file against what it must contain. [exact]: a
     * Word file, whose text must be there word for word (Unicode included); for a PDF the text
     * read back can differ in spacing or shaping, so a missing passage is a note, not a failure.
     * Arabic letters must come back as letters (not presentation-form glyphs) and in the same order.
     */
    fun check(expected: List<String>, outputText: String, exact: Boolean): Pair<List<String>, List<String>> {
        val issues = ArrayList<String>()
        val notes = ArrayList<String>()
        if (outputText.isBlank()) {
            if (exact) issues += "output_unreadable" else notes += "text_not_verifiable"
            return issues to notes
        }
        val flat = squash(outputText)
        val missing = expected.filter { it.isNotBlank() }.count { squash(it) !in flat }
        if (missing > 0) (if (exact) issues else notes) += "content_missing:$missing"
        if (outputText.any(::isPresentationForm) && expected.none { b -> b.any(::isPresentationForm) }) issues += "arabic_glyph_forms"
        val wantArabic = arabicLetters(expected.joinToString(""))
        if (wantArabic.isNotEmpty() && exact && !arabicLetters(outputText).contains(wantArabic.take(200))) issues += "arabic_order"
        return issues to notes
    }

    // ------------------------------------------------------------------ persistence (recovery after a restart)

    fun encode(s: ReformatState): String = Json.write(
        buildMap {
            put("v", 2)
            s.source?.let { put("source", mapOf("name" to it.name, "kind" to it.kind.name, "pages" to it.pages, "scanned" to it.scanned, "sha" to it.sha, "path" to it.path)) }
            s.templateId?.let { put("templateId", it) }
            put("doc", RichText.encode(s.doc))
            put("base", RichText.encode(s.baseDoc))
            s.preview?.savedDocumentId?.let { put("saved", it) }
        }
    )

    fun decode(text: String): Pair<ReformatState, String?>? = try {
        val m = Json.obj(Json.parse(text))!!
        if ((m["v"] as? Number)?.toInt() != 2) null
        else {
            val src = Json.obj(m["source"])?.let {
                WorkSource(it["name"] as String, SourceKind.valueOf(it["kind"] as String), (it["pages"] as Number).toInt(), it["scanned"] == true, it["sha"] as String, it["path"] as String)
            }
            val doc = RichText.decode(m["doc"]) ?: RichDoc(emptyList())
            val base = RichText.decode(m["base"]) ?: doc
            ReformatState(source = src, doc = doc, baseDoc = base, templateId = m["templateId"] as? String) to (m["saved"] as? String)
        }
    } catch (e: Exception) { null }
}
