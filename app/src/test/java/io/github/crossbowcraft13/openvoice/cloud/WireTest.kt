package io.github.crossbowcraft13.openvoice.cloud

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class WireTest {
    private val tools = listOf(ToolSpec("tap", "Taps", JSONObject("""{"type":"object","properties":{}}""")))
    private fun answer(call: ToolCall, jpeg: ByteArray? = null) = ToolResult(call, "ok", jpeg = jpeg)

    @Test fun `Claude keeps its reasoning and gets results with pictures`() {
        val reply = ClaudeWire.read(
            JSONObject(
                """{"stop_reason":"tool_use","content":[{"type":"thinking","thinking":"","signature":"abc"},{"type":"text","text":"On it."},
                {"type":"tool_use","id":"t1","name":"tap","input":{"item":3}}]}""",
            ),
        )
        assertEquals("On it.", reply.text)
        assertEquals(3, reply.calls.single().input!!.getInt("item"))
        assertEquals("abc", reply.history.single().getJSONArray("content").getJSONObject(0).getString("signature"))

        val result = ClaudeWire.results(listOf(answer(reply.calls[0], byteArrayOf(1)))).single().getJSONArray("content").getJSONObject(0)
        assertEquals("t1", result.getString("tool_use_id"))
        assertEquals("image", result.getJSONArray("content").getJSONObject(1).getString("type"))

        val request = ClaudeWire.request("claude-opus-5-6", "system", tools, reply.history)
        assertEquals("tap", request.getJSONArray("tools").getJSONObject(0).getString("name"))
        for (removed in listOf("temperature", "thinking", "tool_choice")) assertFalse(request.has(removed))
    }

    @Test fun `Claude's refusals and cut off answers are errors`() {
        assertThrows(CloudException::class.java) { ClaudeWire.read(JSONObject("""{"stop_reason":"refusal","content":[]}""")) }
        assertThrows(CloudException::class.java) {
            ClaudeWire.read(JSONObject("""{"stop_reason":"max_tokens","content":[{"type":"tool_use","id":"a","name":"tap","input":{}}]}"""))
        }
    }

    private val chatAnswer = JSONObject(
        """{"choices":[{"finish_reason":"tool_calls","message":{"role":"assistant","content":null,"refusal":null,"reasoning_details":[{"data":"x"}],
        "tool_calls":[{"id":"c1","type":"function","function":{"name":"tap","arguments":"{\"item\":2}"},"extra_content":{"google":{"thought_signature":"s"}}}]}}]}""",
    )

    @Test fun `chat answers keep signatures and drop what strict services refuse`() {
        val open = ChatWire(keepsEverything = true).read(chatAnswer)
        assertEquals("", open.text)
        assertEquals(2, open.calls.single().input!!.getInt("item"))
        assertTrue(open.history.single().has("reasoning_details"))
        assertFalse(open.history.single().has("refusal"))
        assertTrue(open.history.single().toString().contains("thought_signature"))
        assertFalse(ChatWire().read(chatAnswer).history.single().has("reasoning_details"))
    }

    @Test fun `chat pictures follow all tool results`() {
        val call = ToolCall("c1", "tap", JSONObject())
        val messages = ChatWire().results(listOf(answer(call, byteArrayOf(1)), answer(ToolCall("c2", "tap", JSONObject()))))
        assertEquals(listOf("tool", "tool", "user"), messages.map { it.getString("role") })
        assertTrue(messages.last().toString().contains("data:image"))
    }

    @Test fun `broken arguments are reported instead of guessed`() {
        val broken = JSONObject("""{"choices":[{"message":{"content":"","tool_calls":[{"id":"c","function":{"name":"tap","arguments":"{\"item\":"}}]}}]}""")
        assertNull(ChatWire().read(broken).calls.single().input)
    }

    @Test fun `errors inside a successful chat answer are noticed`() {
        val e = assertThrows(CloudException::class.java) { ChatWire().read(JSONObject("""{"choices":[{"error":{"message":"Provider down"}}]}""")) }
        assertEquals("Provider down", e.message)
    }

    @Test fun `OpenAI's items are sent back complete`() {
        val reply = ResponsesWire.read(
            JSONObject(
                """{"status":"completed","error":null,"output":[{"type":"reasoning","encrypted_content":"e"},
                {"type":"message","role":"assistant","content":[{"type":"output_text","text":"Hi."}]},
                {"type":"function_call","call_id":"f1","name":"tap","arguments":"{}"}]}""",
            ),
        )
        assertEquals("Hi.", reply.text)
        assertEquals(3, reply.history.size)
        val result = ResponsesWire.results(listOf(answer(reply.calls.single(), byteArrayOf(1)))).single()
        assertEquals("f1", result.getString("call_id"))
        assertEquals("input_image", result.getJSONArray("output").getJSONObject(1).getString("type"))
        assertFalse(ResponsesWire.request("m", "s", tools, reply.history).getBoolean("store"))
    }
}
