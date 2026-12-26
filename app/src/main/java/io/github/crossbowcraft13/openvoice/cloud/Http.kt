package io.github.crossbowcraft13.openvoice.cloud

import android.util.Log
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** A failed request, worded so that it can be spoken to the user. */
class CloudException(message: String, val status: Int = 0) : Exception(message)

/** Runs blocking network code. Such code does not notice cancellation, so [close] ends it from outside. */
internal suspend fun <T> blockingUntil(close: () -> Unit, block: suspend () -> T): T = withContext(Dispatchers.IO) {
    val watcher = launch(start = CoroutineStart.UNDISPATCHED) {
        try {
            awaitCancellation()
        } finally {
            close()
        }
    }
    try {
        block()
    } finally {
        watcher.cancel()
    }
}

internal object Http {
    /** Sends [body] as JSON, or fetches when it is null. Tries again when the service is briefly unavailable. */
    suspend fun json(url: String, headers: Map<String, String>, body: JSONObject? = null): JSONObject {
        var attempt = 0
        while (true) {
            val wait = try {
                return once(url, headers, body)
            } catch (e: Busy) {
                if (attempt >= 2 || e.waitSeconds > 20) throw CloudException(e.message!!, e.status)
                maxOf(e.waitSeconds, 1 shl attempt)
            }
            attempt++
            delay(wait * 1_000L)
        }
    }

    private class Busy(message: String, val status: Int, val waitSeconds: Int) : Exception(message)

    private suspend fun once(url: String, headers: Map<String, String>, body: JSONObject?): JSONObject {
        val connection = URL(url).openConnection() as HttpURLConnection
        return blockingUntil(connection::disconnect) { exchange(connection, headers, body) }
    }

    private suspend fun exchange(connection: HttpURLConnection, headers: Map<String, String>, body: JSONObject?): JSONObject {
        try {
            connection.connectTimeout = 15_000
            connection.readTimeout = 180_000
            // A redirect would carry the key to another address.
            connection.instanceFollowRedirects = false
            connection.setRequestProperty("Accept", "application/json")
            headers.forEach(connection::setRequestProperty)
            if (body != null) {
                val bytes = body.toString().toByteArray()
                connection.requestMethod = "POST"
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json")
                connection.setFixedLengthStreamingMode(bytes.size)
                connection.outputStream.use { it.write(bytes) }
            }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val text = stream?.use { it.readBytes().toString(Charsets.UTF_8) }.orEmpty()
            if (status in 200..299) {
                return try {
                    JSONObject(text)
                } catch (_: JSONException) {
                    throw CloudException("The answer was not in a format OpenVoice understands", status)
                }
            } else {
                val message = explain(status, text)
                if (status == 429 || status >= 500) throw Busy(message, status, connection.getHeaderField("Retry-After")?.toIntOrNull() ?: 0)
                throw CloudException(message, status)
            }
        } catch (e: IOException) {
            currentCoroutineContext().ensureActive()
            Log.w("OpenVoice", "Request failed", e)
            throw CloudException("I couldn't reach the cloud model. Check your connection")
        }
    }

    internal fun explain(status: Int, body: String): String {
        val detail = runCatching {
            val error = JSONObject(body).opt("error")
            (error as? JSONObject)?.optString("message") ?: error as? String
        }.getOrNull()?.trim()?.trimEnd('.')?.take(200).orEmpty()
        return when (status) {
            401, 403 -> "The service didn't accept your sign-in or key"
            402 -> "Your account with this service is out of credit"
            429 -> "The service says you've reached its limit for now"
            in 500..599 -> "The service is having trouble right now"
            else -> if (detail.isEmpty()) "The service answered with error $status" else "The service said: $detail"
        }
    }
}
