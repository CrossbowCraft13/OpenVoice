package io.github.crossbowcraft13.openvoice.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.crossbowcraft13.openvoice.AgentControl
import io.github.crossbowcraft13.openvoice.OpenVoiceApp
import io.github.crossbowcraft13.openvoice.Preferences
import io.github.crossbowcraft13.openvoice.R
import io.github.crossbowcraft13.openvoice.agent.RecipeBook
import io.github.crossbowcraft13.openvoice.screen.HiddenDisplay
import io.github.crossbowcraft13.openvoice.screen.HiddenDisplay.State

/** The row in settings that leads to the cloud page. */
@Composable
fun CloudSummary(preferences: Preferences, onOpen: () -> Unit) = Row(
    Modifier.fillMaxWidth().padding(vertical = 8.dp),
    horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically,
) {
    val provider = preferences.cloudProvider
    Column(Modifier.weight(1f)) {
        Text("Cloud model", style = MaterialTheme.typography.titleMedium)
        Text(
            when {
                provider == null -> "Smarter answers, and needed for phone control. Works with Claude, GPT, Gemini and others."
                preferences.cloudModel == null -> "${provider.title} is connected. Pick a model to start."
                else -> "${preferences.cloudModel}, through ${provider.title}."
            },
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    FilledTonalButton(onOpen) { Text(if (provider == null) "Set up" else "Change") }
}

/** How much the agent may do, and what is still missing for it. */
@Composable
fun AgentSettings(app: OpenVoiceApp, preferences: Preferences, access: Access, onRecipes: () -> Unit) {
    val recipes by app.recipes.recipes.collectAsStateWithLifecycle()
    var confirming by remember { mutableStateOf(false) }
    fun choose(control: AgentControl) = app.settings.update { it.copy(agentControl = control) }

    Text(
        "Lets the cloud model see your screen and use your apps to get things done, such as \u201cfind the pizza place Ana sent me and show me the way\u201d.",
        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(vertical = 12.dp)) {
        AgentControl.entries.forEachIndexed { i, choice ->
            SegmentedButton(
                selected = choice == preferences.agentControl,
                onClick = { if (choice == AgentControl.FULL && preferences.agentControl != choice) confirming = true else choose(choice) },
                shape = SegmentedButtonDefaults.itemShape(i, AgentControl.entries.size),
            ) { Text(listOf("Off", "Ask first", "Full control")[i]) }
        }
    }
    Text(
        when (preferences.agentControl) {
            AgentControl.OFF -> "The model can answer and use simple phone functions, but not your screen."
            AgentControl.ASK -> "It checks with you before sending, buying, deleting and similar steps."
            AgentControl.FULL -> "It does everything your request needs without asking, including messages, calls and purchases."
        },
        style = MaterialTheme.typography.bodyMedium,
    )
    if (preferences.agentControl != AgentControl.OFF) {
        if (preferences.cloudModel == null) Text(
            "Set up a cloud model above first.", Modifier.padding(top = 8.dp),
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error,
        )
        if (!access.screenControl) ScreenControlRow(access)
    }
    if (preferences.agentControl != AgentControl.OFF) BackgroundApps(app)
    if (preferences.cloudModel != null) Row(
        Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text("Say what it's doing", style = MaterialTheme.typography.titleMedium)
            Text(
                "Speaks its main steps while it works.",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(preferences.speakSteps, { on -> app.settings.update { it.copy(speakSteps = on) } })
    }
    if (recipes.isNotEmpty()) OutlinedButton(onRecipes, Modifier.padding(top = 12.dp)) { Text("What it has learned (${recipes.size})") }

    if (confirming) AlertDialog(
        onDismissRequest = { confirming = false },
        title = { Text("Allow full control?") },
        text = {
            Text(
                "OpenVoice will tap, type, send and buy without asking you first. It can misunderstand you, and text in apps or " +
                    "messages could try to mislead it. You can stop it at any time with the Stop button at the top of the screen.",
            )
        },
        confirmButton = { TextButton({ choose(AgentControl.FULL); confirming = false }) { Text("Allow full control") } },
        dismissButton = { TextButton({ confirming = false }) { Text("Cancel") } },
    )
}

/** Whether apps can be used out of sight, and how to get there. */
@Composable
private fun BackgroundApps(app: OpenVoiceApp) {
    val state by app.hiddenDisplay.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    // Shizuku may have been installed or started in the meantime.
    LifecycleResumeEffect(Unit) {
        app.hiddenDisplay.refresh()
        onPauseOrDispose { }
    }
    fun open(intent: Intent?) {
        try {
            context.startActivity(intent ?: return)
        } catch (_: ActivityNotFoundException) {
            // No browser. The text names the app to look for.
        }
    }
    Row(
        Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text("Background apps", style = MaterialTheme.typography.titleMedium)
            Text(
                when (state) {
                    State.UNSUPPORTED -> "Needs Android 14. On this phone it opens the app on your screen, then brings you back to where you were."
                    State.MISSING -> "Android only allows this with the free Shizuku app. Without it, OpenVoice opens the app on your screen, then brings you back to where you were."
                    State.STOPPED -> "Start Shizuku to let OpenVoice use apps without showing them. It has to be started again after a restart of the phone."
                    State.NOT_ALLOWED -> "Shizuku is running. Allow OpenVoice to use it."
                    State.READY -> "On. OpenVoice uses apps out of sight and tells you what it found."
                },
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        when (state) {
            State.MISSING -> FilledTonalButton({ open(Intent(Intent.ACTION_VIEW, "https://shizuku.rikka.app/download/".toUri())) }) { Text("Get it") }
            State.STOPPED -> FilledTonalButton({ open(context.packageManager.getLaunchIntentForPackage(HiddenDisplay.SHIZUKU)) }) { Text("Open") }
            State.NOT_ALLOWED -> FilledTonalButton(app.hiddenDisplay::askPermission) { Text("Allow") }
            State.UNSUPPORTED, State.READY -> Unit
        }
    }
}

/** The recipes the agent wrote for itself. */
@Composable
fun RecipesScreen(book: RecipeBook, onBack: () -> Unit) {
    val recipes by book.recipes.collectAsStateWithLifecycle()
    var open by remember { mutableStateOf<String?>(null) }
    Page("What it has learned", onBack) {
        LazyColumn(Modifier.fillMaxSize().padding(horizontal = 24.dp)) {
            item {
                Text(
                    "Steps the agent wrote down after working something out. It reads them again when a task fits.",
                    Modifier.padding(vertical = 8.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            items(recipes, key = { it.name }) { recipe ->
                Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).clickable { open = recipe.name.takeIf { it != open } }) {
                        Text(recipe.name.replace('-', ' ').replaceFirstChar { it.uppercase() }, style = MaterialTheme.typography.titleMedium)
                        Text(recipe.about, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (open == recipe.name) Text(recipe.steps, Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodyMedium)
                    }
                    IconButton({ book.delete(recipe.name) }) { Icon(painterResource(R.drawable.ic_delete), "Delete ${recipe.name}") }
                }
                HorizontalDivider()
            }
        }
    }
}
