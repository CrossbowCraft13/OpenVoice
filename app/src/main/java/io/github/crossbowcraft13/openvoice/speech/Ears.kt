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
import io.github.crossbowcraft13.openvoice.command.CommandParser
import kotlin.math.sqrt

/**
 * Hears the wake phrase, finds where a command starts and ends, and writes it down.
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
    private val recent = RecentAudio(SAMPLE_RATE * REWIND_MS / 1000)

    /** Listens until the wake phrase is heard (true), or [stop] says so or the audio ends (false). */
    fun awaitWakePhrase(sensitivity: WakeSensitivity, stop: () -> Boolean): Boolean {
        val spotter = spotterFor(sensitivity)
        val stream = spotter.createStream()
        recent.clear()
        try {
            while (!stop()) {
                if (!readFrame()) return false
                recent.add(frame)
                stream.acceptWaveform(frame, SAMPLE_RATE)
                while (spotter.isReady(stream)) {
                    spotter.decode(stream)
                    if (spotter.getResult(stream).keyword.isNotEmpty()) return true
                }
            }
            return false
        } finally {
            stream.release()
        }
    }

    /**
     * Records one spoken command and returns its text, or null when nobody spoke within [timeoutMs].
     * With [afterWakePhrase], the audio from just before is included, so that
     * "Hey OpenVoice, what time is it" works in one breath.
     */
    fun listen(afterWakePhrase: Boolean, timeoutMs: Int = 7_000, onHeard: () -> Unit = {}, stop: () -> Boolean): String? {
        vad.reset()
        vad.clear()
        if (afterWakePhrase) {
            val before = recent.snapshot()
            for (start in 0..before.size - FRAME step FRAME) vad.acceptWaveform(before.copyOfRange(start, start + FRAME))
        }
        var quietFrames = 0
        val quietLimit = timeoutMs * SAMPLE_RATE / 1000 / FRAME
        while (!stop()) {
            if (!readFrame()) {
                vad.flush()
                return takeSegments(afterWakePhrase).ifEmpty { null }
            }
            vad.acceptWaveform(frame)
            quietFrames = if (vad.isSpeechDetected()) 0 else quietFrames + 1
            if (!vad.empty()) {
                onHeard()
                val text = takeSegments(afterWakePhrase)
                if (text.isNotEmpty()) return text
            }
            if (quietFrames > quietLimit) return null
        }
        return null
    }

    private fun takeSegments(afterWakePhrase: Boolean): String {
        val text = StringBuilder()
        while (!vad.empty()) {
            text.append(transcribe(vad.front().samples)).append(' ')
            vad.pop()
        }
        return if (afterWakePhrase) CommandParser.stripWakePhrase(text.toString()) else text.trim().toString()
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

        /** How far back to look after the wake phrase, so the first word of the command is not cut off. */
        private const val REWIND_MS = 1_000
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

    fun snapshot(): FloatArray {
        val size = minOf(written, capacity.toLong()).toInt()
        return FloatArray(size) { data[((written - size + it) % capacity).toInt()] }
    }
}
