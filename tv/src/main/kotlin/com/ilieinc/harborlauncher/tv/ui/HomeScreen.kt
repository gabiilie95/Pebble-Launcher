package com.ilieinc.harborlauncher.tv.ui

import android.graphics.Bitmap
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import coil.compose.AsyncImage
import com.ilieinc.harborlauncher.tv.R
import com.ilieinc.harborlauncher.tv.apps.LaunchableApp
import com.ilieinc.harborlauncher.tv.core.TvGrid
import com.ilieinc.harborlauncher.tv.core.TvSettings
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Which row an app being moved is in. */
enum class HomeRow { FAVORITES, APPS }

data class MoveTarget(val row: HomeRow, val packageName: String)

/**
 * Harbor's TV home screen: the clock over the wallpaper, a row of large favorites, and every app below in a grid.
 * Its own design for the couch, not the phone's grid: big focus targets, one press to open, hold OK for options.
 */
@Composable
@OptIn(ExperimentalFoundationApi::class)
internal fun HomeScreen(
    page: TvPage,
    onPage: (TvPage) -> Unit,
    watchRows: List<MediaRow>,
    discoverRows: List<MediaRow>,
    onEditFavorites: () -> Unit,
    askForWatchNext: Boolean,
    favorites: List<LaunchableApp>,
    apps: List<LaunchableApp>,
    settings: TvSettings,
    moving: MoveTarget?,
    onOpen: (LaunchableApp) -> Unit,
    onAllowWatchNext: () -> Unit,
    onSearch: (() -> Unit)?,
    onOptions: (LaunchableApp, HomeRow) -> Unit,
    onMove: (MoveTarget, Int) -> Unit,
    onFinishMove: () -> Unit,
    onOpenCast: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val listState = key(page) { rememberLazyListState() }
    val firstRail = key(page) { rememberLazyListState() }
    val gridRows = remember(apps, page) { if (page == TvPage.DISCOVER) emptyList() else apps.chunked(GRID_COLUMNS) }
    val activeTab = remember { FocusRequester() }
    val first = remember { FocusRequester() }
    var inContent by remember { mutableStateOf(false) }
    var entering by remember { mutableStateOf<TvPage?>(null) }
    val canEdit = remember(apps) { apps.any { !it.missing } }
    val showFavorites = page == TvPage.HOME && (favorites.isNotEmpty() || canEdit)
    val showPermission = page == TvPage.HOME && askForWatchNext && watchRows.none { it.key == CONTINUE_ROW }
    val media = when (page) {
        TvPage.HOME -> watchRows
        TvPage.DISCOVER -> discoverRows
        TvPage.APPS -> emptyList()
    }
    val firstKey = when {
        showFavorites -> "favorites"
        media.isNotEmpty() -> media.first().key
        showPermission -> "permission"
        else -> "apps-0"
    }
    LaunchedEffect(page, entering) {
        if (entering != page) return@LaunchedEffect
        listState.scrollToItem(0)
        if (firstRail.firstVisibleItemIndex != 0 || firstRail.firstVisibleItemScrollOffset != 0) firstRail.scrollToItem(0)
        withFrameNanos { }
        if (!runCatching { first.requestFocus() }.getOrDefault(false)) activeTab.requestFocus()
        entering = null
    }
    BackHandler(enabled = moving == null) {
        entering = null
        if (inContent) {
            activeTab.requestFocus()
        } else if (page != TvPage.HOME) {
            onPage(TvPage.HOME)
        } else {
            activeTab.requestFocus()
        }
    }
    LaunchedEffect(page) {
        if (entering == null && moving == null) activeTab.requestFocus()
    }
    // A package scan can insert Favorites ahead of the initially visible permission row.
    LaunchedEffect(inContent, page, firstKey) {
        if (!inContent && entering == null) listState.scrollToItem(0)
    }
    val verticalKeys = remember(page) { VerticalKeys() }
    val favoriteFocus = remember { HashMap<String, FocusRequester>() }
    val appFocus = remember { HashMap<String, FocusRequester>() }
    fun requester(row: HomeRow, pkg: String) = (if (row == HomeRow.FAVORITES) favoriteFocus else appFocus).getOrPut(pkg) { FocusRequester() }

    // TV focus search can skip from a wide carousel to a distant grid tile. Always enter
    // through the first app and move exactly one row, even across the lazy composition edge.
    val scope = rememberCoroutineScope()
    val beforeApps = when {
        showPermission -> "permission"
        media.isNotEmpty() -> media.last().key
        showFavorites -> "favorites"
        else -> null
    }

    fun focusApp(index: Int, down: Boolean? = null) {
        val app = apps.getOrNull(index) ?: return
        val target = requester(HomeRow.APPS, app.packageName)
        verticalKeys.pending?.cancel()
        val row = index / GRID_COLUMNS
        if (listState.layoutInfo.visibleItemsInfo.any { it.key == "apps-$row" } && runCatching { target.requestFocus() }.getOrDefault(false)) return
        verticalKeys.pending = scope.launch {
            val info = listState.layoutInfo
            val item = info.totalItemsCount - gridRows.size + row
            if (item !in 0 until info.totalItemsCount) return@launch
            // Reveal only enough of the grid for the requested row, leaving context above it.
            val revealBelow = down ?: (item > listState.firstVisibleItemIndex)
            listState.scrollToItem(item, if (revealBelow) -info.viewportSize.height * 2 / 3 else 0)
            withFrameNanos { }
            runCatching { target.requestFocus() }
        }
    }

    fun rowKeys(key: String): Modifier = Modifier.onPreviewKeyEvent { event ->
        if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
        when {
            key == firstKey && event.key == Key.DirectionUp -> activeTab.requestFocus()
            key == beforeApps && apps.isNotEmpty() && event.key == Key.DirectionDown -> focusApp(0, down = true)
            else -> return@onPreviewKeyEvent false
        }
        true
    }

    // A sync can remove the selected tile even while the remote is in move mode.
    val finishMove = rememberUpdatedState(onFinishMove)
    // Keeps focus on the app being moved as it changes rows of the grid.
    LaunchedEffect(moving, favorites, apps) {
        val target = moving ?: return@LaunchedEffect
        val source = if (target.row == HomeRow.APPS) apps else favorites
        val index = source.indexOfFirst { it.packageName == target.packageName }
        if (index < 0) {
            finishMove.value()
            return@LaunchedEffect
        }
        withFrameNanos { }
        if (target.row == HomeRow.APPS) {
            focusApp(index)
        } else {
            runCatching { requester(target.row, target.packageName).requestFocus() }
        }
    }

    Column(modifier.fillMaxSize()) {
        if (moving != null) {
            val label = apps.firstOrNull { it.packageName == moving.packageName }?.label.orEmpty()
            Row(
                Modifier.fillMaxWidth().height(78.dp).padding(horizontal = HomeInset),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(24.dp),
            ) {
                Text(stringResource(R.string.tv_moving_app, label), color = Color.White, fontSize = 20.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                Text(stringResource(if (moving.row == HomeRow.FAVORITES) R.string.tv_move_hint else R.string.tv_move_grid), color = Color.White, fontSize = 15.sp)
            }
        } else {
            TvNavigation(
                page = page,
                hasDiscover = discoverRows.isNotEmpty(),
                clock = settings.clock,
                activeTab = activeTab,
                onChoose = {
                    entering = it
                    onPage(it)
                },
                onSearch = onSearch,
                onCast = onOpenCast,
                onSettings = onOpenSettings,
            )
        }
        CompositionLocalProvider(LocalBringIntoViewSpec provides EdgeReveal) {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .onFocusChanged { inContent = it.hasFocus }
                    .focusGroup()
                    .onPreviewKeyEvent { event ->
                        if (event.type == KeyEventType.KeyDown && (event.key == Key.DirectionUp || event.key == Key.DirectionDown)) {
                            val key = event.nativeKeyEvent
                            if (verticalKeys.throttle(key.repeatCount, key.eventTime)) return@onPreviewKeyEvent true
                        }
                        val target = moving ?: return@onPreviewKeyEvent false
                        if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent true
                        when (event.key) {
                            Key.DirectionLeft -> onMove(target, -1)

                            Key.DirectionRight -> onMove(target, 1)

                            Key.DirectionUp, Key.DirectionDown -> if (target.row == HomeRow.APPS) {
                                val index = apps.indexOfFirst { it.packageName == target.packageName }
                                val next = TvGrid.adjacent(index, apps.size, GRID_COLUMNS, event.key == Key.DirectionDown)
                                if (next != null) onMove(target, next - index)
                            }

                            Key.Enter, Key.DirectionCenter, Key.NumPadEnter, Key.Back, Key.Escape -> onFinishMove()

                            else -> return@onPreviewKeyEvent false
                        }
                        true
                    },
                contentPadding = PaddingValues(top = 10.dp, bottom = 42.dp),
                verticalArrangement = Arrangement.spacedBy(13.dp),
            ) {
                if (showFavorites) {
                    item(key = "favorites") {
                        Column {
                            SectionTitle(stringResource(R.string.tv_favorites), if (favorites.isNotEmpty() && moving == null) stringResource(R.string.tv_app_options_hint) else null)
                            LazyRow(
                                state = firstRail,
                                modifier = rowKeys("favorites"),
                                horizontalArrangement = Arrangement.spacedBy(16.dp),
                                contentPadding = PaddingValues(vertical = 10.dp, horizontal = HomeInset),
                            ) {
                                items(favorites, key = { it.packageName }) { app ->
                                    AppCard(
                                        app = app,
                                        width = 184.dp,
                                        showName = settings.showAppNames,
                                        moving = moving?.row == HomeRow.FAVORITES && moving.packageName == app.packageName,
                                        onClick = { onOpen(app) },
                                        onLongClick = { onOptions(app, HomeRow.FAVORITES) },
                                        modifier = Modifier.focusRequester(requester(HomeRow.FAVORITES, app.packageName))
                                            .then(if (app == favorites.first()) Modifier.focusRequester(first) else Modifier),
                                    )
                                }
                                if (canEdit) {
                                    item(key = "add") {
                                        FavoriteEditorCard(favorites.isEmpty(), onEditFavorites, if (favorites.isEmpty()) Modifier.focusRequester(first) else Modifier)
                                    }
                                }
                            }
                        }
                    }
                }
                for (row in media) mediaRow(row, rowKeys(row.key), first.takeIf { row.key == firstKey }, firstRail)
                if (showPermission) {
                    item(key = "permission") {
                        AllowWatchNextCard(onAllowWatchNext, rowKeys("permission").then(if (firstKey == "permission") Modifier.focusRequester(first) else Modifier))
                    }
                }
                if (page != TvPage.DISCOVER) {
                    item(key = "apps-title") {
                        SectionTitle(
                            stringResource(R.string.tv_all_apps),
                            if (moving == null && apps.isNotEmpty() && (favorites.isEmpty() || page == TvPage.APPS)) stringResource(R.string.tv_app_options_hint) else null,
                        )
                    }
                    if (apps.isEmpty()) item { Text(stringResource(R.string.tv_no_apps), color = Color.White, modifier = Modifier.padding(horizontal = HomeInset)) }
                }
                items(gridRows.size, key = { "apps-$it" }, contentType = { "app-grid" }) { rowIndex ->
                    val row = gridRows[rowIndex]
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                        modifier = Modifier.fillMaxWidth().padding(horizontal = HomeInset).then(rowKeys("apps-$rowIndex")).focusGroup(),
                    ) {
                        for ((column, app) in row.withIndex()) {
                            AppCard(
                                app = app,
                                width = null,
                                showName = settings.showAppNames,
                                moving = moving?.row == HomeRow.APPS && moving.packageName == app.packageName,
                                onClick = { onOpen(app) },
                                onLongClick = { onOptions(app, HomeRow.APPS) },
                                modifier = Modifier
                                    .weight(1f)
                                    .then(if (firstKey == "apps-0" && rowIndex == 0 && column == 0) Modifier.focusRequester(first) else Modifier)
                                    .focusRequester(requester(HomeRow.APPS, app.packageName))
                                    .onPreviewKeyEvent { event ->
                                        if (event.type != KeyEventType.KeyDown || (event.key != Key.DirectionDown && event.key != Key.DirectionUp)) return@onPreviewKeyEvent false
                                        val down = event.key == Key.DirectionDown
                                        val next = TvGrid.adjacent(rowIndex * GRID_COLUMNS + column, apps.size, GRID_COLUMNS, down)
                                            ?: return@onPreviewKeyEvent down
                                        focusApp(next, down)
                                        true
                                    },
                            )
                        }
                        repeat(GRID_COLUMNS - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
    }
}

/** Only scroll when the tile or its label would reach a screen edge. */
private object EdgeReveal : BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float = TvGrid.reveal(offset, size, containerSize)
}

private class VerticalKeys {
    var pending: Job? = null
    private var lastAt = 0L

    fun throttle(repeats: Int, time: Long): Boolean {
        if (repeats > 0 && time - lastAt < 165) return true
        lastAt = time
        return false
    }
}

const val GRID_COLUMNS = 6

/** The built-in backgrounds: gradients that go with any accent colour. */
private fun backgroundColors(key: String, accent: Color, base: Color): List<Color> = when (key) {
    "dusk" -> listOf(Color(0xFF5B3A8C), Color(0xFF2A1F4E), Color(0xFF0E0B1A))
    "forest" -> listOf(Color(0xFF2F6B4F), Color(0xFF173828), Color(0xFF0A1510))
    "ember" -> listOf(Color(0xFFB0532F), Color(0xFF5A2418), Color(0xFF1A0C08))
    "graphite" -> listOf(Color(0xFF4A5157), Color(0xFF23282C), Color(0xFF0E1113))
    else -> listOf(accent.copy(alpha = 0.48f), Color(0xFF123246), Color(0xFF111923), base)
}

/** The wallpaper photo (or a built-in gradient), darkened and blurred as set, behind every screen. */
@Composable
fun Backdrop(wallpaper: Bitmap?, settings: TvSettings, modifier: Modifier = Modifier) {
    val background = MaterialTheme.colorScheme.background
    val primary = MaterialTheme.colorScheme.primary
    Box(modifier.fillMaxSize()) {
        if (wallpaper != null) {
            val image = remember(wallpaper) { wallpaper.asImageBitmap() }
            Image(
                bitmap = image,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .then(if (settings.wallpaperBlur && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Modifier.blur(28.dp) else Modifier),
            )
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = settings.wallpaperDim / 100f)))
        } else {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Brush.linearGradient(backgroundColors(settings.background, primary, background))),
            )
        }
        // Keeps the rows readable over any wallpaper.
        Box(
            Modifier
                .fillMaxSize()
                .background(Brush.verticalGradient(0f to Color(0x66050910), 0.38f to Color(0x33050910), 1f to Color(0xD60A0F19))),
        )
    }
}

