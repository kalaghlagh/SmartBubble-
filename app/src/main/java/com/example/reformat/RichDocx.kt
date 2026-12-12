package com.example.reformat

import com.example.agent.files.DocxCopyEditor
import com.example.agent.files.OfficeReadException
import com.example.agent.files.OoxmlReader
import org.w3c.dom.Document
import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.IdentityHashMap
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import javax.xml.transform.OutputKeys
import javax.xml.transform.TransformerFactory
import javax.xml.transform.dom.DOMSource
import javax.xml.transform.stream.StreamResult
import kotlin.math.roundToInt

/**
 * The workspace document in Word (WordprocessingML):
 * - [read]: paragraphs with their runs' direct formatting (bold, italic, underline, strike, font,
 *   size, color, highlight) and paragraph properties (style, alignment, direction, list, indent,
 *   spacing); tables are kept as tables.
 * - [writeKeepSource]: a copy of the source package where only changed paragraphs are edited in
 *   place: their run and paragraph properties are changed one property at a time (properties the
 *   workspace does not know, like character spacing or language, stay), new paragraphs are
 *   inserted next to their neighbours and every other part of the file is copied unchanged.
 * - [writeIntoPackage]: the whole content written into a copy of a template (or of a package
 *   made by the app's Word engine), whose styles, numbering, page setup, headers and footers stay.
 * Headings use Word's paragraph styles (Title, Subtitle, Heading 1-3, added to the file when it
 * has none); lists use Word numbering; Arabic paragraphs get w:bidi and their runs w:rtl.
 */
object RichDocx {
    const val W = "http://schemas.openxmlformats.org/wordprocessingml/2006/main"
    private const val XML_NS = "http://www.w3.org/XML/1998/namespace"
    private const val REL_NS = "http://schemas.openxmlformats.org/package/2006/relationships"
    private const val CT_NS = "http://schemas.openxmlformats.org/package/2006/content-types"
    private const val REL_STYLES = "http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles"
    private const val REL_NUMBERING = "http://schemas.openxmlformats.org/officeDocument/2006/relationships/numbering"
    private const val MAX_ENTRIES = 2000

    /** Paragraphs and tables of a Word file; [complex]: paragraphs holding more than text runs (fields, links, images, tracked changes). */
    class Read(val doc: RichDoc, val complex: Set<Int>)

    // ------------------------------------------------------------------ package helpers

    private fun parts(file: File): LinkedHashMap<String, ByteArray> = ZipFile(file).use { z ->
        val entries = z.entries().toList()
        if (entries.size > MAX_ENTRIES) throw OfficeReadException("too_many_entries")
        if (entries.any { !DocxCopyEditor.safeEntryName(it.name) }) throw OfficeReadException("unsafe_entry_name")
        LinkedHashMap<String, ByteArray>().also { m -> entries.filter { !it.isDirectory }.forEach { e -> m[e.name] = z.getInputStream(e).use { it.readBytes() } } }
    }

    private fun serialize(doc: Document): ByteArray {
        val out = ByteArrayOutputStream()
        TransformerFactory.newInstance().newTransformer().apply {
            setOutputProperty(OutputKeys.ENCODING, "UTF-8")
            setOutputProperty(OutputKeys.STANDALONE, "yes")
        }.transform(DOMSource(doc), StreamResult(out))
        return out.toByteArray()
    }

    /** Writes [target]: the entries of [source] in their order, [changed] ones replaced, new ones added at the end. */
    private fun rewrite(source: File, target: File, changed: Map<String, ByteArray>) {
        require(source.canonicalPath != target.canonicalPath) { "The copy must not be the original" }
        val temp = File(target.parentFile, target.name + ".part")
        try {
            ZipFile(source).use { zip ->
                val entries = zip.entries().toList()
                if (entries.size > MAX_ENTRIES) throw OfficeReadException("too_many_entries")
                if (entries.any { !DocxCopyEditor.safeEntryName(it.name) }) throw OfficeReadException("unsafe_entry_name")
                ZipOutputStream(FileOutputStream(temp)).use { out ->
                    val names = HashSet<String>()
                    for (e in entries) {
                        names += e.name
                        out.putNextEntry(ZipEntry(e.name))
                        val replaced = changed[e.name]
                        if (replaced != null) out.write(replaced) else zip.getInputStream(e).use { it.copyTo(out) }
                        out.closeEntry()
                    }
                    for ((name, bytes) in changed) if (name !in names) {
                        out.putNextEntry(ZipEntry(name)); out.write(bytes); out.closeEntry()
                    }
                }
            }
            if (target.exists() && !target.delete()) throw java.io.IOException("target exists")
            if (!temp.renameTo(target)) throw java.io.IOException("rename failed")
        } finally {
            temp.delete()
        }
    }

    private fun Element.kids(local: String): List<Element> {
        val out = ArrayList<Element>()
        var n = firstChild
        while (n != null) { if (n is Element && n.namespaceURI == W && n.localName == local) out += n; n = n.nextSibling }
        return out
    }

    private fun Element.kid(local: String): Element? = kids(local).firstOrNull()
    private fun Element.wAttr(local: String): String? = getAttributeNS(W, local).takeIf { it.isNotEmpty() }
    private fun elements(e: Element): List<Element> {
        val out = ArrayList<Element>()
        var n = e.firstChild
        while (n != null) { if (n is Element) out += n; n = n.nextSibling }
        return out
    }

    /** A toggle property (w:b, w:i...): on unless w:val is 0/false/off. */
    private fun on(e: Element?): Boolean? = e?.let { it.wAttr("val")?.lowercase() !in setOf("0", "false", "off", "none") }

    private fun hex(s: String?): Int? = s?.takeIf { it.length == 6 && it.lowercase() != "auto" }?.toIntOrNull(16)
    private fun hexOf(rgb: Int) = String.format("%06X", rgb and 0xFFFFFF)

    // ------------------------------------------------------------------ styles and numbering (read)

    private class Context(
        val styles: Map<String, ParaStyle>,
        /** numId -> ilvl -> kind */
        val lists: Map<String, Map<Int, ListKind>>
    )

