package io.github.crossbowcraft13.openvoice.cloud

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.util.Base64

class ToolSpec(val name: String, val about: String, val parameters: JSONObject)

/** [input] is null when the model wrote something that is not valid JSON. */
class ToolCall(val id: String, val name: String, val input: JSONObject?)

class ToolResult(val call: ToolCall, val text: String, val failed: Boolean = false, val jpeg: ByteArray? = null)

/** What a model answered. [history] holds the same answer in the provider's own format, to send back next time. */
class Reply(val text: String, val calls: List<ToolCall>, val history: List<JSONObject>)

/**
 * One provider's request format. Conversations are kept in that format and only ever added to:
 * several providers sign their models' reasoning and refuse it when earlier messages have changed.
 */
interface Wire {
    val path: String
    fun headers(key: String?): Map<String, String>
    fun request(model: String, system: String, tools: List<ToolSpec>, history: List<JSONObject>): JSONObject
    fun user(text: String): JSONObject
    fun results(results: List<ToolResult>): List<JSONObject>
    fun read(response: JSONObject): Reply
}

private fun bearer(key: String?) = if (key.isNullOrEmpty()) emptyMap() else mapOf("Authorization" to "Bearer $key")
private fun dataUrl(jpeg: ByteArray) = "data:image/jpeg;base64," + Base64.getEncoder().encodeToString(jpeg)
private fun JSONArray?.objects(): List<JSONObject> = this?.let { all -> List(all.length()) { all.optJSONObject(it) }.filterNotNull() }.orEmpty()

/** Some services refuse an empty list. */
private fun JSONObject.putTools(tools: List<ToolSpec>, format: (ToolSpec) -> JSONObject): JSONObject =
    if (tools.isEmpty()) this else put("tools", JSONArray(tools.map(format)))

/** Unlike optString, never turns a JSON null into the word "null". */
private fun JSONObject.text(name: String): String = if (isNull(name)) "" else optString(name)

private fun parse(arguments: String): JSONObject? =
    if (arguments.isBlank()) JSONObject() else try { JSONObject(arguments) } catch (_: JSONException) { null }

/** Anthropic's Messages format. */
object ClaudeWire : Wire {
    override val path = "/messages"
    override fun headers(key: String?) = mapOf("x-api-key" to key.orEmpty(), "anthropic-version" to "2026-10-21")

    override fun request(model: String, system: String, tools: List<ToolSpec>, history: List<JSONObject>): JSONObject = JSONObject()
        .put("model", model)
        .put("max_tokens", 16_000)
        .put("cache_control", JSONObject().put("type", "ephemeral"))
        .put("system", system)
        .putTools(tools) { JSONObject().put("name", it.name).put("description", it.about).put("input_schema", it.parameters) }
        .put("messages", JSONArray(history))

    override fun user(text: String): JSONObject = JSONObject().put("role", "user").put("content", text)

    override fun results(results: List<ToolResult>): List<JSONObject> = listOf(
        JSONObject().put("role", "user").put("content", JSONArray(results.map { result ->
            val content = JSONArray().put(JSONObject().put("type", "text").put("text", result.text))
            if (result.jpeg != null) content.put(
                JSONObject().put("type", "image").put(
                    "source",
                    JSONObject().put("type", "base64").put("media_type", "image/jpeg").put("data", Base64.getEncoder().encodeToString(result.jpeg)),
                ),
            )
            JSONObject().put("type", "tool_result").put("tool_use_id", result.call.id).put("content", content).put("is_error", result.failed)
        })),
    )

    override fun read(response: JSONObject): Reply {
        when (response.optString("stop_reason")) {
            "refusal" -> throw CloudException("Claude declined to help with that")
            "max_tokens", "model_context_window_exceeded" -> throw CloudException("That was too long for the model")
        }
        val content = response.optJSONArray("content") ?: throw CloudException("The model sent an empty answer")
        val blocks = content.objects()
        return Reply(
            blocks.filter { it.optString("type") == "text" }.joinToString("") { it.text("text") },
            blocks.filter { it.optString("type") == "tool_use" }.map { ToolCall(it.getString("id"), it.getString("name"), it.optJSONObject("input")) },
            // An empty answer may not be sent back.
            if (blocks.isEmpty()) emptyList() else listOf(JSONObject().put("role", "assistant").put("content", content)),
        )
    }
}

/**
 * The chat completions format most providers copy from OpenAI.
 *
 * With [keepsEverything], extra fields of an answer are sent back too. Gemini, DeepSeek and the
 * models behind OpenRouter need their own reasoning returned. Stricter services reject unknown fields.
 */
