package com.ilieinc.harborlauncher.tv.ui

import android.graphics.Bitmap
import android.os.Build
import android.text.format.DateFormat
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
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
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
import com.ilieinc.harborlauncher.tv.core.TvClock
import com.ilieinc.harborlauncher.tv.core.TvGrid
import com.ilieinc.harborlauncher.tv.core.TvSettings
import java.util.Date
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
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
fun HomeScreen(
    rowsAboveFavorites: List<MediaRow>,
    rowsBelowFavorites: List<MediaRow>,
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
    listState: LazyListState = rememberLazyListState(),
) {
    val gridRows = remember(apps) { apps.chunked(GRID_COLUMNS) }
    val verticalKeys = remember { VerticalKeys() }
    val favoriteFocus = remember { HashMap<String, FocusRequester>() }
    val appFocus = remember { HashMap<String, FocusRequester>() }
    fun requester(row: HomeRow, pkg: String) = (if (row == HomeRow.FAVORITES) favoriteFocus else appFocus).getOrPut(pkg) { FocusRequester() }

    // TV focus search can skip from a wide carousel to a distant grid tile. Always enter
    // through the first app and move exactly one row, even across the lazy composition edge.
    val scope = rememberCoroutineScope()
    val above = if (askForWatchNext && rowsAboveFavorites.none { it.key == CONTINUE_ROW }) {
        listOf(MediaRow(CONTINUE_ROW, "", emptyList())) + rowsAboveFavorites
    } else {
        rowsAboveFavorites
    }
    val beforeApps = rowsBelowFavorites.lastOrNull()?.key ?: if (favorites.isNotEmpty()) "favorites" else above.lastOrNull()?.key ?: "top"

    fun focusApp(index: Int, down: Boolean) {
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
            listState.scrollToItem(item, if (down) -info.viewportSize.height * 2 / 3 else 0)
            withFrameNanos { }
            runCatching { target.requestFocus() }
        }
    }

    fun enterGrid(key: String): Modifier = if (key != beforeApps || apps.isEmpty()) {
        Modifier
    } else {
        Modifier.onPreviewKeyEvent { event ->
            if (event.type != KeyEventType.KeyDown || event.key != Key.DirectionDown) return@onPreviewKeyEvent false
            focusApp(0, down = true)
            true
        }
    }

    // Keeps focus on the app being moved as it changes rows of the grid.
    LaunchedEffect(moving, favorites, apps) {
        val target = moving ?: return@LaunchedEffect
        delay(16)
        runCatching { requester(target.row, target.packageName).requestFocus() }
    }

    CompositionLocalProvider(LocalBringIntoViewSpec provides EdgeReveal) {
        LazyColumn(
            state = listState,
            modifier = modifier
                .fillMaxSize()
                .onPreviewKeyEvent { event ->
                    if (event.type == KeyEventType.KeyDown && (event.key == Key.DirectionUp || event.key == Key.DirectionDown)) {
                        val key = event.nativeKeyEvent
                        if (verticalKeys.throttle(key.repeatCount, key.eventTime)) return@onPreviewKeyEvent true
                    }
                    val target = moving ?: return@onPreviewKeyEvent false
                    if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent true
                    val step = if (target.row == HomeRow.APPS) GRID_COLUMNS else 0
                    when (event.key) {
                        Key.DirectionLeft -> onMove(target, -1)
                        Key.DirectionRight -> onMove(target, 1)
                        Key.DirectionUp -> if (step > 0) onMove(target, -step)
                        Key.DirectionDown -> if (step > 0) onMove(target, step)
                        Key.Enter, Key.DirectionCenter, Key.NumPadEnter, Key.Back, Key.Escape -> onFinishMove()
                        else -> return@onPreviewKeyEvent false
                    }
                    true
                },
            contentPadding = PaddingValues(start = 56.dp, end = 56.dp, top = 36.dp, bottom = 48.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            item(key = "top") { TopBar(settings, onSearch, onOpenCast, onOpenSettings, enterGrid("top")) }
            for (row in above) {
                mediaRow(row, enterGrid(row.key), extra = if (row.key == CONTINUE_ROW && askForWatchNext) ({ AllowWatchNextCard(onAllowWatchNext) }) else null)
            }
            item(key = "favorites-title") { SectionTitle(stringResource(R.string.tv_favorites)) }
            item(key = "favorites") {
                if (favorites.isEmpty()) {
                    Text(
                        stringResource(R.string.tv_favorites_empty),
                        style = MaterialTheme.typography.bodyLarge,
                        color = Color.White.copy(alpha = 0.8f),
                        modifier = Modifier.padding(vertical = 24.dp),
                    )
                } else {
                    LazyRow(
                        modifier = enterGrid("favorites"),
                        horizontalArrangement = Arrangement.spacedBy(20.dp),
                        contentPadding = PaddingValues(vertical = 12.dp, horizontal = 4.dp),
                    ) {
                        items(favorites, key = { it.packageName }) { app ->
                            AppCard(
                                app = app,
                                width = 248.dp,
                                showName = settings.showAppNames,
                                moving = moving?.row == HomeRow.FAVORITES && moving.packageName == app.packageName,
                                onClick = { onOpen(app) },
                                onLongClick = { onOptions(app, HomeRow.FAVORITES) },
                                modifier = Modifier.focusRequester(requester(HomeRow.FAVORITES, app.packageName)),
                            )
                        }
                    }
                }
            }
            for (row in rowsBelowFavorites) mediaRow(row, enterGrid(row.key), extra = null)
            item(key = "apps-title") { SectionTitle(stringResource(R.string.tv_apps)) }
            items(gridRows.size, key = { "apps-$it" }, contentType = { "app-grid" }) { rowIndex ->
                val row = gridRows[rowIndex]
                Row(horizontalArrangement = Arrangement.spacedBy(18.dp), modifier = Modifier.fillMaxWidth().focusGroup()) {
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
    else -> listOf(accent.copy(alpha = 0.55f), HarborDeep, base)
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
                .background(Brush.verticalGradient(0f to Color.Transparent, 0.45f to Color.Black.copy(alpha = 0.25f), 1f to Color.Black.copy(alpha = 0.7f))),
        )
    }
}

@Composable
private fun TopBar(settings: TvSettings, onSearch: (() -> Unit)?, onOpenCast: () -> Unit, onOpenSettings: () -> Unit, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Column(Modifier.weight(1f)) {
            if (settings.clock != TvClock.HIDDEN) Clock(settings.clock)
        }
        if (onSearch != null) IconSurface(Icons.Rounded.Search, stringResource(R.string.tv_search), onSearch)
        IconSurface(Icons.Rounded.Cast, stringResource(R.string.tv_cast_settings), onOpenCast)
        IconSurface(Icons.Rounded.Settings, stringResource(R.string.tv_settings), onOpenSettings)
    }
}

@Composable
private fun Clock(style: TvClock, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var now by remember { mutableStateOf(Date()) }
    LaunchedEffect(Unit) {
        while (true) {
            now = Date()
            delay(60_000L - System.currentTimeMillis() % 60_000L)
        }
    }
    val is24 = when (style) {
        TvClock.H12 -> false
        TvClock.H24 -> true
        else -> DateFormat.is24HourFormat(context)
    }
    val time = DateFormat.format(if (is24) "HH:mm" else "h:mm", now).toString()
    val date = DateFormat.format(DateFormat.getBestDateTimePattern(java.util.Locale.getDefault(), "EEEEMMMMd"), now).toString()
    Column(modifier) {
        Text(time, color = Color.White, fontSize = 64.sp, fontWeight = FontWeight.Light)
        Text(date, color = Color.White.copy(alpha = 0.85f), style = MaterialTheme.typography.titleMedium)
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(text, color = Color.White, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Medium)
}

@Composable
fun IconSurface(icon: ImageVector, description: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Surface(
        onClick = onClick,
        modifier = modifier.size(52.dp),
        shape = ClickableSurfaceDefaults.shape(shape = RoundedCornerShape(50)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Color.Black.copy(alpha = 0.3f),
            contentColor = Color.White,
            focusedContainerColor = MaterialTheme.colorScheme.primary,
            focusedContentColor = MaterialTheme.colorScheme.onPrimary,
        ),
    ) {
        Image(
            painter = rememberVectorPainter(icon),
            contentDescription = description,
            colorFilter = ColorFilter.tint(LocalContentColor.current),
            modifier = Modifier.align(Alignment.Center).size(28.dp),
        )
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
    val shape = RoundedCornerShape(14.dp)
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
            scale = ClickableSurfaceDefaults.scale(focusedScale = if (moving) 1.12f else 1.08f),
            border = ClickableSurfaceDefaults.border(
                border = if (moving) Border(BorderStroke(3.dp, accent), shape = shape) else Border.None,
                focusedBorder = Border(BorderStroke(if (moving) 4.dp else 3.dp, if (moving) Color.White else accent), shape = shape),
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
                        modifier = Modifier.align(Alignment.Center).fillMaxSize(0.5f).aspectRatio(1f),
                    )
                }
            }
        }
        if (showName) {
            Spacer(Modifier.height(8.dp))
            Text(
                app.label,
                color = Color.White,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 2.dp),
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

private fun LazyListScope.mediaRow(row: MediaRow, modifier: Modifier, extra: (@Composable () -> Unit)?) {
    if (row.cards.isEmpty() && extra == null) return
    item(key = "${row.key}-title") { SectionTitle(row.title.ifEmpty { stringResource(R.string.tv_continue_watching) }) }
    item(key = row.key) {
        LazyRow(
            modifier = modifier,
            horizontalArrangement = Arrangement.spacedBy(20.dp),
            contentPadding = PaddingValues(vertical = 12.dp, horizontal = 4.dp),
        ) {
            if (extra != null) item(key = "extra") { extra() }
            items(row.cards, key = { it.key }) { card -> MediaCardView(card) }
        }
    }
}

@Composable
internal fun MediaCardView(card: MediaCardModel, modifier: Modifier = Modifier) {
    val accent = MaterialTheme.colorScheme.primary
    val shape = RoundedCornerShape(14.dp)
    Column(modifier.width(if (card.poster) 150.dp else 280.dp)) {
        Surface(
            onClick = card.onClick,
            modifier = Modifier.fillMaxWidth().aspectRatio(if (card.poster) 2f / 3f else 16f / 9f),
            shape = ClickableSurfaceDefaults.shape(shape = shape),
            colors = ClickableSurfaceDefaults.colors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant,
                focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant,
            ),
            scale = ClickableSurfaceDefaults.scale(focusedScale = 1.08f),
            border = ClickableSurfaceDefaults.border(focusedBorder = Border(BorderStroke(3.dp, accent), shape = shape)),
        ) {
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
        Spacer(Modifier.height(8.dp))
        Text(card.title, color = Color.White, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        card.subtitle?.let {
            Text(it, color = Color.White.copy(alpha = 0.75f), style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Shown in place of the row until Harbor may read the Watch Next list. */
@Composable
private fun AllowWatchNextCard(onClick: () -> Unit, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(14.dp)
    Surface(
        onClick = onClick,
        modifier = modifier.width(380.dp).aspectRatio(16f / 9f),
        shape = ClickableSurfaceDefaults.shape(shape = shape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Color.Black.copy(alpha = 0.35f),
            contentColor = Color.White,
            focusedContainerColor = MaterialTheme.colorScheme.primary,
            focusedContentColor = MaterialTheme.colorScheme.onPrimary,
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.05f),
    ) {
        Column(Modifier.align(Alignment.CenterStart).padding(24.dp)) {
            Text(stringResource(R.string.tv_continue_allow_title), style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(6.dp))
            Text(stringResource(R.string.tv_continue_allow_summary), style = MaterialTheme.typography.bodyMedium)
        }
    }
}