@Composable
private fun SectionTitle(text: String, hint: String? = null) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = HomeInset),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, modifier = Modifier.weight(1f), color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.Medium)
        if (hint != null) Text(hint, color = Color.White.copy(alpha = 0.72f), fontSize = 13.sp)
    }
}

@Composable
private fun FavoriteEditorCard(empty: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Surface(
        onClick = onClick,
        modifier = modifier.width(if (empty) 218.dp else 64.dp).height(if (empty) 56.dp else 103.dp),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.04f),
        shape = ClickableSurfaceDefaults.shape(shape = RoundedCornerShape(12.dp)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Color.White.copy(alpha = 0.11f),
            contentColor = Color.White,
            focusedContainerColor = Color.White,
            focusedContentColor = HarborDeep,
        ),
    ) {
        Row(Modifier.align(Alignment.Center), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Image(
                if (empty) Icons.Rounded.Add else Icons.Rounded.Edit,
                contentDescription = if (empty) null else stringResource(R.string.tv_edit_favorites),
                colorFilter = ColorFilter.tint(LocalContentColor.current),
            )
            if (empty) Text(stringResource(R.string.tv_add_favorite), fontSize = 15.sp)
        }
    }
}

/** One app: its TV banner, or its icon on a tinted card for apps without one. */
@Composable
fun AppCard(
    app: LaunchableApp,
    width: Dp?,
    showName: Boolean,
    moving: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val accent = MaterialTheme.colorScheme.primary
    val shape = RoundedCornerShape(11.dp)
    Column(modifier.then(if (width != null) Modifier.width(width) else Modifier)) {
        Surface(
            onClick = onClick,
            onLongClick = onLongClick,
            modifier = Modifier.tileSelect(onClick, onLongClick).fillMaxWidth().aspectRatio(16f / 9f),
            shape = ClickableSurfaceDefaults.shape(shape = shape),
            colors = ClickableSurfaceDefaults.colors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant,
                focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant,
            ),
            scale = ClickableSurfaceDefaults.scale(focusedScale = if (moving) 1.07f else 1.045f),
            border = ClickableSurfaceDefaults.border(
                border = if (moving) Border(BorderStroke(3.dp, accent), shape = shape) else Border.None,
                focusedBorder = Border(BorderStroke(if (moving) 4.dp else 3.dp, if (moving) accent else Color.White), shape = shape),
            ),
        ) {
            val banner = app.banner
            if (app.missing) {
                Column(
                    modifier = Modifier.fillMaxSize().background(Brush.linearGradient(listOf(accent.copy(alpha = 0.32f), MaterialTheme.colorScheme.surfaceVariant))),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Image(
                        painter = rememberVectorPainter(Icons.Rounded.CloudDownload),
                        contentDescription = stringResource(R.string.tv_install_play),
                        colorFilter = ColorFilter.tint(MaterialTheme.colorScheme.onSurface),
                        modifier = Modifier.size(if (width == null) 26.dp else 44.dp),
                    )
                    Text(
                        text = if (showName) stringResource(R.string.tv_install) else app.label,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 6.dp),
                    )
                }
            } else if (banner != null) {
                Image(bitmap = banner, contentDescription = app.label, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            } else {
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(Brush.linearGradient(listOf(accent.copy(alpha = 0.35f), MaterialTheme.colorScheme.surfaceVariant))),
                ) {
                    Image(
                        bitmap = requireNotNull(app.icon),
                        contentDescription = app.label,
                        modifier = Modifier.align(Alignment.Center).fillMaxHeight(0.66f).aspectRatio(1f),
                    )
                }
            }
        }
        if (showName) {
            Spacer(Modifier.height(6.dp))
            Text(
                app.label,
                color = Color.White,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.align(Alignment.CenterHorizontally).padding(horizontal = 2.dp),
            )
        }
    }
}

