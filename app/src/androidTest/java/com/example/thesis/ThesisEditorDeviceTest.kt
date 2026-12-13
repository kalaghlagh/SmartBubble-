package com.example.thesis

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.printToString
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.MainActivity
import com.example.diagnostics.CrashLog
import com.example.thesis.model.AcademicLevel
import com.example.thesis.model.SectionKind
import com.example.thesis.model.ThesisMeta
import com.example.ui.SmartBubbleViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream

/**
 * Section editor on a real Android runtime (emulator in CI): every formatting button and Paste
 * Text, with the selection made by a real long press (selection handles and the floating text
 * toolbar are showing, as on a phone), with a caret only, after typing with key events, with
 * Arabic text, and with every kind of clipboard content. CI keeps the logcat of this run and the
 * screenshots written to the app's external files ("thesis-device").
 */
@RunWith(AndroidJUnit4::class)
class ThesisEditorDeviceTest {

    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    private val vm: SmartBubbleViewModel get() = ViewModelProvider(compose.activity)[SmartBubbleViewModel::class.java]
    private val context: Context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val text: String get() = vm.thesis.state.value.draft!!.text

    @Before
    fun noOldCrashDialog() = CrashLog.clear(InstrumentationRegistry.getInstrumentation().targetContext)

    private fun exists(tag: String) = compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()

    private fun diagnostics(): String = buildString {
        val st = vm.thesis.state.value
        append("screen=${st.screen} busy=${st.busy} draft=${st.draft?.text?.replace("\n", "\\n")?.take(300)}\n")
        try { append(compose.onAllNodes(isRoot()).printToString(maxDepth = 30)) } catch (e: Throwable) { append("tree unavailable: $e") }
    }

    private fun await(step: String, timeout: Long = 20_000, condition: () -> Boolean) {
        try { compose.waitUntil(timeout) { condition() } } catch (e: Throwable) { throw AssertionError("Timed out: $step\n" + diagnostics(), e) }
    }

    /**
     * Insets animations (the soft keyboard opening or closing) running in the app window, counted
     * on the main thread by a WindowInsetsAnimation callback on the content view (dispatch
     * continues to the Compose view below it, which animates WindowInsets.ime as before).
     */
    private val insetsAnimating = java.util.concurrent.atomic.AtomicInteger()
    private var watchedContent: android.view.View? = null

    private fun watchInsetsAnimations() = compose.runOnUiThread {
        val content = compose.activity.findViewById<android.view.View>(android.R.id.content)
        if (watchedContent === content) return@runOnUiThread
        watchedContent = content
        insetsAnimating.set(0)
        androidx.core.view.ViewCompat.setWindowInsetsAnimationCallback(content,
            object : androidx.core.view.WindowInsetsAnimationCompat.Callback(androidx.core.view.WindowInsetsAnimationCompat.Callback.DISPATCH_MODE_CONTINUE_ON_SUBTREE) {
                override fun onPrepare(animation: androidx.core.view.WindowInsetsAnimationCompat) { insetsAnimating.incrementAndGet() }
                override fun onProgress(insets: androidx.core.view.WindowInsetsCompat, running: List<androidx.core.view.WindowInsetsAnimationCompat>) = insets
                override fun onEnd(animation: androidx.core.view.WindowInsetsAnimationCompat) { insetsAnimating.updateAndGet { maxOf(0, it - 1) } }
            })
    }

    private fun imeShown(): Boolean {
        var shown = false
        compose.runOnUiThread {
            shown = androidx.core.view.ViewCompat.getRootWindowInsets(compose.activity.window.decorView)
                ?.isVisible(androidx.core.view.WindowInsetsCompat.Type.ime()) == true
        }
        return shown
    }

    /**
     * Waits until the keyboard has stopped moving (and is shown, when [shown] is true) before the
     * next interaction reads the semantics tree. Compose test reads semantics on this
     * (instrumentation) thread once the UI is idle, but the keyboard's insets animation is driven
     * by the platform frame by frame and is not pending work for Compose: between two of its
     * frames the UI counts as idle, and a semantics read then overlapped the main thread laying
     * out the editor for the next frame (run #83: "Detected multithreaded access to
     * SnapshotStateObserver", main thread id 2 and this thread, right after the field was typed
     * into and the keyboard was opening). Only main-thread values are read while waiting.
     */
    private fun awaitKeyboardSettled(step: String, shown: Boolean = false) {
        watchInsetsAnimations()
        try {
            compose.waitUntil(20_000) { insetsAnimating.get() == 0 && (!shown || imeShown()) }
        } catch (e: Throwable) {
            throw AssertionError("Keyboard still moving: $step (animations=${insetsAnimating.get()}, ime=${imeShown()})", e)
        }
        compose.waitForIdle()
    }

