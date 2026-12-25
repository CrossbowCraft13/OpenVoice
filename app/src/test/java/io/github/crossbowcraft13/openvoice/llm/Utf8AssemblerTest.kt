package io.github.crossbowcraft13.openvoice.llm

import org.junit.Assert.assertEquals
import org.junit.Test

class Utf8AssemblerTest {
    @Test fun charactersSplitAcrossTokensStayWhole() {
        val text = "Caffè, 日本 and 🎉!"
        for (size in 1..5) {
            val pieces = mutableListOf<String>()
            val assembler = Utf8Assembler { pieces += it }
            text.toByteArray().toList().chunked(size).forEach { assembler.onBytes(it.toByteArray()) }
            assembler.finish()
            assertEquals(text, pieces.joinToString(""))
        }
    }
}
