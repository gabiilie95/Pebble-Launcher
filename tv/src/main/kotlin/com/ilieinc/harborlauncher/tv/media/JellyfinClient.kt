package com.ilieinc.harborlauncher.tv.media

import android.os.Build
import com.ilieinc.harborlauncher.tv.BuildConfig
import com.ilieinc.harborlauncher.tv.core.JellyfinIds
import java.net.URLEncoder
import org.json.JSONObject

/** A signed-in Jellyfin account on this TV. */
data class JellyfinSession(val baseUrl: String, val userId: String, val userName: String, val token: String)

/** A video from the server for the home screen rows. */
data class JellyfinItem(
    val id: String,
    val title: String,
    val subtitle: String?,
    val imageUrl: String?,
    val positionMs: Long,
    val durationMs: Long,
    /** True for a whole show (from Recently added); playing it plays its next episode. */
    val isSeries: Boolean = false,
) {
    val progress: Float? get() = if (durationMs > 0 && positionMs > 0) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else null
}

/**
 * The few Jellyfin calls Harbor needs: sign in (Quick Connect or password), Continue watching and Next up. Images are
 * fetched with the token as a header (see [authHeader]), so it never ends up in an image URL.
 */
class JellyfinClient(private val deviceId: String) {
    private fun header(token: String? = null): Map<String, String> {
        val device = (Build.MODEL ?: "TV").replace("\"", "")
        val value = "MediaBrowser Client=\"Harbor for TV\", Device=\"$device\", DeviceId=\"$deviceId\", Version=\"${BuildConfig.VERSION_NAME}\"" +
            (token?.let { ", Token=\"$it\"" } ?: "")
        return mapOf("Authorization" to value)
    }

    fun authHeader(session: JellyfinSession): Map<String, String> = header(session.token)

    /** Finds the Jellyfin server behind [address] (following redirects); returns its base URL and name. */
    suspend fun find(address: String): Pair<String, String> {
        val (base, reply) = Http.discoverBase(address, "/System/Info/Public")
        val info = runCatching { reply.json() }.getOrNull()
        if (info == null || !info.has("Id")) throw ServerException("That address does not look like a Jellyfin server.")
        return base to info.optString("ServerName", "Jellyfin")
    }

    suspend fun signIn(baseUrl: String, user: String, password: String): JellyfinSession {
        val reply = Http.call(
            "$baseUrl/Users/AuthenticateByName",
            "POST",
            header(),
            JSONObject().put("Username", user).put("Pw", password),
        ).json()
        return reply.toSession(baseUrl)
    }

    /** Starts Quick Connect: returns the secret to poll with and the code to show. */
    suspend fun quickConnectStart(baseUrl: String): Pair<String, String> {
        // Jellyfin 10.9 and later take a POST; older servers a GET.
        val reply = try {
            Http.call("$baseUrl/QuickConnect/Initiate", "POST", header())
        } catch (e: ServerException) {
            if (e.code != 404 && e.code != 405) throw e
            Http.call("$baseUrl/QuickConnect/Initiate", headers = header())
        }.json()
        return reply.getString("Secret") to reply.getString("Code")
    }

    /** True once the code was approved in another Jellyfin app. */
    suspend fun quickConnectApproved(baseUrl: String, secret: String): Boolean = Http.call("$baseUrl/QuickConnect/Connect?secret=${enc(secret)}", headers = header()).json().optBoolean("Authenticated")

    suspend fun quickConnectFinish(baseUrl: String, secret: String): JellyfinSession = Http.call("$baseUrl/Users/AuthenticateWithQuickConnect", "POST", header(), JSONObject().put("Secret", secret)).json().toSession(baseUrl)

    suspend fun signOut(session: JellyfinSession) {
        runCatching { Http.call("${session.baseUrl}/Sessions/Logout", "POST", header(session.token)) }
    }

    suspend fun resume(session: JellyfinSession): List<JellyfinItem> = items(
        session,
        "${session.baseUrl}/Users/${enc(session.userId)}/Items/Resume?Limit=20&MediaTypes=Video&Fields=Overview&EnableImageTypes=Thumb,Backdrop,Primary",
    )

    suspend fun nextUp(session: JellyfinSession): List<JellyfinItem> = items(
        session,
        "${session.baseUrl}/Shows/NextUp?UserId=${enc(session.userId)}&Limit=20&EnableImageTypes=Thumb,Backdrop,Primary",
    )

