package com.ilieinc.harborlauncher.tv.media

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import com.ilieinc.harborlauncher.tv.R
import com.ilieinc.harborlauncher.tv.core.JellyfinPlayer
import com.ilieinc.harborlauncher.tv.core.PlayerLinks
import com.ilieinc.harborlauncher.tv.core.SeerrTitle
import java.util.UUID
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** Seerr Discover lists shown as rows on the home screen. */
object SeerrLists {
    const val POPULAR_MOVIES = "movies"
    const val POPULAR_SHOWS = "tv"
    const val UPCOMING = "movies/upcoming"
    val ALL = listOf(POPULAR_MOVIES, POPULAR_SHOWS, UPCOMING)
}

/** What the Jellyfin sign-in dialog shows while Quick Connect waits. */
data class QuickConnectState(val code: String)

/**
 * Harbor for TV's optional media servers: Jellyfin (Continue watching and Next up from the server, played in Wholphin
 * or another player) and Seerr (trending titles, search, requests). Both are off until connected on this TV. Their
 * sign-ins stay on this TV, in Harbor's private storage; they never go to Harbor's cloud.
 */
class MediaServers(context: Context) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences("harbor_tv_media", Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val deviceId = prefs.getString(KEY_DEVICE, null) ?: UUID.randomUUID().toString().also { prefs.edit().putString(KEY_DEVICE, it).apply() }

    val jellyfinClient = JellyfinClient(deviceId)
    private val seerrClient = SeerrClient()

    private val _jellyfin = MutableStateFlow(loadJellyfin())
    val jellyfin: StateFlow<JellyfinSession?> = _jellyfin

    private val _seerr = MutableStateFlow(loadSeerr())
    val seerr: StateFlow<SeerrSession?> = _seerr

    private val _player = MutableStateFlow(JellyfinPlayer.fromStorage(prefs.getString(KEY_PLAYER, null)))
    val player: StateFlow<JellyfinPlayer> = _player

    private val _resume = MutableStateFlow<List<JellyfinItem>>(emptyList())
    val resume: StateFlow<List<JellyfinItem>> = _resume

    private val _nextUp = MutableStateFlow<List<JellyfinItem>>(emptyList())
    val nextUp: StateFlow<List<JellyfinItem>> = _nextUp

    private val _latest = MutableStateFlow<List<JellyfinItem>>(emptyList())
    val latest: StateFlow<List<JellyfinItem>> = _latest

    /** Seerr's Discover lists, by [SeerrLists] key. */
    private val _discover = MutableStateFlow<Map<String, List<SeerrTitle>>>(emptyMap())
    val discover: StateFlow<Map<String, List<SeerrTitle>>> = _discover

    private val _trending = MutableStateFlow<List<SeerrTitle>>(emptyList())
    val trending: StateFlow<List<SeerrTitle>> = _trending

    private val _quickConnect = MutableStateFlow<QuickConnectState?>(null)
    val quickConnect: StateFlow<QuickConnectState?> = _quickConnect

    private var refreshJob: Job? = null
    private var lastRefreshMs = 0L

    /** Reloads the rows; at most every 30 seconds unless [force]. */
    fun refresh(force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!force && now - lastRefreshMs < 30_000) return
        lastRefreshMs = now
        refreshJob?.cancel()
        refreshJob = scope.launch {
            // Decode away from the UI thread, update related rows together and ignore old sessions.
            _jellyfin.value?.let { session ->
                launch jellyfinRows@{
                    val resume = async(Dispatchers.IO) { runCatching { jellyfinClient.resume(session) } }
                    val next = async(Dispatchers.IO) { runCatching { jellyfinClient.nextUp(session) } }
                    val latest = async(Dispatchers.IO) { runCatching { jellyfinClient.latest(session) } }
                    val results = awaitAll(resume, next, latest)
                    if (_jellyfin.value != session) return@jellyfinRows
                    results[0].onSuccess { _resume.value = it }
                    results[1].onSuccess { _nextUp.value = it }
                    results[2].onSuccess { _latest.value = it }
                }
            }
            _seerr.value?.let { session ->
                launch seerrRows@{
                    val trending = async(Dispatchers.IO) { runCatching { seerrClient.trending(session) } }
                    val others = SeerrLists.ALL.map { list ->
                        async(Dispatchers.IO) { list to runCatching { seerrClient.discover(session, list) } }
                    }
                    val titles = trending.await()
                    val lists = others.awaitAll()
                    if (_seerr.value != session) return@seerrRows
                    titles.onSuccess { _trending.value = it }
                    _discover.value = lists.associate { (key, value) -> key to value.getOrDefault(_discover.value[key].orEmpty()) }
                }
            }
        }
    }

    // ------------------------------------------------------------------ Jellyfin

    /** Signs in with a user name and password. Returns an error message, or null when signed in. */
    suspend fun connectJellyfin(address: String, user: String, password: String): String? = attempt {
        val (base, _) = jellyfinClient.find(address)
        saveJellyfin(jellyfinClient.signIn(base, user, password))
        null
    }

    /** Shows a Quick Connect code and waits (up to 5 minutes) until it is approved in another Jellyfin app. */
    suspend fun connectJellyfinQuick(address: String): String? = attempt {
        val (base, _) = jellyfinClient.find(address)
        val (secret, code) = try {
            jellyfinClient.quickConnectStart(base)
        } catch (e: ServerException) {
            return@attempt "Quick Connect is off on this server. Sign in with your password, or turn it on in the server's settings."
        }
        _quickConnect.value = QuickConnectState(code)
        try {
            repeat(60) {
                delay(5_000)
                if (jellyfinClient.quickConnectApproved(base, secret)) {
                    saveJellyfin(jellyfinClient.quickConnectFinish(base, secret))
                    return@attempt null
                }
            }
            "The code expired. Try again."
        } finally {
            _quickConnect.value = null
        }
    }

    fun disconnectJellyfin() {
        val session = _jellyfin.value ?: return
        scope.launch { jellyfinClient.signOut(session) }
        prefs.edit().remove(KEY_JF_URL).remove(KEY_JF_USER).remove(KEY_JF_NAME).remove(KEY_JF_TOKEN).apply()
        _jellyfin.value = null
        _resume.value = emptyList()
        _nextUp.value = emptyList()
        _latest.value = emptyList()
    }

    fun setPlayer(player: JellyfinPlayer) {
        prefs.edit().putString(KEY_PLAYER, player.storageKey).apply()
        _player.value = player
    }

    /** Plays [itemId] in the chosen player, from [positionMs]. Falls back to opening the player app. */
    fun play(context: Context, itemId: String, positionMs: Long): Boolean {
        val session = _jellyfin.value
        val player = _player.value
        val intent = when (player) {
            JellyfinPlayer.WHOLPHIN -> Intent(Intent.ACTION_VIEW, Uri.parse(PlayerLinks.wholphin(itemId, positionMs))).setPackage(player.packageName)
            JellyfinPlayer.JELLYFIN -> context.packageManager.getLeanbackLaunchIntentForPackage(player.packageName!!)
            JellyfinPlayer.ANY -> session?.let { Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(PlayerLinks.stream(it.baseUrl, itemId, it.token)), "video/*") }
        } ?: return false
        if (runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess) return true
        val app = player.packageName?.let { context.packageManager.getLeanbackLaunchIntentForPackage(it) ?: context.packageManager.getLaunchIntentForPackage(it) }
        return app != null && runCatching { context.startActivity(app.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
    }

    /** Plays a row item; a whole show plays its next episode. */
    suspend fun play(context: Context, item: JellyfinItem): Boolean {
        if (!item.isSeries) return play(context, item.id, item.positionMs)
        val session = _jellyfin.value ?: return false
        val episode = runCatching { jellyfinClient.episodeToPlay(session, item.id) }.getOrNull() ?: return false
        return play(context, episode.id, episode.positionMs)
    }

    private fun saveJellyfin(session: JellyfinSession) {
        prefs.edit()
            .putString(KEY_JF_URL, session.baseUrl)
            .putString(KEY_JF_USER, session.userId)
            .putString(KEY_JF_NAME, session.userName)
            .putString(KEY_JF_TOKEN, session.token)
            .apply()
        _jellyfin.value = session
        refresh(force = true)
    }

    private fun loadJellyfin(): JellyfinSession? {
        val url = prefs.getString(KEY_JF_URL, null) ?: return null
        val token = prefs.getString(KEY_JF_TOKEN, null) ?: return null
        return JellyfinSession(url, prefs.getString(KEY_JF_USER, "")!!, prefs.getString(KEY_JF_NAME, "")!!, token)
    }

    // ------------------------------------------------------------------ Seerr

    /** Signs in with a Jellyfin account, or with an API key when [apiKey] is set. Returns an error message or null. */
    suspend fun connectSeerr(address: String, user: String, password: String, apiKey: String?): String? = attempt {
        val base = seerrClient.find(address)
        val session = if (!apiKey.isNullOrBlank()) seerrClient.signInWithApiKey(base, apiKey) else seerrClient.signInWithJellyfin(base, user, password)
        prefs.edit()
            .putString(KEY_SR_URL, session.baseUrl)
            .putString(KEY_SR_COOKIE, session.cookie)
            .putString(KEY_SR_KEY, session.apiKey)
            .putString(KEY_SR_NAME, session.userName)
            .apply()
        _seerr.value = session
        refresh(force = true)
        null
    }

    fun disconnectSeerr() {
        val session = _seerr.value ?: return
        scope.launch { seerrClient.signOut(session) }
        prefs.edit().remove(KEY_SR_URL).remove(KEY_SR_COOKIE).remove(KEY_SR_KEY).remove(KEY_SR_NAME).apply()
        _seerr.value = null
        _trending.value = emptyList()
        _discover.value = emptyMap()
    }

    suspend fun search(query: String): Result<List<SeerrTitle>> {
        val session = _seerr.value ?: return Result.success(emptyList())
        return runCatching { seerrClient.search(session, query) }
    }

    /** Requests [title]. Returns an error message, or null when the request went through. */
    suspend fun request(title: SeerrTitle): String? = attempt {
        val session = _seerr.value ?: return@attempt "Connect Seerr first."
        seerrClient.request(session, title)
        refresh(force = true)
        null
    }

    private fun loadSeerr(): SeerrSession? {
        val url = prefs.getString(KEY_SR_URL, null) ?: return null
        val cookie = prefs.getString(KEY_SR_COOKIE, null)
        val key = prefs.getString(KEY_SR_KEY, null)
        if (cookie == null && key == null) return null
        return SeerrSession(url, cookie, key, prefs.getString(KEY_SR_NAME, "")!!)
    }

    private suspend fun attempt(block: suspend () -> String?): String? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: ServerException) {
        if (e.code in 300..399) appContext.getString(R.string.tv_changed_server) else e.message
    } catch (e: Exception) {
        Log.w(TAG, "media server call failed", e)
        e.message ?: "Something went wrong."
    }

    private companion object {
        const val TAG = "HarborMedia"
        const val KEY_DEVICE = "device_id"
        const val KEY_PLAYER = "player"
        const val KEY_JF_URL = "jellyfin_url"
        const val KEY_JF_USER = "jellyfin_user_id"
        const val KEY_JF_NAME = "jellyfin_user_name"
        const val KEY_JF_TOKEN = "jellyfin_token"
        const val KEY_SR_URL = "seerr_url"
        const val KEY_SR_COOKIE = "seerr_cookie"
        const val KEY_SR_KEY = "seerr_api_key"
        const val KEY_SR_NAME = "seerr_user_name"
    }
}
