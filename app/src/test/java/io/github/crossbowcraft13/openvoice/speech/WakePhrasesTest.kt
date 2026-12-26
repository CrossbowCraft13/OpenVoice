package io.github.crossbowcraft13.openvoice.speech

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File

class WakePhrasesTest {
    private val pieces = File("src/main/assets/wake-pieces.txt").useLines { WakePieces(it) }

    /** Expected values come from the SentencePiece library with the model's own bpe.model. */
    @Test fun splitsLikeSentencePiece() {
        val expected = mapOf(
            "Hey OpenVoice" to "▁HE Y ▁O P EN ▁ VO IC E",
            "Hey Jarvis" to "▁HE Y ▁JA R VI S",
            "computer" to "▁COMP U TER",
            "Okay, Buddy" to "▁OKAY ▁BU D D Y",
            "Good morning sunshine" to "▁GOOD ▁MO R N ING ▁SU N SH IN E",
            "Yo Rocket" to "▁ Y O ▁RO CK ET",
            "Hey Zoë" to pieces.split("Hey Zoe"),
        )
        for ((phrase, split) in expected) assertEquals(phrase, split, pieces.split(phrase))
    }

    @Test fun labelsEachPhraseWithItsPosition() {
        assertEquals("▁COMP U TER @0/▁HE Y ▁JA R VI S @1", pieces.keywords(listOf("Computer", "Hey Jarvis")))
        assertEquals("▁HE Y ▁O P EN ▁ VO IC E @0", pieces.keywords(listOf("???")))
    }

    @Test fun acceptsOnlyPhrasesItCanHear() {
        val none = emptyList<String>()
        for (good in listOf("Hey Jarvis", "computer", " Ol' Buddy! ", "Hey Zoë", "X-ray Vision", "Hey OpenVoice")) {
            assertNull(good, WakePhrases.problem(good, none))
            assertNotNull(good, pieces.split(WakePhrases.tidy(good)))
        }
        for (bad in listOf("", "Max", "R2D2 robot", "Привет друг", "Hey / there", "Hey @you", "one two three four five six", "a".repeat(31))) {
            assertNotNull(bad, WakePhrases.problem(bad, none))
        }
        assertNotNull(WakePhrases.problem("hey jarvis", listOf("Hey Jarvis")))
        assertNotNull(WakePhrases.problem("Hey Nova", List(WakePhrases.MAX_PHRASES) { "Phrase" }))
        assertEquals("Hey Jarvis", WakePhrases.tidy("  “Hey   Jarvis.” "))
    }

    @Test fun removesThePhraseHoweverItWasHeard() {
        val heard = listOf(
            "Hey OpenVoice" to "Hey, open voice. What time is it?", "Hey OpenVoice" to "Hail them boys, what time is it?",
            "Hey OpenVoice" to "Hail can voice, what time is it?", "Hey OpenVoice" to "Ben Voice, what time is it?",
            "Hey Jarvis" to "Hey, Jarvis, what time is it?", "Hey Jarvis" to "They jar this. What time is it?",
            "Computer" to "Computer what time is it?", "Yo Rocket" to "You're rocket. What time is it?",
            "Yo Rocket" to "You'll rock it what time is it?", "Good morning sunshine" to "The morning sun shine, what time is it?",
            "Max Power" to "what time is it?",
        )
        for ((phrase, text) in heard) assertEquals(text, "what time is it?", WakePhrases.strip(text, phrase).lowercase())
        assertEquals("", WakePhrases.strip("Hey, Jarvis.", "Hey Jarvis"))
        assertEquals("", WakePhrases.strip("", "Hey Jarvis"))
    }
}
