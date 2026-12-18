package com.ilieinc.harborlauncher.tv.core

/**
 * What a TV group shares between its TVs. Phones never read it: a TV group has no home screen grid,
 * only favorites, the order of the app list, hidden apps and the TV's own settings.
 *
 * Cloud layout (see firestore.rules):
 *
 *   users/{uid}/groups/{groupId}/tv/current   [TvState]
 *
 * Apps are keyed by package name rather than by activity: the same app on two TVs (or two TV brands)
 * often launches a different activity, but always has the same package.
 */
data class TvState(
    val revision: Long = 0,
    val updatedAtMs: Long = 0,
    val deviceId: String = "",
    val deviceName: String = "",
    /** Favorite apps, in the order the favorites row shows them. */
    val favorites: List<String> = emptyList(),
    /** Apps the user moved in the app list. Apps not named here follow, by name. */
    val order: List<String> = emptyList(),
    /** Apps left out of the home screen. */
    val hidden: List<String> = emptyList(),
    val settings: TvSettings = TvSettings(),
    val schema: Int = SCHEMA_VERSION,
    /** Display names shared by the TV group, including apps nobody has rearranged yet. */
    val appLabels: Map<String, String> = emptyMap(),
) {
    /** Everything except the bookkeeping, so two states with the same content compare equal. */
    val content: TvState get() = copy(revision = 0, updatedAtMs = 0, deviceId = "", deviceName = "")

    fun toMap(): Map<String, Any> = mapOf(
        REVISION to revision,
        UPDATED_AT_MS to updatedAtMs,
        DEVICE_ID to deviceId,
        DEVICE_NAME to deviceName,
        SCHEMA to schema.toLong(),
        FAVORITES to favorites,
        ORDER to order,
        HIDDEN to hidden,
        // Keep the optional catalog inside the existing TV settings map for older clients and rules.
        SETTINGS to if (appLabels.isEmpty()) settings.toMap() else settings.toMap() + (APP_LABELS to appLabels),
    )

    companion object {
        const val SCHEMA_VERSION = 1

        /** Firestore lists are capped by the document size; no TV has this many apps. */
        const val MAX_APPS = 500

        const val REVISION = "revision"
        const val UPDATED_AT_MS = "updatedAtMs"
        const val DEVICE_ID = "deviceId"
        const val DEVICE_NAME = "deviceName"
        const val SCHEMA = "schema"
        const val FAVORITES = "favorites"
        const val ORDER = "order"
        const val HIDDEN = "hidden"
        const val SETTINGS = "settings"
        const val APP_LABELS = "appLabels"

        /** Parses a stored state. Null when it is missing, broken or written by a newer format. */
        fun fromMap(map: Map<String, Any?>?): TvState? {
            map ?: return null
            val revision = (map[REVISION] as? Number)?.toLong() ?: return null
            val schema = (map[SCHEMA] as? Number)?.toInt() ?: return null
            if (revision < 0 || schema > SCHEMA_VERSION) return null
            return TvState(
                revision = revision,
                updatedAtMs = (map[UPDATED_AT_MS] as? Number)?.toLong() ?: 0L,
                deviceId = map[DEVICE_ID] as? String ?: "",
                deviceName = map[DEVICE_NAME] as? String ?: "",
                favorites = packages(map[FAVORITES]),
                order = packages(map[ORDER]),
                hidden = packages(map[HIDDEN]),
                settings = TvSettings.fromMap(map[SETTINGS] as? Map<*, *>),
                schema = schema,
                appLabels = TvCatalog.read((map[SETTINGS] as? Map<*, *>)?.get(APP_LABELS)),
            )
        }

        private fun packages(value: Any?): List<String> = (value as? List<*>).orEmpty()
            .filterIsInstance<String>()
            .filter(::isPackageName)
            .distinct()
            .take(MAX_APPS)

        private val PACKAGE = Regex("""[A-Za-z][A-Za-z0-9_]*(\.[A-Za-z0-9_]+)+""")

        fun isPackageName(value: String): Boolean = value.length <= 255 && PACKAGE.matches(value)
    }
}

/** How the clock in the corner of the TV home screen looks. */
enum class TvClock(val storageKey: String) {
    /** 12 or 24 hours, as the TV's system settings say. */
    SYSTEM("system"),
    H12("12h"),
    H24("24h"),
    HIDDEN("hidden"),
    ;

    companion object {
        fun fromStorage(value: String?): TvClock? = entries.firstOrNull { it.storageKey == value }
    }
}

/** Light or dark surfaces on the TV. TVs default to dark. */
enum class TvTheme(val storageKey: String) {
    DARK("dark"),
    LIGHT("light"),
    ;

    companion object {
        fun fromStorage(value: String?): TvTheme? = entries.firstOrNull { it.storageKey == value }
    }
}

/**
 * Harbor's TV settings. They sync between the TVs of a group only: TVs keep their own look and wallpaper,
 * separate from phones (Gabriel's choice, 2026-12-17).
 */
