package com.example.reformat

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.os.Build
import android.text.Layout
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.StaticLayout
import android.text.TextDirectionHeuristics
import android.text.TextPaint
import android.text.style.AbsoluteSizeSpan
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.text.style.StrikethroughSpan
import android.text.style.StyleSpan
import android.text.style.TypefaceSpan
import android.text.style.UnderlineSpan
import com.example.document.pdf.PdfPagination
import com.example.template.domain.TemplateProfile
import java.io.File
import java.io.FileOutputStream

/**
 * The workspace document drawn as a PDF with Android's text engine (the same one as the editor):
 * bold, italic, underline, strikethrough, font family, size, color and highlight are text spans;
 * each paragraph has its own direction (Arabic shaped and ordered by the bidirectional algorithm,
 * never reversed by hand), alignment, indentation, list marker, line spacing and spacing; headings
 * follow the page profile's heading sizes. Page size and margins come from [profile]; its header,
 * footer and page numbers are drawn when [decorate].
 */
class RichPdf(private val profile: TemplateProfile, private val decorate: Boolean) {
    private val pageW = profile.pageWidthPt.takeIf { it > 0 } ?: 595
    private val pageH = profile.pageHeightPt.takeIf { it > 0 } ?: 842
    private val left = profile.marginLeftPt.coerceIn(18, pageW / 3).toFloat()
    private val right = profile.marginRightPt.coerceIn(18, pageW / 3).toFloat()
    private val top = profile.marginTopPt.coerceIn(18, pageH / 3).toFloat()
    private val bottom = profile.marginBottomPt.coerceIn(18, pageH / 3).toFloat()
    private val width = pageW - left - right
    private val base = profile.baseFontSizePt.coerceIn(8, 20).toFloat()

    private fun parseHex(hex: String, fallback: Int): Int = try { if (hex.isBlank()) fallback else Color.parseColor(hex) } catch (e: Exception) { fallback }
    private val textColor = parseHex(profile.textColorHex, Color.rgb(31, 41, 55))
    private val headingColor = parseHex(profile.headingColorHex, textColor)

    /** Fonts drawn with the nearest family the phone has (names that are not one of its families are noted). */
    val substitutedFonts = LinkedHashSet<String>()

    private fun familyName(font: String?): String? = when (RichFonts.familyOf(font)) {
        RichFonts.Family.SANS -> "sans-serif"
        RichFonts.Family.SERIF -> "serif"
        RichFonts.Family.MONO -> "monospace"
        null -> { if (font != null) substitutedFonts += font; null }
    }

    private fun sizeOf(style: ParaStyle): Float = when (style) {
        ParaStyle.NORMAL -> base
        ParaStyle.TITLE -> maxOf(profile.heading1SizePt * 1.4f, base * 2.2f)
        ParaStyle.SUBTITLE -> maxOf(profile.heading2SizePt.toFloat(), base * 1.3f)
        ParaStyle.HEADING1 -> maxOf(profile.heading1SizePt.toFloat(), base * 1.5f)
        ParaStyle.HEADING2 -> maxOf(profile.heading2SizePt.toFloat(), base * 1.25f)
        ParaStyle.HEADING3 -> (profile.heading3SizePt.takeIf { it > 0 }?.toFloat() ?: base * 1.1f)
    }

    private fun spanned(p: RichPara): CharSequence {
        val sb = SpannableStringBuilder()
        for (r in p.runs) {
            val start = sb.length
            sb.append(r.text.replace(' ', '\n'))
            val end = sb.length
            if (start == end) continue
            val f = r.fmt
            val flags = Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            val bold = f.bold || (p.fmt.style.isHeading && p.fmt.style != ParaStyle.SUBTITLE)
            val italic = f.italic || p.fmt.style == ParaStyle.SUBTITLE
            val style = when { bold && italic -> Typeface.BOLD_ITALIC; bold -> Typeface.BOLD; italic -> Typeface.ITALIC; else -> Typeface.NORMAL }
            if (style != Typeface.NORMAL) sb.setSpan(StyleSpan(style), start, end, flags)
            if (f.underline) sb.setSpan(UnderlineSpan(), start, end, flags)
            if (f.strike) sb.setSpan(StrikethroughSpan(), start, end, flags)
            familyName(f.font ?: profile.bodyFont)?.let { sb.setSpan(TypefaceSpan(it), start, end, flags) }
            f.sizePt?.let { sb.setSpan(AbsoluteSizeSpan(it.coerceIn(RichFonts.MIN_SIZE, RichFonts.MAX_SIZE).toInt().coerceAtLeast(1)), start, end, flags) }
            f.color?.let { sb.setSpan(ForegroundColorSpan(Color.rgb(it shr 16 and 255, it shr 8 and 255, it and 255)), start, end, flags) }
            f.highlight?.let { sb.setSpan(BackgroundColorSpan(Color.rgb(it shr 16 and 255, it shr 8 and 255, it and 255)), start, end, flags) }
        }
        return sb
    }