    private fun context(parts: Map<String, ByteArray>): Context {
        val styles = HashMap<String, ParaStyle>()
        parts["word/styles.xml"]?.let { OoxmlReader.parse(it) }?.documentElement?.kids("style")?.forEach { s ->
            val id = s.wAttr("styleId") ?: return@forEach
            val name = s.kid("name")?.wAttr("val")?.lowercase()
            ParaStyle.values().firstOrNull { st -> st.wordName != null && (st.wordName.lowercase() == name || st.styleId == id) }?.let { styles[id] = it }
        }
        val lists = HashMap<String, Map<Int, ListKind>>()
        parts["word/numbering.xml"]?.let { OoxmlReader.parse(it) }?.documentElement?.let { root ->
            val abstract = root.kids("abstractNum").associate { a ->
                a.wAttr("abstractNumId") to a.kids("lvl").associate { l ->
                    (l.wAttr("ilvl")?.toIntOrNull() ?: 0) to when (l.kid("numFmt")?.wAttr("val")) {
                        "bullet" -> ListKind.BULLET
                        "none" -> ListKind.NONE
                        else -> ListKind.NUMBER
                    }
                }
            }
            root.kids("num").forEach { n -> n.wAttr("numId")?.let { id -> lists[id] = abstract[n.kid("abstractNumId")?.wAttr("val")].orEmpty() } }
        }
        return Context(styles, lists)
    }

    // ------------------------------------------------------------------ read

    fun read(file: File): Read = read(parts(file))

    private fun charFormat(rPr: Element?): CharFormat {
        if (rPr == null) return CharFormat()
        val fonts = rPr.kid("rFonts")
        return CharFormat(
            bold = on(rPr.kid("b")) ?: on(rPr.kid("bCs")) ?: false,
            italic = on(rPr.kid("i")) ?: on(rPr.kid("iCs")) ?: false,
            underline = rPr.kid("u")?.let { it.wAttr("val") != "none" } ?: false,
            strike = on(rPr.kid("strike")) ?: on(rPr.kid("dstrike")) ?: false,
            font = fonts?.let { it.wAttr("ascii") ?: it.wAttr("hAnsi") ?: it.wAttr("cs") },
            sizePt = (rPr.kid("sz") ?: rPr.kid("szCs"))?.wAttr("val")?.toFloatOrNull()?.div(2f),
            color = hex(rPr.kid("color")?.wAttr("val")),
            highlight = rPr.kid("highlight")?.wAttr("val")?.let { RichColors.highlightOf(it) }
        )
    }

    private fun paraFormat(pPr: Element?, ctx: Context): ParaFormat {
        if (pPr == null) return ParaFormat()
        val style = pPr.kid("pStyle")?.wAttr("val")?.let { ctx.styles[it] } ?: ParaStyle.NORMAL
        val bidi = pPr.kid("bidi")
        val dir = when (on(bidi)) { true -> ParaDir.RTL; false -> ParaDir.LTR; null -> ParaDir.AUTO }
        val align = when (pPr.kid("jc")?.wAttr("val")) {
            "left", "start" -> ParaAlign.START
            "right", "end" -> ParaAlign.END
            "center" -> ParaAlign.CENTER
            "both", "distribute" -> ParaAlign.JUSTIFY
            else -> ParaAlign.NONE
        }
        val numPr = pPr.kid("numPr")
        val numId = numPr?.kid("numId")?.wAttr("val")
        val ilvl = numPr?.kid("ilvl")?.wAttr("val")?.toIntOrNull() ?: 0
        val list = if (numId == null || numId == "0") ListKind.NONE else ctx.lists[numId]?.get(ilvl) ?: ListKind.NUMBER
        val ind = pPr.kid("ind")
        val level = if (list != ListKind.NONE) ilvl.coerceIn(0, 8)
        else ((ind?.wAttr("left") ?: ind?.wAttr("start"))?.toIntOrNull() ?: 0).let { (it / 720f).roundToInt() }.coerceIn(0, 8)
        val sp = pPr.kid("spacing")
        val line = sp?.wAttr("line")?.toIntOrNull()?.takeIf { (sp.wAttr("lineRule") ?: "auto") == "auto" }
        return ParaFormat(
            style = style, align = align, dir = dir, list = list, level = level,
            importedLine = line != null,
            lineSpacing = line?.let { (it / 240f * 100).roundToInt() / 100f },
            beforePt = sp?.wAttr("before")?.toIntOrNull()?.let { (it / 20f).roundToInt() },
            afterPt = sp?.wAttr("after")?.toIntOrNull()?.let { (it / 20f).roundToInt() }
        )
    }

    private val SIMPLE_PARA_CHILDREN = setOf("pPr", "r", "bookmarkStart", "bookmarkEnd", "proofErr", "permStart", "permEnd", "commentRangeStart", "commentRangeEnd")
    private val SIMPLE_RUN_CHILDREN = setOf("rPr", "t", "tab", "br", "cr", "lastRenderedPageBreak", "softHyphen")

    /** Text of a run's content (t, tab, line breaks); false when it holds anything else. */
    private fun runText(r: Element, sb: StringBuilder): Boolean {
        var simple = true
        for (c in elements(r)) {
            if (c.namespaceURI != W) { simple = false; continue }
            when (c.localName) {
                "t" -> sb.append(c.textContent)
                "tab" -> sb.append('\t')
                "br", "cr" -> sb.append(' ')
                "rPr", "lastRenderedPageBreak", "softHyphen" -> Unit
                else -> simple = false
            }
            if (c.localName !in SIMPLE_RUN_CHILDREN) simple = false
        }
        return simple
    }

