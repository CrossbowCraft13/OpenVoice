package io.github.crossbowcraft13.openvoice.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.crossbowcraft13.openvoice.OpenVoiceApp
import io.github.crossbowcraft13.openvoice.R
import io.github.crossbowcraft13.openvoice.cloud.CloudException
import io.github.crossbowcraft13.openvoice.cloud.CloudModel
import io.github.crossbowcraft13.openvoice.cloud.OpenRouterSignIn
import io.github.crossbowcraft13.openvoice.cloud.Provider
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Connecting a provider and picking one of its models. */
@Composable
fun CloudScreen(app: OpenVoiceApp, onBack: () -> Unit) {
    val preferences by app.settings.flow.collectAsStateWithLifecycle()
    val connected by app.cloud.connected.collectAsStateWithLifecycle()
    var adding by rememberSaveable { mutableStateOf<Provider?>(null) }
    val current = preferences.cloudProvider

    Page("Cloud model", onBack) {
        LazyColumn(Modifier.fillMaxSize().padding(horizontal = 24.dp).imePadding()) {
            item {
                Text(
                    "Your questions and tasks, and what you said earlier in the chat, are sent to the service you connect, which may charge you for them. " +
                        "Your sign-in or key is stored encrypted on this phone.",
                    Modifier.padding(vertical = 8.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            items(Provider.entries, key = { it.name }) { provider ->
                Column(Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Column(Modifier.weight(1f)) {
                            Text(provider.title, style = MaterialTheme.typography.titleMedium)
                            Text(provider.about, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        when {
                            provider in connected && provider != current ->
                                TextButton({ app.settings.update { it.copy(cloudProvider = provider, cloudModel = null, cloudContext = null) } }) { Text("Use") }
                            provider !in connected && adding != provider -> TextButton({ adding = provider }) { Text("Connect") }
                        }
                        if (provider in connected) TextButton({ app.cloud.disconnect(provider) }) { Text("Disconnect") }
                    }
                    if (adding == provider && provider !in connected) Connect(app, provider) { adding = null }
                }
                if (provider == current && provider in connected) ModelPicker(app, provider, preferences.cloudModel)
                HorizontalDivider()
            }
        }
    }
}

@Composable
private fun Connect(app: OpenVoiceApp, provider: Provider, onDone: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // Not saved, so a key never ends up in Android's record of this screen.
    var key by remember { mutableStateOf("") }
    var server by rememberSaveable { mutableStateOf("") }
    var problem by remember { mutableStateOf<String?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }

    fun work(action: suspend () -> Result<*>) {
        problem = null
        job = scope.launch {
            action().fold({ onDone() }, { problem = it.message })
            job = null
        }
    }

    fun open(address: String) = try {
        context.startActivity(Intent(Intent.ACTION_VIEW, address.toUri()))
    } catch (_: ActivityNotFoundException) {
        problem = "I couldn't find a web browser."
    }

    Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (provider == Provider.OPENROUTER) {
            Button(
                {
                    work {
                        try {
                            app.cloud.connect(provider, OpenRouterSignIn().run(::open))
                        } catch (e: CloudException) {
                            Result.failure<Unit>(e)
                        }
                    }
                },
                enabled = job == null,
            ) { Text("Sign in with OpenRouter") }
            Text("Or paste a key:", style = MaterialTheme.typography.bodyMedium)
        }
        if (provider == Provider.CUSTOM) OutlinedTextField(
            server, { server = it }, Modifier.fillMaxWidth(), label = { Text("Server address") }, singleLine = true,
            placeholder = { Text("http://192.168.1.20:11434/v1") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false),
        )
        OutlinedTextField(
            key, { key = it }, Modifier.fillMaxWidth(), singleLine = true,
            label = { Text(if (provider == Provider.CUSTOM) "Key, if it needs one" else "Key") },
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                { work { app.cloud.connect(provider, key, server) } },
                enabled = job == null && if (provider == Provider.CUSTOM) server.isNotBlank() else key.isNotBlank(),
            ) { Text("Connect") }
            if (provider.keyPage.isNotEmpty()) TextButton({ open(provider.keyPage) }) { Text("Get a key") }
            TextButton({ job?.cancel(); onDone() }) { Text("Cancel") }
        }
        if (job != null) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            if (provider == Provider.OPENROUTER) Text(
                "If the browser keeps loading after you approve, switch back to OpenVoice.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        problem?.let { Text("${it.trimEnd('.')}.", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
    }
}

@Composable
private fun ModelPicker(app: OpenVoiceApp, provider: Provider, selected: String?) {
    var search by rememberSaveable(provider) { mutableStateOf("") }
    var models by remember(provider) { mutableStateOf<List<CloudModel>?>(null) }
    var problem by remember(provider) { mutableStateOf<String?>(null) }
    LaunchedEffect(provider) { app.cloud.models(provider).fold({ models = it }, { problem = it.message }) }

    Column(Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
        Text(if (selected == null) "Pick a model" else "Using $selected", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
        val all = models
        when {
            problem != null -> Text("$problem.", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
            all == null -> LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 12.dp))
            else -> {
                if (all.size > SHOWN) OutlinedTextField(
                    search, { search = it }, Modifier.fillMaxWidth(), singleLine = true, placeholder = { Text("Search ${all.size} models") },
                    keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
                )
                val words = search.trim().split(' ')
                val found = all.filter { model -> words.all { model.id.contains(it, true) || model.title.contains(it, true) } }
                for (model in found.take(SHOWN)) Row(
                    Modifier.fillMaxWidth()
                        .clickable(role = Role.RadioButton) { app.settings.update { it.copy(cloudModel = model.id, cloudContext = model.context) } }
                        .heightIn(min = 48.dp).padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(model.title, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                    if (model.id == selected) Icon(painterResource(R.drawable.ic_check), "In use", tint = MaterialTheme.colorScheme.primary)
                }
                if (found.isEmpty()) Text("No model matches.", style = MaterialTheme.typography.bodyMedium)
                if (found.size > SHOWN) Text("${found.size - SHOWN} more. Search to find them.", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

private const val SHOWN = 8
