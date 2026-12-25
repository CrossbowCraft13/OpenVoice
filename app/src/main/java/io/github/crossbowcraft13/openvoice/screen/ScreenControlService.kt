package io.github.crossbowcraft13.openvoice.screen

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import io.github.crossbowcraft13.openvoice.command.Fuzzy
import io.github.crossbowcraft13.openvoice.command.ScrollDirection
import io.github.crossbowcraft13.openvoice.command.SystemAction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume

/**
 * Reads and operates other apps for the user. Android only runs this after the user turns
 * it on in Accessibility settings, and it acts only when a command asks it to.
 */
class ScreenControlService : AccessibilityService() {

    override fun onServiceConnected() {
        instance = this
    }

    override fun onDestroy() {
        instance = null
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

    suspend fun scroll(direction: ScrollDirection): Boolean = eventually {
        val forward = direction == ScrollDirection.DOWN || direction == ScrollDirection.RIGHT
        val sideways = direction == ScrollDirection.LEFT || direction == ScrollDirection.RIGHT
        val area = visibleNodes().filter { it.isScrollable }.maxByOrNull { node ->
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
        gesture(path, 300)
    }

    /** The text on screen from top to bottom, without repeats. */
    fun readScreen(): List<String> = visibleNodes()
        .filter { !it.isPassword }
        .map { labelOf(it).trim() }
        .filter { it.isNotEmpty() }
        .distinct()
        .take(80)
        .toList()

    private fun labelOf(node: AccessibilityNodeInfo): String =
        node.text?.toString()?.ifBlank { null } ?: node.contentDescription?.toString().orEmpty()

    private fun visibleNodes(): Sequence<AccessibilityNodeInfo> = sequence {
        val waiting = ArrayDeque<AccessibilityNodeInfo>()
        rootInActiveWindow?.let(waiting::add)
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

    private suspend fun gesture(path: Path, durationMs: Long): Boolean = suspendCancellableCoroutine { waiting ->
        val description = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, durationMs)).build()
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
