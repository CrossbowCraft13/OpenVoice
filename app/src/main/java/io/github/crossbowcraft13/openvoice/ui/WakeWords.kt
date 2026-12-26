package io.github.crossbowcraft13.openvoice.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.crossbowcraft13.openvoice.R
import io.github.crossbowcraft13.openvoice.assistant.AssistantService
import io.github.crossbowcraft13.openvoice.speech.WakePhrases

/** The list of wake phrases in settings, with adding, removing and trying them out. */
@Composable
fun WakeWords(phrases: List<String>, canTry: Boolean, onChange: ((List<String>) -> List<String>) -> Unit) {
    var adding by rememberSaveable { mutableStateOf(false) }
    var trying by rememberSaveable { mutableStateOf(false) }

    for (phrase in phrases) {
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("\u201c$phrase\u201d", Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
            // One always stays. The switch above turns listening off.
            if (phrases.size > 1) IconButton({ onChange { (it - phrase).ifEmpty { it } } }) {
                Icon(painterResource(R.drawable.ic_delete), "Remove $phrase")
            }
        }
    }
    Row(Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (phrases.size < WakePhrases.MAX_PHRASES) OutlinedButton({ adding = true }) { Text("Add your own") }
        if (canTry) TextButton({ trying = true }) { Text("Try it out") }
    }

    if (adding) AddDialog(phrases, onDismiss = { adding = false }) { new ->
        // Newest first, because the first one is the one the home screen suggests.
        onChange { if (WakePhrases.problem(new, it) == null) listOf(new) + it else it }
        adding = false
        trying = canTry
    }
    if (trying) TryDialog(phrases) { trying = false }
}

@Composable
private fun AddDialog(existing: List<String>, onDismiss: () -> Unit, onAdd: (String) -> Unit) {
    var text by rememberSaveable { mutableStateOf("") }
    var problem by rememberSaveable { mutableStateOf<String?>(null) }
    val add = {
        problem = WakePhrases.problem(text, existing)
        if (problem == null) onAdd(WakePhrases.tidy(text))
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add a wake word") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Two or three words work best, such as \u201cHey Jarvis\u201d. Single everyday words can wake it by accident.")
                OutlinedTextField(
                    text, { text = it; problem = null },
                    Modifier.fillMaxWidth(),
                    label = { Text("What you'll say") },
                    singleLine = true,
                    isError = problem != null,
                    supportingText = { Text(problem ?: "Spell unusual names the way they sound.") },
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { add() }),
                )
            }
        },
        confirmButton = { TextButton(add, enabled = text.isNotBlank()) { Text("Add") } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun TryDialog(phrases: List<String>, onDismiss: () -> Unit) {
    val heard by AssistantService.heard.collectAsStateWithLifecycle()
    // Only while on screen, so OpenVoice never stays deaf to commands in the background.
    LifecycleStartEffect(Unit) {
        AssistantService.tryingOut = true
        onStopOrDispose { AssistantService.tryingOut = false }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Try it out") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Say " + phrases.joinToString(" or ") { "\u201c$it\u201d" } + " a few times.")
                Text(
                    heard?.let { "Heard \u201c${it.phrase}\u201d" + if (it.times > 1) ", ${it.times} in total" else "" } ?: "Nothing heard yet",
                    Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    style = MaterialTheme.typography.titleMedium,
                    color = if (heard == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary,
                )
                Text(
                    "If it misses you, spell the word more like it sounds, or set how easily it wakes to More.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = { TextButton(onDismiss) { Text("Done") } },
    )
}
