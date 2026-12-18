package com.ilieinc.harborlauncher.tv.ui

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.ilieinc.harborlauncher.tv.BuildConfig
import com.ilieinc.harborlauncher.tv.R
import com.ilieinc.harborlauncher.tv.TvApplication
import com.ilieinc.harborlauncher.tv.apps.LaunchableApp
import com.ilieinc.harborlauncher.tv.apps.WatchNextSource
import com.ilieinc.harborlauncher.tv.core.TvArrangement
import com.ilieinc.harborlauncher.tv.core.TvBackgrounds
import com.ilieinc.harborlauncher.tv.core.TvSettings
import com.ilieinc.harborlauncher.tv.core.WatchNextRules
import com.ilieinc.harborlauncher.tv.sync.TvAuthState

/** The TV home screen. It is the HOME activity, so Back never leaves it; Home brings it back to the top. */
class HomeActivity : ComponentActivity() {
    private var homePresses by mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as TvApplication
        setContent { HarborTv(app, homePresses) }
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
    }
}

private enum class Panel { NONE, SETTINGS }

private sealed interface Popup {
    data class AppOptions(val app: LaunchableApp, val row: HomeRow) : Popup

    data object GroupPicker : Popup

    data object BackgroundPicker : Popup

    data object EmailSignIn : Popup
}

@Composable
private fun HarborTv(app: TvApplication, homePresses: Int) {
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

    var panel by remember { mutableStateOf(Panel.NONE) }
    var popup by remember { mutableStateOf<Popup?>(null) }
    var moving by remember { mutableStateOf<MoveTarget?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    val listState = rememberLazyListState()
    val noPicker = stringResource(R.string.tv_background_no_picker)
    val askWatchNext = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { app.watchNext.refresh() }
    val allowWatchNext = { runCatching { askWatchNext.launch(WatchNextSource.PERMISSION) } }
    val pickPhoto = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) sync.setPhoto(uri) }

    LaunchedEffect(homePresses) {
        if (homePresses == 0) return@LaunchedEffect
        panel = Panel.NONE
        popup = null
        moving = null
        listState.animateScrollToItem(0)
    }
    LaunchedEffect(auth) { if (auth is TvAuthState.SignedIn && popup == Popup.EmailSignIn) popup = null }

    val byPackage = remember(installed) { installed.associateBy { it.packageName } }
    val rows = remember(installed, state) { TvArrangement.arrange(installed.map { it.tvApp }, state) }
    val favorites = remember(rows, byPackage) { rows.favorites.mapNotNull { byPackage[it.packageName] } }
    val apps = remember(rows, byPackage) { rows.apps.mapNotNull { byPackage[it.packageName] } }
    val continueWatching = remember(watchNextEntries, installed, state.hidden, settings.continueWatching) {
        if (!settings.continueWatching) emptyList() else WatchNextRules.arrange(watchNextEntries, byPackage.keys, state.hidden.toSet())
    }

    BackHandler(enabled = panel != Panel.NONE || moving != null) {
        if (moving != null) moving = null else panel = Panel.NONE
    }

    HarborTvTheme(settings, wallpaper) {
        Backdrop(wallpaper, settings)
        when (panel) {
            Panel.NONE -> HomeScreen(
                continueWatching = continueWatching,
                askForWatchNext = settings.continueWatching && !watchNextAllowed,
                favorites = favorites,
                apps = apps,
                settings = settings,
                moving = moving,
                listState = listState,
                onOpen = { app.apps.launch(activity, it) },
                onOpenWatchNext = { app.watchNext.open(activity, it) },
                onAllowWatchNext = { allowWatchNext() },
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
                onOpenSettings = { panel = Panel.SETTINGS },
            )

            Panel.SETTINGS -> SettingsScreen(
                auth = auth,
                account = account,
                deviceId = sync.deviceId,
                status = status.copy(error = message ?: status.error),
                own = state.settings,
                hiddenApps = state.hidden.map { it to byPackage[it] },
                watchNextAllowed = watchNextAllowed,
                grantCommand = "adb shell pm grant ${activity.packageName} ${WatchNextSource.PERMISSION}",
                versionName = BuildConfig.VERSION_NAME,
                actions = object : SettingsActions {
                    override fun signInWithGoogle() {
                        message = null
                        sync.signInWithGoogle(activity) { message = it }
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

                    override fun openHomeSettings() {
                        val intents = listOf(Intent(Settings.ACTION_HOME_SETTINGS), Intent(Settings.ACTION_SETTINGS))
                        intents.firstOrNull { runCatching { activity.startActivity(it) }.isSuccess }
                    }
                },
            )
        }

        when (val p = popup) {
            null -> Unit

            is Popup.AppOptions -> {
                val pkg = p.app.packageName
                val isFavorite = pkg in state.favorites
                ChoiceDialog(
                    title = p.app.label,
                    choices = listOf(
                        Choice(stringResource(R.string.tv_open)) { app.apps.launch(activity, p.app) },
                        Choice(stringResource(if (isFavorite) R.string.tv_remove_favorite else R.string.tv_add_favorite)) {
                            sync.edit { TvArrangement.toggleFavorite(it, pkg) }
                        },
                        Choice(stringResource(R.string.tv_move), stringResource(R.string.tv_move_hint)) { moving = MoveTarget(p.row, pkg) },
                        Choice(stringResource(R.string.tv_hide)) { sync.edit { TvArrangement.setHidden(it, pkg, true) } },
                        Choice(stringResource(R.string.tv_app_info)) { app.apps.openAppInfo(activity, pkg) },
                    ),
                    onDismiss = { popup = null },
                )
            }

            Popup.GroupPicker -> {
                val acc = account
                if (acc == null) {
                    popup = null
                } else {
                    val current = acc.groupOf(sync.deviceId)?.id
                    val choices = groupChoices(acc, current) { sync.joinGroup(it) } +
                        Choice(stringResource(R.string.tv_group_new)) { sync.createTvGroup() } +
                        listOfNotNull(current?.let { Choice(stringResource(R.string.tv_group_leave)) { sync.leaveGroup() } })
                    ChoiceDialog(stringResource(R.string.tv_group_pick), choices) { popup = null }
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
                ChoiceDialog(stringResource(R.string.tv_background), choices) { popup = null }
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
        }
    }
}
