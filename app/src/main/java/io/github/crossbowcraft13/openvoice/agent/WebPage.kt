package io.github.crossbowcraft13.openvoice.agent

import io.github.crossbowcraft13.openvoice.actions.PhoneException
import io.github.crossbowcraft13.openvoice.cloud.blockingUntil
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URI

/** Reads one public web page as plain text, without a browser. */
internal object WebPage {
    private const val MAX_BYTES = 2_000_000
    private const val MAX_TEXT = 12_000

    suspend fun read(address: String): String {
        var next = address(address)
        repeat(6) {
            val connection = next.toURL().openConnection() as HttpURLConnection
            val moved = blockingUntil(connection::disconnect) {
                try {
                    // A page must not be able to reach the user's router or other devices at home.
                    if (InetAddress.getAllByName(next.host).any(::isPrivate)) throw PhoneException("That address is on a private network, so it can't be read.")
                    connection.connectTimeout = 15_000
                    connection.readTimeout = 20_000
                    connection.instanceFollowRedirects = false
                    connection.setRequestProperty("Accept", "text/html,text/plain")
                    connection.setRequestProperty("User-Agent", "Mozilla/5.0 (Android) OpenVoice")
                    val status = connection.responseCode
                    val location = connection.getHeaderField("Location")
                    if (status in 300..399 && location != null) return@blockingUntil address(next.resolve(location).toString())
                    if (status !in 200..299) throw PhoneException("The page answered with error $status.")
                    val type = connection.contentType.orEmpty().lowercase()
                    if (!type.startsWith("text/") && "xhtml" !in type) throw PhoneException("That is not a page of text.")
                    val charset = runCatching { charset(Regex("charset=\"?([\\w-]+)").find(type)!!.groupValues[1]) }.getOrDefault(Charsets.UTF_8)
                    val bytes = connection.inputStream.use { input ->
                        val all = java.io.ByteArrayOutputStream()
                        val buffer = ByteArray(16_384)
                        while (all.size() < MAX_BYTES) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            all.write(buffer, 0, count)
                        }
                        all.toByteArray()
                    }
                    val source = String(bytes, charset)
                    val text = if (type.startsWith("text/plain")) source.trim() else plain(source)
                    return@blockingUntil if (text.length < 40) throw PhoneException("That page has no text without a browser.")
                    else if (text.length > MAX_TEXT) text.take(MAX_TEXT) + "\n(The rest is not shown.)" else text
                } catch (e: IOException) {
                    currentCoroutineContext().ensureActive()
                    throw PhoneException("The page couldn't be reached.")
                }
            }
            if (moved is URI) next = moved else return moved as String
        }
        throw PhoneException("The page keeps sending visitors elsewhere.")
    }

    private fun address(text: String): URI {
        val address = runCatching { URI(if ("://" in text) text else "https://$text") }.getOrNull()
        if (address == null || address.host == null || address.userInfo != null || !address.scheme.equals("https", true)) {
            throw PhoneException("Only https addresses can be read.")
        }
        return address
    }

    internal fun isPrivate(address: InetAddress): Boolean {
        val bytes = address.address.map { it.toInt() and 0xff }
        return address.isLoopbackAddress || address.isAnyLocalAddress || address.isLinkLocalAddress || address.isSiteLocalAddress ||
            address.isMulticastAddress || (bytes.size == 4 && bytes[0] == 100 && bytes[1] in 64..127) || (bytes.size == 16 && bytes[0] and 0xfe == 0xfc)
    }

    private val names = mapOf("amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'", "nbsp" to " ", "ndash" to "\u2013", "mdash" to "\u2014",
        "rsquo" to "\u2019", "lsquo" to "\u2018", "ldquo" to "\u201c", "rdquo" to "\u201d", "hellip" to "\u2026", "euro" to "\u20ac", "pound" to "\u00a3", "deg" to "\u00b0")

    /** The readable text of an HTML page. */
    internal fun plain(html: String): String = html
        .replace(Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL), " ")
        .replace(Regex("<(script|style|noscript|svg|template|nav|footer)\\b.*?</\\1\\s*>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)), " ")
        .replace(Regex("\\s+"), " ")
        .replace(Regex("<(/?(p|div|li|ul|ol|tr|table|section|article|h[1-6]|header|main)|br)\\b[^>]*>", RegexOption.IGNORE_CASE), "\n")
        .replace(Regex("</t[dh]\\s*>", RegexOption.IGNORE_CASE), " | ")
        .replace(Regex("<[^>]*>"), "")
        .replace(Regex("&(#x?[0-9a-fA-F]{1,6}|[a-zA-Z]{2,8});")) { match ->
            val name = match.groupValues[1]
            val code = when {
                name.startsWith("#x", ignoreCase = true) -> name.drop(2).toIntOrNull(16)
                name.startsWith("#") -> name.drop(1).toIntOrNull()
                else -> null
            }
            if (code != null && Character.isValidCodePoint(code)) String(Character.toChars(code)) else names[name] ?: match.value
        }
        .lines().map { it.replace(Regex("[ \u00a0]+"), " ").trim() }.filter { it.isNotEmpty() }.joinToString("\n")
}
