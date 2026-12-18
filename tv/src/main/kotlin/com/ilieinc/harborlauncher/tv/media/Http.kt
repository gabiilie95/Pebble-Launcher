package com.ilieinc.harborlauncher.tv.media

import com.ilieinc.harborlauncher.tv.core.ServerUrl
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** A failed call to a media server, with a message fit for the user. */
class ServerException(message: String, val code: Int = 0) : IOException(message)

/** The answer to one request: its body, the cookies the server set, and the URL that finally answered. */
class HttpReply(val body: String, val cookies: List<String>, val finalUrl: String) {
    fun json(): JSONObject = if (body.isBlank()) JSONObject() else JSONObject(body)

    fun jsonArray(): JSONArray = if (body.isBlank()) JSONArray() else JSONArray(body)
}

/** Plain JSON over HTTP for the Jellyfin and Seerr clients; no extra library needed. */
internal object Http {
    /**
     * Calls [url]. Redirects are followed by hand, up to 5, keeping the method and body: HttpURLConnection never
     * follows one from http to https (a reverse proxy's usual 301), and never re-sends a POST.
     */
    suspend fun call(url: String, method: String = "GET", headers: Map<String, String> = emptyMap(), body: JSONObject? = null, timeoutMs: Int? = null): HttpReply = withContext(Dispatchers.IO) {
        var current = url
        repeat(MAX_REDIRECTS + 1) {
            val connection = (URL(current).openConnection() as HttpURLConnection).apply {
                requestMethod = method
                connectTimeout = timeoutMs ?: 8_000
                readTimeout = timeoutMs ?: 15_000
                instanceFollowRedirects = false
                setRequestProperty("Accept", "application/json")
                headers.forEach { (k, v) -> setRequestProperty(k, v) }
                if (body != null) {
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json")
                }
            }
            try {
                if (body != null) connection.outputStream.use { it.write(body.toString().toByteArray()) }
                val code = connection.responseCode
                val location = connection.getHeaderField("Location")
                if (code in REDIRECTS && !location.isNullOrBlank()) {
                    val next = ServerUrl.resolveRedirect(current, location)
                    // Resolve public probes first. Never forward a password, cookie or token across origins.
                    if ((body != null || headers.isNotEmpty()) && !ServerUrl.sameOrigin(current, next)) {
                        throw ServerException("The server address changed. Check the address and reconnect.")
                    }
                    current = next
                    return@repeat
                }
                val text = (if (code in 200..299) connection.inputStream else connection.errorStream)?.use { it.readBytes().decodeToString() }.orEmpty()
                if (code !in 200..299) throw ServerException(describe(code, text), code)
                return@withContext HttpReply(text, connection.headerFields["Set-Cookie"].orEmpty(), current)
            } catch (e: ServerException) {
                throw e
            } catch (e: IOException) {
                throw ServerException("Could not reach the server. Check the address and that the TV is on the same network.")
            } finally {
                connection.disconnect()
            }
        }
        throw ServerException("The server redirected too many times.")
    }

    /**
     * Finds the server behind what the user typed: tries each of [ServerUrl.candidates] with a GET of [probePath],
     * follows redirects, and returns the base URL that answered (so later calls skip the redirect) with its reply.
     */
    suspend fun discoverBase(input: String, probePath: String, headers: Map<String, String> = emptyMap()): Pair<String, HttpReply> {
        val candidates = ServerUrl.candidates(input)
        if (candidates.isEmpty()) throw ServerException("That does not look like a server address.")
        var error: ServerException? = null
        for (base in candidates) {
            try {
                val reply = call(base + probePath, headers = headers)
                return (ServerUrl.baseFromFinal(reply.finalUrl, probePath) ?: base) to reply
            } catch (e: ServerException) {
                if (error == null || error.code == 0) error = e
            }
        }
        throw error!!
    }

    private fun describe(code: Int, body: String): String = when (code) {
        400 -> runCatching { JSONObject(body).optString("message") }.getOrNull()?.takeIf { it.isNotBlank() } ?: "The server did not accept that."
        401, 403 -> "Wrong user name or password, or this account may not do that."
        404 -> "That address does not look like the right server."
        else -> "The server answered with an error ($code)."
    }

    private const val MAX_REDIRECTS = 5
    private val REDIRECTS = setOf(301, 302, 303, 307, 308)
}
