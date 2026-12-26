package io.github.crossbowcraft13.openvoice.update

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import androidx.core.content.IntentCompat
import io.github.crossbowcraft13.openvoice.OpenVoiceApp

/** Hears from Android how an install is going, and that a new version has taken over. */
class UpdateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as OpenVoiceApp
        when (intent.action) {
            // Android doesn't let the microphone start from here, so the user has to open the app.
            Intent.ACTION_MY_PACKAGE_REPLACED -> UpdateNotices.updated(app, app.settings.current.wakeWord)
            ACTION_RESULT -> when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
                PackageInstaller.STATUS_SUCCESS -> Unit
                PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                    app.updater.waitingForUser()
                    val question = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java) ?: return
                    question.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    if (app.isVisible.value) app.startActivity(question) else UpdateNotices.confirm(app, question)
                }
                PackageInstaller.STATUS_FAILURE_ABORTED -> app.updater.waitingForUser()
                else -> app.updater.installFailed(status, intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE))
            }
        }
    }

    companion object {
        const val ACTION_RESULT = "io.github.crossbowcraft13.openvoice.UPDATE_RESULT"
    }
}
