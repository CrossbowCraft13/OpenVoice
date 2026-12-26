package io.github.crossbowcraft13.openvoice.screen

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import androidx.annotation.RequiresApi
import androidx.core.graphics.scale
import io.github.crossbowcraft13.openvoice.OpenVoiceApp
import io.github.crossbowcraft13.openvoice.command.Fuzzy
import io.github.crossbowcraft13.openvoice.command.ScrollDirection
import io.github.crossbowcraft13.openvoice.command.SystemAction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import kotlin.coroutines.resume

/**
 * Reads and operates other apps for the user. Android only runs this after the user turns
 * it on in Accessibility settings, and it acts only when a command asks it to.
 */
class ScreenControlService : AccessibilityService() {

    private val scope = MainScope()
    private var bar: ControlBar? = null

    override fun onServiceConnected() {
        instance = this
        val app = application as OpenVoiceApp
        val bar = ControlBar(this, onAnswer = app.assistant::answerApproval, onStop = app.assistant::stopWork).also { this.bar = it }
        scope.launch {
            // OpenVoice shows the same things on its own screen.
            combine(app.assistant.work, app.isVisible) { work, visible -> work.takeUnless { visible } }.collect(bar::show)
        }
    }

    override fun onDestroy() {
        instance = null
        scope.cancel()
        bar?.show(null)
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
    override fun onInterrupt() = Unit

    /** Null when the action worked, otherwise why it did not. */
    fun perform(action: SystemAction): String? {
        val id = when (action) {
            SystemAction.BACK -> GLOBAL_ACTION_BACK
            SystemAction.HOME -> GLOBAL_ACTION_HOME
            SystemAction.RECENTS -> GLOBAL_ACTION_RECENTS
            SystemAction.NOTIFICATIONS -> GLOBAL_ACTION_NOTIFICATIONS
            SystemAction.QUICK_SETTINGS -> GLOBAL_ACTION_QUICK_SETTINGS
            SystemAction.LOCK_SCREEN ->
                if (Build.VERSION.SDK_INT >= 28) GLOBAL_ACTION_LOCK_SCREEN else return "That needs Android 9 or newer."
            SystemAction.SCREENSHOT ->
                if (Build.VERSION.SDK_INT >= 28) GLOBAL_ACTION_TAKE_SCREENSHOT else return "That needs Android 9 or newer."
        }
        return if (performGlobalAction(id)) null else "Your phone didn't allow that."
    }

    /** Taps the item whose text best matches [label], waiting a moment for a new screen to load. */
    suspend fun tap(label: String): Boolean = eventually {
        val target = Fuzzy.best(label, visibleNodes().filter { labelOf(it).length in 1..120 }.toList(), 0.75, ::labelOf)
            ?: return@eventually false
        var node: AccessibilityNodeInfo? = target
        while (node != null && !node.isClickable) node = node.parent
        if (node?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true) return@eventually true
        val box = Rect().also(target::getBoundsInScreen)
        gesture(Path().apply { moveTo(box.exactCenterX(), box.exactCenterY()) }, 60)
    }

    suspend fun type(text: String): Boolean = eventually {
        val field = rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.takeIf { it.isEditable }
            ?: visibleNodes().firstOrNull { it.isEditable }
            ?: return@eventually false
        field.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        val before = if (field.isShowingHintText) "" else field.text?.toString().orEmpty()
        val joined = if (before.isEmpty() || before.endsWith(" ")) before + text else "$before $text"
        field.performAction(
            AccessibilityNodeInfo.ACTION_SET_TEXT,
            Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, joined) },
        )
    }

    suspend fun scroll(direction: ScrollDirection, display: Int = Display.DEFAULT_DISPLAY): Boolean = eventually {
        val forward = direction == ScrollDirection.DOWN || direction == ScrollDirection.RIGHT
        val sideways = direction == ScrollDirection.LEFT || direction == ScrollDirection.RIGHT
        val area = visibleNodes(root(display)).filter { it.isScrollable }.maxByOrNull { node ->
            Rect().also(node::getBoundsInScreen).let { it.width() * it.height() }
        }
        val action = if (forward) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
        if (!sideways && area?.performAction(action) == true) return@eventually true
        val size = resources.displayMetrics
        val (w, h) = size.widthPixels.toFloat() to size.heightPixels.toFloat()
        val path = Path().apply {
            when (direction) {
                ScrollDirection.DOWN -> { moveTo(w / 2, h * 0.7f); lineTo(w / 2, h * 0.3f) }
                ScrollDirection.UP -> { moveTo(w / 2, h * 0.3f); lineTo(w / 2, h * 0.7f) }
                ScrollDirection.RIGHT -> { moveTo(w * 0.85f, h / 2); lineTo(w * 0.15f, h / 2) }
                ScrollDirection.LEFT -> { moveTo(w * 0.15f, h / 2); lineTo(w * 0.85f, h / 2) }
            }
        }
        gesture(path, 300, display)
    }

    /** The text on screen from top to bottom, without repeats. */
    fun readScreen(): List<String> = visibleNodes()
        .filter { !it.isPassword }
        .map { labelOf(it).trim() }
        .filter { it.isNotEmpty() }
        .distinct()
        .take(80)
        .toList()

    // ------------------------------------------------------------------------------------------
    // For the agent, which reads the whole screen and picks from it.
    // ------------------------------------------------------------------------------------------

    /** The top app window. Our own bar floats above it and is not part of it. */
    private fun root(display: Int): AccessibilityNodeInfo? {
        if (display != Display.DEFAULT_DISPLAY) {
            if (Build.VERSION.SDK_INT < 30) return null
            return windowsOnAllDisplays.get(display).orEmpty().firstOrNull { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }?.root
        }
        val here = windows
        return here.firstOrNull { it.isActive && it.type != AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY }?.root
            // While a hidden app is being used, the active window may be there instead.
            ?: here.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }?.root
            ?: rootInActiveWindow
    }

    /** The package of the app in front on [display]. */
    fun front(display: Int = Display.DEFAULT_DISPLAY): String? = root(display)?.packageName?.toString()

    /**
     * What the app in front shows once it has stopped changing. While it still shows [before], it gets
     * a little longer, because the next page may belong to an app that has to start first.
     */
    suspend fun settledContent(display: Int = Display.DEFAULT_DISPLAY, before: String? = null): ScreenContent<AccessibilityNodeInfo> = withContext(Dispatchers.Default) {
        delay(400)
        var last = content(display)
        for (round in 1..8) {
            delay(300)
            val now = content(display)
            if (now.items.isNotEmpty() && now.text == last.text && (now.text != before || round >= 6)) return@withContext now
            last = now
        }
        last
    }

    private fun content(display: Int): ScreenContent<AccessibilityNodeInfo> {
        val root = root(display)
        var left = 3_000
        fun copy(node: AccessibilityNodeInfo, depth: Int): UiNode<AccessibilityNodeInfo>? {
            if (left-- <= 0 || depth > 60 || !node.isVisibleToUser) return null
            return UiNode(
                source = node,
                kind = node.className?.toString()?.substringAfterLast('.').orEmpty().let { name ->
                    listOf("Checkbox", "Switch", "Button", "Image", "Radio", "Tab").firstOrNull { name.contains(it, ignoreCase = true) }
                }?.lowercase().orEmpty(),
                label = if (node.isPassword) "" else labelOf(node),
                clickable = node.isClickable || node.isLongClickable,
                editable = node.isEditable,
                scrollable = node.isScrollable,
                password = node.isPassword,
                enabled = node.isEnabled,
                checked = @Suppress("DEPRECATION") if (node.isCheckable) node.isChecked else null,
                selected = node.isSelected,
                focused = node.isFocused,
                children = (0 until node.childCount).mapNotNull { i -> node.getChild(i)?.let { copy(it, depth + 1) } },
            )
        }
        return ScreenContent(root?.packageName?.toString() ?: "unknown", root?.let { copy(it, 0) })
    }

    /** Taps [node] itself or the nearest thing around it that reacts to taps. False when it is gone. */
    suspend fun tap(node: AccessibilityNodeInfo, long: Boolean, display: Int): Boolean {
        if (!node.refresh() || !node.isVisibleToUser) return false
        val action = if (long) AccessibilityNodeInfo.ACTION_LONG_CLICK else AccessibilityNodeInfo.ACTION_CLICK
        var target: AccessibilityNodeInfo? = node
        while (target != null && !(if (long) target.isLongClickable else target.isClickable)) target = target.parent
        if (target?.performAction(action) == true) return true
        val box = Rect().also(node::getBoundsInScreen)
        return !box.isEmpty && tapAt(box.exactCenterX(), box.exactCenterY(), long, display)
    }

    suspend fun tapAt(x: Float, y: Float, long: Boolean, display: Int): Boolean = withoutBar(display) {
        gesture(Path().apply { moveTo(x.coerceAtLeast(0f), y.coerceAtLeast(0f)) }, if (long) 900 else 60, display)
    }

    suspend fun swipe(fromX: Float, fromY: Float, toX: Float, toY: Float, display: Int): Boolean = withoutBar(display) {
        gesture(Path().apply { moveTo(fromX.coerceAtLeast(0f), fromY.coerceAtLeast(0f)); lineTo(toX.coerceAtLeast(0f), toY.coerceAtLeast(0f)) }, 350, display)
    }

    /** Puts [text] into [node], or into the field being edited, in place of what is there. */
    fun replaceText(node: AccessibilityNodeInfo?, text: String, display: Int): Boolean {
        val field = (node ?: root(display)?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT))?.takeIf { it.refresh() && it.isEditable } ?: return false
        field.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        return field.performAction(
            AccessibilityNodeInfo.ACTION_SET_TEXT,
            Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) },
        )
    }

    /** Presses the keyboard's enter, search or send key. */
    fun pressEnter(display: Int): Boolean = Build.VERSION.SDK_INT >= 30 &&
        root(display)?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            ?.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id) == true

    /** A picture of the screen, or null when the phone or the app in front doesn't allow one. */
    suspend fun screenshot(display: Int): Screenshot? {
        if (Build.VERSION.SDK_INT < 30) return null
        repeat(3) {
            withoutBar(display) { capture(display) }?.let { full ->
                return withContext(Dispatchers.Default) {
                    val shrink = (1_280f / maxOf(full.width, full.height)).coerceAtMost(1f)
                    val (w, h) = (full.width * shrink).toInt() to (full.height * shrink).toInt()
                    val bytes = ByteArrayOutputStream()
                    full.scale(w, h).compress(Bitmap.CompressFormat.JPEG, 75, bytes)
                    Screenshot(bytes.toByteArray(), w, h, 1 / shrink)
                }
            }
            // Android allows about one picture a second.
            delay(1_100)
        }
        return null
    }

    @RequiresApi(30)
    private suspend fun capture(display: Int): Bitmap? = suspendCancellableCoroutine { waiting ->
        takeScreenshot(display, mainExecutor, object : TakeScreenshotCallback {
            override fun onSuccess(result: ScreenshotResult) {
                val picture = result.hardwareBuffer.use { buffer ->
                    Bitmap.wrapHardwareBuffer(buffer, result.colorSpace)?.copy(Bitmap.Config.ARGB_8888, false)
                }
                if (waiting.isActive) waiting.resume(picture)
            }

            override fun onFailure(errorCode: Int) { if (waiting.isActive) waiting.resume(null) }
        })
    }

    /** Hides our bar for a moment, so that it is not in the picture and does not catch the agent's own taps. */
    private suspend fun <T> withoutBar(display: Int, action: suspend () -> T): T {
        val bar = bar?.takeIf { display == Display.DEFAULT_DISPLAY } ?: return action()
        withContext(Dispatchers.Main) { bar.hidden = true }
        try {
            delay(80)
            return action()
        } finally {
            withContext(NonCancellable + Dispatchers.Main) { bar.hidden = false }
        }
    }

    private fun labelOf(node: AccessibilityNodeInfo): String =
        node.text?.toString()?.ifBlank { null } ?: node.contentDescription?.toString().orEmpty()

    private fun visibleNodes(root: AccessibilityNodeInfo? = rootInActiveWindow): Sequence<AccessibilityNodeInfo> = sequence {
        val waiting = ArrayDeque<AccessibilityNodeInfo>()
        root?.let(waiting::add)
        var seen = 0
        while (waiting.isNotEmpty() && seen++ < 3_000) {
            val node = waiting.removeLast()
            if (node.isVisibleToUser) yield(node)
            for (i in node.childCount - 1 downTo 0) node.getChild(i)?.let(waiting::add)
        }
    }

    /** Tries for a few seconds, because the app asked for in the previous step may still be opening. */
    private suspend fun eventually(attempt: suspend () -> Boolean): Boolean = withContext(Dispatchers.Default) {
        repeat(6) { round ->
            if (attempt()) return@withContext true
            if (round < 5) delay(500)
        }
        false
    }

    private suspend fun gesture(path: Path, durationMs: Long, display: Int = Display.DEFAULT_DISPLAY): Boolean = suspendCancellableCoroutine { waiting ->
        val description = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, durationMs))
            .apply { if (Build.VERSION.SDK_INT >= 30) setDisplayId(display) }.build()
        val accepted = dispatchGesture(description, object : GestureResultCallback() {
            override fun onCompleted(d: GestureDescription?) { if (waiting.isActive) waiting.resume(true) }
            override fun onCancelled(d: GestureDescription?) { if (waiting.isActive) waiting.resume(false) }
        }, null)
        if (!accepted && waiting.isActive) waiting.resume(false)
    }

    companion object {
        /** The running service, or null while the user has it turned off. */
        @Volatile
        var instance: ScreenControlService? = null
            private set
    }
}
