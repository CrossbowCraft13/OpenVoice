package io.github.crossbowcraft13.openvoice.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.crossbowcraft13.openvoice.OpenVoiceApp
import io.github.crossbowcraft13.openvoice.R
import io.github.crossbowcraft13.openvoice.assistant.Assistant
import io.github.crossbowcraft13.openvoice.assistant.AssistantService
import io.github.crossbowcraft13.openvoice.assistant.Phase
import io.github.crossbowcraft13.openvoice.chat.ChatLog
import io.github.crossbowcraft13.openvoice.chat.ChatMemory
import io.github.crossbowcraft13.openvoice.chat.Line
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

private val examples = listOf(
    "What time is it?", "Set a timer for 5 minutes", "Turn on the flashlight", "Open the camera",
    "Remember that I parked on level 3", "What can you do?",
)

@Composable
fun HomeScreen(app: OpenVoiceApp, access: Access, onSettings: () -> Unit) {
    val lines by app.assistant.lines.collectAsStateWithLifecycle()
    val phase by app.assistant.phase.collectAsStateWithLifecycle()
    val problem by AssistantService.problem.collectAsStateWithLifecycle()
    val preferences by app.settings.flow.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var clearing by remember { mutableStateOf(false) }

    Surface(Modifier.fillMaxSize(), color = Color.Transparent, contentColor = MaterialTheme.colorScheme.onSurface) {
        Column(Modifier.safeDrawingPadding()) {
            Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 8.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "OpenVoice", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary,
                )
                if (lines.isNotEmpty()) TextButton({ clearing = true }) { Text("Clear") }
                IconButton(onSettings) { Icon(painterResource(R.drawable.ic_settings), "Settings") }
            }
            UpdateBanner(app.updater)
            if (lines.isEmpty()) Examples(Modifier.weight(1f)) { app.assistant.submit(it) }
            else Conversation(lines, app.chat.log, Modifier.weight(1f))

            Decisions(app)
            MicrophoneButton(phase, Modifier.align(Alignment.CenterHorizontally)) {
                if (access.microphone) AssistantService.listen(context) else access.requestMicrophone()
            }
            Text(
                when {
                    !access.microphone -> "Tap to allow the microphone"
                    problem != null -> problem!!
                    phase == Phase.OFF -> "Tap to speak"
                    phase == Phase.WAITING -> "Say \u201c${preferences.wakePhrases.first()}\u201d or tap to speak"
                    phase == Phase.LISTENING -> "Listening\u2026"
                    phase == Phase.THINKING -> "Working on it\u2026"
                    else -> "Tap to interrupt"
                },
                Modifier.align(Alignment.CenterHorizontally).padding(horizontal = 24.dp).testTag("status")
                    .semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TypeBox { app.assistant.submit(it) }
        }
    }
    if (clearing) AlertDialog(
        onDismissRequest = { clearing = false },
        title = { Text("Delete the whole chat?") },
        text = { Text("OpenVoice forgets everything you two talked about. Things you asked it to remember stay. This can't be undone.") },
        confirmButton = { TextButton({ app.assistant.clearConversation(); clearing = false }) { Text("Delete") } },
        dismissButton = { TextButton({ clearing = false }) { Text("Keep") } },
    )
}

/** Buttons for whatever OpenVoice is asking, and Stop while the agent works. */
@Composable
internal fun Decisions(app: OpenVoiceApp) {
    val question by app.assistant.question.collectAsStateWithLifecycle()
    val work by app.assistant.work.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        if (question is Assistant.Question.SendThis || question is Assistant.Question.CallThem) {
            YesOrNo("Cancel", if (question is Assistant.Question.CallThem) "Call" else "Send") { yes ->
                app.speaker.stop()
                app.assistant.submit(if (yes) "Yes" else "No")
            }
        }
        if (work?.question != null) YesOrNo("No", "Yes") { app.assistant.answerApproval(it) }
        if (work != null) TextButton({ app.assistant.stopWork() }) { Text("Stop") }
    }
}

@Composable
private fun YesOrNo(no: String, yes: String, onAnswer: (Boolean) -> Unit) =
    Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedButton({ onAnswer(false) }, Modifier.weight(1f)) { Text(no) }
        Button({ onAnswer(true) }, Modifier.weight(1f)) { Text(yes) }
    }

