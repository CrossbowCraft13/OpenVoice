package io.github.crossbowcraft13.openvoice.cloud

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import kotlin.concurrent.thread

class CloudTest {
    @Test fun `server addresses are completed and checked`() {
        assertEquals("https://api.mistral.ai/v1", Provider.serverAddress(" https://api.mistral.ai/v1/ "))
        assertEquals("https://api.deepseek.com/v1", Provider.serverAddress("api.deepseek.com"))
        assertEquals("http://192.168.1.20:11434/v1", Provider.serverAddress("http://192.168.1.20:11434"))
        assertEquals("http://localhost:8642/v1", Provider.serverAddress("http://localhost:8642/v1/chat/completions"))
    }

    @Test fun `plain http is only for the home network`() {
        for (bad in listOf("http://example.com/v1", "http://10.evil.com", "http://172.32.0.1", "http://8.8.8.8", "ftp://10.0.0.1", "https://user:pass@a.com", "", "::"))
            assertNull(bad, Provider.serverAddress(bad))
    }

    @Test fun `only models that can hold a conversation with tools are offered`() {
        val list = JSONObject(
            """{"data":[{"id":"models/gemini-x"},{"id":"text-embedding-3"},{"id":"a/tools","name":"A","context_length":200000,"supported_parameters":["tools"]},
            {"id":"b/none","supported_parameters":["seed"]},{"id":"claude-x","display_name":"Claude X"}]}""",
        )
        assertEquals(
            listOf(CloudModel("gemini-x", "gemini-x"), CloudModel("a/tools", "A", 200_000), CloudModel("claude-x", "Claude X")),
            CloudModels.readModels(list),
        )
    }

    @Test fun `errors are explained`() {
        assertEquals("The service said: No such model", Http.explain(404, """{"error":{"message":"No such model."}}"""))
        assertEquals("The service answered with error 400", Http.explain(400, "<html>"))
        assertTrue(Http.explain(401, "").contains("key"))
    }

    @Test fun `the PKCE challenge matches the example in RFC 7636`() {
        assertEquals("E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM", OpenRouterSignIn.challenge("dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"))
    }

    private fun visit(address: String, path: (state: String) -> String): String {
        val query = address.substringAfter('?').split('&').associate { it.substringBefore('=') to URLDecoder.decode(it.substringAfter('='), "UTF-8") }
        val port = query.getValue("callback_url").substringAfterLast(':').substringBefore('/').toInt()
        return Socket("127.0.0.1", port).use {
            it.getOutputStream().write("GET ${path(query.getValue("state"))} HTTP/1.1\r\nHost: localhost\r\n\r\n".toByteArray())
            it.getInputStream().bufferedReader().readLine()
        }
    }

    @Test fun `signing in ignores strangers and takes the right answer`() = runBlocking {
        val opened = CompletableDeferred<String>()
        val code = async(Dispatchers.IO) { OpenRouterSignIn().awaitCode { opened.complete(it) } }
        val address = opened.await()
        assertTrue(visit(address) { "/callback?code=stolen&state=wrong" }.contains("404"))
        assertTrue(visit(address) { "/favicon.ico" }.contains("404"))
        assertTrue(visit(address) { "/callback?code=good%2B1&state=$it" }.contains("200"))
        assertEquals("good+1", withTimeout(5_000) { code.await() })
    }

    @Test fun `cancelling the sign-in stops waiting`() = runBlocking {
        val opened = CompletableDeferred<String>()
        val job = launch(Dispatchers.IO) { OpenRouterSignIn().awaitCode { opened.complete(it) } }
        opened.await()
        withTimeout(5_000) { job.cancelAndJoin() }
    }

    /** Answers one connection after another with the given raw responses. Null keeps the caller waiting. */
    private fun server(vararg responses: String?): ServerSocket = ServerSocket(0).also { server ->
        thread(isDaemon = true) {
            val open = mutableListOf<Socket>()
            for (response in responses) {
                val visitor = runCatching { server.accept() }.getOrNull() ?: return@thread
                val reader = visitor.getInputStream().bufferedReader()
                while (reader.readLine()?.isNotEmpty() == true) Unit
                if (response == null) open += visitor else visitor.use { it.getOutputStream().write(response.toByteArray()) }
            }
        }
    }

    private fun http(status: String, body: String, extra: String = "") =
        "HTTP/1.1 $status\r\nContent-Length: ${body.length}\r\n${extra}Connection: close\r\n\r\n$body"

    @Test fun `a busy service is asked again`() = runBlocking {
        server(http("503 Busy", ""), http("200 OK", """{"a":1}""")).use {
            assertEquals(1, Http.json("http://127.0.0.1:${it.localPort}/", emptyMap()).getInt("a"))
        }
    }

    @Test fun `redirects are not followed`() {
        server(http("302 Found", "", "Location: https://example.com/\r\n")).use {
            assertThrows(CloudException::class.java) { runBlocking { Http.json("http://127.0.0.1:${it.localPort}/", mapOf("x-api-key" to "k")) } }
        }
    }

    @Test fun `a waiting request can be stopped`() = runBlocking {
        server(null).use {
            val job = launch(Dispatchers.IO) { Http.json("http://127.0.0.1:${it.localPort}/", emptyMap()) }
            kotlinx.coroutines.delay(500)
            withTimeout(5_000) { job.cancelAndJoin() }
        }
    }
}