    private fun layout(text: CharSequence, paint: TextPaint, w: Int, rtl: Boolean, align: ParaAlign, spacing: Float): StaticLayout {
        val a = when (align) {
            ParaAlign.CENTER -> Layout.Alignment.ALIGN_CENTER
            ParaAlign.END -> Layout.Alignment.ALIGN_OPPOSITE
            else -> Layout.Alignment.ALIGN_NORMAL
        }
        val b = StaticLayout.Builder.obtain(text, 0, text.length, paint, w.coerceAtLeast(20))
            .setAlignment(a)
            .setTextDirection(if (rtl) TextDirectionHeuristics.RTL else TextDirectionHeuristics.LTR)
            .setLineSpacing(0f, spacing)
            .setIncludePad(true)
        if (align == ParaAlign.JUSTIFY && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) b.setJustificationMode(com.example.document.pdf.interWordJustification())
        return b.build()
    }

    internal interface Pages {
        fun start(info: PdfDocument.PageInfo): Canvas
        fun finish()
    }

    private lateinit var pages: Pages
    private lateinit var canvas: Canvas
    private var pageNo = 0
    private var y = 0f

    private val contentBottom get() = pageH - bottom
    private val fresh get() = contentBottom - top

    private fun newPage() {
        if (pageNo > 0) finishPage()
        pageNo++
        canvas = pages.start(PdfDocument.PageInfo.Builder(pageW, pageH, pageNo).create())
        y = top
    }

    private fun finishPage() {
        if (decorate) {
            val paint = TextPaint().apply { isAntiAlias = true; textSize = 8f; color = Color.GRAY }
            val c = canvas
            if (profile.headerText.isNotBlank()) {
                val l = layout(profile.headerText, paint, width.toInt(), RichText.mostlyRtl(profile.headerText), ParaAlign.START, 1f)
                c.save(); c.translate(left, (top - l.height - 6f).coerceAtLeast(6f)); l.draw(c); c.restore()
            }
            val footer = listOfNotNull(profile.footerText.takeIf { it.isNotBlank() }, if (profile.showPageNumbers) pageNo.toString() else null).joinToString("   ")
            if (footer.isNotEmpty()) {
                val l = layout(footer, paint, width.toInt(), RichText.mostlyRtl(footer), ParaAlign.CENTER, 1f)
                c.save(); c.translate(left, contentBottom + 8f); l.draw(c); c.restore()
            }
        }
        pages.finish()
    }

    private fun numbers(paras: List<RichPara>): List<String?> {
        val counters = IntArray(9)
        return paras.map { p ->
            when (p.fmt.list) {
                ListKind.NONE -> { counters.fill(0); null }
                ListKind.BULLET -> "•"
                ListKind.NUMBER -> {
                    val l = p.fmt.level.coerceIn(0, 8)
                    counters[l]++
                    for (k in l + 1 until 9) counters[k] = 0
                    "${counters[l]}."
                }
            }
        }
    }

