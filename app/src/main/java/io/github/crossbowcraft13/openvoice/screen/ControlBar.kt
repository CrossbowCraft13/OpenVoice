package io.github.crossbowcraft13.openvoice.screen

import android.accessibilityservice.AccessibilityService
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import io.github.crossbowcraft13.openvoice.R
import io.github.crossbowcraft13.openvoice.assistant.Work

/**
 * Floats above other apps while the agent works in them: says what it is doing, asks before
 * important steps, and lets the user stop it. Used on the main thread only.
 */
class ControlBar(
    private val service: AccessibilityService,
    private val onAnswer: (Boolean) -> Unit,
    private val onStop: () -> Unit,
) {
    private val windows = service.getSystemService(WindowManager::class.java)
    private val density = service.resources.displayMetrics.density
    private var view: View? = null
    private lateinit var pill: LinearLayout
    private lateinit var message: TextView
    private lateinit var yes: Button
    private lateinit var no: Button
    private lateinit var stop: Button

    private val layout = WindowManager.LayoutParams(
        WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        // The screen stays on, because a locked phone would end the task.
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
        PixelFormat.TRANSLUCENT,
    ).apply { gravity = Gravity.TOP }

    var hidden = false
        set(value) {
            field = value
            val view = view ?: return
            view.alpha = if (value) 0f else 1f
            layout.flags = if (value) layout.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            else layout.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
            windows.updateViewLayout(view, layout)
        }

    fun show(work: Work?) {
        if (work == null) {
            view?.let(windows::removeView)
            view = null
            layout.width = WindowManager.LayoutParams.MATCH_PARENT
            return
        }
        if (view == null) view = build().also {
            it.alpha = if (hidden) 0f else 1f
            windows.addView(it, layout)
        }
        val asking = work.question != null
        // While the agent works out of sight, the bar takes only the room it needs.
        val small = work.quiet && !asking
        message.maxLines = if (small) 1 else 5
        message.maxWidth = if (small) dp(220) else Int.MAX_VALUE
        message.layoutParams = LinearLayout.LayoutParams(if (small) WRAP else 0, WRAP, if (small) 0f else 1f)
        val width = if (small) WRAP else WindowManager.LayoutParams.MATCH_PARENT
        if (layout.width != width) {
            layout.width = width
            pill.layoutParams = LinearLayout.LayoutParams(width, WRAP)
            windows.updateViewLayout(view, layout)
        }
        message.text = work.question ?: work.step
        yes.visibility = if (asking) View.VISIBLE else View.GONE
        no.visibility = yes.visibility
        stop.visibility = if (asking) View.GONE else View.VISIBLE
    }

    private fun dp(value: Int) = (value * density).toInt()

    private fun build(): View {
        fun button(text: Int, onClick: () -> Unit) = Button(service).apply {
            setText(text)
            isAllCaps = false
            setTextColor(ORANGE)
            setBackgroundColor(Color.TRANSPARENT)
            minWidth = 0
            minimumWidth = dp(64)
            minHeight = dp(48)
            setOnClickListener { onClick() }
        }
        message = TextView(service).apply {
            setTextColor(Color.WHITE)
            textSize = 16f
            ellipsize = TextUtils.TruncateAt.END
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        no = button(R.string.approval_no) { onAnswer(false) }
        yes = button(R.string.approval_yes) { onAnswer(true) }
        stop = button(R.string.agent_stop, onStop)
        pill = LinearLayout(service).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(20), dp(6), dp(8), dp(6))
            background = GradientDrawable().apply {
                setColor(0xF21C1B1F.toInt())
                cornerRadius = dp(28).toFloat()
                setStroke(dp(1), ORANGE)
            }
            addView(message, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            for (button in listOf(no, yes, stop)) addView(button)
        }
        return LinearLayout(service).apply {
            setPadding(dp(12), dp(8), dp(12), dp(8))
            addView(pill, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        }
    }

    private companion object {
        const val WRAP = LinearLayout.LayoutParams.WRAP_CONTENT
        const val ORANGE = 0xFFFF7A1A.toInt()
    }
}
