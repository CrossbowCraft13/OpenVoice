package io.github.crossbowcraft13.openvoice.speech

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class VoiceLevelTest {
    private var clock = 1_000L
    private val level = VoiceLevel { clock }

    /** [ms] of 16 kHz sound that swings between plus and minus [height]. */
    private fun sound(ms: Int, height: Float): ByteArray {
        val samples = ms * 16
        val bytes = ByteBuffer.allocate(samples * 2).order(ByteOrder.LITTLE_ENDIAN)
        repeat(samples) { bytes.putShort(((if (it % 2 == 0) height else -height) * 32767).toInt().toShort()) }
        return bytes.array()
    }

    @Test fun followsTheSoundWhileItPlays() {
        level.begin("a", 16_000, VoiceLevel.Format.PCM_16, 1)
        level.add("a", sound(100, 0f) + sound(100, 0.2f))
        assertNull("Nothing can be heard yet", level.current())
        level.started("a")
        assertEquals(0f, level.current()!!, 0.001f)
        clock += 150
        assertEquals(0.7f, level.current()!!, 0.01f)
        clock += 100
        assertEquals("Past the end", 0f, level.current()!!, 0.001f)
        level.finished("a")
        assertNull(level.current())
    }

    @Test fun chunksMayBeCutAnywhere() {
        level.begin("a", 16_000, VoiceLevel.Format.PCM_16, 1)
        sound(60, 0.2f).toList().chunked(333).forEach { level.add("a", it.toByteArray()) }
        level.started("a")
        clock += 45
        assertEquals(0.7f, level.current()!!, 0.01f)
    }

    @Test fun readsTheOtherFormats() {
        level.begin("float", 16_000, VoiceLevel.Format.PCM_FLOAT, 1)
        val floats = ByteBuffer.allocate(320 * 4).order(ByteOrder.LITTLE_ENDIAN)
        repeat(320) { floats.putFloat(if (it % 2 == 0) 0.2f else -0.2f) }
        level.add("float", floats.array())
        level.started("float")
        assertEquals(0.7f, level.current()!!, 0.01f)

        level.begin("bytes", 16_000, VoiceLevel.Format.PCM_8, 1)
        level.add("bytes", ByteArray(320) { 128.toByte() })
        level.started("bytes")
        assertEquals(0f, level.current()!!, 0.001f)
    }

    @Test fun startMayBeReportedBeforeAnySound() {
        level.started("a")
        level.add("a", sound(20, 0.2f)) // No format yet, so this can't be read.
        assertNull(level.current())
        clock += 40
        level.begin("a", 16_000, VoiceLevel.Format.PCM_16, 1)
        level.add("a", sound(200, 0.2f))
        assertEquals(0.7f, level.current()!!, 0.01f)
    }

    @Test fun theNextSentenceTakesOver() {
        for ((id, height) in listOf("a" to 0.1f, "b" to 0.2f)) {
            level.begin(id, 16_000, VoiceLevel.Format.PCM_16, 1)
            level.add(id, sound(100, height))
        }
        level.started("a")
        assertTrue(level.current()!! < 0.4f)
        level.finished("a")
        level.started("b")
        assertEquals(0.7f, level.current()!!, 0.01f)
        level.clear()
        assertNull(level.current())
    }

    @Test fun naturalVoicesAreLookedUpByWhatWasHeard() {
        val loudness = Loudness(1_000) // 20 samples per step.
        loudness.add(FloatArray(30) { 0.1f })
        loudness.add(FloatArray(10) { 0.1f } + FloatArray(20))
        assertEquals(0.35f, loudness.at(0), 0.01f)
        assertEquals(0.35f, loudness.at(39), 0.01f)
        assertEquals(0f, loudness.at(40), 0.01f)
        assertEquals(0f, loudness.at(5_000), 0.01f)
    }
}
