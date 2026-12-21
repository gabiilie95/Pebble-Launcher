package com.ilieinc.harborlauncher.tv.ui

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.OpenWith
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import coil.request.ImageRequest
import com.ilieinc.harborlauncher.tv.BuildConfig
import com.ilieinc.harborlauncher.tv.R
import com.ilieinc.harborlauncher.tv.TvApplication
import com.ilieinc.harborlauncher.tv.apps.LaunchableApp
import com.ilieinc.harborlauncher.tv.apps.WatchNextSource
import com.ilieinc.harborlauncher.tv.core.JellyfinPlayer
import com.ilieinc.harborlauncher.tv.core.SeerrTitle
import com.ilieinc.harborlauncher.tv.core.TvApp
import com.ilieinc.harborlauncher.tv.core.TvArrangement
import com.ilieinc.harborlauncher.tv.core.TvBackgrounds
import com.ilieinc.harborlauncher.tv.core.TvSettings
import com.ilieinc.harborlauncher.tv.core.WatchNextRules
import com.ilieinc.harborlauncher.tv.home.HomeButtonService
import com.ilieinc.harborlauncher.tv.media.JellyfinItem
import com.ilieinc.harborlauncher.tv.media.SeerrLists
import com.ilieinc.harborlauncher.tv.sync.TvAuth
import com.ilieinc.harborlauncher.tv.sync.TvAuthState
import kotlinx.coroutines.launch

/** The TV home screen. It is the HOME activity, so Back never leaves it; Home brings it back to the top. */
class HomeActivity : ComponentActivity() {
    private var homePresses by mutableIntStateOf(0)
    private var homeButtonOn by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as TvApplication
        setContent { HarborTv(app, homePresses, homeButtonOn) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // Pressing Home while Harbor is showing: close whatever is open and go back to the top.
        if (intent.hasCategory(Intent.CATEGORY_HOME)) homePresses++
    }

    override fun onResume() {
        super.onResume()
        (application as TvApplication).sync.refresh()
        (application as TvApplication).watchNext.refresh()
        (application as TvApplication).media.refresh()
        homeButtonOn = HomeButtonService.isOn(this)
    }
}

private enum class Panel { NONE, SETTINGS, SEARCH }

private fun Activity.openTvSettings(cast: Boolean = false) {
    val targets = buildList {
        if (cast) {
            // Google TV exposes receiver preferences separately from Android's screen mirroring UI.
            add(Intent("com.google.android.settings.CAST_RECEIVER_SETTINGS").setPackage("com.google.android.apps.mediashell"))
            add(Intent(Settings.ACTION_CAST_SETTINGS))
        }
        add(Intent(Settings.ACTION_SETTINGS))
    }
    for (intent in targets) {
        try {
            startActivity(intent)
            return
        } catch (_: ActivityNotFoundException) {
            // Some TV manufacturers only expose the main settings screen.
        } catch (_: SecurityException) {
            // The receiver settings may be restricted to system callers.
        }
    }
    Toast.makeText(this, R.string.tv_settings_unavailable, Toast.LENGTH_SHORT).show()
}

private sealed interface Popup {
    data class AppOptions(val app: LaunchableApp, val row: HomeRow) : Popup

    data object EditFavorites : Popup

    data class Disconnect(val server: String, val confirm: () -> Unit) : Popup

    data object GroupPicker : Popup

    data object BackgroundPicker : Popup

    data object EmailSignIn : Popup

    data object JellyfinConnect : Popup

    data object SeerrConnect : Popup

    data object PlayerPicker : Popup

    data class SeerrDetails(val title: SeerrTitle) : Popup
}

