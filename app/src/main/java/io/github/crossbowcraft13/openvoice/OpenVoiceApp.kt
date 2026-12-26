package io.github.crossbowcraft13.openvoice

import android.app.Activity
import android.app.Application
import android.os.Bundle
import io.github.crossbowcraft13.openvoice.actions.Phone
import io.github.crossbowcraft13.openvoice.agent.Agent
import io.github.crossbowcraft13.openvoice.agent.AgentTools
import io.github.crossbowcraft13.openvoice.agent.RecipeBook
import io.github.crossbowcraft13.openvoice.assistant.ActivityLog
import io.github.crossbowcraft13.openvoice.assistant.Assistant
import io.github.crossbowcraft13.openvoice.assistant.Phase
import io.github.crossbowcraft13.openvoice.chat.ChatLog
import io.github.crossbowcraft13.openvoice.chat.ChatMemory
import io.github.crossbowcraft13.openvoice.cloud.CloudModels
import io.github.crossbowcraft13.openvoice.llm.LanguageModels
import io.github.crossbowcraft13.openvoice.llm.LlamaEngine
import io.github.crossbowcraft13.openvoice.memory.MemoryStore
import io.github.crossbowcraft13.openvoice.screen.HiddenDisplay
import io.github.crossbowcraft13.openvoice.skill.Skills
import io.github.crossbowcraft13.openvoice.speech.NaturalVoices
import io.github.crossbowcraft13.openvoice.speech.Speaker
import io.github.crossbowcraft13.openvoice.update.UpdateNotices
import io.github.crossbowcraft13.openvoice.update.Updater
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import java.io.File

/** Creates the parts of the app once and connects them. */
class OpenVoiceApp : Application() {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val settings by lazy { Settings(this) }
    val memory by lazy { MemoryStore(this) }
    val voices by lazy { NaturalVoices(this, settings, scope) }
    val speaker by lazy { Speaker(this, settings, voices) }
    val models by lazy { LanguageModels(this, settings, scope) }
    private val llama by lazy { LlamaEngine(this) }
    val phone by lazy { Phone(this) { isVisible.value } }
    val cloud by lazy { CloudModels(this, settings) }
    val recipes by lazy { RecipeBook(File(filesDir, "recipes")) }
    val chat by lazy { ChatMemory(ChatLog(this)) }
    val hiddenDisplay by lazy { HiddenDisplay(this) }
    private val agent by lazy { Agent(settings, cloud, AgentTools(phone, memory, recipes, settings, chat, cloud, hiddenDisplay), recipes, chat) }
    val assistant by lazy { Assistant(settings, memory, phone, speaker, llama, models, agent, chat, Skills.all, scope) }
    val updater by lazy { Updater(this, settings, scope) }
    val activityLog by lazy { ActivityLog(assistant.lines, assistant.work, scope) }

    /** Whether one of OpenVoice's own screens is showing. */
    val isVisible = MutableStateFlow(false)
    private var visibleActivities = 0

    /** True while closing the app would interrupt the user. */
    val busy: Boolean
        get() = isVisible.value || assistant.question.value != null || assistant.work.value != null ||
            assistant.phase.value !in setOf(Phase.OFF, Phase.WAITING)

    override fun onCreate() {
        super.onCreate()
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityStarted(activity: Activity) {
                isVisible.value = ++visibleActivities > 0
                UpdateNotices.clear(this@OpenVoiceApp)
            }
            override fun onActivityStopped(activity: Activity) { isVisible.value = --visibleActivities > 0 }
            override fun onActivityCreated(activity: Activity, state: Bundle?) = Unit
            override fun onActivityResumed(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })
        updater.start()
    }

    /** The language model is by far the biggest thing in memory, so give it back when Android asks. */
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= TRIM_MEMORY_BACKGROUND) {
            scope.launch { llama.unload() }
            speaker.unload()
        }
    }
}
