package io.github.crossbowcraft13.openvoice.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.crossbowcraft13.openvoice.R

@Composable
fun SetupScreen(access: Access, onDone: () -> Unit) {
    Surface(Modifier.fillMaxSize(), color = Color.Transparent, contentColor = MaterialTheme.colorScheme.onSurface) {
        Column(Modifier.safeDrawingPadding().padding(horizontal = 24.dp)) {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                Spacer(Modifier.height(40.dp))
                Text("OpenVoice", style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.height(8.dp))
                Text(
                    "A voice assistant that works without the internet. What you say is understood on this phone. Nothing is sent anywhere unless you connect a cloud model later.",
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(32.dp))
                AccessRow("Microphone", "To hear you. OpenVoice can't work without it.", access.microphone, "Allow", access.requestMicrophone)
                AccessRow(
                    "Calls and messages", "To find people in your contacts, call them and text them.",
                    access.callsAndMessages, "Allow", access.requestCallsAndMessages,
                )
                ScreenControlRow(access)
                Text(
                    "Only the microphone is required. You can allow the others later in settings.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 16.dp, bottom = 24.dp),
                )
            }
            Button(onDone, enabled = access.microphone, modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp).heightIn(min = 56.dp)) {
                Text("Start using OpenVoice", style = MaterialTheme.typography.titleMedium)
            }
        }
    }
}

@Composable
fun AccessRow(title: String, about: String, allowed: Boolean, action: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(about, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (allowed) {
            Icon(painterResource(R.drawable.ic_check), "Allowed", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(end = 16.dp))
        } else FilledTonalButton(onClick) { Text(action) }
    }
}

@Composable
fun ScreenControlRow(access: Access) {
    val context = LocalContext.current
    AccessRow(
        "Screen control", "To tap, type, scroll and read the screen, and to open apps while you're using something else.",
        access.screenControl, "Turn on", access.openScreenControl,
    )
    if (!access.screenControl && android.os.Build.VERSION.SDK_INT >= 33) {
        Text(
            "If Android says this setting is restricted, open the app info, tap the three dots and choose \u201cAllow restricted settings\u201d.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        TextButton({ context.openAppPage() }) { Text("Open app info") }
    }
}
