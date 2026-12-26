package io.github.crossbowcraft13.openvoice.cloud

import java.net.URI

/** Services that can run a language model for OpenVoice. All of them are off until the user connects one. */
enum class Provider(val title: String, val about: String, val base: String, val keyPage: String, internal val wire: Wire) {
    OPENROUTER(
        "OpenRouter", "Claude, GPT, Gemini and hundreds more with one account. Sign in with your browser.",
        "https://openrouter.ai/api/v1", "https://openrouter.ai/settings/keys", ChatWire(keepsEverything = true, maxTokens = 8_000),
    ),
    CLAUDE("Claude", "Anthropic's models, with a Claude Console key.", "https://api.anthropic.com/v1", "https://platform.claude.com/settings/keys", ClaudeWire),
    OPENAI("OpenAI", "GPT models, with an OpenAI key.", "https://api.openai.com/v1", "https://platform.openai.com/api-keys", ResponsesWire),
    GEMINI(
        "Gemini", "Google's models, with a Google AI Studio key.",
        "https://generativelanguage.googleapis.com/v1beta/openai", "https://aistudio.google.com/apikey", ChatWire(keepsEverything = true),
    ),
    XAI("Grok", "xAI's models, with an xAI key.", "https://api.x.ai/v1", "https://console.x.ai", ChatWire()),
    GROQ("Groq", "Open models on very fast servers, with a Groq key.", "https://api.groq.com/openai/v1", "https://console.groq.com/keys", ChatWire()),
    CUSTOM(
        "Something else", "Any server that speaks the OpenAI format: Mistral, DeepSeek, Ollama, LM Studio and others.",
        "", "", ChatWire(keepsEverything = true),
    );

    companion object {
        /**
         * Cleans up a server address the user typed. Returns null when it is not usable. Plain http is
         * only accepted for the user's own network, because it would show the key and screen to others.
         */
        fun serverAddress(typed: String): String? {
            val text = typed.trim().trimEnd('/').removeSuffix("/chat/completions")
            val address = runCatching { URI(if ("://" in text) text else "https://$text") }.getOrNull() ?: return null
            val host = address.host ?: return null
            if (address.userInfo != null || address.query != null || address.fragment != null) return null
            when (address.scheme.lowercase()) {
                "https" -> Unit
                "http" -> if (!isLocal(host)) return null
                else -> return null
            }
            return address.toString().let { if (address.path.isNullOrEmpty()) "$it/v1" else it }
        }

        private fun isLocal(host: String): Boolean {
            if (host == "localhost" || host.endsWith(".local") || host == "[::1]") return true
            val parts = host.split('.').map { it.toIntOrNull() ?: return false }
            if (parts.size != 4 || parts.any { it !in 0..255 }) return false
            val (a, b) = parts
            // The last one is what private networks such as Tailscale use.
            return a == 127 || a == 10 || (a == 192 && b == 168) || (a == 172 && b in 16..31) || (a == 100 && b in 64..127)
        }
    }
}
