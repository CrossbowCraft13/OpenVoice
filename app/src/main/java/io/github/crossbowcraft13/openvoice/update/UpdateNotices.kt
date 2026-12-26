package io.github.crossbowcraft13.openvoice.update

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import io.github.crossbowcraft13.openvoice.BuildConfig
import io.github.crossbowcraft13.openvoice.R
import io.github.crossbowcraft13.openvoice.ui.MainActivity

/** The one notification about updates. A newer one replaces it. */
object UpdateNotices {
    private const val CHANNEL = "updates"
    private const val NOTIFICATION = 2

    fun available(context: Context, release: Release) =
        show(context, context.getString(R.string.update_available, release.version), context.getString(R.string.update_available_more), openApp(context))

    fun confirm(context: Context, question: Intent) =
        show(context, context.getString(R.string.update_confirm), context.getString(R.string.update_confirm_more), question)

    fun updated(context: Context, wakeWord: Boolean) = show(
        context, context.getString(R.string.update_done, BuildConfig.VERSION_NAME),
        context.getString(if (wakeWord) R.string.update_done_listen else R.string.update_done_open), openApp(context),
    )

    fun clear(context: Context) = context.getSystemService(NotificationManager::class.java).cancel(NOTIFICATION)

    private fun openApp(context: Context) = Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    private fun show(context: Context, title: String, text: String, opens: Intent) {
        val manager = context.getSystemService(NotificationManager::class.java)
        // Low, because updates are installed while the phone is left alone, often at night.
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, context.getString(R.string.channel_updates), NotificationManager.IMPORTANCE_LOW),
        )
        val tap = PendingIntent.getActivity(context, 3, opens, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_CANCEL_CURRENT)
        manager.notify(
            NOTIFICATION,
            NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_mic)
                .setContentTitle(title)
                .setContentText(text)
                .setContentIntent(tap)
                .setAutoCancel(true)
                .build(),
        )
    }
}
