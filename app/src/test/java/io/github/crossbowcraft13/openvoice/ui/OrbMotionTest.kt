package io.github.crossbowcraft13.openvoice.ui

import io.github.crossbowcraft13.openvoice.assistant.Phase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OrbMotionTest {
    private fun OrbMotion.run(seconds: Float, phase: Phase, loudness: Float?, frame: Float = 1 / 60f) =
        repeat((seconds / frame).toInt()) { advance(frame, phase, loudness) }

    @Test fun followsTheVoiceAndComesToRest() {
        val motion = OrbMotion()
        motion.run(0.3f, Phase.SPEAKING, 0.8f)
        assertEquals(0.8f, motion.level, 0.02f)
        motion.run(1f, Phase.SPEAKING, 0f)
        assertEquals(0f, motion.level, 0.01f)
        assertTrue(motion.resting)
    }

    @Test fun movesWhenTheEngineKeepsItsSoundToItself() {
        val motion = OrbMotion()
        val levels = List(120) { motion.advance(1 / 60f, Phase.SPEAKING, null); motion.level }.drop(30)
        assertTrue("${levels.min()} to ${levels.max()}", levels.max() - levels.min() > 0.2f)
    }

    @Test fun ignoresSoundWhileWaiting() {
        val motion = OrbMotion()
        motion.run(1f, Phase.WAITING, 0.9f)
        assertEquals(0f, motion.level, 0.001f)
    }

    @Test fun looksTheSameAtEveryFrameRate() {
        val fast = OrbMotion().apply { run(0.1f, Phase.SPEAKING, 0.8f, frame = 0.005f) }
        val slow = OrbMotion().apply { run(0.1f, Phase.SPEAKING, 0.8f, frame = 0.02f) }
        assertEquals(fast.level, slow.level, 0.01f)
    }

    @Test fun driftsSlowlyWhenAnimationsAreOff() {
        val usual = OrbMotion().apply { run(2f, Phase.THINKING, null) }
        val calm = OrbMotion(calm = true).apply { run(2f, Phase.THINKING, null) }
        assertTrue(calm.time < usual.time / 3 && calm.sweep < usual.sweep / 3)
    }
}
