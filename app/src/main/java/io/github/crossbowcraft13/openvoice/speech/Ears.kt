package io.github.crossbowcraft13.openvoice.speech

import android.content.res.AssetManager
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.KeywordSpotter
import com.k2fsa.sherpa.onnx.KeywordSpotterConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineMoonshineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig
import io.github.crossbowcraft13.openvoice.WakeSensitivity
import kotlin.math.sqrt

/**
 * Hears a wake phrase, finds where a command starts and ends, and writes it down.
 * All three models ship inside the APK and run on the phone. Not thread safe.
 */
class Ears(private val assets: AssetManager, private val input: AudioInput, private val onLevel: (Float) -> Unit = {}) {

    private val vad = Vad(
        assets,
        VadModelConfig(
            sileroVadModelConfig = SileroVadModelConfig(
                model = "speech/vad.onnx",
                threshold = 0.5f,
                minSilenceDuration = 0.7f,
                minSpeechDuration = 0.2f,
                windowSize = FRAME,
                maxSpeechDuration = MAX_COMMAND_SECONDS,
            ),
            sampleRate = SAMPLE_RATE,
            numThreads = 1,
        ),
    )

    private val recognizer = OfflineRecognizer(
        assets,
        OfflineRecognizerConfig(
            featConfig = FeatureConfig(sampleRate = SAMPLE_RATE, featureDim = 80),
            modelConfig = OfflineModelConfig(
                moonshine = OfflineMoonshineModelConfig(
                    encoder = "speech/asr/encoder_model.ort",
                    mergedDecoder = "speech/asr/decoder_model_merged.ort",
                ),
                tokens = "speech/asr/tokens.txt",
                numThreads = Runtime.getRuntime().availableProcessors().coerceIn(1, 4),
            ),
        ),
    )

    private val pieces = assets.open("wake-pieces.txt").bufferedReader().useLines { WakePieces(it) }
    private var spotter: KeywordSpotter? = null
    private var spotterSensitivity: WakeSensitivity? = null

    private fun spotterFor(sensitivity: WakeSensitivity): KeywordSpotter {
        spotter?.let {
            if (spotterSensitivity == sensitivity) return it
            it.release()
        }
        val new = KeywordSpotter(
            assets,
            KeywordSpotterConfig(
                featConfig = FeatureConfig(sampleRate = SAMPLE_RATE, featureDim = 80),
                modelConfig = OnlineModelConfig(
                    transducer = OnlineTransducerModelConfig(
                        encoder = "speech/wake/encoder.onnx",
                        decoder = "speech/wake/decoder.onnx",
                        joiner = "speech/wake/joiner.onnx",
                    ),
                    tokens = "speech/wake/tokens.txt",
                    numThreads = 1,
                    modelType = "zipformer2",
                ),
                keywordsFile = "speech/wake/keywords.txt",
                keywordsScore = sensitivity.boost,
                keywordsThreshold = sensitivity.threshold,
            ),
        )
        spotter = new
        spotterSensitivity = sensitivity
        return new
    }

    private val frame = FloatArray(FRAME)
    private val recent = RecentAudio(MAX_REWIND_FRAMES * FRAME)

    /** How much of [recent] to replay so that it covers the whole wake phrase just heard. */
    private var rewindFrames = 0

    /** Listens until one of [phrases] is heard and returns it, or null when [stop] says so or the audio ends. */
    fun awaitWakePhrase(phrases: List<String>, sensitivity: WakeSensitivity, stop: () -> Boolean): String? {
        val spotter = spotterFor(sensitivity)
        val stream = spotter.createStream(pieces.keywords(phrases))
        recent.clear()
        try {
            while (!stop()) {
                if (!readFrame()) return null
                recent.add(frame)
                stream.acceptWaveform(frame, SAMPLE_RATE)
                while (spotter.isReady(stream)) {
                    spotter.decode(stream)
                    val result = spotter.getResult(stream)
                    if (result.keyword.isEmpty()) continue
                    val spokenFor = result.timestamps.run { if (isEmpty()) 0f else last() - first() }
                    rewindFrames = ((spokenFor + REWIND_SECONDS) * SAMPLE_RATE / FRAME).toInt().coerceAtMost(MAX_REWIND_FRAMES)
                    return phrases.getOrNull(result.keyword.toIntOrNull() ?: 0) ?: WakePhrases.DEFAULT
                }
            }
            return null
        } finally {
            stream.release()
        }
    }