data class TvSettings(
    val showAppNames: Boolean = true,
    val clock: TvClock = TvClock.SYSTEM,
    val theme: TvTheme = TvTheme.DARK,
    /** Same format as the phone's `accent_color` preference: `default`, `system_accent`, `wallpaper_primary` or `custom|#RRGGBB`. */
    val accent: String = DEFAULT_ACCENT,
    /** How much the wallpaper is darkened behind the rows, 0 to 80 percent. */
    val wallpaperDim: Int = 35,
    val wallpaperBlur: Boolean = false,
    /** One of [TvBackgrounds.ALL]: a built-in background, or [TvBackgrounds.PHOTO] for the group's wallpaper photo. */
    val background: String = TvBackgrounds.DEFAULT,
    /** Show the Continue watching row read from the TV's Watch Next list. */
    val continueWatching: Boolean = true,
    /** Sign-in suggestions only. Neither setting changes a connected session. */
    val jellyfinUrl: String? = null,
    val seerrUrl: String? = null,
) {
    fun toMap(): Map<String, Any> = mapOf(
        SHOW_APP_NAMES to showAppNames,
        CLOCK to clock.storageKey,
        THEME to theme.storageKey,
        ACCENT to accent,
        WALLPAPER_DIM to wallpaperDim.toLong(),
        WALLPAPER_BLUR to wallpaperBlur,
        BACKGROUND to background,
        CONTINUE_WATCHING to continueWatching,
    ) + buildMap {
        ServerUrl.shareable(jellyfinUrl)?.let { put(JELLYFIN_URL, it) }
        ServerUrl.shareable(seerrUrl)?.let { put(SEERR_URL, it) }
    }

    companion object {
        const val DEFAULT_ACCENT = "default"
        const val MAX_DIM = 80

        const val SHOW_APP_NAMES = "showAppNames"
        const val CLOCK = "clock"
        const val THEME = "theme"
        const val ACCENT = "accent"
        const val WALLPAPER_DIM = "wallpaperDim"
        const val WALLPAPER_BLUR = "wallpaperBlur"
        const val BACKGROUND = "background"
        const val CONTINUE_WATCHING = "continueWatching"
        const val JELLYFIN_URL = "jellyfinUrl"
        const val SEERR_URL = "seerrUrl"

        /** Reads stored settings; anything missing or invalid keeps its default. */
        fun fromMap(map: Map<*, *>?): TvSettings {
            val d = TvSettings()
            map ?: return d
            return TvSettings(
                showAppNames = map[SHOW_APP_NAMES] as? Boolean ?: d.showAppNames,
                clock = TvClock.fromStorage(map[CLOCK] as? String) ?: d.clock,
                theme = TvTheme.fromStorage(map[THEME] as? String) ?: d.theme,
                accent = (map[ACCENT] as? String)?.takeIf(AccentColor::isValid) ?: d.accent,
                wallpaperDim = ((map[WALLPAPER_DIM] as? Number)?.toInt() ?: d.wallpaperDim).coerceIn(0, MAX_DIM),
                wallpaperBlur = map[WALLPAPER_BLUR] as? Boolean ?: d.wallpaperBlur,
                background = (map[BACKGROUND] as? String)?.takeIf { it in TvBackgrounds.ALL } ?: d.background,
                continueWatching = map[CONTINUE_WATCHING] as? Boolean ?: d.continueWatching,
                jellyfinUrl = ServerUrl.shareable(map[JELLYFIN_URL] as? String),
                seerrUrl = ServerUrl.shareable(map[SEERR_URL] as? String),
            )
        }
    }
}

/**
 * The TV home screen's backgrounds. The photo is the TV group's wallpaper, stored like a phone group's
 * (`groups/{groupId}/wallpaper/current`, sync-core `WallpaperMeta`), so every TV of the group shows it.
 */
object TvBackgrounds {
    const val DEFAULT = "harbor"
    const val PHOTO = "photo"
    val BUILT_IN = listOf(DEFAULT, "dusk", "forest", "ember", "graphite")
    val ALL = BUILT_IN + PHOTO
}

/** Accent colours, in the same format as the phone's `accent_color` preference. */
object AccentColor {
    private val CUSTOM = Regex("""custom\|#[0-9A-Fa-f]{6}([0-9A-Fa-f]{2})?""")
    private val NAMED = setOf("default", "system_accent", "wallpaper_primary")

    fun isValid(value: String): Boolean = value in NAMED || CUSTOM.matches(value)

    /** The colour as 0xAARRGGBB, or null for the named options (the app picks their colour). */
    fun argb(value: String): Long? {
        if (!CUSTOM.matches(value)) return null
        val hex = value.substringAfter('#')
        val v = hex.toLong(16)
        return if (hex.length == 6) 0xFF000000L or v else v
    }

    fun custom(argb: Long): String = "custom|#%06X".format(argb and 0xFFFFFF)
}
