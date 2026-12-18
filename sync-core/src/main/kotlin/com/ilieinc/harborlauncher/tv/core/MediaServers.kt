package com.ilieinc.harborlauncher.tv.core

import java.net.URLEncoder

/**
 * Small pure helpers for Harbor for TV's optional Jellyfin and Seerr integrations. Both are off until the user
 * connects a server on that TV. Only validated base addresses may be suggested to other TVs.
 */
object ServerUrl {
    /** Never sync a login URL, arbitrary path (which may carry a secret), query, or fragment. */
    fun shareable(value: String?): String? {
        val raw = value?.trim()?.trimEnd('/') ?: return null
        if (raw.length !in 1..512 || "://" !in raw) return null
        val uri = runCatching { java.net.URI(raw) }.getOrNull() ?: return null
        if (uri.scheme?.lowercase() !in setOf("http", "https") || uri.host.isNullOrBlank()) return null
        if (uri.rawUserInfo != null || uri.rawQuery != null || uri.rawFragment != null || '%' in raw) return null
        if (uri.port != -1 && uri.port !in 1..65535 || uri.rawAuthority.endsWith(':')) return null
        if (uri.rawPath.lowercase() !in setOf("", "/jellyfin", "/seerr", "/jellyseerr", "/overseerr")) return null
        return raw
    }

    fun sameOrigin(from: String, to: String): Boolean = runCatching {
        val a = java.net.URI(from)
        val b = java.net.URI(to)
        fun port(uri: java.net.URI) = if (uri.port != -1) uri.port else if (uri.scheme.equals("https", true)) 443 else 80
        a.host != null && a.host.equals(b.host, true) && a.scheme.equals(b.scheme, true) && port(a) == port(b) && b.rawUserInfo == null
    }.getOrDefault(false)

    /**
     * Turns what someone typed with a remote ("192.168.1.5:8096", "https://media.example.com/") into a base URL
     * without a trailing slash. Null when it cannot be a server address.
     */
    fun normalize(input: String): String? {
        val raw = input.trim()
        if (raw.isEmpty() || raw.any { it.isWhitespace() }) return null
        val withScheme = (if ("://" in raw) raw else "http://$raw").trimEnd('/')
        val scheme = withScheme.substringBefore("://").lowercase()
        if (scheme != "http" && scheme != "https") return null
        val host = withScheme.substringAfter("://").substringBefore('/').substringBefore(':')
        if (host.isEmpty()) return null
        return scheme + "://" + withScheme.substringAfter("://")
    }

    /**
     * The base URLs to try, best first. A typed scheme is kept. Without one, a public name ("jellyfin.example.net")
     * tries https first, since such servers usually redirect http to https; a LAN address tries http first.
     */
    fun candidates(input: String): List<String> {
        val base = normalize(input) ?: return emptyList()
        if ("://" in input.trim()) return listOf(base)
        val rest = base.substringAfter("://")
        val host = rest.substringBefore('/').substringBefore(':').lowercase()
        val https = "https://$rest"
        val http = "http://$rest"
        return if (isLocal(host)) listOf(http, https) else listOf(https, http)
    }

    private fun isLocal(host: String): Boolean = '.' !in host ||
        host.all { it.isDigit() || it == '.' } ||
        LOCAL_SUFFIXES.any { host.endsWith(it) }

    private val LOCAL_SUFFIXES = listOf(".local", ".lan", ".home", ".internal", ".localdomain", ".home.arpa")

    /** Where a redirect's Location header points, resolved against the URL that answered with it. */
    fun resolveRedirect(current: String, location: String): String = java.net.URI(current).resolve(location.trim()).toString()

    /**
     * The server's base URL after redirects: the final URL of a request to [path], with [path] (and any query) taken
     * off. Null when the final URL does not end with [path].
     */
    fun baseFromFinal(finalUrl: String, path: String): String? {
        val noQuery = finalUrl.substringBefore('?')
        if (!noQuery.endsWith(path, ignoreCase = true)) return null
        return noQuery.dropLast(path.length).trimEnd('/').takeIf { "://" in it && it.substringAfter("://").isNotEmpty() }
    }
}

object JellyfinIds {
    /** Jellyfin item IDs are 32 hex characters; apps such as Wholphin want them as dashed UUIDs. */
    fun toUuid(id: String): String {
        val hex = id.replace("-", "").lowercase()
        if (hex.length != 32 || hex.any { it !in "0123456789abcdef" }) return id
        return "${hex.substring(0, 8)}-${hex.substring(8, 12)}-${hex.substring(12, 16)}-${hex.substring(16, 20)}-${hex.substring(20)}"
    }

    /** Jellyfin positions are in ticks of 100 ns. */
    fun ticksToMs(ticks: Long): Long = ticks / 10_000
}

/** Which app plays a Jellyfin item picked on Harbor's home screen. */
enum class JellyfinPlayer(val storageKey: String, val packageName: String?) {
    /** Wholphin, through its `wholphin://play` link (resumes where you left off). */
    WHOLPHIN("wholphin", "com.github.damontecres.wholphin"),

    /** The official Jellyfin app. It has no link to an item, so Harbor opens the app. */
    JELLYFIN("jellyfin", "org.jellyfin.androidtv"),

    /** Any video player, through the item's stream URL. Progress is not saved back to the server. */
    ANY("any", null),
    ;

    companion object {
        fun fromStorage(value: String?): JellyfinPlayer = entries.firstOrNull { it.storageKey == value } ?: WHOLPHIN
    }
}

object PlayerLinks {
    fun wholphin(itemId: String, positionMs: Long): String {
        val id = URLEncoder.encode(JellyfinIds.toUuid(itemId), "UTF-8")
        return if (positionMs > 0) "wholphin://play?itemId=$id&position=$positionMs" else "wholphin://play?itemId=$id"
    }

    /** A direct stream of the original file, which any player can open. */
    fun stream(baseUrl: String, itemId: String, token: String): String =
        "$baseUrl/Videos/${URLEncoder.encode(itemId, "UTF-8")}/stream?static=true&api_key=${URLEncoder.encode(token, "UTF-8")}"
}

/** Seerr's media status codes (`mediaInfo.status`). */
enum class SeerrStatus(val code: Int) {
    UNKNOWN(1),
    PENDING(2),
    PROCESSING(3),
    PARTIALLY_AVAILABLE(4),
    AVAILABLE(5),
    ;

    /** Whether asking for it again makes sense. */
    val canRequest: Boolean get() = this == UNKNOWN || this == PARTIALLY_AVAILABLE

    companion object {
        /** Items Seerr has never seen come without a status: they can be requested. */
        fun fromCode(code: Int?): SeerrStatus = entries.firstOrNull { it.code == code } ?: UNKNOWN
    }
}

/** One title from Seerr's discover or search results. */
data class SeerrTitle(
    val tmdbId: Long,
    val mediaType: String,
    val title: String,
    val year: String?,
    val posterPath: String?,
    val backdropPath: String?,
    val status: SeerrStatus,
    /** The Jellyfin item, when the title is already on the server. */
    val jellyfinItemId: String?,
) {
    val posterUrl: String? get() = posterPath?.let { "https://image.tmdb.org/t/p/w342$it" }
    val backdropUrl: String? get() = backdropPath?.let { "https://image.tmdb.org/t/p/w780$it" }

    companion object {
        const val MOVIE = "movie"
        const val TV = "tv"
    }
}