    /** Recently added movies and shows (episodes are grouped into their show). */
    suspend fun latest(session: JellyfinSession): List<JellyfinItem> {
        val query = "Limit=20&IncludeItemTypes=Movie,Series,Episode&GroupItems=true&EnableImageTypes=Thumb,Backdrop,Primary"
        val array = try {
            Http.call("${session.baseUrl}/Items/Latest?userId=${enc(session.userId)}&$query", headers = header(session.token)).jsonArray()
        } catch (e: ServerException) {
            // Servers before 10.10 only have the per-user route.
            if (e.code != 404) throw e
            Http.call("${session.baseUrl}/Users/${enc(session.userId)}/Items/Latest?$query", headers = header(session.token)).jsonArray()
        }
        return (0 until array.length()).mapNotNull { i -> array.optJSONObject(i)?.toItem(session) }
    }

    /** The episode to play for a show: its next up, else its first episode. */
    suspend fun episodeToPlay(session: JellyfinSession, seriesId: String): JellyfinItem? {
        val user = enc(session.userId)
        return items(session, "${session.baseUrl}/Shows/NextUp?UserId=$user&SeriesId=${enc(seriesId)}&Limit=1").firstOrNull()
            ?: items(session, "${session.baseUrl}/Shows/${enc(seriesId)}/Episodes?UserId=$user&Limit=1").firstOrNull()
    }

    private suspend fun items(session: JellyfinSession, url: String): List<JellyfinItem> {
        val array = Http.call(url, headers = header(session.token)).json().optJSONArray("Items") ?: return emptyList()
        return (0 until array.length()).mapNotNull { i -> array.optJSONObject(i)?.toItem(session) }
    }

    private fun JSONObject.toItem(session: JellyfinSession): JellyfinItem? {
        val id = optString("Id").takeIf { it.isNotEmpty() } ?: return null
        val isEpisode = optString("Type") == "Episode"
        val title = if (isEpisode) optString("SeriesName", optString("Name")) else optString("Name")
        val subtitle = if (isEpisode) {
            val s = optInt("ParentIndexNumber", -1).takeIf { it >= 0 }?.let { "S$it" }
            val e = optInt("IndexNumber", -1).takeIf { it >= 0 }?.let { "E$it" }
            listOfNotNull(listOfNotNull(s, e).joinToString(" ").ifEmpty { null }, optString("Name").ifEmpty { null }).joinToString(" · ")
        } else {
            optInt("ProductionYear", 0).takeIf { it > 0 }?.toString()
        }
        val user = optJSONObject("UserData")
        return JellyfinItem(
            id = id,
            title = title,
            subtitle = subtitle,
            imageUrl = imageUrl(session, this, id),
            positionMs = JellyfinIds.ticksToMs(user?.optLong("PlaybackPositionTicks") ?: 0L),
            durationMs = JellyfinIds.ticksToMs(optLong("RunTimeTicks")),
            isSeries = optString("Type") == "Series",
        )
    }

    /** A 16:9 picture: the item's thumb, else its (or its show's) backdrop, else its poster. */
    private fun imageUrl(session: JellyfinSession, item: JSONObject, id: String): String? {
        val tags = item.optJSONObject("ImageTags")
        val base = session.baseUrl
        return when {
            tags?.has("Thumb") == true -> "$base/Items/${enc(id)}/Images/Thumb?maxWidth=560"

            item.optJSONArray("BackdropImageTags")?.length() ?: 0 > 0 -> "$base/Items/${enc(id)}/Images/Backdrop?maxWidth=560"

            item.has("ParentThumbItemId") -> "$base/Items/${enc(item.optString("ParentThumbItemId"))}/Images/Thumb?maxWidth=560"

            item.optJSONArray("ParentBackdropImageTags")?.length() ?: 0 > 0 ->
                "$base/Items/${enc(item.optString("ParentBackdropItemId"))}/Images/Backdrop?maxWidth=560"

            tags?.has("Primary") == true -> "$base/Items/${enc(id)}/Images/Primary?maxWidth=560"

            else -> null
        }
    }

    private fun JSONObject.toSession(baseUrl: String): JellyfinSession {
        val token = optString("AccessToken").takeIf { it.isNotEmpty() } ?: throw ServerException("The server did not sign you in.")
        val user = optJSONObject("User") ?: throw ServerException("The server did not sign you in.")
        return JellyfinSession(baseUrl, user.getString("Id"), user.optString("Name"), token)
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
}