    /**
     * Records one spoken command and returns its text, or null when nobody spoke within [timeoutMs].
     * After a [wakePhrase], the audio of that phrase is included and then taken out of the text, so
     * that "Hey OpenVoice, what time is it" works in one breath.
     * [onWriting] tells when it is writing down speech, and when it goes back to listening.
     */
    fun listen(wakePhrase: String?, timeoutMs: Int = 7_000, onWriting: (Boolean) -> Unit = {}, stop: () -> Boolean): String? {
        vad.reset()
        vad.clear()
        var phrase = wakePhrase
        var wokenAt = 0
        if (phrase != null) {
            val before = recent.snapshot(rewindFrames * FRAME)
            wokenAt = before.size
            for (start in 0..before.size - FRAME step FRAME) vad.acceptWaveform(before.copyOfRange(start, start + FRAME))
        }
        var quietFrames = 0
        val quietLimit = timeoutMs * SAMPLE_RATE / 1000 / FRAME
        while (!stop()) {
            if (!readFrame()) {
                vad.flush()
                return takeSegments(phrase, wokenAt).ifEmpty { null }
            }
            vad.acceptWaveform(frame)
            quietFrames = if (vad.isSpeechDetected()) 0 else quietFrames + 1
            if (!vad.empty()) {
                onWriting(true)
                val text = takeSegments(phrase, wokenAt)
                if (text.isNotEmpty()) return text
                phrase = null
                onWriting(false)
            }
            if (quietFrames > quietLimit) return null
        }
        return null
    }

    /** Writes down all finished speech. The first piece starts with [wakePhrase], heard in full by sample [wokenAt]. */
    private fun takeSegments(wakePhrase: String?, wokenAt: Int): String {
        val texts = mutableListOf<String>()
        var phrase = wakePhrase
        while (!vad.empty()) {
            val speech = vad.front()
            vad.pop()
            // Speech that ended before the wake model reacted is the phrase alone, however it would be spelled.
            val onlyPhrase = phrase != null && speech.start + speech.samples.size < wokenAt - PHRASE_ONLY_MARGIN
            if (!onlyPhrase) {
                val heard = transcribe(speech.samples)
                texts += phrase?.let { WakePhrases.strip(heard, it) } ?: heard
            }
            phrase = null
        }
        return texts.filter { it.isNotEmpty() }.joinToString(" ")
    }

    fun transcribe(samples: FloatArray): String {
        val stream = recognizer.createStream()
        try {
            stream.acceptWaveform(samples, SAMPLE_RATE)
            recognizer.decode(stream)
            return recognizer.getResult(stream).text.trim()
        } finally {
            stream.release()
        }
    }

    private fun readFrame(): Boolean {
        if (!input.read(frame)) return false
        var sum = 0f
        for (s in frame) sum += s * s
        onLevel((sqrt(sum / frame.size) * 12f).coerceIn(0f, 1f))
        return true
    }

    fun release() {
        vad.release()
        recognizer.release()
        spotter?.release()
        spotter = null
    }

    companion object {
        /** 32 ms, the window the voice detector was trained on. */
        const val FRAME = 512
        private const val MAX_COMMAND_SECONDS = 20f

        /**
         * The wake model reacts 0.3 to 0.55 seconds after the last sound of a phrase and times each
         * sound a little late. Going back this much further than the phrase is long covers both.
         */
        private const val REWIND_SECONDS = 0.85f

        /** Four seconds, enough for the longest phrase allowed. */
        private const val MAX_REWIND_FRAMES = 4 * SAMPLE_RATE / FRAME
        private const val PHRASE_ONLY_MARGIN = SAMPLE_RATE / 10
    }
}

/** Keeps the last [capacity] samples. */
class RecentAudio(private val capacity: Int) {
    private val data = FloatArray(capacity)
    private var written = 0L

    fun add(samples: FloatArray) {
        for (s in samples) data[(written++ % capacity).toInt()] = s
    }

    fun clear() {
        written = 0
    }

    /** The newest [most] samples, or fewer when there are not that many. */
    fun snapshot(most: Int = capacity): FloatArray {
        val size = minOf(written, capacity.toLong(), most.toLong()).toInt()
        return FloatArray(size) { data[((written - size + it) % capacity).toInt()] }
    }
}
