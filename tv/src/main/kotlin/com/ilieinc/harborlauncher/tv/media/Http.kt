package com.ilieinc.harborlauncher.tv.media

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** A failed call to a media server, with a message fit for the user. */
class ServerException(message: String, val code: Int = 0) : IOException(message)

/** The answer to one request: its body and the cookies the server set. */
class HttpReply(val body: String, val cookies: List<String>) {
    fun json(): JSONObject = if (body.isBlank()) JSONObject() else JSONObject(body)

    fun jsonArray(): JSONArray = if (body.isBlank()) JSONArray() else JSONArray(body)
}

/** Plain JSON over HTTP for the Jellyfin and Seerr clients; no extra library needed. */
internal object Http {
    suspend fun call(url: String, method: String = "GET", headers: Map<String, String> = emptyMap(), body: JSONObject? = null): HttpReply = withContext(Dispatchers.IO) {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 8_000
            readTimeout = 15_000
            instanceFollowRedirects = true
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
            val text = (if (code in 200..299) connection.inputStream else connection.errorStream)?.use { it.readBytes().decodeToString() }.orEmpty()
            if (code !in 200..299) throw ServerException(describe(code, text), code)
            HttpReply(text, connection.headerFields["Set-Cookie"].orEmpty())
        } catch (e: ServerException) {
            throw e
        } catch (e: IOException) {
            throw ServerException("Could not reach the server. Check the address and that the TV is on the same network.")
        } finally {
            connection.disconnect()
        }
    }

    private fun describe(code: Int, body: String): String = when (code) {
        400 -> runCatching { JSONObject(body).optString("message") }.getOrNull()?.takeIf { it.isNotBlank() } ?: "The server did not accept that."
        401, 403 -> "Wrong user name or password, or this account may not do that."
        404 -> "That address does not look like the right server."
        else -> "The server answered with an error ($code)."
    }
}