@Composable
private fun Examples(modifier: Modifier, onPick: (String) -> Unit) {
    LazyColumn(modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalArrangement = Arrangement.Center) {
        item {
            Text("Try saying", Modifier.padding(horizontal = 8.dp, vertical = 8.dp), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        items(examples) { example ->
            Text(
                example,
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button) { onPick(example) }
                    .heightIn(min = 48.dp).padding(horizontal = 8.dp, vertical = 10.dp),
                style = MaterialTheme.typography.titleLarge,
            )
        }
    }
}

@Composable
private fun Conversation(lines: List<Line>, log: ChatLog, modifier: Modifier) {
    val list = rememberLazyListState()
    // Older lines are read from storage when the user gets to the top.
    LaunchedEffect(lines.first().id) {
        snapshotFlow { list.firstVisibleItemIndex == 0 && list.canScrollForward }.first { it }
        withContext(Dispatchers.IO) { log.loadOlder() }
    }
    LaunchedEffect(lines.last().id, lines.last().text) { list.scrollToItem(lines.lastIndex, Int.MAX_VALUE / 2) }
    LazyColumn(modifier.fillMaxWidth().padding(horizontal = 16.dp), list, verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.Bottom)) {
        itemsIndexed(lines, key = { _, line -> line.id }) { i, line ->
            val day = ChatMemory.date(line.at)
            if (i == 0 || ChatMemory.date(lines[i - 1].at) != day) Text(
                if (day == LocalDate.now()) "Today" else day.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.LONG)),
                Modifier.fillMaxWidth().padding(vertical = 8.dp), textAlign = TextAlign.Center,
                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Box(Modifier.fillMaxWidth(), contentAlignment = if (line.fromUser) Alignment.CenterEnd else Alignment.CenterStart) {
                val solid = if (line.fromUser) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh
                val tint = if (line.fromUser) MaterialTheme.colorScheme.primary else Color.White
                Text(
                    line.text.ifEmpty { "\u2026" },
                    Modifier.widthIn(max = 320.dp).glass(RoundedCornerShape(18.dp), solid, tint).padding(horizontal = 16.dp, vertical = 10.dp),
                    style = MaterialTheme.typography.bodyLarge,
                )
            }
        }
    }
}

@Composable
private fun MicrophoneButton(phase: Phase, modifier: Modifier, onClick: () -> Unit) {
    val level by AssistantService.level.collectAsStateWithLifecycle()
    val pulse by animateFloatAsState(if (phase == Phase.LISTENING) 1f + level * 0.45f else 1f, label = "pulse")
    val active = phase == Phase.LISTENING || phase == Phase.THINKING || phase == Phase.SPEAKING
    Box(modifier.padding(vertical = 20.dp).size(88.dp), contentAlignment = Alignment.Center) {
        Box(
            Modifier.fillMaxSize().graphicsLayer { scaleX = pulse; scaleY = pulse }
                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.25f), CircleShape),
        )
        val color = MaterialTheme.colorScheme.primary
        val glassy = LocalGlass.current != null
        Surface(
            onClick, Modifier.size(76.dp).glass(CircleShape, solid = color, tint = color).testTag("microphone"),
            shape = CircleShape, color = Color.Transparent, contentColor = if (glassy) color else MaterialTheme.colorScheme.onPrimary,
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    painterResource(if (active) R.drawable.ic_stop else R.drawable.ic_mic),
                    if (phase == Phase.LISTENING) "Stop listening" else if (active) "Interrupt and speak" else "Speak",
                    Modifier.size(34.dp),
                )
            }
        }
    }
}

@Composable
internal fun TypeBox(onSend: (String) -> Unit) {
    var text by rememberSaveable { mutableStateOf("") }
    fun send() {
        if (text.isBlank()) return
        onSend(text.trim())
        text = ""
    }
    val shape = RoundedCornerShape(28.dp)
    OutlinedTextField(
        text, { text = it },
        Modifier.fillMaxWidth().padding(16.dp).glass(shape, solid = Color.Transparent).testTag("type"),
        placeholder = { Text("Or type here") },
        trailingIcon = { IconButton(::send, enabled = text.isNotBlank()) { Icon(painterResource(R.drawable.ic_send), "Send") } },
        shape = shape,
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Send),
        keyboardActions = KeyboardActions(onSend = { send() }),
        singleLine = true,
    )
}
