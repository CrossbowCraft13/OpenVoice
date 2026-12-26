package io.github.crossbowcraft13.openvoice.speech

import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.util.Locale
import kotlin.math.abs

class VoicesTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun startsWithAShortPieceAndThenFillsUp() {
        val text = "Here is the first sentence of it. Then the second one follows. And a third."
        assertEquals(
            listOf("Here is the first sentence of it.", "Then the second one follows. And a third."),
            speechParts(text),
        )
        assertEquals(listOf("Okay. Volume up."), speechParts("Okay. Volume up."))
    }

    @Test fun cutsLongSentencesWithoutLosingWords() {
        val long = "one two three, " + "four five six ".repeat(30) + "end."
        val parts = speechParts(long)
        assertTrue(parts.all { it.length <= 160 })
        assertEquals(long.split(Regex("\\s+")), parts.joinToString(" ").split(" "))
        assertEquals(400, speechParts("x".repeat(400)).sumOf { it.length })
    }

    @Test fun leavesOutWhatHasNoSound() {
        assertEquals(emptyList<String>(), speechParts(" ... \uD83D\uDE00"))
        assertEquals(listOf("Done."), speechParts("Done. \uD83D\uDE00"))
    }

    @Test fun trimsSilenceAndEvensOutLoudness() {
        val quiet = FloatArray(3000).also { for (i in 1000 until 2000) it[i] = if (i % 2 == 0) 0.05f else -0.05f }
        val tidy = tidy(quiet, 1000)
        assertEquals(50 + 1000 + 200 - 1, tidy.size)
        assertTrue(tidy.maxOf { abs(it) } in 0.09f..0.95f)
        assertEquals(0, tidy(FloatArray(100), 1000).size)
    }

    @Test fun everyVoiceHasItsOwnSpeaker() {
        assertEquals((0..9).toList(), NaturalVoice.entries.map { it.speaker }.sorted())
        assertEquals(NaturalVoice.ATLAS, NaturalVoice.find("ATLAS"))
        assertEquals(null, NaturalVoice.find("en-us-x-iom-local"))
        assertEquals(null, NaturalVoice.find(null))
    }

    @Test fun namesPhoneVoicesByCountry() {
        val voices = listOf(
            "en-US-language" to Locale.US, "en-us-x-b-local" to Locale.US, "en-us-x-a-local" to Locale.US, "en-gb-x-c-local" to Locale.UK,
        )
        assertEquals(
            listOf("en-gb-x-c-local" to "United Kingdom", "en-us-x-a-local" to "United States 1", "en-us-x-b-local" to "United States 2"),
            nameVoices(voices).map { it.id to it.title },
        )
        assertEquals(1, nameVoices(voices.take(1)).size)
    }

    @Test fun unpacksOnlyTheVoiceFiles() {
        val into = folder.newFolder("pack")
        unpackVoices(archive(VOICE_FILES.map { "pack/$it" } + "pack/README.md" + "../../evil.txt").inputStream(), into)
        assertEquals(VOICE_FILES, into.list()!!.toSet())
        assertEquals("pack/voice.bin", into.resolve("voice.bin").readText())
    }

    @Test fun refusesAnIncompletePack() {
        assertThrows(IllegalStateException::class.java) {
            unpackVoices(archive(listOf("pack/voice.bin")).inputStream(), folder.newFolder("pack"))
        }
    }

    /** Every file contains its own path. */
    private fun archive(paths: List<String>): ByteArray {
        val bytes = ByteArrayOutputStream()
        TarArchiveOutputStream(BZip2CompressorOutputStream(bytes)).use { tar ->
            for (path in paths) {
                tar.putArchiveEntry(TarArchiveEntry(path).apply { size = path.length.toLong() })
                tar.write(path.toByteArray())
                tar.closeArchiveEntry()
            }
        }
        return bytes.toByteArray()
    }
}