    private fun tap(tag: String) {
        awaitKeyboardSettled("before tapping $tag")
        await("node $tag") { exists(tag) }
        val node = compose.onNodeWithTag(tag)
        // Scroll it into view in every enclosing container, then check. The keyboard opens after a
        // long press and shrinks the viewport while the editor keeps the caret visible, which can
        // move the toolbar out again right after it was scrolled in (run #44: bounds all 0 = fully
        // clipped, ime=true). So repeat until the layout has settled, up to 5 s.
        fun bringIntoView() {
            val containers = compose.onAllNodes(hasScrollAction() and hasAnyDescendant(hasTestTag(tag)))
            repeat(containers.fetchSemanticsNodes().size) { i -> try { containers[i].performScrollToNode(hasTestTag(tag)) } catch (e: Throwable) { } }
            try { node.performScrollTo() } catch (e: AssertionError) { }
            compose.waitForIdle()
        }
        fun shown() = try { node.assertIsDisplayed(); true } catch (e: AssertionError) { false }
        val deadline = System.currentTimeMillis() + 5_000
        bringIntoView()
        while (!shown() && System.currentTimeMillis() < deadline) { Thread.sleep(200); bringIntoView() }
        try { node.assertIsDisplayed() } catch (e: AssertionError) {
            val n = node.fetchSemanticsNode()
            val root = compose.onAllNodes(isRoot()).fetchSemanticsNodes().joinToString { it.boundsInRoot.toString() }
            val ime = compose.activity.window.decorView.rootWindowInsets?.let {
                androidx.core.view.WindowInsetsCompat.toWindowInsetsCompat(it).isVisible(androidx.core.view.WindowInsetsCompat.Type.ime())
            }
            shot("not-displayed-$tag")
            throw AssertionError("$tag not displayed: bounds=${n.boundsInRoot} roots=[$root] ime=$ime focus=${focusedWindow()}", e)
        }
        node.performClick()
        compose.waitForIdle()
    }