    private fun readPara(p: Element, origin: Int?, ctx: Context, complex: MutableSet<Int>): RichPara {
        val runs = ArrayList<RichRun>()
        var simple = true
        fun collect(container: Element) {
            for (c in elements(container)) {
                if (c.namespaceURI != W) { simple = false; continue }
                when (c.localName) {
                    "r" -> {
                        val sb = StringBuilder()
                        if (!runText(c, sb)) simple = false
                        if (sb.isNotEmpty()) runs += RichRun(sb.toString(), charFormat(c.kid("rPr")))
                    }
                    "hyperlink", "smartTag", "ins", "fldSimple", "customXml", "moveTo", "sdt", "sdtContent", "dir", "bdo" -> { simple = false; collect(c) }
                    else -> if (c.localName !in SIMPLE_PARA_CHILDREN) simple = false
                }
            }
        }
        collect(p)
        if (!simple && origin != null) complex += origin
        // Neighbouring runs with the same format are one run in the workspace.
        val merged = ArrayList<RichRun>()
        for (r in runs) {
            val last = merged.lastOrNull()
            if (last != null && last.fmt == r.fmt) merged[merged.size - 1] = last.copy(text = last.text + r.text) else merged += r
        }
        return RichPara(merged, paraFormat(p.kid("pPr"), ctx), origin = origin)
    }

    private fun cellText(tc: Element): String = tc.getElementsByTagNameNS(W, "p").let { ps ->
        (0 until ps.length).joinToString("\n") { OoxmlReader.paragraphText(ps.item(it) as Element) }
    }

    /** Body-level tables in document order (their ordinal identifies a source table). */
    private fun topLevel(body: Element, out: MutableList<Element>) {
        for (c in elements(body)) {
            if (c.namespaceURI != W) continue
            when (c.localName) {
                "p", "tbl" -> out += c
                "sdt" -> c.kid("sdtContent")?.let { topLevel(it, out) }
                "customXml" -> topLevel(c, out)
            }
        }
    }

    /** A paragraph that is only a page break, or an empty paragraph drawn as a separator line (bottom border). */
    private fun breakKind(p: Element): BreakKind? {
        if (p.kid("pPr")?.kid("sectPr") != null) return null // a section break stays a paragraph
        val texts = p.getElementsByTagNameNS(W, "t")
        if ((0 until texts.length).any { texts.item(it).textContent.isNotEmpty() }) return null
        if (p.getElementsByTagNameNS(W, "tab").length > 0 || p.getElementsByTagNameNS(W, "drawing").length > 0) return null
        val brs = p.getElementsByTagNameNS(W, "br")
        val pageBreaks = (0 until brs.length).count { (brs.item(it) as Element).getAttributeNS(W, "type") == "page" }
        if (pageBreaks == 1 && brs.length == 1) return BreakKind.PAGE
        if (brs.length == 0 && p.kid("pPr")?.kid("pBdr")?.kid("bottom") != null) return BreakKind.RULE
        return null
    }

    fun read(parts: Map<String, ByteArray>): Read {
        val doc = OoxmlReader.parse(parts["word/document.xml"] ?: throw OfficeReadException("no_document"))
        val body = doc.documentElement.kid("body") ?: throw OfficeReadException("no_document")
        val ctx = context(parts)
        val index = IdentityHashMap<Element, Int>()
        OoxmlReader.bodyParagraphs(doc).forEachIndexed { i, p -> index[p] = i }
        val top = ArrayList<Element>().also { topLevel(body, it) }
        val complex = HashSet<Int>()
        val items = ArrayList<DocItem>()
        val pending = ArrayList<RichPara>()
        var tables = 0
        fun flush() { if (pending.isNotEmpty()) { items += DocItem.Text(pending.toList()); pending.clear() } }
        for (e in top) {
            if (e.localName == "p") {
                val kind = breakKind(e)
                if (kind != null) { flush(); items += DocItem.Break(kind, index[e]) } else pending += readPara(e, index[e], ctx, complex)
            } else {
                flush()
                val rows = e.kids("tr").map { tr -> tr.kids("tc").map(::cellText) }
                val rtl = e.kid("tblPr")?.kid("bidiVisual") != null || RichText.mostlyRtl(rows.flatten().joinToString(" "))
                items += DocItem.Table(rows, block = tables++, rtl = rtl, editable = false)
            }
        }
        flush()
        if (items.none { it is DocItem.Text }) items += DocItem.Text(listOf(RichPara(emptyList())))
        return Read(RichDoc(items), complex)
    }

    // ------------------------------------------------------------------ write helpers

    private val RPR_ORDER = listOf(
        "rStyle", "rFonts", "b", "bCs", "i", "iCs", "caps", "smallCaps", "strike", "dstrike", "outline", "shadow", "emboss", "imprint",
        "noProof", "snapToGrid", "vanish", "webHidden", "color", "spacing", "w", "kern", "position", "sz", "szCs", "highlight", "u",
        "effect", "bdr", "shd", "fitText", "vertAlign", "rtl", "cs", "em", "lang", "eastAsianLayout", "specVanish", "oMath"
    )
    private val PPR_ORDER = listOf(
        "pStyle", "keepNext", "keepLines", "pageBreakBefore", "framePr", "widowControl", "numPr", "suppressLineNumbers", "pBdr", "shd",
        "tabs", "suppressAutoHyphens", "kinsoku", "wordWrap", "overflowPunct", "topLinePunct", "autoSpaceDE", "autoSpaceDN", "bidi",
        "adjustRightInd", "snapToGrid", "spacing", "ind", "contextualSpacing", "mirrorIndents", "suppressOverlap", "jc", "textDirection",
        "textAlignment", "textboxTightWrap", "outlineLvl", "divId", "cnfStyle", "rPr", "sectPr", "pPrChange"
    )

    /** Inserts [child] into [parent] at its place in the schema order [order] (unknown children keep their place). */
    private fun insertOrdered(parent: Element, child: Element, order: List<String>) {
        val rank = order.indexOf(child.localName)
        var n = parent.firstChild
        while (n != null) {
            if (n is Element && n.namespaceURI == W) {
                val r = order.indexOf(n.localName)
                if (r > rank) { parent.insertBefore(child, n); return }
            }
            n = n.nextSibling
        }
        parent.appendChild(child)
    }

    private fun Document.w(local: String, vararg attrs: Pair<String, String>): Element =
        createElementNS(W, "w:$local").also { e -> attrs.forEach { (k, v) -> e.setAttributeNS(W, "w:$k", v) } }

