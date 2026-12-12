package com.example.reformat

/**
 * Editing of one text item: the editor shows its paragraphs as one text (paragraphs separated by
 * '\n') and reports the new text after each keystroke, cut or paste; formatting commands work on
 * a selection [start, end) of that text. Pure functions, unit-tested on the JVM.
 */
object RichEditing {
    val linePresets = listOf(1f, 1.15f, 1.5f, 2f, 2.5f, 3f)

    fun parseLine(input: String): Float? {
        val normalized = input.trim().map {
            when (it) {
                ',', '٫' -> '.'
                else -> it.digitToIntOrNull()?.digitToChar() ?: it
            }
        }.joinToString("")
        if (!Regex("[0-9]+([.][0-9]{1,2})?").matches(normalized)) return null
        return normalized.toFloatOrNull()?.takeIf { it in 0.5f..10f }
    }

    fun lineSpacing(doc: RichDoc, value: Float, defaultsOnly: Boolean = false): RichDoc {
        require(value.isFinite() && value > 0)
        return doc.copy(items = doc.items.map { item ->
            if (item is DocItem.Text) lineSpacing(item, value, defaultsOnly) else item
        })
    }

    fun lineSpacing(item: DocItem.Text, value: Float, defaultsOnly: Boolean): DocItem.Text {
        val paras = item.paras.map { p ->
            val f = p.fmt
            if ((defaultsOnly && f.lineSpacing != null && !f.importedLine) ||
                (f.lineSpacing == value && !f.importedLine)) p
            else p.copy(fmt = f.copy(lineSpacing = value, importedLine = false))
        }
        return if (paras == item.paras) item else item.copy(paras = paras)
    }

    fun text(t: DocItem.Text): String = t.paras.joinToString("\n") { it.text }

    /** Start offset of each paragraph in [text]. */
    fun starts(t: DocItem.Text): IntArray {
        val out = IntArray(t.paras.size)
        var at = 0
        t.paras.forEachIndexed { i, p -> out[i] = at; at += p.text.length + 1 }
        return out
    }

    /** Index of the paragraph that holds offset [pos] (a paragraph's end belongs to it). */
    fun paraAt(t: DocItem.Text, pos: Int): Int {
        val s = starts(t)
        var i = 0
        while (i + 1 < s.size && s[i + 1] <= pos) i++
        return i
    }

    /** Paragraphs touched by the selection [start, end) (the paragraph of the cursor when collapsed). */
    fun parasIn(t: DocItem.Text, start: Int, end: Int): IntRange {
        val a = minOf(start, end)
        val b = maxOf(start, end)
        val first = paraAt(t, a)
        // A selection ending right at the start of a paragraph does not take that paragraph.
        val last = if (b > a) paraAt(t, b - 1) else first
        return first..maxOf(first, last)
    }

    private fun charFormats(t: DocItem.Text): List<CharFormat?> {
        val out = ArrayList<CharFormat?>()
        t.paras.forEachIndexed { i, p ->
            if (i > 0) out += null
            out += RichText.formats(p)
        }
        return out
    }

    /** The format typed text takes at [pos]: the character before it in its paragraph, else the one after. */
    fun formatAt(t: DocItem.Text, pos: Int): CharFormat {
        val i = paraAt(t, pos)
        val p = t.paras[i]
        val off = (pos - starts(t)[i]).coerceIn(0, p.text.length)
        val f = RichText.formats(p)
        return when {
            off > 0 -> f[off - 1]
            f.isNotEmpty() -> f[0]
            else -> CharFormat()
        }
    }

    /** Formats of the selected characters (line breaks between paragraphs excluded). */
    fun selected(t: DocItem.Text, start: Int, end: Int): List<CharFormat> {
        val f = charFormats(t)
        val a = minOf(start, end).coerceIn(0, f.size)
        val b = maxOf(start, end).coerceIn(0, f.size)
        return f.subList(a, b).filterNotNull()
    }

    private fun rebuild(old: DocItem.Text, text: String, formats: List<CharFormat?>, metas: List<RichPara>): DocItem.Text {
        val lines = text.split('\n')
        require(lines.size == metas.size) { "paragraphs ${lines.size} != ${metas.size}" }
        var at = 0
        val paras = lines.mapIndexed { i, line ->
            val f = formats.subList(at, at + line.length).map { it ?: CharFormat() }
            at += line.length + 1
            metas[i].copy(runs = RichText.runs(line, f))
        }
        return old.copy(paras = paras)
    }

