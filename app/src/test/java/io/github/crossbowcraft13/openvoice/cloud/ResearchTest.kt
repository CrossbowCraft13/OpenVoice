package io.github.crossbowcraft13.openvoice.cloud

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ResearchTest {
    private fun call(provider: Provider, model: String = "m") = Research.call(provider, model, "key", "Who won?")
    private fun tool(provider: Provider) = call(provider).body.getJSONArray("tools").getJSONObject(0)

    @Test fun `each provider is asked for its own search`() {
        assertEquals("web_search_20250305", tool(Provider.CLAUDE).getString("type"))
        assertEquals("web_search", tool(Provider.OPENAI).getString("type"))
        assertEquals("web_search", tool(Provider.XAI).getString("type"))
        assertEquals("openrouter:web_search", tool(Provider.OPENROUTER).getString("type"))
        assertEquals("browser_search", tool(Provider.GROQ).getString("type"))
        assertTrue(tool(Provider.GEMINI).has("google_search"))
        assertFalse(Research.isOffered(Provider.CUSTOM))
        assertEquals("/models/gemini-3.8-flash:generateContent", call(Provider.GEMINI, "gemini-3.8-flash").path)
        assertEquals(mapOf("x-goog-api-key" to "key"), call(Provider.GEMINI).headers)
        assertEquals("openai/gpt-oss-20b", call(Provider.GROQ, "openai/gpt-oss-20b").body.getString("model"))
        assertEquals("openai/gpt-oss-120b", call(Provider.GROQ, "llama").body.getString("model"))
    }

    @Test fun `answers and sources are found in every format`() {
        val claude = JSONObject(
            """{"stop_reason":"end_turn","content":[{"type":"server_tool_use","id":"s","name":"web_search","input":{"query":"x"}},
            {"type":"web_search_tool_result","tool_use_id":"s","content":[{"type":"web_search_result","url":"https://a.example/1","title":"One","encrypted_content":"zz"}]},
            {"type":"text","text":"Spain won.","citations":[{"type":"web_search_result_location","url":"https://a.example/1","title":"One"}]}]}""",
        )
        assertEquals("Spain won.", call(Provider.CLAUDE).read(claude))
        assertEquals(listOf("One" to "https://a.example/1"), Research.sources(claude))

        val openai = JSONObject(
            """{"status":"completed","output":[{"type":"web_search_call","status":"completed"},{"type":"message","content":[{"type":"output_text","text":"Spain.",
            "annotations":[{"type":"url_citation","url":"https://b.example","title":"Two"}]}]}]}""",
        )
        assertEquals("Spain.", call(Provider.OPENAI).read(openai))
        assertEquals(listOf("Two" to "https://b.example"), Research.sources(openai))

        val gemini = JSONObject(
            """{"candidates":[{"content":{"role":"model","parts":[{"text":"hmm","thought":true},{"text":"Spain"}]},
            "groundingMetadata":{"groundingChunks":[{"web":{"uri":"https://c.example","title":"Three"}}]}}]}""",
        )
        assertEquals("Spain", call(Provider.GEMINI).read(gemini))
        assertEquals(listOf("Three" to "https://c.example"), Research.sources(gemini))

        val groq = JSONObject("""{"choices":[{"finish_reason":"stop","message":{"role":"assistant","content":"Spain${"\u3010"}2†L6-L10${"\u3011"}."}}]}""")
        assertEquals("Spain.", call(Provider.GROQ).read(groq))
    }
}