    private fun removeKids(e: Element, vararg names: String) = names.forEach { n -> e.kids(n).forEach { e.removeChild(it) } }

    private fun hasArabic(s: String) = s.any { it in '؀'..'ۿ' || it in 'ݐ'..'ݿ' || it in 'ࢠ'..'ࣿ' }

    /** Changes the run properties [rPr] from [from] to [to], one property at a time; adds w:rtl to Arabic text. */
    private fun applyChar(rPr: Element, from: CharFormat, to: CharFormat, arabic: Boolean) {
        val d = rPr.ownerDocument
        fun put(vararg e: Element) = e.forEach { insertOrdered(rPr, it, RPR_ORDER) }
        if (from.bold != to.bold) { removeKids(rPr, "b", "bCs"); if (to.bold) put(d.w("b"), d.w("bCs")) else put(d.w("b", "val" to "0"), d.w("bCs", "val" to "0")) }
        if (from.italic != to.italic) { removeKids(rPr, "i", "iCs"); if (to.italic) put(d.w("i"), d.w("iCs")) else put(d.w("i", "val" to "0"), d.w("iCs", "val" to "0")) }
        if (from.underline != to.underline) { removeKids(rPr, "u"); put(d.w("u", "val" to if (to.underline) "single" else "none")) }
        if (from.strike != to.strike) { removeKids(rPr, "strike", "dstrike"); if (to.strike) put(d.w("strike")) }
        if (from.font != to.font) { removeKids(rPr, "rFonts"); to.font?.let { f -> put(d.w("rFonts", "ascii" to f, "hAnsi" to f, "cs" to f)) } }
        if (from.sizePt != to.sizePt) {
            removeKids(rPr, "sz", "szCs")
            to.sizePt?.let { s -> val hp = (s * 2).roundToInt().toString(); put(d.w("sz", "val" to hp), d.w("szCs", "val" to hp)) }
        }
        if (from.color != to.color) { removeKids(rPr, "color"); to.color?.let { put(d.w("color", "val" to hexOf(it))) } }
        if (from.highlight != to.highlight) { removeKids(rPr, "highlight"); to.highlight?.let { RichColors.highlightName(it) }?.let { put(d.w("highlight", "val" to it)) } }
        if (arabic && rPr.kid("rtl") == null) put(d.w("rtl"))
    }

    private fun jcValue(a: ParaAlign): String? = when (a) {
        // Word reads left/right of a right-to-left paragraph as its start/end.
        ParaAlign.START -> "left"
        ParaAlign.END -> "right"
        ParaAlign.CENTER -> "center"
        ParaAlign.JUSTIFY -> "both"
        ParaAlign.NONE -> null
    }

    private fun pPrOf(p: Element): Element = p.kid("pPr") ?: p.ownerDocument.w("pPr").also { p.insertBefore(it, p.firstChild) }

    /** Changes the paragraph properties of [p] from [from] to [to], one property at a time. */
    private fun applyPara(p: Element, from: ParaFormat, fromRtl: Boolean, to: ParaFormat, toRtl: Boolean, text: String, out: Output, numId: String?) {
        val d = p.ownerDocument
        val pPr = pPrOf(p)
        fun put(e: Element) = insertOrdered(pPr, e, PPR_ORDER)
        if (from.style != to.style) {
            removeKids(pPr, "pStyle")
            if (to.style != ParaStyle.NORMAL) put(d.w("pStyle", "val" to out.styleId(to.style)))
        }
        if (from.dir != to.dir || fromRtl != toRtl) {
            removeKids(pPr, "bidi")
            when {
                toRtl -> put(d.w("bidi"))
                // Left to right chosen on purpose: written, so the choice is kept (and read back) as such.
                to.dir == ParaDir.LTR -> put(d.w("bidi", "val" to "0"))
            }
        }
        if (from.align != to.align) { removeKids(pPr, "jc"); jcValue(to.align)?.let { put(d.w("jc", "val" to it)) } }
        if (from.list != to.list || from.level != to.level || numId != null) {
            removeKids(pPr, "numPr")
            if (to.list != ListKind.NONE && numId != null) {
                val np = d.w("numPr")
                np.appendChild(d.w("ilvl", "val" to to.level.coerceIn(0, 8).toString()))
                np.appendChild(d.w("numId", "val" to numId))
                put(np)
            }
            if (to.list == ListKind.NONE && (from.level != to.level || from.list != ListKind.NONE)) {
                removeKids(pPr, "ind")
                if (to.level > 0) put(d.w("ind", "left" to (to.level * 720).toString()))
            } else if (to.list != ListKind.NONE && from.list == ListKind.NONE) {
                removeKids(pPr, "ind") // the list level gives the indentation
            }
        }
        if (from.lineSpacing != to.lineSpacing || from.beforePt != to.beforePt || from.afterPt != to.afterPt) {
            val sp = pPr.kid("spacing") ?: d.w("spacing").also { put(it) }
            fun set(name: String, v: String?) { if (v == null) sp.removeAttributeNS(W, name) else sp.setAttributeNS(W, "w:$name", v) }
            if (from.lineSpacing != to.lineSpacing) {
                set("line", to.lineSpacing?.let { (it * 240).roundToInt().toString() })
                set("lineRule", to.lineSpacing?.let { "auto" })
            }
            if (from.beforePt != to.beforePt) set("before", to.beforePt?.let { (it * 20).toString() })
            if (from.afterPt != to.afterPt) set("after", to.afterPt?.let { (it * 20).toString() })
            if (sp.attributes.length == 0) pPr.removeChild(sp)
        }
        if (!pPr.hasChildNodes()) p.removeChild(pPr)
    }

