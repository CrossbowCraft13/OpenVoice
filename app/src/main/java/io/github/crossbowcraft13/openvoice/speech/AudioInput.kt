package io.github.crossbowcraft13.openvoice.speech

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder

const val SAMPLE_RATE = 16_000

/** Where audio comes from. Tests replace the microphone with a recording. */
interface AudioInput {
    fun open()

    /** Blocks until [buffer] is full. Returns false when the audio has ended or failed. */
    fun read(buffer: FloatArray): Boolean
    fun close()
}

class Microphone : AudioInput {
    private var record: AudioRecord? = null
    private var shorts = ShortArray(0)

    @SuppressLint("MissingPermission") // AssistantService checks the permission before it starts listening.
    override fun open() {
        if (record != null) return
        val minimum = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        check(minimum > 0) { "This device cannot record at 16 kHz" }
        val new = AudioRecord(
            MediaRecorder.AudioSource.VOICE_RECOGNITION, SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT, maxOf(minimum, SAMPLE_RATE * 2),
        )
        if (new.state != AudioRecord.STATE_INITIALIZED) {
            new.release()
            error("The microphone is not available")
        }
        new.startRecording()
        if (new.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
            new.release()
            error("Another app is using the microphone")
        }
        record = new
    }

    override fun read(buffer: FloatArray): Boolean {
        val source = record ?: return false
        if (shorts.size != buffer.size) shorts = ShortArray(buffer.size)
        var filled = 0
        while (filled < buffer.size) {
            val n = source.read(shorts, filled, buffer.size - filled)
            if (n <= 0) return false
            filled += n
        }
        for (i in buffer.indices) buffer[i] = shorts[i] / 32768f
        return true
    }

    override fun close() {
        record?.run {
            runCatching { stop() }
            release()
        }
        record = null
    }
}