    private fun drawParagraph(p: RichPara, marker: String?) {
        val paint = TextPaint().apply {
            isAntiAlias = true
            textSize = sizeOf(p.fmt.style)
            color = if (p.fmt.style.isHeading) headingColor else textColor
            familyName(profile.bodyFont)?.let { typeface = Typeface.create(it, Typeface.NORMAL) }
        }
        val rtl = p.rtl
        val indent = (p.fmt.level.coerceIn(0, 8) * 36f) + if (p.fmt.list != ListKind.NONE) 18f else 0f
        val w = (width - indent).toInt()
        val text = spanned(p).let { if (it.isEmpty()) " " else it }
        val spacing = p.fmt.lineSpacing ?: profile.lineSpacing.takeIf { it > 0f } ?: 1.15f
        val l = layout(text, paint, w, rtl, p.fmt.align, spacing)
        val before = (p.fmt.beforePt ?: if (p.fmt.style.isHeading) 10 else 0).toFloat()
        val after = (p.fmt.afterPt ?: profile.paragraphSpacingPt.takeIf { it >= 0 } ?: 6).toFloat()
        y += before
        if (y > contentBottom) newPage()
        val x = if (rtl) left else left + indent
        val bounds = IntArray(l.lineCount + 1) { i -> if (i < l.lineCount) l.getLineTop(i) else l.getLineBottom(l.lineCount - 1) }
        val chunks = PdfPagination.splitLines(bounds, contentBottom - y, fresh)
        var first = true
        for (c in chunks) {
            if (c.startsNewPage) newPage()
            val from = bounds[c.startLine].toFloat()
            val to = bounds[c.endLine].toFloat()
            canvas.save()
            canvas.translate(x, y - from)
            canvas.clipRect(0f, from, w.toFloat(), to)
            l.draw(canvas)
            canvas.restore()
            if (first && marker != null) {
                val mp = TextPaint(paint).apply { textAlign = if (rtl) Paint.Align.LEFT else Paint.Align.RIGHT }
                val baseline = y + l.getLineBaseline(0) - from
                if (rtl) canvas.drawText(marker, left + w + 4f, baseline, mp) else canvas.drawText(marker, x - 4f, baseline, mp)
            }
            first = false
            y += to - from
        }
        y += after
    }

    private fun drawTable(t: DocItem.Table) {
        val cols = t.rows.maxOfOrNull { it.size }?.coerceAtLeast(1) ?: return
        val cw = width / cols
        val pad = 4f
        val paint = TextPaint().apply { isAntiAlias = true; textSize = base * 0.95f; color = textColor; familyName(profile.bodyFont)?.let { typeface = Typeface.create(it, Typeface.NORMAL) } }
        val line = Paint().apply { color = parseHex(profile.tableBorderHex, Color.LTGRAY); strokeWidth = 0.7f; style = Paint.Style.STROKE }
        y += 4f
        for (row in t.rows) {
            val cells = (0 until cols).map { c ->
                val s = row.getOrElse(c) { "" }
                layout(s.ifEmpty { " " }, paint, (cw - 2 * pad).toInt(), RichText.mostlyRtl(s) || (s.isBlank() && t.rtl), ParaAlign.START, 1.1f)
            }
            val h = cells.maxOf { it.height } + 2 * pad
            if (y + h > contentBottom && y > top) newPage()
            cells.forEachIndexed { c, l ->
                // A right-to-left table starts at the right edge.
                val col = if (t.rtl) cols - 1 - c else c
                val x = left + col * cw
                canvas.drawRect(x, y, x + cw, y + h, line)
                canvas.save(); canvas.translate(x + pad, y + pad); canvas.clipRect(0f, 0f, cw - 2 * pad, h); l.draw(canvas); canvas.restore()
            }
            y += h
        }
        y += 8f
    }

    fun render(content: RichDoc, out: File) {
        out.parentFile?.mkdirs()
        val doc = PdfDocument()
        try {
            renderPages(content, object : Pages {
                lateinit var page: PdfDocument.Page
                override fun start(info: PdfDocument.PageInfo): Canvas {
                    page = doc.startPage(info)
                    return page.canvas
                }
                override fun finish() = doc.finishPage(page)
            })
            FileOutputStream(out).use { doc.writeTo(it) }
        } finally {
            doc.close()
        }
    }

    internal fun renderPages(content: RichDoc, output: Pages) {
        pages = output
        pageNo = 0
        newPage()
        for (item in content.items) when (item) {
            is DocItem.Text -> {
                val markers = numbers(item.paras)
                item.paras.forEachIndexed { i, p -> drawParagraph(p, markers[i]) }
            }
            is DocItem.Table -> drawTable(item)
            is DocItem.Break -> when (item.kind) {
                BreakKind.PAGE -> newPage()
                BreakKind.RULE -> {
                    if (y + 12f > contentBottom) newPage()
                    y += 6f
                    canvas.drawLine(left, y, left + width, y, Paint().apply { color = Color.GRAY; strokeWidth = 0.8f })
                    y += 6f
                }
            }
        }
        if (pageNo > 0) finishPage()
    }
}
