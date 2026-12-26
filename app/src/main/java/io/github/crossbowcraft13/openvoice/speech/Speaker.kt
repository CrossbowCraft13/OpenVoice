package io.github.crossbowcraft13.openvoice.speech

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale

/**
 * Speaks replies with the phone's own text to speech engine. Voices that need the
 * network are never used, so replies stay on the device.
 */
class Speaker(private val context: Context) {
    private enum class Engine { STARTING, READY, MISSING }

    private val engine = MutableStateFlow(Engine.STARTING)
    private val pending = MutableStateFlow(0)
    private val audio = context.getSystemService(AudioManager::class.java)
    private val attributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANT)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
        .setAudioAttributes(attributes).build()
    private var counter = 0

    private val tts: TextToSpeech = TextToSpeech(context) { status ->
        if (status == TextToSpeech.SUCCESS && configure()) engine.value = Engine.READY
        else engine.value = Engine.MISSING
    }

    /** False when the phone has no engine with an offline voice. Replies are then shown but not spoken. */
    val available: Boolean get() = engine.value != Engine.MISSING

    val isBusy: Boolean get() = pending.value > 0

    private fun configure(): Boolean = runCatching {
        tts.setAudioAttributes(attributes)
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String?) = Unit
            override fun onDone(id: String?) = finished()

            @Suppress("OVERRIDE_DEPRECATION") // Android still requires this older form.
            override fun onError(id: String?) = finished()
            override fun onError(id: String?, code: Int) = finished()
        })
        val offline = tts.voices.orEmpty().filter {
            it.locale.language == Locale.ENGLISH.language && !it.isNetworkConnectionRequired &&
                TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features.orEmpty()
        }
        val current = tts.voice
        val home = Locale.getDefault()
        val voice = offline.firstOrNull { it.name == current?.name }
            ?: offline.filter { it.locale.country == home.country }.maxByOrNull { it.quality }
            ?: offline.maxByOrNull { it.quality }
        if (voice != null) tts.voice = voice
        voice != null
    }.onFailure { Log.w("OpenVoice", "Text to speech is not usable", it) }.getOrDefault(false)

    private fun finished() {
        pending.update { (it - 1).coerceAtLeast(0) }
        if (pending.value == 0) audio.abandonAudioFocusRequest(focus)
    }

    /** Adds [text] to what is being spoken. Returns at once. */
    suspend fun enqueue(text: String, rate: Float) {
        if (text.isBlank()) return
        // The engine can take a few seconds to start after boot.
        val state = withTimeoutOrNull(5_000) { engine.first { it != Engine.STARTING } }
        if (state != Engine.READY) return
        if (pending.value == 0) audio.requestAudioFocus(focus)
        tts.setSpeechRate(rate)
        for (part in text.chunked(TextToSpeech.getMaxSpeechInputLength() - 1)) {
            pending.update { it + 1 }
            if (tts.speak(part, TextToSpeech.QUEUE_ADD, null, "openvoice-${counter++}") != TextToSpeech.SUCCESS) finished()
        }
    }

    /** Waits until everything queued has been spoken or [stop] was called. */
    suspend fun awaitSilence() {
        withTimeoutOrNull(MAX_SPEECH_MS) { pending.first { it == 0 } } ?: stop()
    }

    fun stop() {
        if (engine.value == Engine.READY) tts.stop()
        pending.value = 0
        audio.abandonAudioFocusRequest(focus)
    }

    private companion object {
        /** Guards against an engine that never reports the end of an utterance. */
        const val MAX_SPEECH_MS = 180_000L
    }
}
