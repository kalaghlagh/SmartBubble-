package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FormatAlignCenter
import androidx.compose.material.icons.filled.FormatAlignJustify
import androidx.compose.material.icons.filled.FormatAlignLeft
import androidx.compose.material.icons.filled.FormatAlignRight
import androidx.compose.material.icons.filled.FormatBold
import androidx.compose.material.icons.filled.FormatClear
import androidx.compose.material.icons.filled.FormatIndentDecrease
import androidx.compose.material.icons.filled.FormatIndentIncrease
import androidx.compose.material.icons.filled.FormatItalic
import androidx.compose.material.icons.filled.FormatListBulleted
import androidx.compose.material.icons.filled.FormatListNumbered
import androidx.compose.material.icons.filled.FormatStrikethrough
import androidx.compose.material.icons.filled.FormatTextdirectionLToR
import androidx.compose.material.icons.filled.FormatTextdirectionRToL
import androidx.compose.material.icons.filled.FormatUnderlined
import androidx.compose.material.icons.filled.HorizontalRule
import androidx.compose.material.icons.filled.Pages
import androidx.compose.material.icons.filled.Redo
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.TableChart
import androidx.compose.material.icons.filled.Undo
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.ParagraphStyle
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextIndent
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.reformat.BreakKind
import com.example.reformat.CharFormat
import com.example.reformat.DocItem
import com.example.reformat.ListKind
import com.example.reformat.ParaAlign
import com.example.reformat.ParaDir
import com.example.reformat.ParaStyle
import com.example.reformat.ReformatEditor
import com.example.reformat.RichColors
import com.example.reformat.RichDoc
import com.example.reformat.RichEditing
import com.example.reformat.RichFonts
import com.example.reformat.RichPara

/**
 * The rich text editor of the Reformatting workspace: each run of paragraphs is one native text
 * field (Android selection, cursor movement in Arabic and mixed text, the system's cut/copy/paste
 * menu) whose characters stay plain text; the formatting is drawn from the workspace document by
 * a visual transformation. The toolbar acts on the selection the user made (or, with nothing
 * selected, on the typing format and the current paragraph), which it never moves.
 */
@Stable
class RichEditorHolder {
    /** The text item the toolbar acts on (the last one that had focus). */
    var focused by mutableStateOf<Int?>(null)
    val selections = mutableStateMapOf<Int, TextRange>()
    /** Format for the next typed text when nothing is selected (Bold pressed before typing...). */
    var pending by mutableStateOf<CharFormat?>(null)
    private val requesters = HashMap<Int, FocusRequester>()

    fun selection(item: Int): TextRange = selections[item] ?: TextRange(0)
    fun requester(item: Int): FocusRequester = requesters.getOrPut(item) { FocusRequester() }

    /** Forgets positions after the document's items moved (a table or break inserted or removed). */
    fun afterSplit(item: Int, offset: Int) {
        reset()
        // The first text field can retain focus without another onFocusChanged event.
        focused = if (offset == 0) item + 1 else item
        selections[focused!!] = TextRange(offset)
    }

    fun reset() { selections.clear(); focused = null; pending = null; requesters.clear() }
}

private fun rgb(v: Int) = Color(0xFF000000.toInt() or (v and 0xFFFFFF))

private fun family(font: String?): FontFamily? = when (RichFonts.familyOf(font)) {
    RichFonts.Family.SANS -> FontFamily.SansSerif
    RichFonts.Family.SERIF -> FontFamily.Serif
    RichFonts.Family.MONO -> FontFamily.Monospace
    null -> null
}

/** Points shown on a phone: 12 pt body text is drawn at 16 sp. */
private fun ptToSp(pt: Float) = (pt * 4f / 3f).sp

private fun styleSize(style: ParaStyle): Float = when (style) {
    ParaStyle.NORMAL -> 12f
    ParaStyle.TITLE -> 22f
    ParaStyle.SUBTITLE -> 15f
    ParaStyle.HEADING1 -> 17f
    ParaStyle.HEADING2 -> 15f
    ParaStyle.HEADING3 -> 13f
}

/** List markers of the paragraphs of one text item ("•", "1.", "2."...). */
fun listMarkers(paras: List<RichPara>): List<String?> {
    val counters = IntArray(9)
    return paras.map { p ->
        when (p.fmt.list) {
            ListKind.NONE -> { counters.fill(0); null }
            ListKind.BULLET -> "• "
            ListKind.NUMBER -> {
                val l = p.fmt.level.coerceIn(0, 8)
                counters[l]++
                for (k in l + 1 until 9) counters[k] = 0
                "${counters[l]}. "
            }
        }
    }
}

