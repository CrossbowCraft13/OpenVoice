package io.github.crossbowcraft13.openvoice.speech

import org.junit.Assert.assertArrayEquals
import org.junit.Test

class RecentAudioTest {
    @Test fun keepsOnlyTheNewestSamplesInOrder() {
        val recent = RecentAudio(4)
        recent.add(floatArrayOf(1f, 2f))
        assertArrayEquals(floatArrayOf(1f, 2f), recent.snapshot(), 0f)
        recent.add(floatArrayOf(3f, 4f, 5f, 6f, 7f))
        assertArrayEquals(floatArrayOf(4f, 5f, 6f, 7f), recent.snapshot(), 0f)
        assertArrayEquals(floatArrayOf(6f, 7f), recent.snapshot(most = 2), 0f)
        recent.clear()
        assertArrayEquals(floatArrayOf(), recent.snapshot(), 0f)
    }
}