    private fun shot(name: String) {
        compose.waitForIdle()
        val dir = File(context.getExternalFilesDir(null), "thesis-device").apply { mkdirs() }
        // Whole screen (selection handles and the text toolbar are separate windows, so not onRoot()).
        val bitmap = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot() ?: return
        FileOutputStream(File(dir, "$name.png")).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun clipboard() = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager

    private fun setClipNoWait(clip: ClipData?) {
        compose.runOnUiThread {
            if (clip != null) clipboard().setPrimaryClip(clip)
            else if (Build.VERSION.SDK_INT >= 28) clipboard().clearPrimaryClip()
        }
        compose.waitForIdle()
    }

    /**
     * Copying shows Android's "copied" preview, a separate window that takes the focus for a few
     * seconds; Compose test input bypasses the window manager, so it would not give the focus
     * back as a finger does. Wait for the app window to have the focus again.
     */
    /** The window that has the input focus, from the window manager (for failure messages). */
    private fun focusedWindow(): String = try {
        val pfd = InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand("dumpsys window displays")
        android.os.ParcelFileDescriptor.AutoCloseInputStream(pfd).bufferedReader().readLines()
            .filter { "mCurrentFocus" in it || "mFocusedApp" in it || "mFocusedWindow" in it }.joinToString(" | ") { it.trim() }
    } catch (e: Exception) { "unknown ($e)" }

    /**
     * Waits until the app window has the input focus again. Run #40 logcat: after each copy,
     * SystemUI's "ClipboardOverlay" window (the copied-text preview) holds the focus until it
     * times out (about 6 s after the last copy). A finger tap gives the focus back at once; Compose
     * test input bypasses the window manager and does not. Nothing is dismissed here; on timeout
     * the message names the window that has the focus.
     */
    private fun awaitWindowFocus(step: String) {
        val deadline = System.currentTimeMillis() + 20_000
        while (!compose.activity.hasWindowFocus()) {
            if (System.currentTimeMillis() > deadline) throw AssertionError("app window has no focus: $step; focus: ${focusedWindow()}")
            Thread.sleep(100)
        }
        compose.waitForIdle()
    }

    private fun setClip(clip: ClipData?) {
        setClipNoWait(clip)
        // SystemUI opens the clipboard preview asynchronously. A single focus sample
        // immediately after setPrimaryClip can precede that window.
        val deadline = android.os.SystemClock.uptimeMillis() + 20000
        var stableSince = android.os.SystemClock.uptimeMillis()
        while (android.os.SystemClock.uptimeMillis() - stableSince < 900) {
            check(android.os.SystemClock.uptimeMillis() < deadline) { focusedWindow() }
            if (!compose.activity.hasWindowFocus()) stableSince = android.os.SystemClock.uptimeMillis()
            Thread.sleep(50)
        }
        awaitWindowFocus("after setting the clipboard")
    }

    /** A tap through the window manager (as a finger): it also gives the focus to the app window. */
    /**
     * Bounds of [tag] once the layout has stopped moving: after text input the keyboard opens and
     * the viewport shrinks over a few hundred milliseconds, and a tap computed from bounds taken
     * during that animation lands somewhere else (run #47). Waits until the node is on screen
     * (not clipped) and its bounds are the same on two reads 200 ms apart.
     */
    private fun settledBounds(tag: String): androidx.compose.ui.geometry.Rect {
        awaitKeyboardSettled("before measuring $tag")
        await("node $tag") { exists(tag) }
        var last: androidx.compose.ui.geometry.Rect? = null
        val deadline = android.os.SystemClock.uptimeMillis() + 5_000
        while (true) {
            try { compose.onNodeWithTag(tag).performScrollTo() } catch (e: AssertionError) { }
            compose.waitForIdle()
            val b = compose.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot
            if (b.width > 0 && b.height > 0 && b == last) return b
            if (android.os.SystemClock.uptimeMillis() > deadline) throw AssertionError("$tag did not settle on screen: $b (before: $last)\n" + diagnostics())
            last = b
            Thread.sleep(200)
        }
    }

    private fun systemTap(tag: String) {
        val b = settledBounds(tag)
        val loc = IntArray(2)
        compose.runOnUiThread { compose.activity.window.decorView.findViewById<android.view.View>(android.R.id.content).getLocationOnScreen(loc) }
        val x = loc[0] + b.center.x
        val y = loc[1] + b.center.y
        val ui = InstrumentationRegistry.getInstrumentation().uiAutomation
        val t0 = android.os.SystemClock.uptimeMillis()
        fun ev(action: Int, t: Long) = android.view.MotionEvent.obtain(t0, t, action, x, y, 0).apply { source = android.view.InputDevice.SOURCE_TOUCHSCREEN }
        ui.injectInputEvent(ev(android.view.MotionEvent.ACTION_DOWN, t0), true)
        ui.injectInputEvent(ev(android.view.MotionEvent.ACTION_UP, t0 + 60), true)
        compose.waitForIdle()
    }

    /** Thesis tab, a new project, its Introduction open in the section editor. */
    private fun openEditor() {
        await("app started") { exists("nav_thesis") }
        vm.setAppLanguage("en")
        await("english") { compose.onAllNodes(hasTestTag("nav_thesis") and hasText("Thesis")).fetchSemanticsNodes().isNotEmpty() }
        tap("nav_thesis")
        vm.thesis.createProject(ThesisMeta("Device editor test", AcademicLevel.MASTER, "en", studentName = "Test Student"), aiAssist = false)
        await("project created") { vm.thesis.state.value.snapshot != null && vm.thesis.state.value.busy == null }
        val intro = vm.thesis.state.value.snapshot!!.sections.first { it.kind == SectionKind.INTRODUCTION }.id
        compose.runOnUiThread { vm.thesis.selectSection(intro) }
        await("editor") { exists("thesis_editor_text") && vm.thesis.state.value.draft != null }
    }

    private fun field() = compose.onNodeWithTag("thesis_editor_text")

    /** A real long press on the first word of the field: selection handles and text toolbar show. */
    private fun longPressFirstWord() {
        awaitKeyboardSettled("before the long press")
        field().performScrollTo()
        field().performTouchInput { longClick(Offset(36.dp.toPx(), 30.dp.toPx())) }
        compose.waitForIdle()
    }

    /** A real tap in the text: caret (and its handle) at that place. */
    private fun tapInText() {
        awaitKeyboardSettled("before the tap in the text")
        field().performScrollTo()
        field().performTouchInput { click(Offset(60.dp.toPx(), 30.dp.toPx())) }
        compose.waitForIdle()
    }

    // Heading, alignment and list markers at the start of a line are structure, not words.
    private val prefix = Regex("""(?m)^(#{1,6}\s+)?([-•*]\s+|\d{1,3}[.)]\s+)?(\{(center|end|justify)\}\s?)?([-•*]\s+|\d{1,3}[.)]\s+)?""")
    private fun words(t: String) = Regex("[\\p{L}\\p{N}]+").findAll(prefix.replace(t, "")).map { it.value }.toList()

    /** Runs a toolbar button and checks that no word of the text was lost. */
    private fun press(tag: String, before: () -> Unit) {
        before()
        val textBefore = text
        val wordsBefore = words(textBefore)
        tap(tag)
        val after = text
        assertTrue("$tag lost text: before=$wordsBefore after=$after", words(after).containsAll(wordsBefore))
        // The button adds no stray "*" / "_": every marker it writes is read as formatting. (Text
        // typed over a selected formatted word can leave stray markers before the press, e.g.
        // "* more*"; those are the typing's, and they must not grow.)
        fun stray(t: String) = com.example.thesis.core.InlineFormat.plain(prefix.replace(t, "")).count { it == '*' || it == '_' }
        assertTrue("$tag added stray markers: before=$textBefore after=$after", stray(after) <= stray(textBefore))
    }

    private val formatButtons = listOf(
        "thesis_fmt_bold", "thesis_fmt_italic", "thesis_fmt_underline", "thesis_fmt_bullets", "thesis_fmt_numbers",
        "thesis_align_start", "thesis_align_center", "thesis_align_end", "thesis_align_justify"
    )

    @Test
    fun everyFormattingButton_withLongPressSelection() {
        openEditor()
        field().performTextInput("Groundwater quality matters for the region.\nSecond line of the section.")
        compose.waitForIdle()
        shot("01-typed")
        longPressFirstWord()
        shot("02-long-press-selection")
        for (tag in formatButtons) press(tag) { longPressFirstWord() }
        shot("03-after-format-buttons")
        for (level in listOf(1, 2, 3, 0)) press("thesis_heading_$level") { longPressFirstWord(); tap("thesis_fmt_heading") }
        tap("thesis_undo"); tap("thesis_redo")
        shot("04-after-headings-undo-redo")
        assertTrue("text lost: $text", text.contains("Groundwater"))
    }

    @Test
    fun everyFormattingButton_withCaretOnly_andEmptyField() {
        openEditor()
        // Empty field, nothing selected.
        for (tag in formatButtons) press(tag) { }
        field().performTextInput("Caret test paragraph.")
        compose.waitForIdle()
        for (tag in formatButtons) press(tag) { tapInText() }
        for (level in listOf(1, 2, 3, 0)) press("thesis_heading_$level") { tapInText(); tap("thesis_fmt_heading") }
        shot("05-caret-only")
    }

    @Test
    fun keyboardTyping_withoutAnyClipboardUse() {
        // Ordinary typing with key events (through the window manager, like a hardware keyboard or
        // the IME's key path), no copy or paste in this test.
        openEditor()
        tapInText()
        awaitWindowFocus("before typing")
        val ins = InstrumentationRegistry.getInstrumentation()
        ins.sendStringSync("Hello world")
        ins.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_DEL)
        ins.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_DEL)
        ins.sendStringSync("ld 123")
        ins.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_ENTER)
        ins.sendStringSync("second line")
        compose.waitForIdle()
        await("typed text") { text == "Hello world 123\nsecond line" }
        assertTrue(vm.thesis.state.value.draft!!.dirty)
    }

    @Test
    fun formatting_afterTypingWithKeyEvents() {
        openEditor()
        tapInText()
        awaitWindowFocus("before typing with key events")
        InstrumentationRegistry.getInstrumentation().sendStringSync("typed with keys")
        compose.waitForIdle()
        await("key text") { text.contains("typed with keys") }
        press("thesis_fmt_bold") { }
        press("thesis_fmt_italic") { longPressFirstWord() }
        InstrumentationRegistry.getInstrumentation().sendStringSync(" more")
        compose.waitForIdle()
        press("thesis_fmt_underline") { longPressFirstWord() }
        shot("06-key-events")
    }

    @Test
    fun arabicRightToLeft_formatAndPaste() {
        openEditor()
        field().performTextInput("المياه الجوفية مصدر أساسي للشرب.\nسطر ثانٍ.")
        // Typing focused the field: the keyboard opens (animated) before the first long press.
        awaitKeyboardSettled("keyboard opened by typing", shown = true)
        for (tag in listOf("thesis_fmt_bold", "thesis_fmt_italic", "thesis_fmt_underline", "thesis_align_end", "thesis_fmt_bullets")) press(tag) { longPressFirstWord() }
        setClip(ClipData.newPlainText("ar", "نص ملصوق بالعربية\nمع سطر ثانٍ و emoji 🌍 et français é"))
        press("thesis_paste_text") { longPressFirstWord() }
        assertTrue("Arabic paste missing: $text", text.contains("نص ملصوق بالعربية\nمع سطر ثانٍ و emoji 🌍 et français é"))
        shot("07-arabic")
    }

    @Test
    fun pasteRightAfterCopying_whileAndroidShowsTheCopiedPreview() {
        // As on a phone: copy, then tap Paste Text at once. The "copied" preview window still has
        // the focus when the tap arrives, so Android refuses the clipboard read at that moment;
        // the editor waits for the focus and pastes then.
        openEditor()
        field().performTextInput("Before.")
        compose.waitForIdle()
        // The keyboard has finished opening before the copy, so the tap right after it is immediate.
        settledBounds("thesis_paste_text")
        setClipNoWait(ClipData.newPlainText("t", "Pasted right after copying"))
        systemTap("thesis_paste_text")
        try { await("pasted after the focus came back", 20_000) { text.contains("Pasted right after copying") } }
        catch (e: AssertionError) { throw AssertionError("not pasted; window focus: ${focusedWindow()}", e) }
        assertTrue("text lost: $text", text.contains("Before."))
    }

    @Test
    fun leavingTheApp_savesUnsavedText() {
        openEditor()
        field().performTextInput("Typed before leaving the app.")
        compose.waitForIdle()
        assertTrue(vm.thesis.state.value.draft!!.dirty)
        // Another app comes to the front (as when copying text for Paste Text): onStop runs.
        compose.activityRule.scenario.moveToState(androidx.lifecycle.Lifecycle.State.CREATED)
        // Plain polling: the activity is stopped, so the Compose test clock is not used here.
        val thesis = vm.thesis
        val deadline = System.currentTimeMillis() + 20_000
        while (!(thesis.state.value.busy == null && thesis.state.value.draft?.dirty == false)) {
            if (System.currentTimeMillis() > deadline) throw AssertionError("not saved in background: busy=${thesis.state.value.busy} dirty=${thesis.state.value.draft?.dirty}")
            Thread.sleep(50)
        }
        compose.activityRule.scenario.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED)
        assertTrue(text.contains("Typed before leaving the app."))
    }

    @Test
    fun pasteText_everyKindOfClipboard() {
        openEditor()
        field().performTextInput("Existing paragraph.")
        compose.waitForIdle()

        // Plain, multiline, Unicode.
        setClip(ClipData.newPlainText("t", "Line one\nLine two — ünïcödé ✓"))
        press("thesis_paste_text") { }
        assertTrue("multiline paste missing: $text", text.contains("Line one\nLine two — ünïcödé ✓"))

        // With a selection made by a long press (selected text is kept).
        setClip(ClipData.newPlainText("t", "After selection"))
        press("thesis_paste_text") { longPressFirstWord() }
        assertTrue("paste after selection missing: $text", text.contains("After selection"))

        // Rich text (HTML).
        setClip(ClipData.newHtmlText("h", "Rich bold text", "<b>Rich</b> bold text"))
        press("thesis_paste_text") { tapInText() }
        assertTrue("HTML paste missing: $text", text.contains("Rich bold text"))

        // A link to content the app cannot read, and an Intent: nothing crashes, nothing is lost.
        setClip(ClipData.newRawUri("u", Uri.parse("content://com.example.nonexistent.provider/item/1")))
        press("thesis_paste_text") { }
        setClip(ClipData.newIntent("i", Intent(Intent.ACTION_VIEW, Uri.parse("https://example.org"))))
        press("thesis_paste_text") { }

        // Blank and empty clipboard: a message, the text is unchanged.
        val before = text
        setClip(ClipData.newPlainText("blank", "   "))
        tap("thesis_paste_text")
        assertEquals(before, text)
        setClip(null)
        tap("thesis_paste_text")
        assertEquals(before, text)
        shot("08-paste")

        // Saved and still there after the activity is recreated.
        tap("thesis_save_changes")
        await("saved") { vm.thesis.state.value.busy == null && vm.thesis.state.value.draft?.dirty == false }
        val saved = text
        compose.activityRule.scenario.recreate()
        await("editor after recreate") { exists("thesis_editor_text") && vm.thesis.state.value.draft != null }
        assertEquals(saved, text)
    }
}
