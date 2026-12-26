package io.github.crossbowcraft13.openvoice

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** How easily the wake phrase triggers. Values are the keyword boost and the trigger threshold. */
enum class WakeSensitivity(val boost: Float, val threshold: Float) {
    LOW(1.0f, 0.25f),
    NORMAL(2.5f, 0.05f),
    HIGH(3.5f, 0.03f),
}

data class Preferences(
    val setupDone: Boolean = false,
    val wakeWord: Boolean = true,
    val sensitivity: WakeSensitivity = WakeSensitivity.NORMAL,
    val speakReplies: Boolean = true,
    val speechRate: Float = 1.0f,
    val confirmMessages: Boolean = true,
    val modelFile: String? = null,
    val autoUpdate: Boolean = true,
)

class Settings(context: Context) {
    private val store = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val state = MutableStateFlow(load())
    val flow: StateFlow<Preferences> = state
    val current: Preferences get() = state.value

    private fun load() = Preferences(
        setupDone = store.getBoolean("setupDone", false),
        wakeWord = store.getBoolean("wakeWord", true),
        sensitivity = runCatching { WakeSensitivity.valueOf(store.getString("sensitivity", "NORMAL")!!) }
            .getOrDefault(WakeSensitivity.NORMAL),
        speakReplies = store.getBoolean("speakReplies", true),
        speechRate = store.getFloat("speechRate", 1.0f),
        confirmMessages = store.getBoolean("confirmMessages", true),
        modelFile = store.getString("modelFile", null),
        autoUpdate = store.getBoolean("autoUpdate", true),
    )

    @Synchronized
    fun update(change: (Preferences) -> Preferences) {
        val new = change(state.value)
        store.edit {
            putBoolean("setupDone", new.setupDone)
            putBoolean("wakeWord", new.wakeWord)
            putString("sensitivity", new.sensitivity.name)
            putBoolean("speakReplies", new.speakReplies)
            putFloat("speechRate", new.speechRate)
            putBoolean("confirmMessages", new.confirmMessages)
            putString("modelFile", new.modelFile)
            putBoolean("autoUpdate", new.autoUpdate)
        }
        state.value = new
    }
}
