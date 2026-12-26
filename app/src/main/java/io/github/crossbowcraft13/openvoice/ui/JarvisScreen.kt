package io.github.crossbowcraft13.openvoice.ui

import android.text.format.DateFormat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.crossbowcraft13.openvoice.OpenVoiceApp
import io.github.crossbowcraft13.openvoice.Preferences
import io.github.crossbowcraft13.openvoice.R
import io.github.crossbowcraft13.openvoice.assistant.ActivityLog
import io.github.crossbowcraft13.openvoice.assistant.AssistantService
import io.github.crossbowcraft13.openvoice.assistant.Phase
import kotlinx.coroutines.delay
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

private const val RECENT_MS = 30 * 60_000L

private val stages = listOf(
    "Ready" to setOf(Phase.OFF, Phase.WAITING), "Listening" to setOf(Phase.LISTENING),
    "Thinking" to setOf(Phase.THINKING), "Speaking" to setOf(Phase.SPEAKING),
)

/** The home screen without a chat: one fluid assistant that moves with its voice, and what it is doing. */
@Composable
fun JarvisScreen(app: OpenVoiceApp, access: Access, preferences: Preferences, onSettings: () -> Unit) {
    val phase by app.assistant.phase.collectAsStateWithLifecycle()
    val log by app.activityLog.entries.collectAsStateWithLifecycle()
    var typing by rememberSaveable { mutableStateOf(false) }

    BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 16.dp)) {
        // With the keyboard open or on a very small phone, the assistant matters more than the numbers.
        val roomy = maxHeight > 560.dp
        if (maxWidth > maxHeight && maxWidth > 600.dp) {
            Row(Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Column(Modifier.weight(1.4f).fillMaxHeight()) {
                    Assistant(app, access, phase, Modifier.weight(1f))
                    Stages(phase)
                }
                Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Header({ typing = !typing }, onSettings)
                    UpdateBanner(app.updater)
                    if (roomy) Readings(app, preferences)
                    Caption(app, access, preferences, phase, Modifier.weight(1f))
                    Decisions(app)
                    if (typing) TypeBox { app.assistant.submit(it) }
                    else if (roomy) Log(log, Modifier.weight(1f))
                }
            }
        } else Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Header({ typing = !typing }, onSettings)
            UpdateBanner(app.updater)
            if (roomy) Readings(app, preferences)
            Assistant(app, access, phase, Modifier.weight(1f))
            Stages(phase)
            Caption(app, access, preferences, phase, Modifier.heightIn(max = if (roomy) 132.dp else 84.dp))
            Decisions(app)
            if (roomy && log.isNotEmpty()) Log(log, Modifier.heightIn(max = 148.dp))
            if (typing) TypeBox { app.assistant.submit(it) } else Spacer(Modifier.padding(bottom = 6.dp))
        }
    }
}

@Composable
private fun Header(onType: () -> Unit, onSettings: () -> Unit) = Row(
    Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically,
) {
    Column(Modifier.weight(1f)) {
        Label("OpenVoice", MaterialTheme.colorScheme.secondary)
        Text("JARVIS", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold, letterSpacing = 6.sp)
    }
    IconButton(onType) { Icon(painterResource(R.drawable.ic_keyboard), "Type instead") }
    IconButton(onSettings) { Icon(painterResource(R.drawable.ic_settings), "Settings") }
}

/** Real numbers only: the time, the battery, and what answers questions. */
@Composable
private fun Readings(app: OpenVoiceApp, preferences: Preferences) {
    val context = LocalContext.current
    val now by produceState(LocalDateTime.now()) {
        while (true) {
            value = LocalDateTime.now()
            delay(5_000)
        }
    }
    val (percent, charging) = remember(now) { app.phone.battery() }
    val clock = DateTimeFormatter.ofPattern(if (DateFormat.is24HourFormat(context)) "HH:mm" else "h:mm a")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Reading("Time", now.format(clock), now.format(DateTimeFormatter.ofPattern("EEE, MMM d")), Modifier.weight(1f))
        Reading("Battery", if (percent in 0..100) "$percent%" else "Unknown", if (charging) "Charging" else "On battery", Modifier.weight(1f))
        when {
            preferences.cloudModel != null -> Reading("Model", "Cloud", preferences.cloudModel.substringAfterLast('/'), Modifier.weight(1f))
            preferences.modelFile != null -> Reading("Model", "On phone", "Works offline", Modifier.weight(1f))
            else -> Reading("Model", "None", "Commands only", Modifier.weight(1f))
        }
    }
}

