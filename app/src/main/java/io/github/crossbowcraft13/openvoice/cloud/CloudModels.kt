package io.github.crossbowcraft13.openvoice.cloud

import android.content.Context
import android.util.Log
import androidx.core.content.edit
import io.github.crossbowcraft13.openvoice.Settings
import io.github.crossbowcraft13.openvoice.memory.KeystoreVault
import io.github.crossbowcraft13.openvoice.memory.Vault
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONObject
import java.util.Base64

/** [context] is how many tokens the model can take in, if the service says so. */
data class CloudModel(val id: String, val title: String, val context: Int? = null)

/** The provider and model the user picked, ready to be asked. */
class CloudBrain(val provider: Provider, val model: String, private val base: String, private val key: String?, private val listedContext: Int? = null) {
    internal val wire: Wire get() = provider.wire

    /** Two brains with the same identity can share one conversation. */
    val identity: String get() = "$provider $base $model"

    /** How many tokens it can take in. Servers at home are often set to little and cut off the start without saying so. */
    val context: Int get() = listedContext ?: if (provider == Provider.CUSTOM) 16_000 else 128_000

    suspend fun ask(system: String, tools: List<ToolSpec>, history: List<JSONObject>): Reply =
        wire.read(Http.json(base + wire.path, wire.headers(key), wire.request(model, system, tools, history)))

    /** Whether the provider can search the web by itself. */
    val canResearch: Boolean get() = Research.isOffered(provider)

    /** Answers [question] from the web and lists where the answer came from. */
    suspend fun research(question: String): String {
        val call = Research.call(provider, model, key, question)
        val address = if (provider == Provider.GEMINI) base.removeSuffix("/openai") + call.path else base + call.path
        var response = Http.json(address, call.headers, call.body)
        // Claude pauses long searches. Sending its unfinished answer back lets it go on.
        repeat(3) {
            if (response.optString("stop_reason") != "pause_turn") return@repeat
            call.body.getJSONArray("messages").put(JSONObject().put("role", "assistant").put("content", response.getJSONArray("content")))
            response = Http.json(address, call.headers, call.body)
        }
        val answer = call.read(response).trim().ifEmpty { throw CloudException("The search found no answer") }
        val sources = Research.sources(response)
        return if (sources.isEmpty()) answer else answer + "\n\nSources:\n" + sources.joinToString("\n") { (title, url) -> "- $title: $url" }
    }
}

/** Which cloud provider is connected, with its key kept encrypted on the phone. */
class CloudModels(context: Context, private val settings: Settings, private val vault: Vault = KeystoreVault("openvoice-keys")) {
    private val store = context.getSharedPreferences("cloud-keys", Context.MODE_PRIVATE)
    private val connectedState = MutableStateFlow(Provider.entries.filter { store.contains(it.name) }.toSet())
    val connected: StateFlow<Set<Provider>> = connectedState

    /** Null until the user has connected a provider and picked a model. */
    val brain: CloudBrain?
        get() {
            val preferences = settings.current
            val provider = preferences.cloudProvider?.takeIf { it in connectedState.value } ?: return null
            return CloudBrain(provider, preferences.cloudModel ?: return null, base(provider) ?: return null, key(provider), preferences.cloudContext)
        }

    private fun base(provider: Provider) = if (provider == Provider.CUSTOM) settings.current.customServer else provider.base

    private fun key(provider: Provider): String? = try {
        store.getString(provider.name, null)?.let { String(vault.open(Base64.getDecoder().decode(it))) }
    } catch (e: Exception) {
        Log.w("OpenVoice", "The saved key could not be read", e)
        null
    }

    /** Checks [key] by listing the models it can use, then saves it. An empty key is fine for a server at home. */
    suspend fun connect(provider: Provider, key: String, server: String? = null): Result<List<CloudModel>> = attempt {
        val base = if (provider == Provider.CUSTOM) {
            Provider.serverAddress(server.orEmpty())
                ?: throw CloudException("That address can't be used. It has to start with https, or be on your own network")
        } else provider.base
        val clean = key.trim()
        if (clean.any { it.isWhitespace() || it.code !in 33..126 }) throw CloudException("That doesn't look like a key")
        // OpenRouter shows its models to everyone, so its key needs a check of its own.
        if (provider == Provider.OPENROUTER) Http.json("$base/key", provider.wire.headers(clean))
        val models = list(provider, base, clean)
        store.edit { putString(provider.name, Base64.getEncoder().encodeToString(vault.seal(clean.toByteArray()))) }
        connectedState.value += provider
        settings.update {
            val first = models.firstOrNull { model -> provider == Provider.CLAUDE && model.id == DEFAULT_CLAUDE }
            it.copy(
                cloudProvider = provider,
                cloudModel = first?.id,
                cloudContext = first?.context,
                customServer = if (provider == Provider.CUSTOM) base else it.customServer,
            )
        }
        models
    }

    fun disconnect(provider: Provider) {
        store.edit { remove(provider.name) }
        connectedState.value -= provider
        if (settings.current.cloudProvider == provider) settings.update { it.copy(cloudProvider = null, cloudModel = null, cloudContext = null) }
    }

    suspend fun models(provider: Provider): Result<List<CloudModel>> = attempt {
        list(provider, base(provider) ?: throw CloudException("No server is set"), key(provider))
    }

    private suspend fun list(provider: Provider, base: String, key: String?): List<CloudModel> {
        val query = if (provider == Provider.CLAUDE) "?limit=1000" else ""
        return readModels(Http.json("$base/models$query", provider.wire.headers(key)))
    }

    private suspend fun <T> attempt(action: suspend () -> T): Result<T> = try {
        Result.success(action())
    } catch (e: CloudException) {
        Result.failure(e)
    }

    companion object {
        private const val DEFAULT_CLAUDE = "claude-opus-5-6"
        private val otherJobs = Regex("embed|whisper|tts|dall-e|image|audio|moderation|realtime|transcribe|speech|sora|veo|imagen|guard", RegexOption.IGNORE_CASE)

        /** The names different services use for how much a model can take in. */
        private val contextNames = listOf("context_length", "context_window", "max_context_length", "max_model_len", "max_input_tokens")

        /** The models that can hold a conversation, leaving out the ones known not to use tools. */
        internal fun readModels(response: JSONObject): List<CloudModel> {
            val data = response.optJSONArray("data") ?: throw CloudException("That server didn't list any models")
            return List(data.length()) { data.getJSONObject(it) }
                .filter { model ->
                    val abilities = model.optJSONArray("supported_parameters") ?: return@filter !otherJobs.containsMatchIn(model.getString("id"))
                    (0 until abilities.length()).any { abilities.optString(it) == "tools" }
                }
                .map { model ->
                    val id = model.getString("id").removePrefix("models/")
                    CloudModel(id, model.optString("display_name").ifEmpty { model.optString("name") }.ifEmpty { id }, contextNames.map(model::optInt).firstOrNull { it > 0 })
                }
        }
    }
}