class ChatWire(private val keepsEverything: Boolean = false, private val maxTokens: Int? = null) : Wire {
    override val path = "/chat/completions"
    override fun headers(key: String?) = bearer(key)

    override fun request(model: String, system: String, tools: List<ToolSpec>, history: List<JSONObject>): JSONObject = JSONObject()
        .put("model", model)
        .put("messages", JSONArray(listOf(JSONObject().put("role", "system").put("content", system)) + history))
        .putTools(tools) {
            JSONObject().put("type", "function")
                .put("function", JSONObject().put("name", it.name).put("description", it.about).put("parameters", it.parameters))
        }
        .apply { if (maxTokens != null) put("max_tokens", maxTokens) }

    override fun user(text: String): JSONObject = JSONObject().put("role", "user").put("content", text)

    override fun results(results: List<ToolResult>): List<JSONObject> {
        val messages = results.map { JSONObject().put("role", "tool").put("tool_call_id", it.call.id).put("content", it.text) }
        // Tool messages can only hold text here, so pictures follow in a message of their own.
        val pictures = results.mapNotNull { it.jpeg }
        if (pictures.isEmpty()) return messages
        val content = JSONArray().put(JSONObject().put("type", "text").put("text", "The screenshot:"))
        for (jpeg in pictures) content.put(JSONObject().put("type", "image_url").put("image_url", JSONObject().put("url", dataUrl(jpeg))))
        return messages + JSONObject().put("role", "user").put("content", content)
    }

    override fun read(response: JSONObject): Reply {
        val choice = response.optJSONArray("choices").objects().firstOrNull()
        // OpenRouter reports some failures inside a successful response.
        (choice?.optJSONObject("error") ?: response.optJSONObject("error"))?.let { throw CloudException(it.text("message").ifEmpty { "The model failed" }) }
        val message = choice?.optJSONObject("message") ?: throw CloudException("The model sent an empty answer")
        when (choice.optString("finish_reason")) {
            "length" -> throw CloudException("That was too long for the model")
            "content_filter" -> throw CloudException("The model declined to help with that")
        }
        val calls = message.optJSONArray("tool_calls").objects().map {
            val function = it.getJSONObject("function")
            ToolCall(it.text("id"), function.getString("name"), parse(function.text("arguments")))
        }
        val kept = JSONObject().put("role", "assistant").put("content", if (message.isNull("content")) JSONObject.NULL else message.get("content"))
        for (name in message.keys()) {
            if (!message.isNull(name) && (keepsEverything || name == "tool_calls")) kept.put(name, message.get(name))
        }
        if (calls.isEmpty()) kept.remove("tool_calls")
        val text = message.text("content")
        return Reply(text, calls, if (calls.isEmpty() && text.isEmpty()) emptyList() else listOf(kept))
    }
}

/** OpenAI's Responses format. Their newest models only accept tools here. */
object ResponsesWire : Wire {
    override val path = "/responses"
    override fun headers(key: String?) = bearer(key)

    override fun request(model: String, system: String, tools: List<ToolSpec>, history: List<JSONObject>): JSONObject = JSONObject()
        .put("model", model)
        .put("instructions", system)
        .put("input", JSONArray(history))
        .put("store", false)
        .putTools(tools) {
            JSONObject().put("type", "function").put("name", it.name).put("description", it.about)
                .put("parameters", it.parameters).put("strict", false)
        }

    override fun user(text: String): JSONObject = JSONObject().put("role", "user").put("content", text)

    override fun results(results: List<ToolResult>): List<JSONObject> = results.map { result ->
        val output: Any = if (result.jpeg == null) result.text else JSONArray()
            .put(JSONObject().put("type", "input_text").put("text", result.text))
            .put(JSONObject().put("type", "input_image").put("image_url", dataUrl(result.jpeg)))
        JSONObject().put("type", "function_call_output").put("call_id", result.call.id).put("output", output)
    }

    override fun read(response: JSONObject): Reply {
        response.optJSONObject("error")?.let { throw CloudException(it.text("message").ifEmpty { "The model failed" }) }
        if (response.optString("status") == "incomplete") throw CloudException("That was too long for the model")
        val output = response.optJSONArray("output").objects()
        val parts = output.filter { it.optString("type") == "message" }.flatMap { it.optJSONArray("content").objects() }
        return Reply(
            parts.joinToString("") { if (it.optString("type") == "refusal") it.text("refusal") else it.text("text") },
            output.filter { it.optString("type") == "function_call" }.map { ToolCall(it.getString("call_id"), it.getString("name"), parse(it.text("arguments"))) },
            output,
        )
    }
}