    /** Appends the text pieces of [text] to run [r]: tabs and line breaks become w:tab and w:br. */
    private fun appendText(r: Element, text: String) {
        val d = r.ownerDocument
        val sb = StringBuilder()
        fun flush() {
            if (sb.isEmpty()) return
            val t = d.w("t")
            t.setAttributeNS(XML_NS, "xml:space", "preserve")
            t.textContent = sb.toString()
            r.appendChild(t)
            sb.setLength(0)
        }
        for (c in text) when (c) {
            '\t' -> { flush(); r.appendChild(d.w("tab")) }
            ' ' -> { flush(); r.appendChild(d.w("br")) }
            else -> sb.append(c)
        }
        flush()
    }

    private fun newRun(d: Document, text: String, fmt: CharFormat, rPrTemplate: Element?, templateFmt: CharFormat): Element {
        val r = d.w("r")
        val rPr = (rPrTemplate?.cloneNode(true) as? Element) ?: d.w("rPr")
        applyChar(rPr, if (rPrTemplate != null) templateFmt else CharFormat(), fmt, hasArabic(text))
        if (rPr.hasChildNodes()) r.appendChild(rPr)
        appendText(r, text)
        return r
    }

    private fun newParagraph(d: Document, para: RichPara, out: Output, numId: String?): Element {
        val p = d.w("p")
        applyPara(p, ParaFormat(), false, para.fmt, para.rtl, para.text, out, numId)
        para.runs.filter { it.text.isNotEmpty() }.forEach { p.appendChild(newRun(d, it.text, it.fmt, null, CharFormat())) }
        return p
    }

    private fun newTable(d: Document, t: DocItem.Table): Element {
        val cols = t.rows.maxOfOrNull { it.size }?.coerceAtLeast(1) ?: 1
        val width = 9000 / cols
        val tbl = d.w("tbl")
        val pr = d.w("tblPr")
        if (t.rtl) pr.appendChild(d.w("bidiVisual"))
        pr.appendChild(d.w("tblW", "w" to "5000", "type" to "pct"))
        val borders = d.w("tblBorders")
        listOf("top", "left", "bottom", "right", "insideH", "insideV").forEach { borders.appendChild(d.w(it, "val" to "single", "sz" to "4", "space" to "0", "color" to "auto")) }
        pr.appendChild(borders)
        tbl.appendChild(pr)
        val grid = d.w("tblGrid")
        repeat(cols) { grid.appendChild(d.w("gridCol", "w" to width.toString())) }
        tbl.appendChild(grid)
        for (row in t.rows) {
            val tr = d.w("tr")
            for (c in 0 until cols) {
                val tc = d.w("tc")
                val tcPr = d.w("tcPr")
                tcPr.appendChild(d.w("tcW", "w" to width.toString(), "type" to "dxa"))
                tc.appendChild(tcPr)
                val text = row.getOrElse(c) { "" }
                text.split('\n').forEach { line ->
                    val p = d.w("p")
                    if (RichText.mostlyRtl(line)) p.appendChild(d.w("pPr").also { it.appendChild(d.w("bidi")) })
                    if (line.isNotEmpty()) p.appendChild(newRun(d, line, CharFormat(), null, CharFormat()))
                    tc.appendChild(p)
                }
                tr.appendChild(tc)
            }
            tbl.appendChild(tr)
        }
        return tbl
    }

    private fun newBreak(d: Document, kind: BreakKind): Element {
        val p = d.w("p")
        if (kind == BreakKind.PAGE) p.appendChild(d.w("r").also { it.appendChild(d.w("br", "type" to "page")) })
        else {
            val pPr = d.w("pPr")
            val bdr = d.w("pBdr")
            bdr.appendChild(d.w("bottom", "val" to "single", "sz" to "6", "space" to "1", "color" to "auto"))
            pPr.appendChild(bdr)
            p.appendChild(pPr)
        }
        return p
    }

    // ------------------------------------------------------------------ output package parts (styles, numbering)

    /** The parts a write may add to or change in the package. */
    private class Output(val parts: Map<String, ByteArray>) {
        val changed = LinkedHashMap<String, ByteArray>()
        private var styles: Document? = null
        // Set when a style is added: a styles part only read (to find a style) is kept byte for byte.
        private var stylesChanged = false
        private var numbering: Document? = null
        private val styleIds = HashMap<ParaStyle, String>()
        private var bulletNum: String? = null
        private var decimalAbstract: String? = null
        private var nextNum = 0
        private var nextAbstract = 0

        private fun stylesDoc(): Document = styles ?: (parts["word/styles.xml"]?.let { OoxmlReader.parse(it) }
            ?: OoxmlReader.parse("<w:styles xmlns:w=\"$W\"/>".toByteArray()).also { addPart("word/styles.xml", REL_STYLES, "application/vnd.openxmlformats-officedocument.wordprocessingml.styles+xml") })
            .also { styles = it }

        private fun numberingDoc(): Document = numbering ?: (parts["word/numbering.xml"]?.let { OoxmlReader.parse(it) }
            ?: OoxmlReader.parse("<w:numbering xmlns:w=\"$W\"/>".toByteArray()).also { addPart("word/numbering.xml", REL_NUMBERING, "application/vnd.openxmlformats-officedocument.wordprocessingml.numbering+xml") })
            .also { doc ->
                numbering = doc
                val root = doc.documentElement
                nextAbstract = (root.kids("abstractNum").mapNotNull { it.wAttr("abstractNumId")?.toIntOrNull() }.maxOrNull() ?: -1) + 1
                nextNum = (root.kids("num").mapNotNull { it.wAttr("numId")?.toIntOrNull() }.maxOrNull() ?: 0) + 1
            }

        private val pendingRels = ArrayList<Pair<String, String>>()
        private val pendingTypes = ArrayList<Pair<String, String>>()
        private fun addPart(name: String, relType: String, contentType: String) {
            pendingRels += relType to name.removePrefix("word/")
            pendingTypes += "/$name" to contentType
        }

        /** The style id of [style] in the package (Word's built-in style found by name, or added). */
        fun styleId(style: ParaStyle): String = styleIds.getOrPut(style) {
            val doc = stylesDoc()
            val root = doc.documentElement
            val existing = root.kids("style").firstOrNull { s ->
                s.wAttr("type") != "character" && s.wAttr("type") != "table" &&
                    (s.kid("name")?.wAttr("val")?.equals(style.wordName, true) == true)
            }
            existing?.wAttr("styleId") ?: run {
                val ids = root.kids("style").mapNotNull { it.wAttr("styleId") }.toSet()
                var id = style.styleId!!
                if (id in ids) id += "SB"
                root.appendChild(styleElement(doc, style, id))
                stylesChanged = true
                id
            }
        }

