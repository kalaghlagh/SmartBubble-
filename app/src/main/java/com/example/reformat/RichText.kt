package com.example.reformat

import com.example.agent.office.BlockType
import com.example.agent.office.DocBlock
import com.example.ai.providers.Json

/**
 * The Reformatting workspace's document: paragraphs of formatted runs, tables and breaks.
 * Formatting is stored as values (never as markup inside the text), so the text the user edits
 * is exactly the document's text and Arabic is never reordered: direction is a paragraph
 * property and the renderers (editor, Word, PDF) apply the Unicode bidirectional algorithm.
 */

/** Character formatting. Null fields: not set on the text (the paragraph style's value applies). */
data class CharFormat(
    val bold: Boolean = false,
    val italic: Boolean = false,
    val underline: Boolean = false,
    val strike: Boolean = false,
    /** Font name as written in Word ("Arial"); see [RichFonts] for the fonts the app can draw. */
    val font: String? = null,
    val sizePt: Float? = null,
    /** Text color 0xRRGGBB. */
    val color: Int? = null,
    /** Highlight 0xRRGGBB, one of [RichColors.HIGHLIGHTS] (the colors Word can highlight with). */
    val highlight: Int? = null
)

/** Paragraph styles, written to Word as its built-in styles (never as bigger text only). */
enum class ParaStyle(val wordName: String?, val styleId: String?) {
    NORMAL(null, null),
    TITLE("Title", "Title"),
    SUBTITLE("Subtitle", "Subtitle"),
    HEADING1("heading 1", "Heading1"),
    HEADING2("heading 2", "Heading2"),
    HEADING3("heading 3", "Heading3");

    val isHeading: Boolean get() = this != NORMAL
}

/** Alignment, logical: START is the paragraph's leading edge (left in English, right in Arabic). */
enum class ParaAlign { NONE, START, CENTER, END, JUSTIFY }

enum class ParaDir { AUTO, LTR, RTL }

enum class ListKind { NONE, BULLET, NUMBER }

data class ParaFormat(
    val style: ParaStyle = ParaStyle.NORMAL,
    val align: ParaAlign = ParaAlign.NONE,
    val dir: ParaDir = ParaDir.AUTO,
    val list: ListKind = ListKind.NONE,
    /** Indentation level 0..8 (list level for list paragraphs). */
    val level: Int = 0,
    /** Line spacing as a multiple of single spacing (null: not set). */
    val lineSpacing: Float? = null,
    val beforePt: Int? = null,
    val afterPt: Int? = null,
    // Imported multiples yield to a Library profile. Legacy workspace values remain explicit.
    val importedLine: Boolean = false
)

data class RichRun(val text: String, val fmt: CharFormat = CharFormat())

/**
 * One paragraph. [origin]: its paragraph index in the source Word file (its w:p is edited in
 * place, everything else of the file is kept); [block]: the imported block it came from;
 * [uncertain]: an OCR reading to check (cleared when the user edits the paragraph).
 */
data class RichPara(
    val runs: List<RichRun>,
    val fmt: ParaFormat = ParaFormat(),
    val origin: Int? = null,
    val block: Int? = null,
    val uncertain: Boolean = false
) {
    val text: String get() = runs.joinToString("") { it.text }

    /** Right to left: set explicitly, or (AUTO) when the text is mostly Arabic/Hebrew letters. */
    val rtl: Boolean get() = when (fmt.dir) {
        ParaDir.RTL -> true
        ParaDir.LTR -> false
        ParaDir.AUTO -> RichText.mostlyRtl(text)
    }
}

enum class BreakKind { PAGE, RULE }

sealed class DocItem {
    /** Consecutive paragraphs, edited in one text field (so a selection can span paragraphs). Never empty. */
    data class Text(val paras: List<RichPara>) : DocItem()

    /** A table. [editable]: false for a Word source's own tables (kept as they are in the file). */
    data class Table(val rows: List<List<String>>, val block: Int? = null, val rtl: Boolean = false, val editable: Boolean = true) : DocItem()

    /** A page break or a separator line. [origin]: its paragraph in the source Word file (kept in place). */
    data class Break(val kind: BreakKind, val origin: Int? = null) : DocItem()
}

data class RichDoc(val items: List<DocItem>) {
    val paragraphs: List<RichPara> get() = items.flatMap { (it as? DocItem.Text)?.paras.orEmpty() }
    val tables: List<DocItem.Table> get() = items.filterIsInstance<DocItem.Table>()

    /** Plain text, paragraphs and table rows on their own lines (for checks and the preview). */
    fun plainText(): String = items.joinToString("\n") { i ->
        when (i) {
            is DocItem.Text -> i.paras.joinToString("\n") { it.text }
            is DocItem.Table -> i.rows.joinToString("\n") { it.joinToString(" | ") }
            is DocItem.Break -> ""
        }
    }
}

