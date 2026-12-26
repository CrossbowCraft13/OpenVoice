package io.github.crossbowcraft13.openvoice.ui

import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.crossbowcraft13.openvoice.AgentControl
import io.github.crossbowcraft13.openvoice.BuildConfig
import io.github.crossbowcraft13.openvoice.OpenVoiceApp
import io.github.crossbowcraft13.openvoice.R
import io.github.crossbowcraft13.openvoice.WakeSensitivity
import io.github.crossbowcraft13.openvoice.download.DownloadState
import io.github.crossbowcraft13.openvoice.llm.LanguageModels
import io.github.crossbowcraft13.openvoice.llm.ModelOffer
import io.github.crossbowcraft13.openvoice.memory.MemoryStore
import kotlinx.coroutines.launch

@Composable
fun SettingsScreen(app: OpenVoiceApp, access: Access, onBack: () -> Unit, onOpen: (Page) -> Unit) {
    val preferences by app.settings.flow.collectAsStateWithLifecycle()
    val memories by app.memory.memories.collectAsStateWithLifecycle()

    Page("Settings", onBack) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 24.dp)) {
            Heading("Look")
            LookSummary(preferences) { onOpen(Page.LOOK) }

            Heading("Listening")
            Toggle("Wake words", "Listens in the background until you say one. Uses some battery.", preferences.wakeWord) { on ->
                app.settings.update { it.copy(wakeWord = on) }
            }
            if (preferences.wakeWord) {
                WakeWords(preferences.wakePhrases, canTry = access.microphone) { change ->
                    app.settings.update { it.copy(wakePhrases = change(it.wakePhrases)) }
                }
                Text("How easily it wakes", Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodyLarge)
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                    WakeSensitivity.entries.forEachIndexed { i, choice ->
                        SegmentedButton(
                            selected = choice == preferences.sensitivity,
                            onClick = { app.settings.update { it.copy(sensitivity = choice) } },
                            shape = SegmentedButtonDefaults.itemShape(i, WakeSensitivity.entries.size),
                        ) { Text(listOf("Less", "Normal", "More")[i]) }
                    }
                }
            }

            Toggle(
                "Keep the conversation going",
                "After it replies, OpenVoice asks what else you need and listens again without a wake word. Say \u201cthat's all\u201d or stay quiet to finish. " +
                    "People talking nearby can be taken for you.",
                preferences.keepTalking,
            ) { on -> app.settings.update { it.copy(keepTalking = on) } }

            Heading("Replies")
            Toggle(
                "Speak replies",
                if (app.speaker.available) "Uses an offline voice on your phone."
                else "No offline English voice found. Get the natural voices below, or install one in Android's text to speech settings.",
                preferences.speakReplies,
            ) { on -> app.settings.update { it.copy(speakReplies = on) } }
            if (preferences.speakReplies) {
                VoiceAndTone(app, preferences)
                var rate by remember { mutableFloatStateOf(preferences.speechRate) }
                Text("Speaking speed", Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodyLarge)
                Slider(rate, { rate = it }, valueRange = 0.6f..1.8f, onValueChangeFinished = { app.settings.update { it.copy(speechRate = rate) } })
            }
            Toggle("Check before calling or texting", "Asks you to confirm who and what first.", preferences.confirmMessages) { on ->
                app.settings.update { it.copy(confirmMessages = on) }
            }

            Heading("Questions")
            CloudSummary(preferences) { onOpen(Page.CLOUD) }
            Text("On this phone", Modifier.padding(top = 16.dp), style = MaterialTheme.typography.titleMedium)
            Models(app.models, preferences.modelFile) { app.settings.update { it.copy(modelFile = null) } }

            Heading("Phone control")
            AgentSettings(app, preferences, access) { onOpen(Page.RECIPES) }

            Heading("Access")
            AccessRow("Microphone", "To hear you.", access.microphone, "Allow", access.requestMicrophone)
            AccessRow("Calls and messages", "Contacts, calls and texts.", access.callsAndMessages, "Allow", access.requestCallsAndMessages)
            ScreenControlRow(access)

            Heading("Updates")
            UpdateSettings(app, preferences.autoUpdate)

            Heading("Privacy")
            Text(
                if (preferences.cloudModel == null) "Speech, commands, memories and your chat stay on this phone. OpenVoice only goes online to look for updates and to download a language model or voices you choose."
                else "Your voice is turned into text on this phone. Questions and tasks go to ${preferences.cloudProvider?.title} as text, with what you said earlier in the chat and any notes it looks up for them" +
                    (if (preferences.agentControl == AgentControl.OFF) "." else " and what is on your screen while it works.") +
                    " Simple commands such as timers are done on this phone. OpenVoice also goes online to look for updates.",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedButton({ onOpen(Page.MEMORIES) }, Modifier.padding(vertical = 12.dp)) {
                Text(if (memories.isEmpty()) "What OpenVoice remembers" else "What OpenVoice remembers (${memories.size})")
            }
            Text(
                "Version ${BuildConfig.VERSION_NAME}", Modifier.padding(vertical = 24.dp),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun Models(models: LanguageModels, selected: String?, onTurnOff: () -> Unit) {
    val states by models.states.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var message by remember { mutableStateOf<String?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { file ->
        if (file != null) scope.launch {
            message = "Copying the model\u2026"
            message = models.import(file).fold({ "Your model is in use." }, { it.message ?: "That file could not be used." })
        }
    }
    Text(
        "Used when no cloud model is connected. It is downloaded once and then works offline. " +
            "Small models are quick but make mistakes, so check anything important.",
        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    for (offer in LanguageModels.OFFERS) {
        Model(offer, states[offer.fileName] ?: DownloadState.Missing, offer.fileName == selected, offer == models.recommended, models)
        HorizontalDivider()
    }
    Row(Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton({ picker.launch(arrayOf("*/*")) }) { Text("Use my own GGUF file") }
        if (selected != null) TextButton(onTurnOff) { Text("Turn off") }
    }
    (message ?: if (selected == LanguageModels.IMPORTED) "Your model is in use." else null)?.let {
        Text(it, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun Model(offer: ModelOffer, state: DownloadState, inUse: Boolean, recommended: Boolean, models: LanguageModels) {
    val size = Formatter.formatShortFileSize(LocalContext.current, offer.bytes)
    Column(Modifier.fillMaxWidth().padding(vertical = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f)) {
                Text(offer.title, style = MaterialTheme.typography.titleMedium)
                if (recommended) Text("Best fit for this phone", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                Text("${offer.about} $size.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            when (state) {
                DownloadState.Missing, is DownloadState.Failed -> Button({ models.download(offer) }) { Text("Get") }
                is DownloadState.Downloading -> TextButton({ models.cancel(offer) }) { Text("Cancel") }
                DownloadState.Checking -> Text("Checking\u2026", style = MaterialTheme.typography.bodyMedium)
                DownloadState.Ready -> {
                    if (inUse) Text("In use", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                    else TextButton({ models.use(offer) }) { Text("Use") }
                    IconButton({ models.delete(offer) }) { Icon(painterResource(R.drawable.ic_delete), "Delete ${offer.title}") }
                }
            }
        }
        if (state is DownloadState.Downloading) LinearProgressIndicator({ state.progress }, Modifier.fillMaxWidth().padding(top = 8.dp))
        if (state is DownloadState.Failed) Text(state.reason, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
fun MemoriesScreen(memory: MemoryStore, onBack: () -> Unit) {
    val memories by memory.memories.collectAsStateWithLifecycle()
    var confirming by remember { mutableStateOf(false) }
    Page("What OpenVoice remembers", onBack) {
        LazyColumn(Modifier.fillMaxSize().padding(horizontal = 24.dp)) {
            item {
                Text(
                    if (memories.isEmpty()) "Nothing yet. Say \u201cRemember that\u2026\u201d and it will show up here."
                    else "Saved encrypted, on this phone only.",
                    Modifier.padding(vertical = 8.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            items(memories.reversed(), key = { it.id }) { item ->
                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(item.text.replaceFirstChar { it.uppercase() }, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                    IconButton({ memory.delete(item.id) }) { Icon(painterResource(R.drawable.ic_delete), "Forget this") }
                }
                HorizontalDivider()
            }
            if (memories.isNotEmpty()) item { OutlinedButton({ confirming = true }, Modifier.padding(vertical = 16.dp)) { Text("Forget everything") } }
        }
    }
    if (confirming) AlertDialog(
        onDismissRequest = { confirming = false },
        title = { Text("Forget everything?") },
        text = { Text("This deletes all ${memories.size} saved memories. It can't be undone.") },
        confirmButton = { TextButton({ memory.clear(); confirming = false }) { Text("Forget everything") } },
        dismissButton = { TextButton({ confirming = false }) { Text("Keep") } },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun Page(title: String, onBack: () -> Unit, content: @Composable () -> Unit) = Scaffold(
    topBar = {
        TopAppBar(
            title = { Text(title) },
            navigationIcon = { IconButton(onBack) { Icon(painterResource(R.drawable.ic_back), "Back") } },
            colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent, scrolledContainerColor = Color.Transparent),
        )
    },
    containerColor = Color.Transparent,
    contentColor = MaterialTheme.colorScheme.onBackground,
) { padding -> Column(Modifier.padding(padding)) { content() } }

@Composable
internal fun Heading(text: String) = Text(
    text, Modifier.padding(top = 28.dp, bottom = 8.dp), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary,
)

@Composable
internal fun Toggle(title: String, about: String, on: Boolean, onChange: (Boolean) -> Unit) = Row(
    Modifier.fillMaxWidth().toggleable(on, role = Role.Switch, onValueChange = onChange).padding(vertical = 10.dp),
    horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically,
) {
    Column(Modifier.weight(1f)) {
        Text(title, style = MaterialTheme.typography.bodyLarge)
        Text(about, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Switch(on, null)
}