        private fun styleElement(d: Document, style: ParaStyle, id: String): Element {
            val s = d.w("style", "type" to "paragraph", "styleId" to id)
            s.appendChild(d.w("name", "val" to style.wordName!!))
            s.appendChild(d.w("basedOn", "val" to "Normal"))
            s.appendChild(d.w("next", "val" to "Normal"))
            s.appendChild(d.w("qFormat"))
            val (size, before, after, outline) = when (style) {
                ParaStyle.TITLE -> listOf(56, 0, 120, -1)
                ParaStyle.SUBTITLE -> listOf(30, 0, 160, -1)
                ParaStyle.HEADING1 -> listOf(32, 360, 120, 0)
                ParaStyle.HEADING2 -> listOf(28, 240, 80, 1)
                else -> listOf(24, 200, 60, 2)
            }
            val pPr = d.w("pPr")
            if (outline >= 0) pPr.appendChild(d.w("keepNext"))
            pPr.appendChild(d.w("spacing", "before" to before.toString(), "after" to after.toString()))
            if (outline >= 0) pPr.appendChild(d.w("outlineLvl", "val" to outline.toString()))
            s.appendChild(pPr)
            val rPr = d.w("rPr")
            if (style != ParaStyle.SUBTITLE) { rPr.appendChild(d.w("b")); rPr.appendChild(d.w("bCs")) } else { rPr.appendChild(d.w("i")); rPr.appendChild(d.w("iCs")) }
            if (style == ParaStyle.SUBTITLE) rPr.appendChild(d.w("color", "val" to "595959"))
            rPr.appendChild(d.w("sz", "val" to size.toString()))
            rPr.appendChild(d.w("szCs", "val" to size.toString()))
            s.appendChild(rPr)
            return s
        }

        private fun abstractNum(d: Document, bullet: Boolean): String {
            val id = (nextAbstract++).toString()
            val a = d.w("abstractNum", "abstractNumId" to id)
            a.appendChild(d.w("multiLevelType", "val" to "hybridMultilevel"))
            for (l in 0..8) {
                val lvl = d.w("lvl", "ilvl" to l.toString())
                lvl.appendChild(d.w("start", "val" to "1"))
                lvl.appendChild(d.w("numFmt", "val" to if (bullet) "bullet" else "decimal"))
                lvl.appendChild(d.w("lvlText", "val" to if (bullet) "•" else "%${l + 1}."))
                lvl.appendChild(d.w("lvlJc", "val" to "left"))
                val pPr = d.w("pPr")
                pPr.appendChild(d.w("ind", "left" to (720 * (l + 1)).toString(), "hanging" to "360"))
                lvl.appendChild(pPr)
                a.appendChild(lvl)
            }
            // abstractNum elements come before num elements.
            val root = d.documentElement
            val firstNum = root.kids("num").firstOrNull()
            if (firstNum != null) root.insertBefore(a, firstNum) else root.appendChild(a)
            return id
        }

        private fun num(d: Document, abstract: String, restart: Boolean): String {
            val id = (nextNum++).toString()
            val n = d.w("num", "numId" to id)
            n.appendChild(d.w("abstractNumId", "val" to abstract))
            if (restart) {
                val o = d.w("lvlOverride", "ilvl" to "0")
                o.appendChild(d.w("startOverride", "val" to "1"))
                n.appendChild(o)
            }
            d.documentElement.appendChild(n)
            return id
        }

        /** A numbering instance: one shared for bullets, a new one (restarting at 1) for each numbered list. */
        fun newNum(kind: ListKind): String {
            val d = numberingDoc()
            return if (kind == ListKind.BULLET) bulletNum ?: num(d, abstractNum(d, true), false).also { bulletNum = it }
            else num(d, decimalAbstract ?: abstractNum(d, false).also { decimalAbstract = it }, true)
        }

        /** Serializes the changed parts, with the relationships and content types of added parts. */
        fun finish(document: Document) {
            changed["word/document.xml"] = serialize(document)
            styles?.takeIf { stylesChanged }?.let { changed["word/styles.xml"] = serialize(it) }
            numbering?.let { changed["word/numbering.xml"] = serialize(it) }
            if (pendingRels.isNotEmpty()) {
                val relsName = "word/_rels/document.xml.rels"
                val rels = parts[relsName]?.let { OoxmlReader.parse(it) } ?: OoxmlReader.parse("<Relationships xmlns=\"$REL_NS\"/>".toByteArray())
                val root = rels.documentElement
                val ids = (0 until root.childNodes.length).mapNotNull { (root.childNodes.item(it) as? Element)?.getAttribute("Id") }.toSet()
                for ((type, target) in pendingRels) {
                    var n = 1
                    while ("rIdSb$n" in ids) n++
                    val e = rels.createElementNS(REL_NS, "Relationship")
                    e.setAttribute("Id", "rIdSb$n"); e.setAttribute("Type", type); e.setAttribute("Target", target)
                    root.appendChild(e)
                }
                changed[relsName] = serialize(rels)
                val typesName = "[Content_Types].xml"
                val types = parts[typesName]?.let { OoxmlReader.parse(it) } ?: OoxmlReader.parse("<Types xmlns=\"$CT_NS\"/>".toByteArray())
                for ((part, ct) in pendingTypes) {
                    val e = types.createElementNS(CT_NS, "Override")
                    e.setAttribute("PartName", part); e.setAttribute("ContentType", ct)
                    types.documentElement.appendChild(e)
                }
                changed[typesName] = serialize(types)
            }
        }
    }

