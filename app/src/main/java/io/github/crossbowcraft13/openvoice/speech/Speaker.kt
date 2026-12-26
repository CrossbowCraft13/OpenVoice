package io.github.crossbowcraft13.openvoice.speech

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import android.util.Log
import io.github.crossbowcraft13.openvoice.Settings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale

/**
 * Speaks replies in the voice and tone from the settings, with the downloaded natural voices or the
 * phone's own text to speech engine. Voices that need the network are never used, so replies stay on the device.
 */
class Speaker(context: Context, private val settings: Settings, private val naturalVoices: NaturalVoices) {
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
    private val natural = NaturalEngine(attributes)

    private var usualVoice: Voice? = null
    private val offlineVoices = MutableStateFlow<List<PhoneVoice>>(emptyList())

    /** The phone's own English voices that work offline. Empty until its engine has started. */
    val phoneVoices: StateFlow<List<PhoneVoice>> = offlineVoices
    private val voiceLevel = VoiceLevel()

    private val tts: TextToSpeech = TextToSpeech(context) { status ->
        if (status == TextToSpeech.SUCCESS && configure()) engine.value = Engine.READY
        else engine.value = Engine.MISSING
    }

    /** False when there is no offline voice at all. Replies are then shown but not spoken. */
    val available: Boolean get() = engine.value != Engine.MISSING || naturalVoice() != null

    /** The chosen natural voice and the files it needs, or null when the phone's engine should speak. */
    private fun naturalVoice() = NaturalVoice.find(settings.current.voice)?.let { voice -> naturalVoices.installed?.let { voice to it } }

    val isBusy: Boolean get() = pending.value > 0

    /** How loud the voice is right now, from 0 to 1. Null when nothing is playing or the engine doesn't tell. */
    fun level(): Float? = natural.level() ?: voiceLevel.current()

    private fun configure(): Boolean = runCatching {
        tts.setAudioAttributes(attributes)
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onBeginSynthesis(id: String, sampleRate: Int, encoding: Int, channels: Int) {
                val format = when (encoding) {
                    AudioFormat.ENCODING_PCM_8BIT -> VoiceLevel.Format.PCM_8
                    AudioFormat.ENCODING_PCM_16BIT -> VoiceLevel.Format.PCM_16
                    AudioFormat.ENCODING_PCM_FLOAT -> VoiceLevel.Format.PCM_FLOAT
                    else -> return
                }
                voiceLevel.begin(id, sampleRate, format, channels)
            }

            override fun onAudioAvailable(id: String, sound: ByteArray) = voiceLevel.add(id, sound)
            override fun onStart(id: String) = voiceLevel.started(id)
            override fun onDone(id: String) = finished(id)

            @Suppress("OVERRIDE_DEPRECATION") // Android still requires this older form.
            override fun onError(id: String) = finished(id)
            override fun onError(id: String, code: Int) = finished(id)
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
        usualVoice = voice
        offlineVoices.value = nameVoices(offline.map { it.name to it.locale })
        voice != null
    }.onFailure { Log.w("OpenVoice", "Text to speech is not usable", it) }.getOrDefault(false)

    /** [id] is null for the natural voices, which measure their own loudness. */
    private fun finished(id: String? = null) {
        if (id != null) voiceLevel.finished(id)
        pending.update { (it - 1).coerceAtLeast(0) }
        if (pending.value == 0) audio.abandonAudioFocusRequest(focus)
    }

    /** Adds [text] to what is being spoken. Returns at once. */
    suspend fun enqueue(text: String, rate: Float) {
        if (text.isBlank()) return
        val tone = settings.current.tone
        val chosen = naturalVoice()
        if (chosen == null) {
            // The engine can take a few seconds to start after boot.
            withTimeoutOrNull(5_000) { engine.first { it != Engine.STARTING } }
            speakWithPhone(text, rate, tone)
            return
        }
        val (voice, pack) = chosen
        starting()
        natural.speak(text, pack, voice, rate * tone.speed, tone.pitch) { spoken ->
            if (!spoken) speakWithPhone(text, rate, tone)
            finished()
        }
    }

    private fun speakWithPhone(text: String, rate: Float, tone: Tone) {
        if (engine.value != Engine.READY) return
        runCatching { tts.voices.orEmpty().find { it.name == settings.current.voice } }.getOrNull().let { it ?: usualVoice }
            ?.let { tts.voice = it }
        tts.setSpeechRate(rate * tone.speed)
        tts.setPitch(tone.pitch)
        for (part in text.chunked(TextToSpeech.getMaxSpeechInputLength() - 1)) {
            starting()
            val id = "openvoice-${counter++}"
            if (tts.speak(part, TextToSpeech.QUEUE_ADD, null, id) != TextToSpeech.SUCCESS) finished(id)
        }
    }

    private fun starting() {
        if (pending.value == 0) audio.requestAudioFocus(focus)
        pending.update { it + 1 }
    }

    /** Stops whatever is being said and lets the user hear the voice and tone in the settings. */
    suspend fun preview() {
        stop()
        val name = NaturalVoice.find(settings.current.voice)?.let { "I'm ${it.title}, and this" } ?: "This"
        enqueue("Hi. $name is how I sound. What can I do for you?", settings.current.speechRate)
    }

    /** Gives back the memory of the natural voices. */
    fun unload() = natural.unload()

    /** Waits until everything queued has been spoken or [stop] was called. */
    suspend fun awaitSilence() {
        withTimeoutOrNull(MAX_SPEECH_MS) { pending.first { it == 0 } } ?: stop()
    }

    fun stop() {
        natural.stop()
        if (engine.value == Engine.READY) tts.stop()
        pending.value = 0
        voiceLevel.clear()
        audio.abandonAudioFocusRequest(focus)
    }

    private companion object {
        /** Guards against an engine that never reports the end of an utterance. */
        const val MAX_SPEECH_MS = 180_000L
    }
}

/** Android gives voices names such as "en-gb-x-rjs-local", so they are listed by country and number instead. */
internal fun nameVoices(voices: List<Pair<String, Locale>>): List<PhoneVoice> {
    // "en-US-language" stands for one of the other voices of that country.
    val real = voices.filterNot { it.first.endsWith("-language") }.ifEmpty { voices }
    return real.groupBy { it.second.getDisplayCountry(Locale.ENGLISH).ifEmpty { "English" } }.toSortedMap().flatMap { (country, group) ->
        group.sortedBy { it.first }.mapIndexed { i, (id, _) -> PhoneVoice(id, if (group.size == 1) country else "$country ${i + 1}") }
    }
}