@Composable
private fun Reading(name: String, value: String, about: String, modifier: Modifier) = Panel(modifier) {
    Label(name)
    Text(value, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.secondary, maxLines = 1)
    Text(
        about, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1, overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun Assistant(app: OpenVoiceApp, access: Access, phase: Phase, modifier: Modifier) {
    val context = LocalContext.current
    val palette = LocalPalette.current
    var failed by remember { mutableStateOf(false) }
    Box(
        modifier.fillMaxWidth().testTag("microphone")
            .clickable(interactionSource = null, indication = null, role = Role.Button) {
                if (access.microphone) AssistantService.listen(context) else access.requestMicrophone()
            }
            .semantics {
                contentDescription = when (phase) {
                    Phase.OFF, Phase.WAITING -> "Speak"
                    Phase.LISTENING -> "Stop listening"
                    Phase.THINKING, Phase.SPEAKING -> "Interrupt and speak"
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        if (failed) PlainOrb(palette, phase) else key(palette) {
            AndroidView(
                factory = { OrbView(it, palette) { failed = true } },
                modifier = Modifier.fillMaxSize(),
                update = { view ->
                    view.phase = phase
                    view.loudness = if (phase == Phase.LISTENING) { { AssistantService.level.value } } else { { app.speaker.level() } }
                },
            )
        }
    }
}

/** For the rare phone without OpenGL ES 3. */
@Composable
private fun PlainOrb(palette: Palette, phase: Phase) {
    val level by AssistantService.level.collectAsStateWithLifecycle()
    val size by animateFloatAsState(if (phase == Phase.LISTENING) 0.7f + 0.3f * level else if (phase == Phase.SPEAKING) 0.85f else 0.7f, label = "orb")
    Spacer(
        Modifier.fillMaxSize().drawBehind {
            val radius = this.size.minDimension / 2 * size
            drawCircle(
                Brush.radialGradient(0f to palette.core, 0.12f to palette.glow, 0.75f to palette.deep, 1f to Color.Transparent, radius = radius), radius,
            )
        },
    )
}

/** Which of its four states the assistant is in. */
@Composable
private fun Stages(phase: Phase) = Row(
    Modifier.fillMaxWidth().clearAndSetSemantics { }, horizontalArrangement = Arrangement.spacedBy(6.dp),
) {
    val shape = RoundedCornerShape(6.dp)
    for ((name, phases) in stages) {
        val on = phase in phases
        Box(
            Modifier.weight(1f).glass(
                shape, solid = if (on) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer,
                tint = if (on) MaterialTheme.colorScheme.primary else Color.White,
            ).padding(vertical = 7.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                name, style = MaterialTheme.typography.labelMedium, maxLines = 1,
                color = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** What was heard and what is being answered. Only the latest exchange, never the whole chat. */
@Composable
private fun Caption(app: OpenVoiceApp, access: Access, preferences: Preferences, phase: Phase, modifier: Modifier) {
    val all by app.assistant.lines.collectAsStateWithLifecycle()
    // The chat is kept forever, but an exchange from yesterday is no longer the latest news.
    val lines = if (all.isNotEmpty() && System.currentTimeMillis() - all.last().at < RECENT_MS) all else emptyList()
    val problem by AssistantService.problem.collectAsStateWithLifecycle()
    val heard = lines.lastOrNull { it.fromUser }
    val reply = lines.lastOrNull()?.takeIf { !it.fromUser }?.text.orEmpty()
    val scroll = rememberScrollState()
    LaunchedEffect(heard?.id) { scroll.scrollTo(0) }
    Column(
        modifier.fillMaxWidth().verticalScroll(scroll).padding(horizontal = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (heard != null && phase != Phase.LISTENING) Text(
            "\u201c${heard.text}\u201d", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis,
        )
        Text(
            when {
                !access.microphone -> "Tap the assistant to allow the microphone"
                phase == Phase.LISTENING -> "Listening\u2026"
                reply.isNotEmpty() -> reply
                phase == Phase.THINKING -> "Working on it\u2026"
                problem != null -> problem!!
                phase == Phase.WAITING -> "Say \u201c${preferences.wakePhrases.first()}\u201d or tap the assistant"
                else -> "Tap the assistant to speak"
            },
            Modifier.testTag("status").semantics { liveRegion = LiveRegionMode.Polite },
            style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center,
        )
    }
}

/** Every step the agent takes, newest at the bottom. */
@Composable
private fun Log(entries: List<ActivityLog.Entry>, modifier: Modifier) = Panel(modifier.fillMaxWidth()) {
    val list = rememberLazyListState()
    LaunchedEffect(entries.lastOrNull()?.id) { if (entries.isNotEmpty()) list.animateScrollToItem(entries.lastIndex) }
    Label("Activity")
    LazyColumn(Modifier.padding(top = 4.dp), list, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        items(entries, key = { it.id }) { entry ->
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    entry.time.format(DateTimeFormatter.ofPattern("HH:mm:ss")), style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    entry.text, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    color = if (entry.fromUser) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.secondary,
                )
            }
        }
    }
}

@Composable
private fun Label(text: String, color: Color = MaterialTheme.colorScheme.onSurfaceVariant) =
    Text(text.uppercase(), style = MaterialTheme.typography.labelSmall, letterSpacing = 1.6.sp, color = color, maxLines = 1)

/** A dark plate with a thin outline and two lit corners. */
@Composable
private fun Panel(modifier: Modifier, content: @Composable ColumnScope.() -> Unit) {
    val lit = MaterialTheme.colorScheme.primary
    val glassy = LocalGlass.current != null
    val shape = RoundedCornerShape(if (glassy) 16.dp else 3.dp)
    Column(
        modifier.glass(shape, solid = MaterialTheme.colorScheme.surface.copy(alpha = 0.62f)).drawBehind {
            if (glassy) return@drawBehind
            drawRect(lit.copy(alpha = 0.22f), style = Stroke(1.dp.toPx()))
            val arm = 10.dp.toPx()
            val wide = 2.dp.toPx()
            fun corner(at: Offset, side: Float) {
                drawLine(lit, at, at + Offset(arm * side, 0f), wide, StrokeCap.Square)
                drawLine(lit, at, at + Offset(0f, arm * side), wide, StrokeCap.Square)
            }
            corner(Offset.Zero, 1f)
            corner(Offset(size.width, size.height), -1f)
        }.padding(horizontal = 12.dp, vertical = 8.dp),
        content = content,
    )
}
