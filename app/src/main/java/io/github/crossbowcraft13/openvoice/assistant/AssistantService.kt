package io.github.crossbowcraft13.openvoice.assistant

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.os.VibrationEffect
import android.os.Vibrator
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import io.github.crossbowcraft13.openvoice.OpenVoiceApp
import io.github.crossbowcraft13.openvoice.R
import io.github.crossbowcraft13.openvoice.speech.AudioInput
import io.github.crossbowcraft13.openvoice.speech.Ears
import io.github.crossbowcraft13.openvoice.speech.Microphone
import io.github.crossbowcraft13.openvoice.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicBoolean

/** A wake phrase noticed while trying them out, and how many there have been so far. */
data class Heard(val phrase: String, val times: Int)

/** Keeps the microphone open in the background: waits for a wake phrase, listens, and hands over to [Assistant]. */
class AssistantService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val app get() = application as OpenVoiceApp
    private val assistant get() = app.assistant
    private val listenNow = AtomicBoolean(false)
    private val stopListening = AtomicBoolean(false)
    private var loop: Job? = null

    @Volatile
    private var responding: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.channel_listening), NotificationManager.IMPORTANCE_LOW)
                .apply { setShowBadge(false) },
        )
        scope.launch {
            val phrase = app.settings.flow.map { it.wakePhrases.first() }.distinctUntilChanged()
            combine(assistant.phase, phrase) { phase, _ -> phase }.collect { if (loop?.isActive == true) updateNotification(it) }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try {
            ServiceCompat.startForeground(
                this, NOTIFICATION, notification(assistant.phase.value), ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE,
            )
        } catch (e: RuntimeException) {
            // Android only lets the microphone start while the app is on screen.
            Log.w("OpenVoice", "Could not start listening", e)
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_STOP) {
            app.settings.update { it.copy(wakeWord = false) }
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_LISTEN) {
            if (assistant.phase.value == Phase.LISTENING) {
                stopListening.set(true)
            } else {
                listenNow.set(true)
                assistant.stopWork()
                responding?.cancel()
            }
        }
        if (loop?.isActive != true) loop = scope.launch { run() }
        return START_NOT_STICKY
    }

    private suspend fun run() {
        val input = inputFactory()
        var ears: Ears? = null
        try {
            problemState.value = null
            val hearing = Ears(assets, input) { levelState.value = it }.also { ears = it }
            while (scope.isActive) {
                var woken: String? = null
                if (!listenNow.getAndSet(false)) {
                    val wanted = app.settings.current
                    if (!wanted.wakeWord) break
                    assistant.phase.value = Phase.WAITING
                    if (!openMicrophone(input)) {
                        delay(2_000)
                        continue
                    }
                    val stop = {
                        val now = app.settings.current
                        !scope.isActive || listenNow.get() || !now.wakeWord || now.sensitivity != wanted.sensitivity ||
                            now.wakePhrases != wanted.wakePhrases
                    }
                    woken = hearing.awaitWakePhrase(wanted.wakePhrases, wanted.sensitivity, stop)
                    if (woken == null) {
                        if (!stop()) { // The microphone was taken away. Try again shortly.
                            input.close()
                            delay(2_000)
                        }
                        continue
                    }
                    if (tryingOut) {
                        buzz()
                        heardState.update { Heard(woken, (it?.times ?: 0) + 1) }
                        continue
                    }
                }
                listenNow.set(false)
                stopListening.set(false)
                if (!openMicrophone(input)) {
                    assistant.dropQuestion()
                    continue
                }
                assistant.phase.value = Phase.LISTENING
                buzz()
                val text = hearing.listen(woken, onWriting = { assistant.phase.value = if (it) Phase.THINKING else Phase.LISTENING }) {
                    !scope.isActive || stopListening.get()
                }
                // Closed while replying, so OpenVoice does not hear itself.
                input.close()
                levelState.value = 0f
                if (text == null) {
                    assistant.dropQuestion()
                    continue
                }
                val job = scope.launch { assistant.handle(text, spoken = true) }
                responding = job
                if (listenNow.get()) job.cancel()
                while (job.isActive) {
                    if (withTimeoutOrNull(200) { job.join() } == null) hearApproval(hearing, input, job)
                }
                responding = null
                if (assistant.question.value != null || assistant.agentAsked || assistant.expectsMore) listenNow.set(true)
            }
        } catch (e: IllegalStateException) {
            Log.w("OpenVoice", "Listening stopped", e)
            problemState.value = e.message
        } finally {
            input.close()
            ears?.release()
            levelState.value = 0f
            assistant.phase.value = Phase.OFF
            stopSelf()
        }
    }

    /** False while another app has the microphone. That passes, so it must not end the listening for good. */
    private fun openMicrophone(input: AudioInput): Boolean = try {
        input.open()
        problemState.value = null
        true
    } catch (e: IllegalStateException) {
        Log.w("OpenVoice", "The microphone can't be opened now", e)
        problemState.value = e.message
        false
    }

    /** While the agent waits for a yes or no, lets the user say it. */
    private fun hearApproval(hearing: Ears, input: AudioInput, job: Job) {
        val waiting = { job.isActive && !listenNow.get() && !stopListening.get() && assistant.hearsApproval }
        if (!waiting() || !openMicrophone(input)) return
        assistant.phase.value = Phase.LISTENING
        buzz()
        val text = hearing.listen(null) { !waiting() }
        input.close()
        levelState.value = 0f
        if (text != null) assistant.answerApproval(text)
    }

    private fun buzz() {
        getSystemService(Vibrator::class.java)?.vibrate(VibrationEffect.createOneShot(40, VibrationEffect.DEFAULT_AMPLITUDE))
    }

    override fun onDestroy() {
        scope.cancel()
        app.speaker.stop()
        super.onDestroy()
    }

    private fun updateNotification(phase: Phase) =
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION, notification(phase))

    private fun notification(phase: Phase): Notification {
        val immutable = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), immutable)
        fun action(name: String, code: Int) =
            PendingIntent.getService(this, code, Intent(this, AssistantService::class.java).setAction(name), immutable)
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_mic)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(
                when (phase) {
                    Phase.OFF, Phase.WAITING -> getString(R.string.notification_waiting, app.settings.current.wakePhrases.first())
                    Phase.LISTENING -> getString(R.string.notification_listening)
                    Phase.THINKING -> getString(R.string.notification_thinking)
                    Phase.SPEAKING -> getString(R.string.notification_speaking)
                },
            )
            .setContentIntent(open)
            .setOngoing(true)
            .setSilent(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(0, getString(R.string.action_speak), action(ACTION_LISTEN, 1))
            .addAction(0, getString(R.string.action_stop), action(ACTION_STOP, 2))
            .build()
    }

    companion object {
        private const val CHANNEL = "listening"
        private const val NOTIFICATION = 1
        private const val ACTION_LISTEN = "io.github.crossbowcraft13.openvoice.LISTEN"
        private const val ACTION_STOP = "io.github.crossbowcraft13.openvoice.STOP"

        /** Tests swap in recorded audio. */
        var inputFactory: () -> AudioInput = ::Microphone

        private val levelState = MutableStateFlow(0f)

        /** How loud the microphone is right now, from 0 to 1. */
        val level: StateFlow<Float> = levelState

        private val problemState = MutableStateFlow<String?>(null)

        /** Why listening stopped by itself, if it did. */
        val problem: StateFlow<String?> = problemState

        /** While on, wake phrases are only reported in [heard] and no command follows. For trying them out in settings. */
        @Volatile
        var tryingOut = false
            set(on) {
                heardState.value = null
                field = on
            }

        private val heardState = MutableStateFlow<Heard?>(null)
        val heard: StateFlow<Heard?> = heardState

        fun canRecord(context: Context) =
            context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

        /** Starts waiting for a wake phrase. */
        fun start(context: Context) = launch(context, null)

        /** Listens for a command at once. While already listening, stops instead. */
        fun listen(context: Context) = launch(context, ACTION_LISTEN)

        private fun launch(context: Context, action: String?) {
            if (!canRecord(context)) return
            ContextCompat.startForegroundService(context, Intent(context, AssistantService::class.java).setAction(action))
        }
    }
}
