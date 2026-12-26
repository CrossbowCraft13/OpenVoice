package io.github.crossbowcraft13.openvoice.speech

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.PlaybackParams
import android.os.SystemClock
import android.util.Log
import com.k2fsa.sherpa.onnx.GenerationConfig
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsSupertonicModelConfig
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Speaks with the downloaded voices. One thread makes the audio and another plays it, so the
 * next sentence is being prepared while the current one is heard.
 */
internal class NaturalEngine(private val attributes: AudioAttributes) {
    private val maker = Executors.newSingleThreadExecutor()
    private val player = Executors.newSingleThreadExecutor()

    /** Goes up when everything queued so far should be dropped. */
    private val round = AtomicInteger()

    // Only touched on the maker thread.
    private var tts: OfflineTts? = null

    private class Playing(val track: AudioTrack, val loudness: Loudness)

    @Volatile
    private var playing: Playing? = null

    /** How loud the voice is right now, from 0 to 1, or null when nothing is playing. */
    fun level(): Float? = playing?.let { now ->
        // The track can be released at any moment, on the player thread.
        runCatching { now.loudness.at(now.track.playbackHeadPosition) }.getOrNull()
    }

    private sealed interface Piece {
        class Audio(val samples: FloatArray, val rate: Int) : Piece
        data object End : Piece
    }

    /** Queues [text]. [done] gets false when nothing could be spoken, and is not called after [stop]. */
    fun speak(text: String, pack: File, voice: NaturalVoice, speed: Float, pitch: Float, done: (Boolean) -> Unit) {
        val mine = round.get()
        val stopped = { round.get() != mine }
        val pieces = LinkedBlockingQueue<Piece>()
        maker.execute {
            try {
                for (part in speechParts(text)) {
                    if (stopped()) break
                    val config = GenerationConfig(sid = voice.speaker, speed = speed * BASE_SPEED, numSteps = STEPS, extra = mapOf("lang" to "en"))
                    val audio = load(pack).generateWithConfig(part, config)
                    val samples = tidy(audio.samples, audio.sampleRate)
                    if (samples.isNotEmpty()) pieces.put(Piece.Audio(samples, audio.sampleRate))
                }
            } catch (e: Exception) {
                Log.e("OpenVoice", "The natural voice failed", e)
            } finally {
                pieces.put(Piece.End)
            }
        }
        player.execute {
            val spoken = try {
                play(pieces, pitch, stopped)
            } catch (e: Exception) {
                Log.e("OpenVoice", "Could not play the natural voice", e)
                false
            }
            if (!stopped()) done(spoken)
        }
    }

    fun stop() {
        round.incrementAndGet()
    }

    /** Frees the memory. The voices load again when they are next needed. */
    fun unload() = maker.execute {
        tts?.release()
        tts = null
    }

    private fun load(pack: File): OfflineTts = tts ?: OfflineTts(
        config = OfflineTtsConfig(
            model = OfflineTtsModelConfig(
                supertonic = OfflineTtsSupertonicModelConfig(
                    durationPredictor = "$pack/duration_predictor.int8.onnx",
                    textEncoder = "$pack/text_encoder.int8.onnx",
                    vectorEstimator = "$pack/vector_estimator.int8.onnx",
                    vocoder = "$pack/vocoder.int8.onnx",
                    ttsJson = "$pack/tts.json",
                    unicodeIndexer = "$pack/unicode_indexer.bin",
                    voiceStyle = "$pack/voice.bin",
                ),
                numThreads = Runtime.getRuntime().availableProcessors().coerceIn(1, 4),
            ),
        ),
    ).also { tts = it }

    /** Plays until [Piece.End] has been heard. Returns whether there was anything to play. */
    private fun play(pieces: LinkedBlockingQueue<Piece>, pitch: Float, stopped: () -> Boolean): Boolean {
        var track: AudioTrack? = null
        var written = 0
        try {
            while (true) {
                when (val piece = pieces.take()) {
                    is Piece.Audio -> if (!stopped()) {
                        val out = track ?: open(piece.rate, pitch).also {
                            track = it
                            playing = Playing(it, Loudness(it.sampleRate))
                        }
                        playing?.loudness?.add(piece.samples)
                        written += write(out, piece.samples, stopped)
                    }
                    Piece.End -> {
                        val out = track ?: return false
                        // Silence pushes the last words through the buffer. Then wait until they have been heard.
                        write(out, FloatArray(out.bufferSizeInFrames), stopped)
                        val limit = SystemClock.elapsedRealtime() + 1000L * out.bufferSizeInFrames / out.sampleRate + 1000
                        while (!stopped() && out.playbackHeadPosition < written && SystemClock.elapsedRealtime() < limit) Thread.sleep(10)
                        return true
                    }
                }
            }
        } finally {
            playing = null
            track?.run {
                pause()
                flush()
                release()
            }
        }
    }

