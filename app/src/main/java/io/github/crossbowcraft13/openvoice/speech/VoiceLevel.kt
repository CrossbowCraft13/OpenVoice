package io.github.crossbowcraft13.openvoice.speech

import kotlin.math.sqrt

/**
 * How loud OpenVoice's own voice is at this moment. Speech engines hand over their audio ahead of
 * playing it, so the loudness of every short stretch is kept and looked up while the sound plays.
 */
class VoiceLevel(private val now: () -> Long = { System.nanoTime() / 1_000_000 }) {
    enum class Format(val bytes: Int) { PCM_8(1), PCM_16(2), PCM_FLOAT(4) }

    private class Track(val format: Format, val samplesPerStep: Int) {
        val steps = ArrayList<Float>()
        val leftover = ArrayList<Byte>()
        var sum = 0.0
        var count = 0
        var startedAt = -1L
    }

    private val tracks = HashMap<String, Track>()
    private var playing: String? = null

    /** A new piece of speech is being generated. */
    @Synchronized
    fun begin(id: String, sampleRate: Int, format: Format, channels: Int) {
        val startedAt = tracks[id]?.startedAt ?: -1L
        tracks[id] = Track(format, (sampleRate * channels * STEP_MS / 1000).coerceAtLeast(1)).also { it.startedAt = startedAt }
    }

    /** More audio for [id], as the engine produced it. */
    @Synchronized
    fun add(id: String, audio: ByteArray) {
        val track = tracks[id]?.takeIf { it.samplesPerStep > 0 } ?: return
        val size = track.format.bytes
        val data = if (track.leftover.isEmpty()) audio else track.leftover.toByteArray() + audio
        track.leftover.clear()
        val whole = data.size - data.size % size
        for (at in 0 until whole step size) {
            val sample = when (track.format) {
                Format.PCM_8 -> ((data[at].toInt() and 0xFF) - 128) / 128f
                Format.PCM_16 -> ((data[at + 1].toInt() shl 8) or (data[at].toInt() and 0xFF)) / 32768f
                Format.PCM_FLOAT -> Float.fromBits(
                    (data[at].toInt() and 0xFF) or ((data[at + 1].toInt() and 0xFF) shl 8) or
                        ((data[at + 2].toInt() and 0xFF) shl 16) or (data[at + 3].toInt() shl 24),
                )
            }
            track.sum += sample * sample
            if (++track.count == track.samplesPerStep) {
                track.steps += (sqrt(track.sum / track.count).toFloat() * GAIN).coerceIn(0f, 1f)
                track.sum = 0.0
                track.count = 0
            }
        }
        for (at in whole until data.size) track.leftover += data[at]
    }

    /** [id] can be heard from now on. */
    @Synchronized
    fun started(id: String) {
        playing = id
        // Some engines report the start before they have generated anything. Then this waits for [begin].
        tracks.getOrPut(id) { Track(Format.PCM_16, samplesPerStep = 0) }.startedAt = now()
    }

    @Synchronized
    fun finished(id: String) {
        tracks.remove(id)
        if (playing == id) playing = null
    }

    @Synchronized
    fun clear() {
        tracks.clear()
        playing = null
    }

    /** From 0 to 1, or null when nothing is playing or the engine keeps its audio to itself. */
    @Synchronized
    fun current(): Float? {
        val track = tracks[playing ?: return null] ?: return null
        if (track.steps.isEmpty()) return null
        return track.steps.getOrElse(((now() - track.startedAt) / STEP_MS).toInt()) { 0f }
    }

    private companion object {
        const val STEP_MS = 20

        /** Speech has an average loudness far below its peaks. This brings normal speech to around one half. */
        const val GAIN = 3.5f
    }
}