    /** Numbering instance of each list paragraph that must be (re)written: one per run of consecutive items of a kind. */
    private fun listNums(paras: List<RichPara>, needsWrite: (RichPara) -> Boolean, existing: (RichPara) -> String?, out: Output): IdentityHashMap<RichPara, String> {
        val result = IdentityHashMap<RichPara, String>()
        var i = 0
        while (i < paras.size) {
            val kind = paras[i].fmt.list
            if (kind == ListKind.NONE) { i++; continue }
            var j = i
            while (j < paras.size && paras[j].fmt.list == kind) j++
            val run = paras.subList(i, j)
            if (run.any(needsWrite)) {
                val id = run.firstNotNullOfOrNull { p -> if (!needsWrite(p)) existing(p) else null } ?: out.newNum(kind)
                run.filter(needsWrite).forEach { result[it] = id }
            }
            i = j
        }
        return result
    }

    /** Paragraph runs of the workspace document, with a null between items that break a list (tables, breaks). */
    private fun paragraphSequence(doc: RichDoc): List<RichPara?> = doc.items.flatMap { i -> if (i is DocItem.Text) i.paras else listOf(null) }

    private fun listNumsAcrossItems(doc: RichDoc, needsWrite: (RichPara) -> Boolean, existing: (RichPara) -> String?, out: Output): IdentityHashMap<RichPara, String> {
        val seq = paragraphSequence(doc)
        val result = IdentityHashMap<RichPara, String>()
        var start = 0
        for (k in 0..seq.size) {
            if (k == seq.size || seq[k] == null) {
                if (k > start) result.putAll(listNums(seq.subList(start, k).filterNotNull(), needsWrite, existing, out))
                start = k + 1
            }
        }
        return result
    }

    // ------------------------------------------------------------------ write: whole content into a package

    /**
     * Writes [doc] into a copy of [base] (a template, or a package made by the app's Word
     * engine): the body is replaced (its final section properties, i.e. page size, margins,
     * headers and footers, are kept) and every other part is copied.
     */
    fun writeIntoPackage(base: File, target: File, doc: RichDoc) {
        val parts = parts(base)
        val d = OoxmlReader.parse(parts["word/document.xml"] ?: throw OfficeReadException("no_document"))
        val body = d.documentElement.kid("body") ?: throw OfficeReadException("no_document")
        val sectPr = elements(body).lastOrNull { it.namespaceURI == W && it.localName == "sectPr" }
        elements(body).filter { it !== sectPr }.forEach { body.removeChild(it) }
        val out = Output(parts)
        val nums = listNumsAcrossItems(doc, { true }, { null }, out)
        for (item in doc.items) {
            val els = when (item) {
                is DocItem.Text -> item.paras.map { newParagraph(d, it, out, nums[it]) }
                is DocItem.Table -> listOf(newTable(d, item))
                is DocItem.Break -> listOf(newBreak(d, item.kind))
            }
            els.forEach { if (sectPr != null) body.insertBefore(it, sectPr) else body.appendChild(it) }
        }
        out.finish(d)
        rewrite(base, target, out.changed)
    }

    // ------------------------------------------------------------------ write: Keep Source Formatting

    class KeepSourceResult(
        /** Paragraphs whose text was changed but whose new formatting could not be written (fields, links, images...). */
        val formatNotApplied: Int,
        val paragraphsChanged: Int
    )

    /**
     * A copy of [source] where the workspace changes ([doc], compared with [base], both read from
     * [source]) are applied: unchanged paragraphs, tables and every other part stay byte for byte.
     */
    fun writeKeepSource(source: File, target: File, base: Read, doc: RichDoc): KeepSourceResult {
        val baseByOrigin = base.doc.paragraphs.filter { it.origin != null }.associateBy { it.origin!! }
        val newParas = doc.paragraphs
        val kept = newParas.mapNotNull { it.origin }.toSet()

        // 1. Paragraphs with fields, links or images: their text is replaced run by run (the existing editor).
        var formatNotApplied = 0
        val replacements = ArrayList<com.example.agent.files.TextReplacement>()
        for (p in newParas) {
            val o = p.origin ?: continue
            if (o !in base.complex) continue
            val b = baseByOrigin[o] ?: continue
            if (b.text != p.text) ReformatCore.minimalReplacement(o, b.text, p.text)?.let { replacements += it }
            val expected = RichEditing.applyText(DocItem.Text(listOf(b)), p.text).paras[0].runs
            if (expected != p.runs) formatNotApplied++
        }
        val stage = if (replacements.isEmpty()) source else File(target.parentFile, target.name + ".text").also {
            val r = DocxCopyEditor.writeCopyReplacing(source, it, replacements)
            if (r.skipped.isNotEmpty()) { it.delete(); throw ReformatException("edit_not_applied") }
        }
        try {
            val parts = parts(stage)
            val d = OoxmlReader.parse(parts["word/document.xml"] ?: throw OfficeReadException("no_document"))
            val body = d.documentElement.kid("body") ?: throw OfficeReadException("no_document")
            val paragraphs = OoxmlReader.bodyParagraphs(d)
            val top = ArrayList<Element>().also { topLevel(body, it) }
            val sourceTables = top.filter { it.localName == "tbl" }
            val ctx = context(parts)
            val out = Output(parts)

            fun changed(p: RichPara): Boolean = p.origin == null || baseByOrigin[p.origin] != p
            val nums = listNumsAcrossItems(doc,
                needsWrite = { p -> p.fmt.list != ListKind.NONE && (p.origin == null || baseByOrigin[p.origin]?.fmt?.let { it.list != p.fmt.list || it.level != p.fmt.level } != false) },
                existing = { p -> p.origin?.let { o -> paragraphs.getOrNull(o)?.kid("pPr")?.kid("numPr")?.kid("numId")?.wAttr("val") } },
                out = out)

            var count = 0
            var last: Element? = null
            fun insertAfter(e: Element) {
                val anchor = last
                if (anchor != null) anchor.parentNode.insertBefore(e, anchor.nextSibling)
                else {
                    val first = top.firstOrNull() ?: elements(body).lastOrNull { it.localName == "sectPr" }
                    if (first != null) first.parentNode.insertBefore(e, first) else body.appendChild(e)
                }
                last = e
            }
            for (item in doc.items) when (item) {
                is DocItem.Text -> for (p in item.paras) {
                    val o = p.origin
                    val el = o?.let { paragraphs.getOrNull(it) }
                    if (el == null) { insertAfter(newParagraph(d, p, out, nums[p])); count++; continue }
                    last = el
                    val b = baseByOrigin[o] ?: continue
                    if (!changed(p)) continue
                    count++
                    val from = paraFormat(el.kid("pPr"), ctx)
                    applyPara(el, from, b.rtl, p.fmt, p.rtl, p.text, out, nums[p])
                    if (o !in base.complex && b.runs != p.runs) rewriteRuns(el, b, p)
                }
                is DocItem.Table -> {
                    val src = if (!item.editable) item.block?.let { sourceTables.getOrNull(it) } else null
                    if (src != null) last = src else { insertAfter(newTable(d, item)); count++ }
                }
                is DocItem.Break -> {
                    val src = item.origin?.let { paragraphs.getOrNull(it) }
                    if (src != null) last = src else { insertAfter(newBreak(d, item.kind)); count++ }
                }
            }
            // Source breaks the user removed.
            val keptBreaks = doc.items.mapNotNull { (it as? DocItem.Break)?.origin }.toSet()
            for (b in base.doc.items.mapNotNull { (it as? DocItem.Break)?.origin }) if (b !in keptBreaks) {
                paragraphs.getOrNull(b)?.let { it.parentNode?.removeChild(it); count++ }
            }
            // Source paragraphs the user deleted (a paragraph holding a section break keeps its place, emptied).
            for ((o, _) in baseByOrigin) if (o !in kept) {
                val el = paragraphs.getOrNull(o) ?: continue
                count++
                if (el.kid("pPr")?.kid("sectPr") != null) elements(el).filter { it.localName != "pPr" }.forEach { el.removeChild(it) }
                else el.parentNode?.removeChild(el)
            }
            out.finish(d)
            rewrite(stage, target, out.changed)
            return KeepSourceResult(formatNotApplied, count)
        } finally {
            if (stage !== source) stage.delete()
        }
    }

