package io.github.crossbowcraft13.openvoice.ui

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.SystemBarStyle
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.crossbowcraft13.openvoice.OpenVoiceApp
import io.github.crossbowcraft13.openvoice.assistant.AssistantService

enum class Page { HOME, SETTINGS, MEMORIES, CLOUD, RECIPES, LOOK }

class MainActivity : ComponentActivity() {
    private val app get() = application as OpenVoiceApp

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val bars = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        enableEdgeToEdge(bars, bars)
        app.activityLog // Starts keeping track, whichever dashboard is showing.
        if (savedInstanceState == null) handle(intent)
        setContent {
            val preferences by app.settings.flow.collectAsStateWithLifecycle()
            OpenVoiceTheme(preferences.theme, preferences.glass) {
                var page by rememberSaveable { mutableStateOf(Page.HOME) }
                val access = rememberAccess()

                // The microphone may only start while the app is on screen, so this is the moment.
                LaunchedEffect(preferences.setupDone, preferences.wakeWord, access.microphone) {
                    if (preferences.setupDone && preferences.wakeWord && access.microphone) AssistantService.start(this@MainActivity)
                }
                BackHandler(enabled = page != Page.HOME) { page = if (page == Page.SETTINGS) Page.HOME else Page.SETTINGS }

                when {
                    !preferences.setupDone -> SetupScreen(access) { app.settings.update { it.copy(setupDone = true) } }
                    page == Page.SETTINGS -> SettingsScreen(app, access, onBack = { page = Page.HOME }, onOpen = { page = it })
                    page == Page.MEMORIES -> MemoriesScreen(app.memory, onBack = { page = Page.SETTINGS })
                    page == Page.CLOUD -> CloudScreen(app, onBack = { page = Page.SETTINGS })
                    page == Page.RECIPES -> RecipesScreen(app.recipes, onBack = { page = Page.SETTINGS })
                    page == Page.LOOK -> LookScreen(app, onBack = { page = Page.SETTINGS })
                    preferences.jarvis -> JarvisScreen(app, access, preferences, onSettings = { page = Page.SETTINGS })
                    else -> HomeScreen(app, access, onSettings = { page = Page.SETTINGS })
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    /** Opened with the assistant gesture or a headset button: listen straight away. */
    private fun handle(intent: Intent?) {
        if (intent?.action == Intent.ACTION_ASSIST || intent?.action == Intent.ACTION_VOICE_COMMAND) AssistantService.listen(this)
    }
}