@Composable
private fun HarborTv(app: TvApplication, homePresses: Int, homeButtonOn: Boolean) {
    val sync = app.sync
    val activity = LocalContext.current as Activity
    val installed by app.apps.apps.collectAsState()
    val state by sync.state.collectAsState()
    val settings by sync.settings.collectAsState()
    val photo by sync.wallpaper.collectAsState()
    // The photo only shows when it is the chosen background; the built-in ones are drawn.
    val wallpaper = photo.takeIf { settings.background == TvBackgrounds.PHOTO }
    val auth by sync.auth.state.collectAsState()
    val account by sync.account.collectAsState()
    val status by sync.status.collectAsState()
    val watchNextEntries by app.watchNext.entries.collectAsState()
    val watchNextAllowed by app.watchNext.allowed.collectAsState()
    val media = app.media
    val jellyfin by media.jellyfin.collectAsState()
    val seerr by media.seerr.collectAsState()
    val player by media.player.collectAsState()
    val resume by media.resume.collectAsState()
    val nextUp by media.nextUp.collectAsState()
    val trending by media.trending.collectAsState()
    val latest by media.latest.collectAsState()
    val discover by media.discover.collectAsState()
    val scope = rememberCoroutineScope()
    val quickConnect by media.quickConnect.collectAsState()

    var page by remember(homePresses) { mutableStateOf(TvPage.HOME) }
    var setup by rememberSaveable { mutableStateOf(sync.setupPending) }
    var setupSection by remember { mutableStateOf<SettingsSection?>(null) }
    fun finishSetup() {
        sync.finishSetup()
        page = TvPage.HOME
        setup = false
        setupSection = null
    }
    var panel by remember { mutableStateOf(Panel.NONE) }
    var popup by remember { mutableStateOf<Popup?>(null) }
    var moving by remember { mutableStateOf<MoveTarget?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var signingIn by remember { mutableStateOf(false) }
    val chooser = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        scope.launch {
            try {
                result.data?.let { data -> sync.auth.finishChooser(data).onFailure { message = TvAuth.describe(activity, it) } }
            } finally {
                signingIn = false
            }
        }
    }
    val noPicker = stringResource(R.string.tv_background_no_picker)
    val askWatchNext = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { app.watchNext.refresh() }
    val allowWatchNext = { runCatching { askWatchNext.launch(WatchNextSource.PERMISSION) } }
    val pickPhoto = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) sync.setPhoto(uri) }

    LaunchedEffect(homePresses) {
        if (homePresses == 0) return@LaunchedEffect
        if (setup) finishSetup()
        panel = Panel.NONE
        popup = null
        moving = null
    }
    LaunchedEffect(auth) {
        if (auth is TvAuthState.SignedIn) {
            message = null
            if (popup == Popup.EmailSignIn) popup = null
        }
    }

    val byPackage = remember(installed) { installed.associateBy { it.packageName } }
    val rows = remember(installed, state.favorites, state.order, state.hidden, state.appLabels) { TvArrangement.arrange(installed.map { it.tvApp }, state) }
    fun tile(item: TvApp) = byPackage[item.packageName]
        ?: LaunchableApp(item.packageName, item.label, component = null, isTvApp = false, banner = null, icon = null)
    val favorites = remember(rows, byPackage) { rows.favorites.map(::tile) }
    val apps = remember(rows, byPackage) { rows.apps.map(::tile) }
    val continueWatching = remember(watchNextEntries, installed, state.hidden, settings.continueWatching, jellyfin) {
        if (!settings.continueWatching) {
            emptyList()
        } else {
            // With Jellyfin connected its own row is better (it plays the item), so its players' entries would repeat it.
            val players = if (jellyfin != null) JellyfinPlayer.entries.mapNotNull { it.packageName }.toSet() else emptySet()
            WatchNextRules.arrange(watchNextEntries, byPackage.keys, state.hidden.toSet()).filter { it.packageName !in players }
        }
    }
    val playFailed = stringResource(R.string.tv_play_failed)
    fun play(item: JellyfinItem) {
        scope.launch { if (!media.play(activity, item)) Toast.makeText(activity, playFailed, Toast.LENGTH_SHORT).show() }
    }
    fun jellyfinCard(item: JellyfinItem, showProgress: Boolean): MediaCardModel {
        val session = jellyfin
        val image = if (item.imageUrl != null && session != null) {
            ImageRequest.Builder(activity).data(item.imageUrl).apply { media.jellyfinClient.authHeader(session).forEach { (k, v) -> addHeader(k, v) } }.build()
        } else {
            item.imageUrl
        }
        return MediaCardModel("jf-${item.id}", image, item.title, item.subtitle, if (showProgress) item.progress else null, onClick = { play(item) })
    }
    val continueTitle = stringResource(R.string.tv_row_jellyfin_continue)
    val nextUpTitle = stringResource(R.string.tv_row_next_up)
    val trendingTitle = stringResource(R.string.tv_row_trending)
    val watchRows = remember(settings.continueWatching, resume, continueWatching, nextUp, jellyfin, continueTitle, nextUpTitle) {
        buildList {
            val cards = (if (settings.continueWatching) resume.map { jellyfinCard(it, true) } else emptyList()) +
                continueWatching.map { entry ->
                    MediaCardModel("wn-${entry.id}", entry.posterUri, entry.title, entry.subtitle, entry.progress, onClick = { app.watchNext.open(activity, entry) })
                }
            if (cards.isNotEmpty()) add(MediaRow(CONTINUE_ROW, continueTitle, cards))
            if (nextUp.isNotEmpty()) add(MediaRow("next-up", nextUpTitle, nextUp.map { jellyfinCard(it, false) }))
        }
    }
    val latestTitle = stringResource(R.string.tv_row_latest)
    val seerrTitles = mapOf(
        SeerrLists.POPULAR_MOVIES to stringResource(R.string.tv_row_popular_movies),
        SeerrLists.POPULAR_SHOWS to stringResource(R.string.tv_row_popular_shows),
        SeerrLists.UPCOMING to stringResource(R.string.tv_row_upcoming),
    )
    val statusLabels = SeerrStatusLabels.current()
    fun seerrRow(key: String, title: String, titles: List<SeerrTitle>) = MediaRow(
        key,
        title,
        titles.map { t ->
            MediaCardModel(
                key = "sr-${t.mediaType}-${t.tmdbId}",
                image = t.posterUrl,
                title = t.title,
                subtitle = t.year,
                badge = statusLabels.of(t),
                poster = true,
                onClick = { popup = Popup.SeerrDetails(t) },
            )
        },
    )
    val discoverRows = remember(latest, latestTitle, jellyfin, seerr, trending, trendingTitle, discover, seerrTitles, statusLabels) {
        buildList {
            if (latest.isNotEmpty()) add(MediaRow("latest", latestTitle, latest.map { jellyfinCard(it, false) }))
            if (seerr != null) {
                if (trending.isNotEmpty()) add(seerrRow("trending", trendingTitle, trending))
                for ((list, title) in seerrTitles) {
                    val titles = discover[list].orEmpty()
                    if (titles.isNotEmpty()) add(seerrRow("discover-$list", title, titles))
                }
            }
        }
    }
    LaunchedEffect(discoverRows.isEmpty()) {
        if (discoverRows.isEmpty() && page == TvPage.DISCOVER) page = TvPage.HOME
    }
    val playerLabels = mapOf(
        JellyfinPlayer.WHOLPHIN to stringResource(R.string.tv_player_wholphin),
        JellyfinPlayer.JELLYFIN to stringResource(R.string.tv_player_jellyfin),
        JellyfinPlayer.ANY to stringResource(R.string.tv_player_any),
    )

    BackHandler(enabled = panel != Panel.NONE || moving != null) {
        if (moving != null) moving = null else panel = Panel.NONE
    }

    HarborTvTheme(settings, wallpaper) {
        Backdrop(wallpaper, settings)
        if (setup) {
            TvSetup(
                replay = !sync.setupPending,
                hasApps = apps.any { !it.missing },
                favoriteCount = favorites.size,
                syncAvailable = auth != TvAuthState.NotConfigured,
                group = account?.groupOf(sync.deviceId)?.name,
                media = listOfNotNull(
                    jellyfin?.let { stringResource(R.string.tv_jellyfin) },
                    seerr?.let { stringResource(R.string.tv_seerr) },
                ).joinToString(" · "),
                onFavorites = { popup = Popup.EditFavorites },
                onSection = {
                    setupSection = it
                    panel = Panel.SETTINGS
                },
                onFinish = ::finishSetup,
            )
        } else if (panel != Panel.SEARCH) {
            key(homePresses) {
                HomeScreen(
                    page = page,
                    onPage = { page = it },
                    onEditFavorites = { popup = Popup.EditFavorites },
                    watchRows = watchRows,
                    discoverRows = discoverRows,
                    askForWatchNext = settings.continueWatching && !watchNextAllowed,
                    favorites = favorites,
                    apps = apps,
                    settings = settings,
                    moving = moving,
                    onOpen = { app.apps.launch(activity, it) },
                    onAllowWatchNext = { allowWatchNext() },
                    onSearch = if (seerr != null) {
                        { panel = Panel.SEARCH }
                    } else {
                        null
                    },
                    onOptions = { a, row -> popup = Popup.AppOptions(a, row) },
                    onMove = { target, delta ->
                        sync.edit { s ->
                            when (target.row) {
                                HomeRow.FAVORITES -> s.copy(favorites = TvArrangement.move(s.favorites, favorites.map { it.packageName }, target.packageName, delta))
                                HomeRow.APPS -> s.copy(order = TvArrangement.move(s.order, apps.map { it.packageName }, target.packageName, delta))
                            }
                        }
                    },
                    onFinishMove = { moving = null },
                    onOpenCast = { activity.openTvSettings(cast = true) },
                    onOpenSettings = { panel = Panel.SETTINGS },
                )
            }
        }
        when (panel) {
            Panel.NONE -> Unit

            Panel.SETTINGS -> SettingsScreen(
                setupSection = setupSection,
                onDismiss = {
                    panel = Panel.NONE
                    setupSection = null
                },
                auth = auth,
                account = account,
                deviceId = sync.deviceId,
                status = status.copy(error = message ?: status.error),
                own = state.settings,
                hiddenApps = state.hidden.map { it to (byPackage[it]?.label ?: state.appLabels[it] ?: it) },
                watchNextAllowed = watchNextAllowed,
                grantCommand = "adb shell pm grant ${activity.packageName} ${WatchNextSource.PERMISSION}",
                media = MediaSettingsInfo(
                    jellyfin = jellyfin?.userName,
                    jellyfinServer = jellyfin?.baseUrl,
                    player = playerLabels.getValue(player),
                    seerr = seerr?.userName?.ifEmpty { seerr?.baseUrl },
                    seerrServer = seerr?.baseUrl,
                ),
                versionName = BuildConfig.VERSION_NAME,
                homeButtonOn = homeButtonOn,
                homeButtonCommand = HomeButtonService.adbCommand(activity),
                actions = object : SettingsActions {
                    override fun showSetup() {
                        panel = Panel.NONE
                        setup = true
                    }

                    override fun signInWithGoogle() {
                        if (signingIn) return
                        signingIn = true
                        message = null
                        scope.launch {
                            var waitingForChooser = false
                            try {
                                sync.auth.signInWithGoogle(activity) { intent ->
                                    chooser.launch(intent)
                                    waitingForChooser = true
                                }.onFailure { message = TvAuth.describe(activity, it) }
                            } finally {
                                if (!waitingForChooser) signingIn = false
                            }
                        }
                    }

                    override fun signInWithEmail() {
                        message = null
                        popup = Popup.EmailSignIn
                    }

                    override fun signOut() = sync.signOut()

                    override fun pickGroup() {
                        popup = Popup.GroupPicker
                    }

                    override fun pickBackground() {
                        popup = Popup.BackgroundPicker
                    }

                    override fun syncNow() {
                        message = null
                        sync.syncNow()
                    }

                    override fun editSettings(transform: (TvSettings) -> TvSettings) = sync.editSettings(transform)

                    override fun unhide(packageName: String) = sync.edit { TvArrangement.setHidden(it, packageName, false) }

                    override fun toggleContinueWatching() {
                        val turningOn = !state.settings.continueWatching
                        sync.editSettings { it.copy(continueWatching = turningOn) }
                        if (turningOn && !watchNextAllowed) allowWatchNext()
                    }

                    override fun jellyfin() {
                        popup = if (jellyfin == null) Popup.JellyfinConnect else Popup.Disconnect(activity.getString(R.string.tv_jellyfin), media::disconnectJellyfin)
                    }

                    override fun pickPlayer() {
                        popup = Popup.PlayerPicker
                    }

                    override fun seerr() {
                        popup = if (seerr == null) Popup.SeerrConnect else Popup.Disconnect(activity.getString(R.string.tv_seerr), media::disconnectSeerr)
                    }

                    override fun openDeviceSettings() = activity.openTvSettings()

                    override fun openHomeButton() {
                        runCatching { activity.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
                    }

                    override fun openHomeSettings() {
                        val intents = listOf(Intent(Settings.ACTION_HOME_SETTINGS), Intent(Settings.ACTION_SETTINGS))
                        intents.firstOrNull { runCatching { activity.startActivity(it) }.isSuccess }
                    }
                },
            )

            Panel.SEARCH -> SeerrSearchScreen(media, onPick = { popup = Popup.SeerrDetails(it) })
        }

        when (val p = popup) {
            null -> Unit

            is Popup.AppOptions -> {
                val pkg = p.app.packageName
                val item = byPackage[pkg] ?: p.app
                val isFavorite = pkg in state.favorites
                ChoiceDialog(
                    title = item.label,
                    choices = listOfNotNull(
                        Choice(
                            stringResource(if (item.missing) R.string.tv_install_play else R.string.tv_open),
                            if (item.missing) pkg else null,
                            icon = if (item.missing) Icons.Rounded.CloudDownload else Icons.Rounded.PlayArrow,
                        ) { app.apps.launch(activity, item) },
                        Choice(
                            stringResource(if (isFavorite) R.string.tv_remove_favorite else R.string.tv_add_favorite),
                            icon = if (isFavorite) Icons.Rounded.StarBorder else Icons.Rounded.Star,
                        ) {
                            sync.edit { TvArrangement.toggleFavorite(it, pkg) }
                        },
                        Choice(
                            stringResource(R.string.tv_move),
                            stringResource(if (p.row == HomeRow.APPS) R.string.tv_move_grid else R.string.tv_move_hint),
                            icon = Icons.Rounded.OpenWith,
                        ) { moving = MoveTarget(p.row, pkg) },
                        Choice(stringResource(R.string.tv_hide), icon = Icons.Rounded.VisibilityOff) { sync.edit { TvArrangement.setHidden(it, pkg, true) } },
                        if (item.missing) null else Choice(stringResource(R.string.tv_app_info), icon = Icons.Rounded.Info) { app.apps.openAppInfo(activity, pkg) },
                    ),
                    onDismiss = { popup = null },
                )
            }

            is Popup.Disconnect -> ChoiceDialog(
                title = stringResource(R.string.tv_disconnect_title, p.server),
                choices = listOf(
                    Choice(stringResource(R.string.tv_cancel)) {},
                    Choice(stringResource(R.string.tv_disconnect), stringResource(R.string.tv_disconnect_summary), onPick = p.confirm),
                ),
                onDismiss = { popup = null },
            )

            Popup.EditFavorites -> FavoritesDialog(
                apps = apps,
                favorites = state.favorites,
                onToggle = { pkg -> sync.edit { TvArrangement.toggleFavorite(it, pkg) } },
                onDismiss = { popup = null },
            )

            Popup.GroupPicker -> {
                val acc = account
                if (acc == null) {
                    popup = null
                } else {
                    val current = acc.groupOf(sync.deviceId)?.id
                    val choices = groupChoices(acc, current) { sync.joinGroup(it) } +
                        Choice(stringResource(R.string.tv_group_new)) { sync.createTvGroup() } +
                        listOfNotNull(current?.let { Choice(stringResource(R.string.tv_group_leave)) { sync.leaveGroup() } })
                    ChoiceDialog(stringResource(R.string.tv_group_pick), choices, onDismiss = { popup = null })
                }
            }

            Popup.BackgroundPicker -> {
                val choices = TvBackgrounds.BUILT_IN.map { key ->
                    Choice(backgroundLabel(key), selected = settings.background == key) { sync.editSettings { it.copy(background = key) } }
                } + listOfNotNull(
                    photo?.let {
                        Choice(stringResource(R.string.tv_background_photo), selected = settings.background == TvBackgrounds.PHOTO) {
                            sync.editSettings { it.copy(background = TvBackgrounds.PHOTO) }
                        }
                    },
                    Choice(stringResource(R.string.tv_background_choose), stringResource(R.string.tv_background_choose_summary)) {
                        val opened = runCatching { pickPhoto.launch(arrayOf("image/*")) }.isSuccess
                        if (!opened) message = noPicker
                    },
                )
                ChoiceDialog(stringResource(R.string.tv_background), choices, onDismiss = { popup = null })
            }

            Popup.EmailSignIn -> EmailSignInDialog(
                error = message,
                busy = status.busy,
                onSubmit = { email, password, create ->
                    message = null
                    sync.signInWithEmail(email, password, create) { error -> if (!error.isNullOrEmpty()) message = error }
                },
                onDismiss = { popup = null },
            )

            Popup.JellyfinConnect -> JellyfinConnectDialog(media, quickConnect, settings.jellyfinUrl) {
                media.jellyfin.value?.let { sync.rememberServer(true, it.baseUrl) }
                popup = null
            }

            Popup.SeerrConnect -> SeerrConnectDialog(media, settings.seerrUrl) {
                media.seerr.value?.let { sync.rememberServer(false, it.baseUrl) }
                popup = null
            }

            Popup.PlayerPicker -> {
                val pm = activity.packageManager
                val choices = JellyfinPlayer.entries.map { option ->
                    val installedPlayer = option.packageName == null || runCatching { pm.getPackageInfo(option.packageName!!, 0) }.isSuccess
                    val label = playerLabels.getValue(option)
                    Choice(label, if (installedPlayer) null else stringResource(R.string.tv_player_missing, label), selected = option == player) { media.setPlayer(option) }
                }
                ChoiceDialog(stringResource(R.string.tv_player), choices, onDismiss = { popup = null })
            }

            is Popup.SeerrDetails -> SeerrTitleDialog(
                title = p.title,
                canPlay = jellyfin != null,
                onPlay = {
                    popup = null
                    if (!media.play(activity, p.title.jellyfinItemId!!, 0)) Toast.makeText(activity, playFailed, Toast.LENGTH_SHORT).show()
                },
                onRequest = { media.request(p.title) },
                onDismiss = { popup = null },
            )
        }
    }
}
