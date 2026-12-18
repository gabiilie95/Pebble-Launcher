package com.ilieinc.harborlauncher.tv.media

import com.ilieinc.harborlauncher.tv.core.SeerrStatus
import com.ilieinc.harborlauncher.tv.core.SeerrTitle
import java.net.URLEncoder
import org.json.JSONArray
import org.json.JSONObject

/**
 * A Seerr account on this TV: either the session cookie from signing in with a Jellyfin account, or an API key made
 * in Seerr's settings.
 */
data class SeerrSession(val baseUrl: String, val cookie: String?, val apiKey: String?, val userName: String)

/** Seerr (the successor of Overseerr and Jellyseerr): trending titles, search and requests. */
class SeerrClient {
    private fun headers(session: SeerrSession): Map<String, String> = buildMap {
        session.cookie?.let { put("Cookie", it) }
        session.apiKey?.let { put("X-Api-Key", it) }
    }

    /** Finds the Seerr server behind [address] (following redirects); returns its base URL. */
    suspend fun find(address: String): String {
        val (base, reply) = Http.discoverBase(address, "/api/v1/status")
        val status = runCatching { reply.json() }.getOrNull()
        if (status == null || !status.has("version")) throw ServerException("That address does not look like a Seerr server.")
        return base
    }

    /** Signs in with a Jellyfin user name and password, as Seerr's own sign-in page does. */
    suspend fun signInWithJellyfin(baseUrl: String, user: String, password: String): SeerrSession {
        val reply = Http.call("$baseUrl/api/v1/auth/jellyfin", "POST", body = JSONObject().put("username", user).put("password", password))
        val cookie = reply.cookies.map { it.substringBefore(';') }.filter { '=' in it }.joinToString("; ").ifEmpty { null }
            ?: throw ServerException("Seerr did not sign you in.")
        val name = reply.json().let { it.optString("displayName").ifEmpty { it.optString("username", user) } }
        return SeerrSession(baseUrl, cookie, null, name)
    }

    suspend fun signInWithApiKey(baseUrl: String, apiKey: String): SeerrSession {
        val probe = SeerrSession(baseUrl, null, apiKey.trim(), "")
        val me = Http.call("$baseUrl/api/v1/auth/me", headers = headers(probe)).json()
        return probe.copy(userName = me.optString("displayName").ifEmpty { me.optString("username", "Seerr") })
    }

    suspend fun signOut(session: SeerrSession) {
        if (session.cookie != null) runCatching { Http.call("${session.baseUrl}/api/v1/auth/logout", "POST", headers(session)) }
    }

    suspend fun trending(session: SeerrSession): List<SeerrTitle> = titles(Http.call("${session.baseUrl}/api/v1/discover/trending?page=1", headers = headers(session)).json())

    /** A Discover list: "movies", "tv" or "movies/upcoming". */
    suspend fun discover(session: SeerrSession, list: String): List<SeerrTitle> = titles(Http.call("${session.baseUrl}/api/v1/discover/$list?page=1", headers = headers(session)).json(), defaultType(list))

    suspend fun search(session: SeerrSession, query: String): List<SeerrTitle> = titles(
        Http.call("${session.baseUrl}/api/v1/search?query=${URLEncoder.encode(query, "UTF-8").replace("+", "%20")}&page=1", headers = headers(session)).json(),
    )

    /** Requests a movie, or every season of a show. */
    suspend fun request(session: SeerrSession, title: SeerrTitle) {
        val body = JSONObject().put("mediaType", title.mediaType).put("mediaId", title.tmdbId)
        if (title.mediaType == SeerrTitle.TV) body.put("seasons", "all")
        Http.call("${session.baseUrl}/api/v1/request", "POST", headers(session), body)
    }

    private fun defaultType(list: String) = if (list.startsWith("tv")) SeerrTitle.TV else SeerrTitle.MOVIE

    private fun titles(page: JSONObject, defaultType: String? = null): List<SeerrTitle> {
        val results: JSONArray = page.optJSONArray("results") ?: return emptyList()
        return (0 until results.length()).mapNotNull { i ->
            val r = results.optJSONObject(i) ?: return@mapNotNull null
            // The movies and tv lists leave mediaType out.
            val type = r.optString("mediaType").ifEmpty { defaultType.orEmpty() }
            if (type != SeerrTitle.MOVIE && type != SeerrTitle.TV) return@mapNotNull null
            val info = r.optJSONObject("mediaInfo")
            SeerrTitle(
                tmdbId = r.optLong("id"),
                mediaType = type,
                title = r.optString(if (type == SeerrTitle.MOVIE) "title" else "name"),
                year = r.optString(if (type == SeerrTitle.MOVIE) "releaseDate" else "firstAirDate").take(4).ifEmpty { null },
                posterPath = r.optString("posterPath").ifEmpty { null },
                backdropPath = r.optString("backdropPath").ifEmpty { null },
                status = SeerrStatus.fromCode(info?.optInt("status")),
                jellyfinItemId = info?.optString("jellyfinMediaId")?.ifEmpty { null },
            )
        }.filter { it.title.isNotBlank() }
    }
}
