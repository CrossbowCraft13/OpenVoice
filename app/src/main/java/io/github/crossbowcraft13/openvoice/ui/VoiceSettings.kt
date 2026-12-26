package io.github.crossbowcraft13.openvoice.ui

import android.text.format.Formatter
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.crossbowcraft13.openvoice.OpenVoiceApp
import io.github.crossbowcraft13.openvoice.Preferences
import io.github.crossbowcraft13.openvoice.download.DownloadState
import io.github.crossbowcraft13.openvoice.speech.NaturalVoice
import io.github.crossbowcraft13.openvoice.speech.NaturalVoices
import io.github.crossbowcraft13.openvoice.speech.Tone
import kotlinx.coroutines.launch

/** Picks who speaks the replies and how. Every choice is spoken at once, so the user can compare. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun VoiceAndTone(app: OpenVoiceApp, preferences: Preferences) {
    val phoneVoices by app.speaker.phoneVoices.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var choosing by remember { mutableStateOf(false) }
    val choose = { change: (Preferences) -> Preferences ->
        app.settings.update(change)
        scope.launch { app.speaker.preview() }
        Unit
    }

    val natural = NaturalVoice.find(preferences.voice)
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button) { choosing = true }.padding(vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text("Voice", style = MaterialTheme.typography.bodyLarge)
            Text(
                natural?.let { "${it.title}. ${it.about}." } ?: phoneVoices.find { it.id == preferences.voice }?.title ?: USUAL_VOICE,
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text("Change", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
    }

    Text("Tone", Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodyLarge)
    FlowRow(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (tone in Tone.entries) {
            FilterChip(tone == preferences.tone, { choose { it.copy(tone = tone) } }, { Text(tone.title) })
        }
    }
    Text(
        preferences.tone.about, Modifier.padding(bottom = 8.dp),
        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )

    if (choosing) VoiceSheet(app, preferences.voice, onPick = { id -> choose { it.copy(voice = id) } }, onClose = { choosing = false })
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun VoiceSheet(app: OpenVoiceApp, selected: String?, onPick: (String?) -> Unit, onClose: () -> Unit) {
    val state by app.voices.state.collectAsStateWithLifecycle(DownloadState.Missing)
    val phoneVoices by app.speaker.phoneVoices.collectAsStateWithLifecycle()
    ModalBottomSheet(onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        LazyColumn(Modifier.padding(horizontal = 24.dp)) {
            item {
                NaturalHeader(app.voices, state) {
                    app.speaker.stop()
                    app.voices.delete()
                    app.speaker.unload()
                }
            }
            if (state == DownloadState.Ready) items(NaturalVoice.entries) { voice ->
                Choice(voice.title, voice.about, voice.name == selected) { onPick(voice.name) }
            }
            item { Text("On your phone", Modifier.padding(top = 20.dp, bottom = 4.dp), style = MaterialTheme.typography.titleMedium) }
            item { Choice(USUAL_VOICE, null, selected == null) { onPick(null) } }
            items(phoneVoices, key = { it.id }) { voice -> Choice(voice.title, null, voice.id == selected) { onPick(voice.id) } }
        }
    }
}

@Composable
private fun NaturalHeader(voices: NaturalVoices, state: DownloadState, onDelete: () -> Unit) = Column(Modifier.fillMaxWidth().padding(bottom = 4.dp)) {
    val size = Formatter.formatShortFileSize(LocalContext.current, NaturalVoices.PACK.bytes)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f)) {
            Text("Natural voices", style = MaterialTheme.typography.titleMedium)
            Text(
                if (state == DownloadState.Ready) "Tap one to hear it. They work offline."
                else "${NaturalVoice.entries.size} lifelike voices. One $size download, then they work offline.",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        when (state) {
            DownloadState.Missing, is DownloadState.Failed -> Button(voices::download) { Text("Get") }
            is DownloadState.Downloading -> TextButton(voices::cancel) { Text("Cancel") }
            DownloadState.Checking -> Text("Unpacking\u2026", style = MaterialTheme.typography.bodyMedium)
            DownloadState.Ready -> TextButton(onDelete) { Text("Delete") }
        }
    }
    if (state is DownloadState.Downloading) LinearProgressIndicator({ state.progress }, Modifier.fillMaxWidth().padding(top = 8.dp))
    if (state is DownloadState.Failed) Text(state.reason, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
    if (state != DownloadState.Ready) Text(
        "Supertonic 3 by Supertone, under the OpenRAIL-M license.", Modifier.padding(top = 4.dp),
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun Choice(title: String, about: String?, selected: Boolean, onPick: () -> Unit) = Row(
    Modifier.fillMaxWidth().selectable(selected, role = Role.RadioButton, onClick = onPick).padding(vertical = 10.dp),
    horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically,
) {
    RadioButton(selected, null)
    Column {
        Text(title, style = MaterialTheme.typography.bodyLarge)
        if (about != null) Text(about, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private const val USUAL_VOICE = "The phone's usual voice"