    /**
     * The item after the user's edit turned its text into [newText]. Unchanged text keeps its
     * formatting; typed text takes [insertion] (the format chosen with the toolbar while nothing
     * was selected), else the format of the text it is typed after. A new line splits a
     * paragraph (the new one continues its list and alignment; after a heading, it is normal
     * text); deleting a line break joins two paragraphs into the first one.
     */
    fun applyText(t: DocItem.Text, newText: String, insertion: CharFormat? = null): DocItem.Text {
        val old = text(t)
        if (old == newText) return t
        var p = 0
        val max = minOf(old.length, newText.length)
        while (p < max && old[p] == newText[p]) p++
        var s = 0
        while (s < old.length - p && s < newText.length - p && old[old.length - 1 - s] == newText[newText.length - 1 - s]) s++
        val removedEnd = old.length - s
        val inserted = newText.substring(p, newText.length - s)
        val typed = insertion ?: formatAt(t, p)
        val oldF = charFormats(t)
        val newF = ArrayList<CharFormat?>(newText.length)
        newF.addAll(oldF.subList(0, p))
        inserted.forEach { c -> newF += if (c == '\n') null else typed }
        newF.addAll(oldF.subList(removedEnd, old.length))

        val i0 = paraAt(t, p)
        val i1 = paraAt(t, removedEnd)
        val first = t.paras[i0]
        val breaks = inserted.count { it == '\n' }
        val starts = starts(t)
        val metas = ArrayList<RichPara>()
        metas.addAll(t.paras.subList(0, i0))
        val follow = first.fmt.copy(style = if (first.fmt.style.isHeading) ParaStyle.NORMAL else first.fmt.style)
        val textMovesDown = p == starts[i0] && removedEnd == p && breaks > 0 && inserted.endsWith('\n')
        if (textMovesDown) {
            // Enter at the start of a paragraph: empty paragraphs before it, the paragraph (and its source) moves down.
            repeat(breaks) { metas += RichPara(emptyList(), first.fmt.copy(), origin = null) }
            metas += first.copy(uncertain = false)
        } else {
            metas += first.copy(uncertain = false)
            repeat(breaks) { metas += RichPara(emptyList(), follow, origin = null) }
        }
        metas.addAll(t.paras.subList(i1 + 1, t.paras.size))
        return rebuild(t, newText, newF, metas)
    }

    /** Applies [change] to every selected character. */
    fun formatChars(t: DocItem.Text, start: Int, end: Int, change: (CharFormat) -> CharFormat): DocItem.Text {
        val a = minOf(start, end)
        val b = maxOf(start, end)
        if (a == b) return t
        val f = charFormats(t).toMutableList()
        for (k in a until minOf(b, f.size)) f[k] = f[k]?.let(change)
        return rebuild(t, text(t), f, t.paras)
    }

    /** Applies [change] to every paragraph the selection touches. */
    fun formatParas(t: DocItem.Text, start: Int, end: Int, change: (ParaFormat) -> ParaFormat): DocItem.Text {
        val range = parasIn(t, start, end)
        return t.copy(paras = t.paras.mapIndexed { i, p -> if (i in range) p.copy(fmt = change(p.fmt)) else p })
    }

    /** Clear formatting: plain characters and a normal paragraph (its direction is kept). */
    fun clearFormatting(t: DocItem.Text, start: Int, end: Int): DocItem.Text {
        val chars = formatChars(t, start, end) { CharFormat() }
        return formatParas(chars, start, end) { ParaFormat(dir = it.dir) }
    }

    /** Toggle state of a selection: on when every selected character has it (or the typing format when collapsed). */
    data class Selection(
        val bold: Boolean, val italic: Boolean, val underline: Boolean, val strike: Boolean,
        /** Common value of the selection, null when mixed or not set. */
        val font: String?, val sizePt: Float?, val color: Int?, val highlight: Int?,
        val para: ParaFormat, val rtl: Boolean, val mixedLine: Boolean
    )

    fun selection(t: DocItem.Text, start: Int, end: Int, pending: CharFormat? = null): Selection {
        val chars = if (start == end) listOf(pending ?: formatAt(t, start)) else selected(t, start, end).ifEmpty { listOf(formatAt(t, start)) }
        fun <T> common(get: (CharFormat) -> T): T? = chars.map(get).distinct().singleOrNull()
        val para = t.paras[paraAt(t, minOf(start, end))]
        return Selection(
            bold = chars.all { it.bold }, italic = chars.all { it.italic }, underline = chars.all { it.underline }, strike = chars.all { it.strike },
            font = common { it.font }, sizePt = common { it.sizePt }, color = common { it.color }, highlight = common { it.highlight },
            para = para.fmt, rtl = para.rtl,
            mixedLine = parasIn(t, start, end).any { t.paras[it].fmt.lineSpacing != para.fmt.lineSpacing }
        )
    }

