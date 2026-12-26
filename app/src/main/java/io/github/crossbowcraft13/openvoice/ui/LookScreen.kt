package io.github.crossbowcraft13.openvoice.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.crossbowcraft13.openvoice.AppTheme
import io.github.crossbowcraft13.openvoice.OpenVoiceApp
import io.github.crossbowcraft13.openvoice.Preferences
import io.github.crossbowcraft13.openvoice.R

/** The row in settings that leads to the look page. */
@Composable
fun LookSummary(preferences: Preferences, onOpen: () -> Unit) = Row(
    Modifier.fillMaxWidth().padding(vertical = 8.dp),
    horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically,
) {
    Column(Modifier.weight(1f)) {
        Text("Dashboard and theme", style = MaterialTheme.typography.titleMedium)
        Text(
            listOfNotNull(if (preferences.jarvis) "JARVIS" else "Chat", preferences.theme.title, "Liquid glass".takeIf { preferences.glass }).joinToString(", "),
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    FilledTonalButton(onOpen) { Text("Customize") }
}

@Composable
fun LookScreen(app: OpenVoiceApp, onBack: () -> Unit) {
    val preferences by app.settings.flow.collectAsStateWithLifecycle()
    Page("Look", onBack) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 24.dp)) {
            Toggle(
                "JARVIS dashboard", "Replaces the chat with one fluid assistant that moves with its voice, and shows what it is doing.", preferences.jarvis,
            ) { on -> app.settings.update { it.copy(jarvis = on) } }
            Toggle("Liquid glass", "Makes bubbles, buttons and panels transparent, so the background shows through.", preferences.glass) { on ->
                app.settings.update { it.copy(glass = on) }
            }
            Heading("Theme")
            Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                for (pair in AppTheme.entries.chunked(2)) Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    for (theme in pair) ThemeCard(theme, theme == preferences.theme, Modifier.weight(1f)) {
                        app.settings.update { it.copy(chosenTheme = theme) }
                    }
                }
            }
        }
    }
}

@Composable
private fun ThemeCard(theme: AppTheme, selected: Boolean, modifier: Modifier, onPick: () -> Unit) {
    val palette = remember(theme) { paletteOf(theme) }
    val shape = RoundedCornerShape(18.dp)
    Box(
        modifier.aspectRatio(1.25f).clip(shape).selectable(selected, role = Role.RadioButton, onClick = onPick)
            .border(if (selected) 2.dp else 1.dp, if (selected) palette.accent else Color.White.copy(alpha = 0.14f), shape),
    ) {
        Spacer(Modifier.fillMaxSize().themeBackground(palette))
        Spacer(
            Modifier.align(Alignment.Center).size(46.dp).drawBehind {
                drawCircle(Brush.radialGradient(0f to palette.core, 0.18f to palette.glow, 0.7f to palette.deep.copy(alpha = 0.7f), 1f to Color.Transparent))
            },
        )
        Text(theme.title, Modifier.align(Alignment.BottomStart).padding(12.dp), style = MaterialTheme.typography.titleSmall, color = palette.text)
        if (selected) Icon(
            painterResource(R.drawable.ic_check), null, tint = palette.accent,
            modifier = Modifier.align(Alignment.TopEnd).padding(10.dp).size(20.dp).clip(CircleShape),
        )
    }
}
