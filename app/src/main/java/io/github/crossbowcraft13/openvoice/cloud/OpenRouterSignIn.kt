package io.github.crossbowcraft13.openvoice.cloud

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/**
 * Signs in to OpenRouter with the browser (OAuth with PKCE), so there is no key to copy.
 * The browser hands the result to a tiny server that listens on this phone only while signing in.
 */
class OpenRouterSignIn {
    private val verifier = random()
    private val state = random()

    /** Opens the sign-in page with [openBrowser] and returns the user's new key. */
    suspend fun run(openBrowser: (String) -> Unit): String {
        val code = withTimeoutOrNull(10 * 60_000L) { awaitCode(openBrowser) }
            ?: throw CloudException("The sign-in took too long. Please try again")
        val answer = Http.json(
            "https://openrouter.ai/api/v1/auth/keys", emptyMap(),
            JSONObject().put("code", code).put("code_verifier", verifier).put("code_challenge_method", "S256"),
        )
        return answer.optString("key").ifEmpty { throw CloudException("OpenRouter didn't finish the sign-in") }
    }

    internal fun address(port: Int): String {
        val query = mapOf(
            "callback_url" to "http://localhost:$port/callback",
            "code_challenge" to challenge(verifier),
            "code_challenge_method" to "S256",
            "key_label" to "OpenVoice",
            "state" to state,
        )
        return "https://openrouter.ai/auth?" + query.entries.joinToString("&") { "${it.key}=${URLEncoder.encode(it.value, "UTF-8")}" }
    }

    internal suspend fun awaitCode(openBrowser: (String) -> Unit): String {
        val server = withContext(Dispatchers.IO) { ServerSocket(0, 5, InetAddress.getByName("127.0.0.1")) }
        return blockingUntil(server::close) {
            openBrowser(address(server.localPort))
            var outcome: String? = null
            while (outcome == null) {
                val visitor = try {
                    server.accept()
                } catch (e: IOException) {
                    currentCoroutineContext().ensureActive()
                    throw CloudException("The sign-in was interrupted. Please try again")
                }
                outcome = visitor.use {
                    visitor.soTimeout = 5_000
                    // A browser may open a connection early and send nothing on it.
                    val line = try { visitor.getInputStream().bufferedReader().readLine() } catch (_: IOException) { null }
                    val answer = readRequest(line.orEmpty())
                    val (status, page) = when (answer) {
                        null -> "404 Not Found" to "Not found"
                        "" -> "200 OK" to "You didn't sign in. You can go back to OpenVoice."
                        else -> "200 OK" to "You're signed in. Go back to OpenVoice."
                    }
                    val body = "<!doctype html><meta name=viewport content='width=device-width'><title>OpenVoice</title><p style='font:1.5em sans-serif;margin:2em'>$page"
                    try {
                        visitor.getOutputStream().write(
                            "HTTP/1.1 $status\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: ${body.toByteArray().size}\r\nConnection: close\r\n\r\n$body".toByteArray(),
                        )
                    } catch (_: IOException) {
                        // The browser left early. The code still counts.
                    }
                    answer
                }
            }
            outcome.ifEmpty { throw CloudException("The sign-in was cancelled") }
        }
    }

    /** The code, an empty text when the user said no, or null when this is not the answer to our request. */
    internal fun readRequest(line: String): String? {
        val target = line.split(' ').takeIf { it.size == 3 && it[0] == "GET" }?.get(1) ?: return null
        if (target.substringBefore('?') != "/callback") return null
        val values = target.substringAfter('?', "").split('&').associate {
            it.substringBefore('=') to runCatching { URLDecoder.decode(it.substringAfter('=', ""), "UTF-8") }.getOrDefault("")
        }
        if (values["state"] != state) return null
        return values["code"].orEmpty()
    }

    companion object {
        private fun encode(bytes: ByteArray) = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
        private fun random() = encode(ByteArray(32).also(SecureRandom()::nextBytes))
        internal fun challenge(verifier: String) = encode(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray()))
    }
}
