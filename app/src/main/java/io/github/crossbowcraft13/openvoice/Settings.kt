package io.github.crossbowcraft13.openvoice

import android.content.Context
import androidx.core.content.edit
import io.github.crossbowcraft13.openvoice.cloud.Provider
import io.github.crossbowcraft13.openvoice.speech.Tone
import io.github.crossbowcraft13.openvoice.speech.WakePhrases
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** How easily the wake phrase triggers. Values are the keyword boost and the trigger threshold. */
enum class WakeSensitivity(val boost: Float, val threshold: Float) {
    LOW(1.0f, 0.25f),
    NORMAL(2.5f, 0.05f),
    HIGH(3.5f, 0.03f),
}

/** What the agent may do on the screen: nothing, anything after checking on important steps, or anything. */
enum class AgentControl { OFF, ASK, FULL }

/** Colours and background of the whole app. */
enum class AppTheme(val title: String) {
    CLASSIC("Classic"), ARC("Arc"), EMBER("Ember"), AURORA("Aurora"), NEBULA("Nebula"), SUNSET("Sunset"),
}

data class Preferences(
    val setupDone: Boolean = false,
    val wakeWord: Boolean = true,
    /** Never empty. The first one is shown on the home screen and in the notification. */
    val wakePhrases: List<String> = listOf(WakePhrases.DEFAULT),
    val sensitivity: WakeSensitivity = WakeSensitivity.NORMAL,
    val speakReplies: Boolean = true,
    /** After a spoken request, asks what else to do and listens again without a wake phrase. */
    val keepTalking: Boolean = true,
    val speechRate: Float = 1.0f,
    /** The name of a [NaturalVoice][io.github.crossbowcraft13.openvoice.speech.NaturalVoice] or of a voice on the phone. Null is the phone's usual voice. */
    val voice: String? = null,
    val tone: Tone = Tone.NATURAL,
    val confirmMessages: Boolean = true,
    val modelFile: String? = null,
    val autoUpdate: Boolean = true,
    val cloudProvider: Provider? = null,
    val cloudModel: String? = null,
    val cloudContext: Int? = null,
    val customServer: String? = null,
    val agentControl: AgentControl = AgentControl.OFF,
    val speakSteps: Boolean = true,
    val jarvis: Boolean = false,
    val chosenTheme: AppTheme? = null,
    val glass: Boolean = false,
) {
    /** The JARVIS dashboard comes in blue until the user picks something else. */
    val theme: AppTheme get() = chosenTheme ?: if (jarvis) AppTheme.ARC else AppTheme.CLASSIC
}

class Settings(context: Context) {
    private val store = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val state = MutableStateFlow(load())
    val flow: StateFlow<Preferences> = state
    val current: Preferences get() = state.value

    private fun load() = Preferences(
        setupDone = store.getBoolean("setupDone", false),
        wakeWord = store.getBoolean("wakeWord", true),
        wakePhrases = store.getString("wakePhrases", null).orEmpty().lines().filter { it.isNotBlank() }
            .ifEmpty { listOf(WakePhrases.DEFAULT) },
        sensitivity = runCatching { WakeSensitivity.valueOf(store.getString("sensitivity", "NORMAL")!!) }
            .getOrDefault(WakeSensitivity.NORMAL),
        speakReplies = store.getBoolean("speakReplies", true),
        keepTalking = store.getBoolean("keepTalking", true),
        speechRate = store.getFloat("speechRate", 1.0f),
        voice = store.getString("voice", null),
        tone = Tone.entries.find { it.name == store.getString("tone", null) } ?: Tone.NATURAL,
        confirmMessages = store.getBoolean("confirmMessages", true),
        modelFile = store.getString("modelFile", null),
        autoUpdate = store.getBoolean("autoUpdate", true),
        cloudProvider = Provider.entries.find { it.name == store.getString("cloudProvider", null) },
        cloudModel = store.getString("cloudModel", null),
        cloudContext = store.getInt("cloudContext", 0).takeIf { it > 0 },
        customServer = store.getString("customServer", null),
        agentControl = AgentControl.entries.find { it.name == store.getString("agentControl", null) } ?: AgentControl.OFF,
        speakSteps = store.getBoolean("speakSteps", true),
        jarvis = store.getBoolean("jarvis", false),
        chosenTheme = AppTheme.entries.find { it.name == store.getString("theme", null) },
        glass = store.getBoolean("glass", false),
    )

    @Synchronized
    fun update(change: (Preferences) -> Preferences) {
        val new = change(state.value)
        store.edit {
            putBoolean("setupDone", new.setupDone)
            putBoolean("wakeWord", new.wakeWord)
            putString("wakePhrases", new.wakePhrases.joinToString("\n"))
            putString("sensitivity", new.sensitivity.name)
            putBoolean("speakReplies", new.speakReplies)
            putBoolean("keepTalking", new.keepTalking)
            putFloat("speechRate", new.speechRate)
            putString("voice", new.voice)
            putString("tone", new.tone.name)
            putBoolean("confirmMessages", new.confirmMessages)
            putString("modelFile", new.modelFile)
            putBoolean("autoUpdate", new.autoUpdate)
            putString("cloudProvider", new.cloudProvider?.name)
            putString("cloudModel", new.cloudModel)
            putInt("cloudContext", new.cloudContext ?: 0)
            putString("customServer", new.customServer)
            putString("agentControl", new.agentControl.name)
            putBoolean("speakSteps", new.speakSteps)
            putBoolean("jarvis", new.jarvis)
            putString("theme", new.chosenTheme?.name)
            putBoolean("glass", new.glass)
        }
        state.value = new
    }
}