/** A card of a media row: Continue watching, Next up or Seerr's trending titles. */
data class MediaCardModel(
    val key: String,
    /** Anything Coil loads: a URL string, a content URI or an ImageRequest (for images that need a sign-in header). */
    val image: Any?,
    val title: String,
    val subtitle: String?,
    val progress: Float? = null,
    /** A short label on the picture, such as "Requested" or "Available". */
    val badge: String? = null,
    /** 2:3 poster instead of a 16:9 picture. */
    val poster: Boolean = false,
    val onClick: () -> Unit,
)

data class MediaRow(val key: String, val title: String, val cards: List<MediaCardModel>)

const val CONTINUE_ROW = "continue"

private fun LazyListScope.mediaRow(row: MediaRow, modifier: Modifier, first: FocusRequester?, firstRail: LazyListState) {
    item(key = row.key) {
        Column {
            SectionTitle(row.title)
            LazyRow(
                state = if (first != null) firstRail else rememberLazyListState(),
                modifier = modifier,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                contentPadding = PaddingValues(vertical = 10.dp, horizontal = HomeInset),
            ) {
                items(row.cards, key = { it.key }) { card ->
                    MediaCardView(card, if (first != null && card.key == row.cards.first().key) Modifier.focusRequester(first) else Modifier)
                }
            }
        }
    }
}