    /**
     * Replaces the text runs of paragraph [el] (read as [base]) with runs for [now]. Each new run
     * starts from the properties of the source run its characters come from, then only the
     * formatting the user changed is set; text before and after an edit keeps its source run.
     */
    private fun rewriteRuns(el: Element, base: RichPara, now: RichPara) {
        val d = el.ownerDocument
        val runs = el.kids("r")
        // The source run of every character of the paragraph's text.
        val runOf = ArrayList<Int>()
        val runFmt = runs.map { charFormat(it.kid("rPr")) }
        runs.forEachIndexed { i, r -> val sb = StringBuilder(); runText(r, sb); repeat(sb.length) { runOf += i } }
        val old = base.text
        val new = now.text
        val mapped = IntArray(new.length) { -1 }
        if (runOf.size == old.length) {
            var p = 0
            while (p < old.length && p < new.length && old[p] == new[p]) p++
            var s = 0
            while (s < old.length - p && s < new.length - p && old[old.length - 1 - s] == new[new.length - 1 - s]) s++
            for (k in 0 until p) mapped[k] = runOf[k]
            for (k in 0 until s) mapped[new.length - 1 - k] = runOf[old.length - 1 - k]
            val fill = when { p > 0 -> runOf[p - 1]; old.length - s < old.length -> runOf[old.length - s]; runOf.isNotEmpty() -> runOf[0]; else -> -1 }
            for (k in p until new.length - s) mapped[k] = fill
        }
        val formats = RichText.formats(now)
        val anchor: Node? = runs.firstOrNull() ?: el.kid("pPr")?.nextSibling
        var k = 0
        val created = ArrayList<Element>()
        while (k < new.length) {
            var j = k + 1
            while (j < new.length && mapped[j] == mapped[k] && formats[j] == formats[k]) j++
            val src = mapped[k]
            created += newRun(d, new.substring(k, j), formats[k], runs.getOrNull(src)?.kid("rPr"), runFmt.getOrNull(src) ?: CharFormat())
            k = j
        }
        created.forEach { r -> if (anchor != null) el.insertBefore(r, anchor) else el.appendChild(r) }
        runs.forEach { el.removeChild(it) }
        el.kids("proofErr").forEach { el.removeChild(it) }
    }

    // ------------------------------------------------------------------ verification

    private fun norm(p: RichPara) = Triple(
        p.text,
        p.runs.filter { it.text.isNotEmpty() }.flatMap { r -> List(r.text.length) { r.fmt } },
        p.fmt.copy(importedLine = false, dir = if (p.rtl) ParaDir.RTL else ParaDir.LTR)
    )

    /**
     * Paragraphs of [actual] (the generated file read back) whose text or formatting differs from
     * [expected] (the workspace); [skip]: source paragraphs whose formatting is known not to be
     * written (only their text is compared). Tables are compared cell by cell.
     */
    fun mismatches(expected: RichDoc, actual: RichDoc, skip: Set<Int> = emptySet()): Int {
        val e = expected.paragraphs
        val a = actual.paragraphs
        var bad = kotlin.math.abs(e.size - a.size)
        for (i in 0 until minOf(e.size, a.size)) {
            val x = norm(e[i])
            val y = norm(a[i])
            val ok = if (e[i].origin != null && e[i].origin in skip) x.first == y.first else x == y
            if (!ok) bad++
        }
        val et = expected.tables.map { t -> t.rows.map { r -> r.map { it.trim() } } }
        val at = actual.tables.map { t -> t.rows.map { r -> r.map { it.trim() } } }
        bad += kotlin.math.abs(et.size - at.size) + et.zip(at).count { (x, y) -> x != y }
        val eb = expected.items.filterIsInstance<DocItem.Break>().map { it.kind }
        val ab = actual.items.filterIsInstance<DocItem.Break>().map { it.kind }
        if (eb != ab) bad += maxOf(1, kotlin.math.abs(eb.size - ab.size))
        return bad
    }
}