    private fun open(rate: Int, pitch: Float): AudioTrack {
        val format = AudioFormat.Builder().setSampleRate(rate)
            .setEncoding(AudioFormat.ENCODING_PCM_FLOAT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build()
        val smallest = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_FLOAT)
        val track = AudioTrack.Builder().setAudioAttributes(attributes).setAudioFormat(format)
            .setBufferSizeInBytes(maxOf(smallest, rate / 5 * Float.SIZE_BYTES)).build()
        if (pitch != 1f) {
            runCatching { track.playbackParams = PlaybackParams().setSpeed(1f).setPitch(pitch) }
                .onFailure { Log.w("OpenVoice", "This phone can't change the pitch", it) }
        }
        track.play()
        return track
    }

    /** Writes in short steps so that [stopped] takes effect at once. Returns how many samples were written. */
    private fun write(track: AudioTrack, samples: FloatArray, stopped: () -> Boolean): Int {
        val step = track.sampleRate / 20
        var at = 0
        while (at < samples.size && !stopped()) {
            val n = track.write(samples, at, minOf(step, samples.size - at), AudioTrack.WRITE_BLOCKING)
            check(n > 0) { "AudioTrack error $n" }
            at += n
        }
        return at
    }

    private companion object {
        /** The model's own normal speed. */
        const val BASE_SPEED = 1.05f

        /** More steps take longer. With fewer than five, short replies come out garbled. */
        const val STEPS = 5
    }
}

/**
 * Cuts [text] into pieces to speak one after another. The first is short so that speech starts
 * soon, and the rest are up to [longest] characters. Pieces without a letter or digit are left out.
 */
internal fun speechParts(text: String, longest: Int = 160): List<String> {
    val sentences = text.trim().split(Regex("(?<=[.!?])\\s+|\\n+")).flatMap { splitLong(it.trim(), longest) }
        .filter { part -> part.any(Char::isLetterOrDigit) }
    val parts = mutableListOf<String>()
    for (sentence in sentences) {
        val last = parts.lastOrNull()
        val room = if (parts.size == 1) longest / 4 else longest
        if (last != null && last.length + 1 + sentence.length <= room) parts[parts.lastIndex] = "$last $sentence"
        else parts += sentence
    }
    return parts
}

/** Cuts at the last comma that fits, or else at the last space. */
private fun splitLong(sentence: String, longest: Int): List<String> {
    val parts = mutableListOf<String>()
    var rest = sentence
    while (rest.length > longest) {
        val start = rest.take(longest)
        val comma = start.lastIndexOfAny(charArrayOf(',', ';', ':')) + 1
        val cut = if (comma > longest / 3) comma else start.lastIndexOf(' ').takeIf { it > 0 } ?: longest
        parts += rest.take(cut).trim()
        rest = rest.drop(cut).trim()
    }
    return parts + rest
}

/** Trims the long silence the model puts around speech and brings every voice to the same loudness. */
internal fun tidy(samples: FloatArray, rate: Int): FloatArray {
    val first = samples.indexOfFirst { abs(it) > SILENCE }
    if (first < 0) return FloatArray(0)
    val last = samples.indexOfLast { abs(it) > SILENCE }
    val kept = samples.copyOfRange((first - rate / 20).coerceAtLeast(0), (last + rate / 5).coerceAtMost(samples.size))
    val peak = kept.maxOf { abs(it) }
    val loudness = sqrt(kept.sumOf { (it * it).toDouble() } / kept.size).toFloat()
    val gain = minOf(0.1f / loudness, 0.95f / peak, 4f)
    for (i in kept.indices) kept[i] *= gain
    return kept
}

private const val SILENCE = 0.01f