@Composable
internal fun MediaCardView(card: MediaCardModel, modifier: Modifier = Modifier) {
    val accent = MaterialTheme.colorScheme.primary
    val shape = RoundedCornerShape(11.dp)
    Column(modifier.width(if (card.poster) 144.dp else 242.dp)) {
        Surface(
            onClick = card.onClick,
            modifier = Modifier.fillMaxWidth().aspectRatio(if (card.poster) 2f / 3f else 16f / 9f),
            shape = ClickableSurfaceDefaults.shape(shape = shape),
            colors = ClickableSurfaceDefaults.colors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant,
                focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant,
            ),
            scale = ClickableSurfaceDefaults.scale(focusedScale = 1.04f),
            border = ClickableSurfaceDefaults.border(focusedBorder = Border(BorderStroke(3.dp, Color.White), shape = shape)),
        ) {
            Image(
                Icons.Rounded.PlayCircle,
                contentDescription = null,
                colorFilter = ColorFilter.tint(MaterialTheme.colorScheme.onSurfaceVariant),
                modifier = Modifier.align(Alignment.Center).size(36.dp),
            )
            AsyncImage(model = card.image, contentDescription = card.title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            card.badge?.let {
                Text(
                    it,
                    color = Color.White,
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(8.dp)
                        .background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(6.dp))
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
            val progress = card.progress
            if (progress != null) {
                Box(
                    Modifier
                        .align(Alignment.BottomStart)
                        .fillMaxWidth()
                        .height(5.dp)
                        .background(Color.Black.copy(alpha = 0.5f)),
                ) {
                    Box(Modifier.fillMaxWidth(progress).height(5.dp).background(accent))
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(card.title, color = Color.White, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        card.subtitle?.let {
            Text(it, color = Color.White.copy(alpha = 0.75f), style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** A compact permission prompt leaves room for actual apps, including on first launch. */
@Composable
private fun AllowWatchNextCard(onClick: () -> Unit, modifier: Modifier = Modifier) {
    Surface(
        onClick = onClick,
        modifier = modifier.padding(horizontal = HomeInset).fillMaxWidth(),
        shape = ClickableSurfaceDefaults.shape(shape = RoundedCornerShape(12.dp)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Color.White.copy(alpha = 0.09f),
            contentColor = Color.White,
            focusedContainerColor = Color.White,
            focusedContentColor = HarborDeep,
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.012f),
    ) {
        Row(
            Modifier.padding(horizontal = 18.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Image(Icons.Rounded.PlayCircle, contentDescription = null, colorFilter = ColorFilter.tint(LocalContentColor.current))
            Column {
                Text(stringResource(R.string.tv_allow_watch_next), fontSize = 16.sp, fontWeight = FontWeight.Medium)
                Text(stringResource(R.string.tv_continue_allow_summary), fontSize = 13.sp, color = LocalContentColor.current.copy(alpha = 0.8f))
            }
        }
    }
}
