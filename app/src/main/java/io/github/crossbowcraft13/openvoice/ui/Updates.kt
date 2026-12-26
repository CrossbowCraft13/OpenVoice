package io.github.crossbowcraft13.openvoice.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.crossbowcraft13.openvoice.BuildConfig
import io.github.crossbowcraft13.openvoice.OpenVoiceApp
import io.github.crossbowcraft13.openvoice.update.UpdateState
import io.github.crossbowcraft13.openvoice.update.Updater

/** Shown on the home screen while there is a newer version. */
@Composable
fun UpdateBanner(updater: Updater) {
    val state by updater.states.collectAsStateWithLifecycle()
    if (state is UpdateState.None || state is UpdateState.Checking) return
    Surface(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) { UpdateStatus(updater, state, Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) }
}

@Composable
fun UpdateSettings(app: OpenVoiceApp, automatic: Boolean) {
    val state by app.updater.states.collectAsStateWithLifecycle()
    var allowed by remember { mutableStateOf(app.updater.allowedToInstall) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { allowed = app.updater.allowedToInstall }
    val allow = rememberAllowInstalls(app.updater) {}

    Toggle("Update automatically", "Checks twice a day and downloads over Wi-Fi.", automatic) { on ->
        app.settings.update { it.copy(autoUpdate = on) }
    }
    AccessRow(
        "Install updates",
        if (Build.VERSION.SDK_INT >= 31) "Lets new versions install by themselves while you're not using the phone."
        else "Android asks you to confirm each new version.",
        allowed, "Allow", allow,
    )
    UpdateStatus(app.updater, state, Modifier.padding(vertical = 10.dp))
}

@Composable
private fun UpdateStatus(updater: Updater, state: UpdateState, modifier: Modifier) {
    val allowThenUpdate = rememberAllowInstalls(updater, updater::update)
    Column(modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                when (state) {
                    is UpdateState.None -> if (state.checked) "You have the newest version." else "Version ${BuildConfig.VERSION_NAME}"
                    UpdateState.Checking -> "Checking\u2026"
                    is UpdateState.Available, is UpdateState.Ready -> "A new version is available"
                    is UpdateState.Downloading -> "Downloading the new version\u2026"
                    is UpdateState.Installing -> "Installing. OpenVoice will close for a moment."
                    is UpdateState.Failed -> state.reason
                },
                Modifier.weight(1f).padding(end = 12.dp), style = MaterialTheme.typography.bodyLarge,
            )
            when (state) {
                is UpdateState.None -> OutlinedButton(updater::checkNow) { Text("Check now") }
                is UpdateState.Failed -> OutlinedButton({ updater.tryAgain() }) { Text("Try again") }
                is UpdateState.Available -> Button(allowThenUpdate) { Text("Get ${state.release.version}") }
                is UpdateState.Ready -> Button(allowThenUpdate) { Text("Install ${state.release.version}") }
                else -> Unit
            }
        }
        if (state is UpdateState.Downloading) LinearProgressIndicator({ state.progress }, Modifier.fillMaxWidth().padding(top = 8.dp))
    }
}

/** Runs [then] once OpenVoice may install apps, sending the user to Android's switch for it first if needed. */
@Composable
private fun rememberAllowInstalls(updater: Updater, then: () -> Unit): () -> Unit {
    val page = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (updater.allowedToInstall) then()
    }
    val context = LocalContext.current
    return { if (updater.allowedToInstall) then() else page.launch(installPermissionPage(context)) }
}

private fun installPermissionPage(context: Context) =
    Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.fromParts("package", context.packageName, null))