/**
 * Draws [paras] over the plain text of the field: character spans (bold, italic, underline,
 * strike, font, size, color, highlight), paragraph styles (alignment, direction, indentation,
 * line spacing, heading size) and list markers (inserted for display only; the offset mapping
 * keeps the cursor and the selection on the real text).
 */
class RichVisual(private val paras: List<RichPara>, private val uncertain: Color, private val heading: Color) : VisualTransformation {
    override fun equals(other: Any?) = other is RichVisual && other.paras == paras && other.uncertain == uncertain && other.heading == heading
    override fun hashCode() = paras.hashCode()

    override fun filter(text: AnnotatedString): TransformedText {
        // Only the document's own text is drawn this way (a field briefly ahead of the document is shown plain).
        if (text.text != paras.joinToString("\n") { it.text }) return TransformedText(text, OffsetMapping.Identity)
        val markers = listMarkers(paras)
        val origStarts = IntArray(paras.size)
        val inserted = IntArray(paras.size)
        val out = buildAnnotatedString {
            var orig = 0
            paras.forEachIndexed { i, p ->
                if (i > 0) { append('\n'); orig++ }
                origStarts[i] = orig
                val pStart = length
                markers[i]?.let { append(it); inserted[i] = it.length }
                val size = styleSize(p.fmt.style)
                val end = length + p.text.length
                // The paragraph's own look first (heading size and weight, an uncertain OCR reading
                // tinted); the runs' own formatting, added after, takes precedence.
                if (end > pStart) addStyle(
                    SpanStyle(
                        fontSize = ptToSp(size),
                        fontWeight = if (p.fmt.style.isHeading && p.fmt.style != ParaStyle.SUBTITLE) FontWeight.Bold else null,
                        fontStyle = if (p.fmt.style == ParaStyle.SUBTITLE) FontStyle.Italic else null,
                        color = if (p.fmt.style.isHeading) heading else Color.Unspecified,
                        background = if (p.uncertain) uncertain else Color.Unspecified
                    ), pStart, end
                )
                for (r in p.runs) {
                    val s = length
                    append(r.text)
                    val f = r.fmt
                    val deco = listOfNotNull(TextDecoration.Underline.takeIf { f.underline }, TextDecoration.LineThrough.takeIf { f.strike })
                    addStyle(
                        SpanStyle(
                            fontWeight = if (f.bold) FontWeight.Bold else null,
                            fontStyle = if (f.italic) FontStyle.Italic else null,
                            textDecoration = if (deco.isEmpty()) null else TextDecoration.combine(deco),
                            fontFamily = family(f.font),
                            fontSize = f.sizePt?.let { ptToSp(it) } ?: androidx.compose.ui.unit.TextUnit.Unspecified,
                            color = f.color?.let { rgb(it) } ?: Color.Unspecified,
                            background = f.highlight?.let { rgb(it) } ?: Color.Unspecified
                        ), s, length
                    )
                }
                // Paragraph styles cover the paragraph and its line break.
                val pEnd = if (i < paras.size - 1) end + 1 else end
                if (pEnd > pStart) {
                    val indent = (p.fmt.level.coerceIn(0, 8) * 24).sp
                    addStyle(
                        ParagraphStyle(
                            textAlign = when (p.fmt.align) {
                                ParaAlign.CENTER -> TextAlign.Center
                                ParaAlign.END -> TextAlign.End
                                ParaAlign.JUSTIFY -> TextAlign.Justify
                                else -> TextAlign.Start
                            },
                            textDirection = when (p.fmt.dir) {
                                ParaDir.RTL -> TextDirection.Rtl
                                ParaDir.LTR -> TextDirection.Ltr
                                ParaDir.AUTO -> if (p.rtl) TextDirection.Rtl else TextDirection.Ltr
                            },
                            lineHeight = p.fmt.lineSpacing?.let { (ptToSp(size).value * 1.25f * it).sp } ?: androidx.compose.ui.unit.TextUnit.Unspecified,
                            textIndent = if (p.fmt.level > 0) TextIndent(indent, indent) else null
                        ), pStart, pEnd
                    )
                }
                orig += p.text.length
            }
        }
        val total = inserted.sum()
        val mapping = object : OffsetMapping {
            override fun originalToTransformed(offset: Int): Int {
                var add = 0
                for (i in paras.indices) if (origStarts[i] <= offset) add += inserted[i] else break
                return (offset + add).coerceIn(0, text.length + total)
            }

            override fun transformedToOriginal(offset: Int): Int {
                var acc = 0
                for (i in paras.indices) {
                    val tStart = origStarts[i] + acc
                    if (offset < tStart) return (offset - acc).coerceIn(0, text.length)
                    if (offset < tStart + inserted[i]) return origStarts[i]
                    acc += inserted[i]
                }
                return (offset - acc).coerceIn(0, text.length)
            }
        }
        return TransformedText(out, mapping)
    }
}

