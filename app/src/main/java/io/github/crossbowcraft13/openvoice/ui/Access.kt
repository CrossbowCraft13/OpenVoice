package io.github.crossbowcraft13.openvoice.ui

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import io.github.crossbowcraft13.openvoice.screen.ScreenControlService

/** What the user has allowed, and ways to ask for more. */
class Access(
    val microphone: Boolean,
    val notifications: Boolean,
    val callsAndMessages: Boolean,
    val screenControl: Boolean,
    val requestMicrophone: () -> Unit,
    val requestCallsAndMessages: () -> Unit,
    val openScreenControl: () -> Unit,
)

private val peoplePermissions = arrayOf(
    Manifest.permission.READ_CONTACTS, Manifest.permission.CALL_PHONE, Manifest.permission.SEND_SMS,
)

@Composable
fun rememberAccess(): Access {
    val context = LocalContext.current
    var checks by remember { mutableIntStateOf(0) }
    // Android stops showing the dialog after two refusals. Then only the app's settings page can help.
    var refused by rememberSaveable { mutableStateOf(emptyList<String>()) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { checks++ }

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { results ->
        val activity = context as? android.app.Activity
        refused = results.filter { (name, granted) ->
            !granted && activity?.shouldShowRequestPermissionRationale(name) == false
        }.keys.toList()
        checks++
    }

    fun ask(vararg names: String) {
        if (names.any { it in refused }) context.openAppPage() else launcher.launch(arrayOf(*names))
    }

    return remember(checks, refused) {
        Access(
            microphone = context.allows(Manifest.permission.RECORD_AUDIO),
            notifications = Build.VERSION.SDK_INT < 33 || context.allows(Manifest.permission.POST_NOTIFICATIONS),
            callsAndMessages = peoplePermissions.all { context.allows(it) },
            screenControl = context.isScreenControlOn(),
            requestMicrophone = {
                if (Build.VERSION.SDK_INT >= 33 && Manifest.permission.RECORD_AUDIO !in refused) {
                    ask(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS)
                } else ask(Manifest.permission.RECORD_AUDIO)
            },
            requestCallsAndMessages = { ask(*peoplePermissions) },
            openScreenControl = {
                context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            },
        )
    }
}

private fun Context.allows(permission: String) = checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

private fun Context.isScreenControlOn(): Boolean {
    if (ScreenControlService.instance != null) return true
    val mine = ComponentName(this, ScreenControlService::class.java)
    return Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
        .split(':').any { ComponentName.unflattenFromString(it) == mine }
}

fun Context.openAppPage() = startActivity(
    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
)
