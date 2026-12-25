package io.github.crossbowcraft13.openvoice.assistant

import io.github.crossbowcraft13.openvoice.command.ClockTime
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalTime

class AssistantTextTest {
    @Test fun alarmsWithoutAmOrPmPickTheNextOne() {
        val half7 = ClockTime(7, 30, explicit = false)
        assertEquals(ClockTime(7, 30), Assistant.nextOccurrence(half7, LocalTime.of(23, 0)))
        assertEquals(ClockTime(19, 30), Assistant.nextOccurrence(half7, LocalTime.of(12, 0)))
        assertEquals(ClockTime(19, 30), Assistant.nextOccurrence(half7, LocalTime.of(7, 30)))
        assertEquals(ClockTime(0, 15), Assistant.nextOccurrence(ClockTime(12, 15, explicit = false), LocalTime.of(20, 0)))
    }

    @Test fun durations() {
        assertEquals("1 minute", Assistant.speakDuration(60))
        assertEquals("1 hour, 1 minute and 5 seconds", Assistant.speakDuration(3665))
    }

    @Test fun streamedReplyIsSpokenBySentence() {
        val reply = ReplyText()
        val spoken = listOf("The sky", " is blue.", " Light", " scatters", " 3.5 times", " more! Yes").map(reply::add)
        assertEquals(listOf("", "", "The sky is blue.", "", "", "Light scatters 3.5 times more!"), spoken)
        assertEquals("Yes", reply.finish())
        assertEquals("The sky is blue. Light scatters 3.5 times more! Yes", reply.shown)
    }

    @Test fun reasoningStaysHidden() {
        val reply = ReplyText()
        assertEquals("", listOf("<th", "ink>", "Hmm. Let me see. ", "</think>").joinToString("") { reply.add(it) })
        reply.add("Paris.")
        assertEquals("Paris.", reply.shown)
        assertEquals("Paris.", reply.finish())
    }
}