/** Fonts offered in the editor: written by name into Word, drawn in the PDF with the phone's matching family. */
object RichFonts {
    enum class Family { SANS, SERIF, MONO }

    data class Font(val name: String, val family: Family, val arabic: Boolean = false)

    val ALL = listOf(
        Font("Arial", Family.SANS),
        Font("Calibri", Family.SANS),
        Font("Times New Roman", Family.SERIF),
        Font("Courier New", Family.MONO),
        Font("Traditional Arabic", Family.SERIF, arabic = true),
        Font("Simplified Arabic", Family.SANS, arabic = true),
        Font("Sakkal Majalla", Family.SERIF, arabic = true)
    )

    /** The family used to draw [name] in the editor and the PDF (unknown names: the default family). */
    fun familyOf(name: String?): Family? {
        if (name == null) return null
        ALL.firstOrNull { it.name.equals(name, true) }?.let { return it.family }
        val n = name.lowercase()
        return when {
            "courier" in n || "mono" in n || "consol" in n -> Family.MONO
            "times" in n || "serif" in n && "sans" !in n || "georgia" in n || "garamond" in n || "cambria" in n || "naskh" in n || "traditional" in n -> Family.SERIF
            else -> null
        }
    }

    val SIZES = listOf(8f, 9f, 10f, 11f, 12f, 14f, 16f, 18f, 20f, 24f, 28f, 36f, 48f, 72f)
    const val MIN_SIZE = 6f
    const val MAX_SIZE = 96f
}

object RichColors {
    val TEXT = listOf(0x000000, 0x444444, 0xC00000, 0xE36C09, 0x00B050, 0x0070C0, 0x002060, 0x7030A0)

    /** Word's highlight colors (w:highlight names), the only highlights a Word file can carry. */
    val HIGHLIGHTS = linkedMapOf(
        0xFFFF00 to "yellow", 0x00FF00 to "green", 0x00FFFF to "cyan", 0xFF00FF to "magenta",
        0x0000FF to "blue", 0xFF0000 to "red", 0xC0C0C0 to "lightGray", 0x808080 to "darkGray",
        0x000080 to "darkBlue", 0x008080 to "darkCyan", 0x008000 to "darkGreen", 0x800080 to "darkMagenta",
        0x800000 to "darkRed", 0x808000 to "darkYellow", 0x000000 to "black"
    )
    val HIGHLIGHT_CHOICES = listOf(0xFFFF00, 0x00FF00, 0x00FFFF, 0xFF00FF, 0xC0C0C0)

    fun highlightName(rgb: Int): String? = HIGHLIGHTS[rgb]
    fun highlightOf(name: String): Int? = HIGHLIGHTS.entries.firstOrNull { it.value.equals(name, true) }?.key
}

object RichText {
    private fun isRtlLetter(c: Char) = c in '\u0590'..'\u08FF' || c in '\uFB1D'..'\uFDFF' || c in '\uFE70'..'\uFEFF'

    /** More right-to-left letters than other letters. */
    fun mostlyRtl(text: String): Boolean {
        var rtl = 0
        var other = 0
        for (c in text) if (isRtlLetter(c)) rtl++ else if (c.isLetter()) other++
        return rtl > other
    }

    /** Runs of [text] with one format per character; neighbours with the same format are merged. */
    fun runs(text: String, formats: List<CharFormat>): List<RichRun> {
        require(text.length == formats.size)
        val out = ArrayList<RichRun>()
        var i = 0
        while (i < text.length) {
            var j = i + 1
            while (j < text.length && formats[j] == formats[i]) j++
            out += RichRun(text.substring(i, j), formats[i])
            i = j
        }
        return out
    }

    fun formats(p: RichPara): List<CharFormat> = p.runs.flatMap { r -> List(r.text.length) { r.fmt } }

    fun para(text: String, fmt: CharFormat = CharFormat(), para: ParaFormat = ParaFormat()) =
        RichPara(if (text.isEmpty()) emptyList() else listOf(RichRun(text, fmt)), para)

    /** The workspace document of imported blocks (PDF text, OCR of a photo). */
    fun fromBlocks(blocks: List<DocBlock>): RichDoc {
        val items = ArrayList<DocItem>()
        val pending = ArrayList<RichPara>()
        fun flush() { if (pending.isNotEmpty()) { items += DocItem.Text(pending.toList()); pending.clear() } }
        for (b in blocks) {
            if (b.type == BlockType.TABLE) { flush(); items += DocItem.Table(b.rows, b.index, b.rtl, editable = true); continue }
            val style = if (b.type == BlockType.HEADING) ParaStyle.HEADING1 else ParaStyle.NORMAL
            val align = when (b.align.lowercase()) {
                "center" -> ParaAlign.CENTER
                "end" -> ParaAlign.END
                "justify" -> ParaAlign.JUSTIFY
                else -> ParaAlign.NONE
            }
            val fmt = ParaFormat(
                style = style, align = align, dir = if (b.rtl) ParaDir.RTL else ParaDir.AUTO,
                list = if (b.type == BlockType.LIST_ITEM) ListKind.BULLET else ListKind.NONE
            )
            val chars = CharFormat(bold = b.bold && style == ParaStyle.NORMAL, italic = b.type == BlockType.CAPTION)
            pending += RichPara(if (b.text.isEmpty()) emptyList() else listOf(RichRun(b.text, chars)), fmt, origin = b.paragraphIndex, block = b.index, uncertain = b.uncertain)
        }
        flush()
        if (items.none { it is DocItem.Text }) items += DocItem.Text(listOf(RichPara(emptyList())))
        return RichDoc(items)
    }