/**
 * One text item of the document, edited in place. The field shows the document's text; while
 * the document has not yet taken a keystroke, the field keeps what was typed (so fast typing and
 * the keyboard's composition are never lost); an outside change (undo, redo, reset) replaces it.
 */
@Composable
fun RichTextItem(item: Int, t: DocItem.Text, holder: RichEditorHolder, editor: ReformatEditor, enabled: Boolean, modifier: Modifier = Modifier) {
    val text = RichEditing.text(t)
    var hasFocus by remember(item) { mutableStateOf(false) }
    var local by remember(item) { mutableStateOf(text) }
    var stale by remember(item) { mutableStateOf<String?>(null) }
    var composition by remember(item) { mutableStateOf<TextRange?>(null) }
    val shown = if (local != text && stale != null && text == stale) local else text
    val sel = holder.selection(item).let { TextRange(it.start.coerceIn(0, shown.length), it.end.coerceIn(0, shown.length)) }
    val value = TextFieldValue(shown, sel, composition?.takeIf { shown == local && it.max <= shown.length })
    SideEffect {
        if (shown == text) {
            stale = null
            if (local != text) { local = text; composition = null }
        }
    }
    val colors = MaterialTheme.colorScheme
    val visual = remember(t.paras, colors.errorContainer, colors.primary) { RichVisual(t.paras, colors.errorContainer, colors.primary) }
    BasicTextField(
        value = value,
        onValueChange = edit@{ v ->
            // Compose collapses a selection on blur, e.g. when the spacing input takes focus.
            if (!hasFocus && v.text == shown && v.selection.collapsed && !sel.collapsed) return@edit
            val textChanged = v.text != shown
            if (!textChanged && v.selection != sel) holder.pending = null
            holder.selections[item] = v.selection
            composition = v.composition
            if (textChanged) {
                stale = text
                local = v.text
                editor.editText(item, v.text, holder.pending)
            }
        },
        enabled = enabled,
        textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.onSurface, textDirection = TextDirection.Content),
        cursorBrush = SolidColor(colors.primary),
        visualTransformation = visual,
        modifier = modifier
            .fillMaxWidth()
            .focusRequester(holder.requester(item))
            .onFocusChanged {
                // The inner field can issue the collapse before the outer focus observer.
                // Keep the last composed range for toolbar inputs in either callback order.
                if (hasFocus && !it.isFocused && !sel.collapsed && holder.focused == item) {
                    holder.selections[item] = sel
                }
                hasFocus = it.isFocused
                if (hasFocus) holder.focused = item
            }
            .testTag("reformat_text_$item"),
        decorationBox = { inner ->
            Box(
                Modifier.fillMaxWidth()
                    .border(BorderStroke(1.dp, if (holder.focused == item) colors.primary else colors.outlineVariant), RoundedCornerShape(10.dp))
                    .padding(horizontal = 12.dp, vertical = 10.dp)
            ) { inner() }
        }
    )
}