    /** Visual alignment buttons on a paragraph of direction [rtl]: left is START in English and END in Arabic. */
    fun alignFor(visualLeft: Boolean, rtl: Boolean): ParaAlign = if (visualLeft != rtl) ParaAlign.START else ParaAlign.END

    // ------------------------------------------------------------------ document-level operations

    /**
     * Splits text item [item] at [pos] and puts [insert] (a table or a break) between the two
     * parts. The paragraph at [pos] is cut in two (the second part takes its paragraph format).
     */
    fun insertAt(doc: RichDoc, item: Int, pos: Int, insert: DocItem): RichDoc {
        val t = doc.items[item] as DocItem.Text
        val i = paraAt(t, pos)
        val p = t.paras[i]
        val off = (pos - starts(t)[i]).coerceIn(0, p.text.length)
        val f = RichText.formats(p)
        val headText = p.text.substring(0, off)
        val tailText = p.text.substring(off)
        val head = t.paras.subList(0, i) + p.copy(runs = RichText.runs(headText, f.subList(0, off)))
        val tail = listOf(p.copy(runs = RichText.runs(tailText, f.subList(off, f.size)), origin = if (off == 0) p.origin else null)) + t.paras.subList(i + 1, t.paras.size)
        // At the very start of the item, the paragraph moves down whole (no empty paragraph above).
        // The paragraph that was cut keeps its source paragraph in its first part only.
        val before = if (off == 0 && i == 0) emptyList() else listOf(DocItem.Text(if (off == 0) t.paras.subList(0, i) else head))
        val items = doc.items.subList(0, item) + before + insert + DocItem.Text(tail) + doc.items.subList(item + 1, doc.items.size)
        return RichDoc(items)
    }

    fun newTable(rows: Int, cols: Int, rtl: Boolean) = DocItem.Table(List(rows.coerceIn(1, 50)) { List(cols.coerceIn(1, 12)) { "" } }, block = null, rtl = rtl, editable = true)

    /** Removes a table or break the user inserted, joining the text around it. */
    fun removeItem(doc: RichDoc, item: Int): RichDoc {
        val items = doc.items.toMutableList()
        if (item !in items.indices || items[item] is DocItem.Text) return doc
        items.removeAt(item)
        // Two neighbouring text items become one.
        val a = items.getOrNull(item - 1) as? DocItem.Text
        val b = items.getOrNull(item) as? DocItem.Text
        if (a != null && b != null) {
            items[item - 1] = DocItem.Text(a.paras + b.paras)
            items.removeAt(item)
        }
        if (items.none { it is DocItem.Text }) items += DocItem.Text(listOf(RichPara(emptyList())))
        return RichDoc(items)
    }
}

/**
 * Undo and redo of the workspace document. Typing in the same text within [mergeMs] is one
 * step; every formatting command is its own step.
 */
class RichHistory(private val limit: Int = 100, private val mergeMs: Long = 1500) {
    private val past = ArrayDeque<RichDoc>()
    private val future = ArrayDeque<RichDoc>()
    private var lastKey: String? = null
    private var lastAt = 0L

    val canUndo: Boolean get() = past.isNotEmpty()
    val canRedo: Boolean get() = future.isNotEmpty()

    /** Records [before] (the document before a change). [key]: typing key to merge consecutive keystrokes. */
    fun record(before: RichDoc, key: String?, now: Long) {
        if (key != null && key == lastKey && now - lastAt < mergeMs) { lastAt = now; return }
        past.addLast(before)
        while (past.size > limit) past.removeFirst()
        future.clear()
        lastKey = key
        lastAt = now
    }

    fun undo(current: RichDoc): RichDoc? {
        val d = past.removeLastOrNull() ?: return null
        future.addLast(current)
        lastKey = null
        return d
    }

    fun redo(current: RichDoc): RichDoc? {
        val d = future.removeLastOrNull() ?: return null
        past.addLast(current)
        lastKey = null
        return d
    }

    fun clear() { past.clear(); future.clear(); lastKey = null }
}

/** The editing commands of the workspace (the controller; a fake in UI tests). Items and offsets are those of [RichDoc]. */
interface ReformatEditor {
    fun editText(item: Int, text: String, insertion: CharFormat? = null)
    fun formatChars(item: Int, start: Int, end: Int, f: (CharFormat) -> CharFormat)
    fun spaceDocument(value: Float)
    fun formatParas(item: Int, start: Int, end: Int, f: (ParaFormat) -> ParaFormat)
    fun clearFormatting(item: Int, start: Int, end: Int)
    fun editCell(item: Int, row: Int, column: Int, text: String)
    fun insertTable(item: Int, at: Int, rows: Int, columns: Int)
    fun insertBreak(item: Int, at: Int, kind: BreakKind)
    fun removeItem(item: Int)
    fun undo()
    fun redo()
}