    // ------------------------------------------------------------------ persistence

    fun encodeChar(f: CharFormat): Map<String, Any> = buildMap {
        if (f.bold) put("b", true)
        if (f.italic) put("i", true)
        if (f.underline) put("u", true)
        if (f.strike) put("s", true)
        f.font?.let { put("f", it) }
        f.sizePt?.let { put("z", it.toDouble()) }
        f.color?.let { put("c", it) }
        f.highlight?.let { put("h", it) }
    }

    fun decodeChar(m: Map<String, Any?>?): CharFormat = if (m == null) CharFormat() else CharFormat(
        bold = m["b"] == true, italic = m["i"] == true, underline = m["u"] == true, strike = m["s"] == true,
        font = m["f"] as? String, sizePt = (m["z"] as? Number)?.toFloat(), color = (m["c"] as? Number)?.toInt(), highlight = (m["h"] as? Number)?.toInt()
    )

    private fun encodePara(p: RichPara): Map<String, Any> = buildMap {
        put("r", p.runs.map { mapOf("t" to it.text, "f" to encodeChar(it.fmt)) })
        val f = p.fmt
        put("st", f.style.name); put("al", f.align.name); put("d", f.dir.name); put("l", f.list.name); put("lv", f.level)
        if (f.importedLine) put("importedLine", true)
        f.lineSpacing?.let { put("ls", it.toDouble()) }
        f.beforePt?.let { put("bf", it) }
        f.afterPt?.let { put("af", it) }
        p.origin?.let { put("o", it) }
        p.block?.let { put("k", it) }
        if (p.uncertain) put("u", true)
    }

    private fun decodePara(m: Map<String, Any?>): RichPara = RichPara(
        runs = Json.arr(m["r"]).orEmpty().mapNotNull { Json.obj(it) }.map { RichRun(it["t"] as? String ?: "", decodeChar(Json.obj(it["f"]))) },
        fmt = ParaFormat(
            style = enumOr(m["st"], ParaStyle.NORMAL), align = enumOr(m["al"], ParaAlign.NONE), dir = enumOr(m["d"], ParaDir.AUTO),
            list = enumOr(m["l"], ListKind.NONE), level = (m["lv"] as? Number)?.toInt() ?: 0, lineSpacing = (m["ls"] as? Number)?.toFloat(),
            importedLine = m["importedLine"] == true,
            beforePt = (m["bf"] as? Number)?.toInt(), afterPt = (m["af"] as? Number)?.toInt()
        ),
        origin = (m["o"] as? Number)?.toInt(), block = (m["k"] as? Number)?.toInt(), uncertain = m["u"] == true
    )

    private inline fun <reified E : Enum<E>> enumOr(v: Any?, d: E): E = (v as? String)?.let { s -> enumValues<E>().firstOrNull { it.name == s } } ?: d

    fun encode(doc: RichDoc): List<Map<String, Any>> = doc.items.map { i ->
        when (i) {
            is DocItem.Text -> mapOf("k" to "text", "p" to i.paras.map(::encodePara))
            is DocItem.Table -> buildMap<String, Any> {
                put("k", "table"); put("rows", i.rows); put("rtl", i.rtl); put("e", i.editable)
                i.block?.let { put("b", it) }
            }
            is DocItem.Break -> buildMap<String, Any> { put("k", "break"); put("b", i.kind.name); i.origin?.let { put("o", it) } }
        }
    }

    fun decode(v: Any?): RichDoc? {
        val list = Json.arr(v) ?: return null
        val items = list.mapNotNull { Json.obj(it) }.mapNotNull { m ->
            when (m["k"]) {
                "text" -> Json.arr(m["p"]).orEmpty().mapNotNull { Json.obj(it) }.map(::decodePara).takeIf { it.isNotEmpty() }?.let { DocItem.Text(it) }
                "table" -> DocItem.Table(
                    Json.arr(m["rows"]).orEmpty().map { r -> Json.arr(r).orEmpty().map { it as? String ?: "" } },
                    (m["b"] as? Number)?.toInt(), m["rtl"] == true, m["e"] != false
                )
                "break" -> DocItem.Break(enumOr(m["b"], BreakKind.PAGE), (m["o"] as? Number)?.toInt())
                else -> null
            }
        }
        return RichDoc(items)
    }
}
