package io.github.crossbowcraft13.openvoice

import android.app.Activity
import android.app.Application
import android.os.Bundle
import io.github.crossbowcraft13.openvoice.actions.Phone
import io.github.crossbowcraft13.openvoice.assistant.Assistant
import io.github.crossbowcraft13.openvoice.llm.LanguageModels
import io.github.crossbowcraft13.openvoice.llm.LlamaEngine
import io.github.crossbowcraft13.openvoice.memory.MemoryStore
import io.github.crossbowcraft13.openvoice.skill.Skills
import io.github.crossbowcraft13.openvoice.speech.Speaker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** Creates the parts of the app once and connects them. */
class OpenVoiceApp : Application() {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val settings by lazy { Settings(this) }
    val memory by lazy { MemoryStore(this) }
    val speaker by lazy { Speaker(this) }
    val models by lazy { LanguageModels(this, settings, scope) }
    private val llama by lazy { LlamaEngine(this) }
    val phone by lazy { Phone(this) { visibleActivities > 0 } }
    val assistant by lazy { Assistant(settings, memory, phone, speaker, llama, models, Skills.all, scope) }

    @Volatile
    private var visibleActivities = 0

    override fun onCreate() {
        super.onCreate()
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityStarted(activity: Activity) { visibleActivities++ }
            override fun onActivityStopped(activity: Activity) { visibleActivities-- }
            override fun onActivityCreated(activity: Activity, state: Bundle?) = Unit
            override fun onActivityResumed(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })
    }

    /** The language model is by far the biggest thing in memory, so give it back when Android asks. */
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= TRIM_MEMORY_BACKGROUND) scope.launch { llama.unload() }
    }
}