/** A table: Word tables of a Keep Source Formatting document stay as they are; others are edited cell by cell. */
@Composable
fun RichTableItem(item: Int, t: DocItem.Table, editor: ReformatEditor, enabled: Boolean, sourceWordTable: Boolean, removable: Boolean) {
    Column(Modifier.fillMaxWidth().testTag("reformat_table_$item"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.TableChart, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(stringResource(R.string.rt_table_label), style = MaterialTheme.typography.labelMedium, modifier = Modifier.weight(1f))
            if (removable) IconButton(onClick = { editor.removeItem(item) }, enabled = enabled, modifier = Modifier.size(48.dp).testTag("reformat_remove_$item")) {
                Icon(Icons.Default.Close, contentDescription = stringResource(R.string.rt_remove_item))
            }
        }
        // Wide tables scroll sideways inside their own area instead of pushing the page.
        Column(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            t.rows.forEachIndexed { r, cells ->
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    cells.forEachIndexed { c, v ->
                        OutlinedTextField(
                            value = v, onValueChange = { editor.editCell(item, r, c, it) }, readOnly = !t.editable, enabled = enabled,
                            textStyle = MaterialTheme.typography.bodySmall.copy(textDirection = TextDirection.Content),
                            modifier = Modifier.widthIn(min = 96.dp, max = 220.dp).testTag("reformat_cell_${item}_${r}_$c")
                        )
                    }
                }
            }
        }
        if (sourceWordTable) Text(stringResource(R.string.reformat_docx_table_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun RichBreakItem(item: Int, b: DocItem.Break, editor: ReformatEditor, enabled: Boolean) {
    Row(Modifier.fillMaxWidth().testTag("reformat_break_$item"), verticalAlignment = Alignment.CenterVertically) {
        HorizontalDivider(Modifier.weight(1f))
        Text(
            stringResource(if (b.kind == BreakKind.PAGE) R.string.rt_page_break_label else R.string.rt_rule_label),
            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 8.dp)
        )
        HorizontalDivider(Modifier.weight(1f))
        IconButton(onClick = { editor.removeItem(item) }, enabled = enabled, modifier = Modifier.size(48.dp).testTag("reformat_remove_$item")) {
            Icon(Icons.Default.Close, contentDescription = stringResource(R.string.rt_remove_item))
        }
    }
}

// ------------------------------------------------------------------ toolbar

@Composable
private fun ToolButton(icon: ImageVector, label: String, tag: String, onClick: () -> Unit, enabled: Boolean = true, selected: Boolean = false) {
    val colors = MaterialTheme.colorScheme
    IconButton(
        onClick = onClick, enabled = enabled,
        modifier = Modifier.size(48.dp)
            .background(if (selected) colors.secondaryContainer else Color.Transparent, RoundedCornerShape(10.dp))
            .semantics { this.selected = selected }
            .testTag(tag)
    ) { Icon(icon, contentDescription = label, tint = if (selected) colors.onSecondaryContainer else colors.onSurfaceVariant) }
}

@Composable
private fun ToolDivider() = Box(Modifier.padding(horizontal = 2.dp).size(1.dp, 28.dp).background(MaterialTheme.colorScheme.outlineVariant))

@Composable
private fun Swatch(color: Color?, label: String, tag: String, selected: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Box(
        Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label; this.selected = selected }.testTag(tag),
        contentAlignment = Alignment.Center
    ) {
        Box(
            Modifier.size(28.dp).clip(CircleShape).background(color ?: colors.surface)
                .border(BorderStroke(if (selected) 3.dp else 1.dp, if (selected) colors.primary else colors.outline), CircleShape),
            contentAlignment = Alignment.Center
        ) { if (color == null) Icon(Icons.Default.Close, contentDescription = null, modifier = Modifier.size(16.dp)) }
    }
}

@Composable
private fun Chip(label: String, tag: String, selected: Boolean, onClick: () -> Unit, fontFamily: FontFamily? = null) {
    FilterChip(
        selected = selected, onClick = onClick,
        label = { Text(label, fontFamily = fontFamily, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        modifier = Modifier.heightIn(min = 48.dp).testTag(tag)
    )
}

/**
 * The formatting toolbar: a primary row (undo, redo, bold, italic, underline, alignment, lists)
 * that scrolls sideways on narrow screens, and a panel opened with More with three groups: Text
 * (strikethrough, font, size, color, highlight, clear formatting), Paragraph (style, direction,
 * indentation, line and paragraph spacing) and Edit (select all, cut, copy, paste, find, insert
 * a table, a separator or a page break).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RichToolbar(panelHeight: androidx.compose.ui.unit.Dp, doc: RichDoc, templateSpacing: Float?, holder: RichEditorHolder, editor: ReformatEditor, canUndo: Boolean, canRedo: Boolean, enabled: Boolean, onFind: (String) -> Boolean) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val item = holder.focused?.takeIf { doc.items.getOrNull(it) is DocItem.Text }
    val source = item?.let { doc.items[it] as DocItem.Text }
    val t = remember(source, templateSpacing) {
        if (source == null || templateSpacing == null) source
        else RichEditing.lineSpacing(source, templateSpacing, defaultsOnly = true)
    }
    val range = item?.let { holder.selection(it) }
    val start = range?.min ?: 0
    val end = range?.max ?: 0
    val sel = t?.let { RichEditing.selection(it, start, end.coerceAtMost(RichEditing.text(it).length), holder.pending) }
    val active = enabled && t != null
    val clipboard = LocalClipboardManager.current

    fun chars(change: (CharFormat) -> CharFormat) {
        if (item == null || t == null) return
        if (start == end) holder.pending = change(holder.pending ?: RichEditing.formatAt(t, start))
        else editor.formatChars(item, start, end, change)
    }
    fun paras(change: (com.example.reformat.ParaFormat) -> com.example.reformat.ParaFormat) { if (item != null) editor.formatParas(item, start, end, change) }
    fun align(visualLeft: Boolean?) = paras { p ->
        val a = when (visualLeft) { null -> ParaAlign.CENTER; else -> RichEditing.alignFor(visualLeft, sel?.rtl == true) }
        p.copy(align = if (p.align == a) ParaAlign.NONE else a)
    }
    fun isAlign(visualLeft: Boolean?): Boolean = sel?.let { s ->
        val a = s.para.align
        when (visualLeft) { null -> a == ParaAlign.CENTER; else -> a == RichEditing.alignFor(visualLeft, s.rtl) || (a == ParaAlign.NONE && visualLeft != s.rtl) }
    } ?: false

    val colors = MaterialTheme.colorScheme
    Surface(tonalElevation = 2.dp, modifier = Modifier.fillMaxWidth().testTag("rt_toolbar")) {
        Column {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                ToolButton(Icons.Default.Undo, stringResource(R.string.rt_undo), "rt_undo", editor::undo, enabled && canUndo)
                ToolButton(Icons.Default.Redo, stringResource(R.string.rt_redo), "rt_redo", editor::redo, enabled && canRedo)
                ToolDivider()
                ToolButton(Icons.Default.FormatBold, stringResource(R.string.rt_bold), "rt_bold", { val on = sel?.bold != true; chars { it.copy(bold = on) } }, active, sel?.bold == true)
                ToolButton(Icons.Default.FormatItalic, stringResource(R.string.rt_italic), "rt_italic", { val on = sel?.italic != true; chars { it.copy(italic = on) } }, active, sel?.italic == true)
                ToolButton(Icons.Default.FormatUnderlined, stringResource(R.string.rt_underline), "rt_underline", { val on = sel?.underline != true; chars { it.copy(underline = on) } }, active, sel?.underline == true)
                ToolDivider()
                ToolButton(Icons.Default.FormatAlignLeft, stringResource(R.string.rt_align_left), "rt_align_left", { align(true) }, active, isAlign(true))
                ToolButton(Icons.Default.FormatAlignCenter, stringResource(R.string.rt_align_center), "rt_align_center", { align(null) }, active, isAlign(null))
                ToolButton(Icons.Default.FormatAlignRight, stringResource(R.string.rt_align_right), "rt_align_right", { align(false) }, active, isAlign(false))
                ToolButton(Icons.Default.FormatAlignJustify, stringResource(R.string.rt_align_justify), "rt_align_justify",
                    { paras { it.copy(align = if (it.align == ParaAlign.JUSTIFY) ParaAlign.NONE else ParaAlign.JUSTIFY) } }, active, sel?.para?.align == ParaAlign.JUSTIFY)
                ToolDivider()
                ToolButton(Icons.Default.FormatListBulleted, stringResource(R.string.rt_bullets), "rt_bullets",
                    { paras { it.copy(list = if (it.list == ListKind.BULLET) ListKind.NONE else ListKind.BULLET) } }, active, sel?.para?.list == ListKind.BULLET)
                ToolButton(Icons.Default.FormatListNumbered, stringResource(R.string.rt_numbers), "rt_numbers",
                    { paras { it.copy(list = if (it.list == ListKind.NUMBER) ListKind.NONE else ListKind.NUMBER) } }, active, sel?.para?.list == ListKind.NUMBER)
                ToolDivider()
                ToolButton(if (expanded) Icons.Default.ExpandMore else Icons.Default.ExpandLess, stringResource(if (expanded) R.string.rt_less else R.string.rt_more), "rt_more", { expanded = !expanded }, enabled, expanded)
            }
            if (t == null && enabled && !expanded) Text(
                stringResource(R.string.rt_no_focus), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 2.dp).testTag("rt_no_focus")
            )
            if (expanded) {
                TabRow(selectedTabIndex = tab, modifier = Modifier.testTag("rt_tabs")) {
                    listOf(R.string.rt_tab_text, R.string.rt_tab_paragraph, R.string.rt_tab_edit).forEachIndexed { i, label ->
                        Tab(selected = tab == i, onClick = { tab = i }, modifier = Modifier.heightIn(min = 48.dp).testTag("rt_tab_$i"),
                            text = { Text(stringResource(label), maxLines = 1, overflow = TextOverflow.Ellipsis) })
                    }
                }
                Column(
                    Modifier.fillMaxWidth().heightIn(max = panelHeight).verticalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 6.dp).testTag("rt_panel"),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    when (tab) {
                        0 -> TextPanel(sel, active, ::chars, onClear = { if (item != null) { editor.clearFormatting(item, start, end); holder.pending = null } })
                        1 -> ParagraphPanel(sel, active, ::paras, enabled, editor::spaceDocument)
                        else -> EditPanel(
                            active = active, enabled = enabled,
                            onSelectAll = { if (item != null && t != null) holder.selections[item] = TextRange(0, RichEditing.text(t).length) },
                            onCut = {
                                if (item != null && t != null && start != end) {
                                    val s = RichEditing.text(t)
                                    clipboard.setText(AnnotatedString(s.substring(start, end)))
                                    editor.editText(item, s.removeRange(start, end), null)
                                    holder.selections[item] = TextRange(start)
                                }
                            },
                            onCopy = { if (t != null && start != end) clipboard.setText(AnnotatedString(RichEditing.text(t).substring(start, end))) },
                            onPaste = {
                                val clip = clipboard.getText()?.text?.replace("\r\n", "\n")?.replace('\r', '\n')
                                if (item != null && t != null && !clip.isNullOrEmpty()) {
                                    val s = RichEditing.text(t)
                                    editor.editText(item, s.replaceRange(start, end, clip), holder.pending)
                                    holder.selections[item] = TextRange(start + clip.length)
                                }
                            },
                            onFind = onFind,
                            onInsertTable = { r, c -> if (item != null) { editor.insertTable(item, start, r, c); holder.afterSplit(item, start) } },
                            onInsertBreak = { k -> if (item != null) { editor.insertBreak(item, start, k); holder.afterSplit(item, start) } }
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TextPanel(sel: RichEditing.Selection?, active: Boolean, chars: ((CharFormat) -> CharFormat) -> Unit, onClear: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        ToolButton(Icons.Default.FormatStrikethrough, stringResource(R.string.rt_strike), "rt_strike", { val on = sel?.strike != true; chars { it.copy(strike = on) } }, active, sel?.strike == true)
        ToolButton(Icons.Default.FormatClear, stringResource(R.string.rt_clear_format), "rt_clear_format", onClear, active)
    }
    Text(stringResource(R.string.rt_font), style = MaterialTheme.typography.labelLarge)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Chip(stringResource(R.string.rt_font_default), "rt_font_default", sel != null && sel.font == null, { if (active) chars { it.copy(font = null) } })
        RichFonts.ALL.forEach { f ->
            Chip(f.name, "rt_font_${f.name.replace(' ', '_')}", sel?.font == f.name, { if (active) chars { it.copy(font = f.name) } }, family(f.name))
        }
    }
    Text(stringResource(R.string.rt_font_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Text(stringResource(R.string.rt_size), style = MaterialTheme.typography.labelLarge)
    Row(verticalAlignment = Alignment.CenterVertically) {
        val current = sel?.sizePt
        OutlinedButton(onClick = { val c = current ?: 12f; chars { it.copy(sizePt = (c - 1f).coerceAtLeast(RichFonts.MIN_SIZE)) } }, enabled = active,
            modifier = Modifier.heightIn(min = 48.dp).testTag("rt_size_smaller")) { Text("A−") }
        Text(current?.let { if (it % 1f == 0f) it.toInt().toString() else it.toString() } ?: stringResource(R.string.rt_size_default),
            modifier = Modifier.padding(horizontal = 12.dp).testTag("rt_size_value"))
        OutlinedButton(onClick = { val c = current ?: 12f; chars { it.copy(sizePt = (c + 1f).coerceAtMost(RichFonts.MAX_SIZE)) } }, enabled = active,
            modifier = Modifier.heightIn(min = 48.dp).testTag("rt_size_larger")) { Text("A+") }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        RichFonts.SIZES.forEach { s -> Chip(s.toInt().toString(), "rt_size_${s.toInt()}", sel?.sizePt == s, { if (active) chars { it.copy(sizePt = s) } }) }
    }
    Text(stringResource(R.string.rt_text_color), style = MaterialTheme.typography.labelLarge)
    FlowRow {
        Swatch(null, stringResource(R.string.rt_color_auto), "rt_color_auto", sel != null && sel.color == null) { if (active) chars { it.copy(color = null) } }
        RichColors.TEXT.forEach { c ->
            Swatch(rgb(c), stringResource(R.string.rt_color_value, String.format("#%06X", c)), "rt_color_%06X".format(c), sel?.color == c) { if (active) chars { it.copy(color = c) } }
        }
    }
    Text(stringResource(R.string.rt_highlight), style = MaterialTheme.typography.labelLarge)
    FlowRow {
        Swatch(null, stringResource(R.string.rt_highlight_none), "rt_highlight_none", sel != null && sel.highlight == null) { if (active) chars { it.copy(highlight = null) } }
        RichColors.HIGHLIGHT_CHOICES.forEach { c ->
            Swatch(rgb(c), stringResource(R.string.rt_color_value, String.format("#%06X", c)), "rt_highlight_%06X".format(c), sel?.highlight == c) { if (active) chars { it.copy(highlight = c) } }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ParagraphPanel(sel: RichEditing.Selection?, active: Boolean, paras: ((com.example.reformat.ParaFormat) -> com.example.reformat.ParaFormat) -> Unit, enabled: Boolean, spaceDocument: (Float) -> Unit) {
    val p = sel?.para
    Text(stringResource(R.string.rt_style), style = MaterialTheme.typography.labelLarge)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf(
            ParaStyle.NORMAL to R.string.rt_style_normal, ParaStyle.TITLE to R.string.rt_style_title, ParaStyle.SUBTITLE to R.string.rt_style_subtitle,
            ParaStyle.HEADING1 to R.string.rt_style_h1, ParaStyle.HEADING2 to R.string.rt_style_h2, ParaStyle.HEADING3 to R.string.rt_style_h3
        ).forEach { (st, label) -> Chip(stringResource(label), "rt_style_${st.name}", p?.style == st, { if (active) paras { it.copy(style = st) } }) }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        ToolButton(Icons.Default.FormatTextdirectionRToL, stringResource(R.string.rt_dir_rtl), "rt_dir_rtl",
            { paras { it.copy(dir = if (it.dir == ParaDir.RTL) ParaDir.AUTO else ParaDir.RTL) } }, active, p?.dir == ParaDir.RTL)
        ToolButton(Icons.Default.FormatTextdirectionLToR, stringResource(R.string.rt_dir_ltr), "rt_dir_ltr",
            { paras { it.copy(dir = if (it.dir == ParaDir.LTR) ParaDir.AUTO else ParaDir.LTR) } }, active, p?.dir == ParaDir.LTR)
        ToolDivider()
        ToolButton(Icons.Default.FormatIndentDecrease, stringResource(R.string.rt_indent_less), "rt_indent_less", { paras { it.copy(level = (it.level - 1).coerceAtLeast(0)) } }, active && (p?.level ?: 0) > 0)
        ToolButton(Icons.Default.FormatIndentIncrease, stringResource(R.string.rt_indent_more), "rt_indent_more", { paras { it.copy(level = (it.level + 1).coerceAtMost(8)) } }, active && (p?.level ?: 0) < 8)
    }
    var whole by remember { mutableStateOf(false) }
    var custom by rememberSaveable { mutableStateOf("") }
    val current = when {
        sel == null -> "—"
        sel.mixedLine -> stringResource(R.string.rt_line_mixed)
        else -> p?.lineSpacing?.toString() ?: stringResource(R.string.rt_line_default)
    }
    Text("${stringResource(R.string.rt_line_spacing)} · $current", style = MaterialTheme.typography.labelLarge,
        modifier = Modifier.testTag("rt_line_current"))
    fun applyLine(value: Float) {
        if (whole && enabled) {
            spaceDocument(value)
            whole = false
        } else if (active) paras { it.copy(lineSpacing = value, importedLine = false) }
    }
    Chip(stringResource(R.string.rt_line_all), "rt_line_all", whole, { if (enabled) whole = !whole })
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        RichEditing.linePresets.forEach { v ->
            val label = when (v) {
                1f -> "1.0 · ${stringResource(R.string.rt_line_single)}"
                2f -> "2.0 · ${stringResource(R.string.rt_line_double)}"
                else -> v.toString()
            }
            Chip(label, "rt_line_$v", sel?.mixedLine == false && p?.lineSpacing == v, { applyLine(v) })
        }
    }
    val parsed = RichEditing.parseLine(custom)
    OutlinedTextField(value = custom, onValueChange = { custom = it }, singleLine = true,
        label = { Text(stringResource(R.string.rt_line_custom)) },
        isError = custom.isNotBlank() && parsed == null,
        modifier = Modifier.fillMaxWidth().testTag("rt_line_custom"))
    TextButton(onClick = { parsed?.let(::applyLine) }, enabled = parsed != null && enabled && (whole || active),
        modifier = Modifier.testTag("rt_line_apply")) { Text(stringResource(R.string.rt_line_apply)) }
    Text(stringResource(R.string.rt_space_before), style = MaterialTheme.typography.labelLarge)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf(0, 6, 12, 18, 24).forEach { v -> Chip(stringResource(R.string.rt_points, v), "rt_before_$v", p?.beforePt == v, { if (active) paras { it.copy(beforePt = v) } }) }
    }
    Text(stringResource(R.string.rt_space_after), style = MaterialTheme.typography.labelLarge)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf(0, 6, 12, 18, 24).forEach { v -> Chip(stringResource(R.string.rt_points, v), "rt_after_$v", p?.afterPt == v, { if (active) paras { it.copy(afterPt = v) } }) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EditPanel(
    active: Boolean, enabled: Boolean,
    onSelectAll: () -> Unit, onCut: () -> Unit, onCopy: () -> Unit, onPaste: () -> Unit,
    onFind: (String) -> Boolean, onInsertTable: (Int, Int) -> Unit, onInsertBreak: (BreakKind) -> Unit
) {
    FlowRow {
        ToolButton(Icons.Default.SelectAll, stringResource(R.string.rt_select_all), "rt_select_all", onSelectAll, active)
        ToolButton(Icons.Default.ContentCut, stringResource(R.string.rt_cut), "rt_cut", onCut, active)
        ToolButton(Icons.Default.ContentCopy, stringResource(R.string.rt_copy), "rt_copy", onCopy, active)
        ToolButton(Icons.Default.ContentPaste, stringResource(R.string.rt_paste), "rt_paste", onPaste, active)
    }
    var query by rememberSaveable { mutableStateOf("") }
    var notFound by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(
            value = query, onValueChange = { query = it; notFound = false }, singleLine = true, enabled = enabled,
            label = { Text(stringResource(R.string.rt_find)) },
            textStyle = MaterialTheme.typography.bodyMedium.copy(textDirection = TextDirection.Content),
            modifier = Modifier.weight(1f).testTag("rt_find_query")
        )
        ToolButton(Icons.Default.Search, stringResource(R.string.rt_find_next), "rt_find_next", { notFound = !onFind(query) }, enabled && query.isNotBlank())
    }
    if (notFound) Text(stringResource(R.string.rt_find_none), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("rt_find_none"))
    var rows by rememberSaveable { mutableIntStateOf(2) }
    var cols by rememberSaveable { mutableIntStateOf(2) }
    Text(stringResource(R.string.rt_insert), style = MaterialTheme.typography.labelLarge)
    FlowRow(verticalArrangement = Arrangement.Center) {
        Stepper(stringResource(R.string.rt_rows), rows, 1..20, "rt_rows") { rows = it }
        Stepper(stringResource(R.string.rt_columns), cols, 1..8, "rt_columns") { cols = it }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        OutlinedButton(onClick = { onInsertTable(rows, cols) }, enabled = active, modifier = Modifier.heightIn(min = 48.dp).testTag("rt_insert_table")) {
            Icon(Icons.Default.TableChart, contentDescription = null, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text(stringResource(R.string.rt_insert_table))
        }
        OutlinedButton(onClick = { onInsertBreak(BreakKind.RULE) }, enabled = active, modifier = Modifier.heightIn(min = 48.dp).testTag("rt_insert_rule")) {
            Icon(Icons.Default.HorizontalRule, contentDescription = null, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text(stringResource(R.string.rt_insert_rule))
        }
        OutlinedButton(onClick = { onInsertBreak(BreakKind.PAGE) }, enabled = active, modifier = Modifier.heightIn(min = 48.dp).testTag("rt_insert_page_break")) {
            Icon(Icons.Default.Pages, contentDescription = null, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text(stringResource(R.string.rt_insert_page_break))
        }
    }
}

@Composable
private fun Stepper(label: String, value: Int, range: IntRange, tag: String, onChange: (Int) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(end = 12.dp)) {
        Text(label, style = MaterialTheme.typography.bodyMedium)
        TextButton(onClick = { onChange((value - 1).coerceIn(range)) }, modifier = Modifier.heightIn(min = 48.dp).testTag("${tag}_less")) { Text("−") }
        Text(value.toString(), modifier = Modifier.testTag("${tag}_value"))
        TextButton(onClick = { onChange((value + 1).coerceIn(range)) }, modifier = Modifier.heightIn(min = 48.dp).testTag("${tag}_more")) { Text("+") }
    }
}

/** Next occurrence of [query] after the selection of the focused item, across the document's text items (wrapping around). */
fun findNext(doc: RichDoc, holder: RichEditorHolder, query: String): Pair<Int, TextRange>? {
    if (query.isBlank()) return null
    val texts = doc.items.mapIndexedNotNull { i, it -> (it as? DocItem.Text)?.let { t -> i to RichEditing.text(t) } }
    if (texts.isEmpty()) return null
    val from = holder.focused?.let { f -> texts.indexOfFirst { it.first == f } }?.takeIf { it >= 0 } ?: 0
    val startAt = holder.focused?.let { holder.selection(it).max } ?: 0
    for (k in 0..texts.size) {
        val (i, s) = texts[(from + k) % texts.size]
        val at = s.indexOf(query, if (k == 0) startAt else 0, ignoreCase = true)
        if (at >= 0) return i to TextRange(at, at + query.length)
    }
    return null
}
