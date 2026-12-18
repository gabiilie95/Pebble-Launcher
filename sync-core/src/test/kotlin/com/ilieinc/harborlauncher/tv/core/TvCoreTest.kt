package com.ilieinc.harborlauncher.tv.core

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TvStateTest {
    @Test
    fun roundTripsThroughAMap() {
        val state = TvState(
            revision = 4,
            updatedAtMs = 99,
            deviceId = "tv1",
            deviceName = "Living room",
            favorites = listOf("com.netflix.ninja", "com.google.android.youtube.tv"),
            order = listOf("com.plexapp.android"),
            hidden = listOf("com.example.ads"),
            settings = TvSettings(showAppNames = false, clock = TvClock.H24, accent = "custom|#FF0080", wallpaperDim = 50, background = TvBackgrounds.PHOTO),
        )
        assertEquals(state, TvState.fromMap(state.toMap()))
    }

    @Test
    fun dropsInvalidEntriesAndNewerSchemas() {
        val map = TvState(revision = 1).toMap() + mapOf(TvState.FAVORITES to listOf("ok.app", "not a package", 7, "ok.app"))
        assertEquals(listOf("ok.app"), TvState.fromMap(map)!!.favorites)
        assertNull(TvState.fromMap(TvState(revision = 1).toMap() + (TvState.SCHEMA to 99L)))
        assertNull(TvState.fromMap(mapOf("favorites" to listOf("a.b"))))
    }

    @Test
    fun settingsFallBackToDefaults() {
        val s = TvSettings.fromMap(mapOf(TvSettings.ACCENT to "purple", TvSettings.WALLPAPER_DIM to 400L, TvSettings.CLOCK to "13h", TvSettings.BACKGROUND to "lava"))
        assertEquals(TvBackgrounds.DEFAULT, s.background)
        assertEquals(TvSettings.DEFAULT_ACCENT, s.accent)
        assertEquals(TvSettings.MAX_DIM, s.wallpaperDim)
        assertEquals(TvClock.SYSTEM, s.clock)
    }

    @Test
    fun accentColors() {
        assertEquals(0xFFFF0080, AccentColor.argb("custom|#FF0080"))
        assertEquals(0x80FF0080, AccentColor.argb("custom|#80FF0080"))
        assertNull(AccentColor.argb("system_accent"))
        assertEquals("custom|#FF0080", AccentColor.custom(0xFFFF0080))
        assertFalse(AccentColor.isValid("custom|red"))
    }
}

class TvMergeTest {
    @Test
    fun orderedMergeKeepsBothSidesChanges() {
        val base = listOf("a", "b", "c")
        val local = listOf("a", "b", "c", "d") // added d
        val remote = listOf("b", "c") // removed a
        assertEquals(listOf("b", "c", "d"), OrderedMerge.merge(base, local, remote))
    }

    @Test
    fun orderedMergeAppliesALocalMoveOnTopOfRemoteAdditions() {
        val base = listOf("a", "b", "c")
        val local = listOf("c", "a", "b") // moved c to the front
        val remote = listOf("a", "b", "c", "x") // added x
        assertEquals(listOf("c", "a", "b", "x"), OrderedMerge.merge(base, local, remote))
    }

    @Test
    fun orderedMergeLetsARemoteRemovalWinOverALocalMove() {
        val base = listOf("a", "b", "c")
        val local = listOf("c", "a", "b")
        val remote = listOf("a", "b")
        assertEquals(listOf("a", "b"), OrderedMerge.merge(base, local, remote))
    }

    @Test
    fun orderedMergeNeverDuplicatesOrInventsItems() {
        val rnd = Random(7)
        val pool = (0 until 12).map { "p$it" }
        repeat(2000) {
            val base = pool.shuffled(rnd).take(rnd.nextInt(0, 10))
            val local = (base + pool.shuffled(rnd).take(rnd.nextInt(0, 3))).shuffled(rnd).take(rnd.nextInt(0, 12)).distinct()
            val remote = (base + pool.shuffled(rnd).take(rnd.nextInt(0, 3))).shuffled(rnd).take(rnd.nextInt(0, 12)).distinct()
            val merged = OrderedMerge.merge(base, local, remote)
            assertEquals(merged.distinct(), merged)
            assertTrue(merged.all { it in local || it in remote })
            // Added on one side and untouched on the other: kept.
            for (item in local) if (item !in base && item !in remote) assertTrue(item in merged)
            for (item in remote) if (item !in base && item !in local) assertTrue(item in merged)
            // Removed on one side, never re-added: gone.
            for (item in base) if (item !in local || item !in remote) assertFalse(item in merged)
        }
    }

    @Test
    fun settingsMergePerField() {
        val base = TvSettings()
        val local = base.copy(showAppNames = false)
        val remote = base.copy(clock = TvClock.H24)
        assertEquals(base.copy(showAppNames = false, clock = TvClock.H24), TvMerge.mergeSettings(base, local, remote))
    }

    @Test
    fun hiddenMerge() {
        assertEquals(listOf("b", "c"), SetMerge.merge(listOf("a", "b"), listOf("b", "c"), listOf("a", "b")))
    }

    @Test
    fun mergeWithoutBaseIsAUnion() {
        val local = TvState(favorites = listOf("a", "b"))
        val remote = TvState(revision = 3, favorites = listOf("c"))
        val merged = TvMerge.merge(null, local, remote)
        assertEquals(3, merged.revision)
        assertEquals(setOf("a", "b", "c"), merged.favorites.toSet())
    }
}

class TvArrangementTest {
    private val apps = listOf(TvApp("z.tube", "Tube"), TvApp("a.flix", "Flix"), TvApp("m.plex", "plex"), TvApp("h.hidden", "Ads"))

    @Test
    fun arrangesFavoritesOrderAndHidden() {
        val state = TvState(favorites = listOf("m.plex", "gone.app", "z.tube"), order = listOf("z.tube"), hidden = listOf("h.hidden"))
        val rows = TvArrangement.arrange(apps, state)
        assertEquals(listOf("m.plex", "gone.app", "z.tube"), rows.favorites.map { it.packageName })
        assertEquals(listOf("z.tube", "a.flix", "gone.app", "m.plex"), rows.apps.map { it.packageName })
    }

    @Test
    fun moveAndToggle() {
        assertEquals(listOf("b", "a", "c"), TvArrangement.move(emptyList(), listOf("a", "b", "c"), "a", 1))
        assertEquals(emptyList(), TvArrangement.move(emptyList(), listOf("a", "b", "c"), "a", -1))
        // "x" is a favorite installed only on another TV: it stays, in place.
        assertEquals(listOf("x", "b", "a"), TvArrangement.move(listOf("x", "a", "b"), listOf("a", "b"), "a", 1))
        assertEquals(listOf("b", "a", "x"), TvArrangement.move(listOf("a", "x", "b"), listOf("a", "b"), "b", -1))
        assertEquals(listOf("c", "a", "b"), TvArrangement.move(emptyList(), listOf("a", "b", "c"), "c", -5))
        val s = TvArrangement.toggleFavorite(TvState(), "a.b")
        assertEquals(listOf("a.b"), s.favorites)
        assertEquals(emptyList(), TvArrangement.toggleFavorite(s, "a.b").favorites)
        val hidden = TvArrangement.setHidden(s, "a.b", true)
        assertEquals(listOf("a.b"), hidden.hidden)
        assertEquals(emptyList(), hidden.favorites)
    }
}

class WatchNextTest {
    private fun entry(id: Long, pkg: String = "org.wholphin", title: String = "Show $id", at: Long = id, pos: Long = 0, dur: Long = 0, type: Int = 0, browsable: Boolean = true) =
        WatchNextEntry(id, pkg, title, lastEngagementMs = at, positionMs = pos, durationMs = dur, type = type, browsable = browsable)

    @Test
    fun keepsNewestPlayableEntriesOfInstalledVisibleApps() {
        val entries = listOf(
            entry(1, at = 10),
            entry(2, at = 30),
            entry(3, pkg = "gone.app", at = 50),
            entry(4, pkg = "hidden.app", at = 60),
            entry(5, at = 70, type = WatchNextEntry.TYPE_WATCHLIST),
            entry(6, at = 80, pos = 99, dur = 100),
            entry(7, at = 90, browsable = false),
            entry(8, title = "Show 2", at = 20),
        )
        val shown = WatchNextRules.arrange(entries, installed = setOf("org.wholphin", "hidden.app"), hidden = setOf("hidden.app"))
        assertEquals(listOf(2L, 1L), shown.map { it.id })
    }

    @Test
    fun capsTheRow() {
        val many = (1L..50L).map { entry(it) }
        assertEquals(WatchNextRules.MAX_ITEMS, WatchNextRules.arrange(many, setOf("org.wholphin"), emptySet()).size)
    }

    @Test
    fun progressAndSubtitle() {
        val e = WatchNextEntry(1, "a.b", "Show", episodeTitle = "Pilot", season = "1", episode = "2", positionMs = 30, durationMs = 120)
        assertEquals(0.25f, e.progress)
        assertEquals("S1 E2 · Pilot", e.subtitle)
        assertNull(WatchNextEntry(1, "a.b", "Movie").subtitle)
        assertNull(WatchNextEntry(1, "a.b", "Movie").progress)
    }
}

class MediaServersTest {
    @Test
    fun normalizesServerAddresses() {
        assertEquals("http://192.168.1.5:8096", ServerUrl.normalize(" 192.168.1.5:8096/ "))
        assertEquals("https://media.example.com/jellyfin", ServerUrl.normalize("https://media.example.com/jellyfin/"))
        assertNull(ServerUrl.normalize(""))
        assertNull(ServerUrl.normalize("ftp://x.y"))
        assertNull(ServerUrl.normalize("http://"))
        assertNull(ServerUrl.normalize("my server"))
    }

    @Test
    fun triesHttpsFirstForPublicNames() {
        assertEquals(listOf("https://jellyfin.example.net", "http://jellyfin.example.net"), ServerUrl.candidates("jellyfin.example.net"))
        assertEquals(listOf("http://192.168.1.5:8096", "https://192.168.1.5:8096"), ServerUrl.candidates("192.168.1.5:8096"))
        assertEquals(listOf("http://nas.local:5055", "https://nas.local:5055"), ServerUrl.candidates("nas.local:5055"))
        assertEquals(listOf("http://media", "https://media"), ServerUrl.candidates("media"))
        assertEquals(listOf("http://jellyfin.example.net"), ServerUrl.candidates("http://jellyfin.example.net"))
        assertEquals(emptyList<String>(), ServerUrl.candidates(""))
    }

    @Test
    fun followsRedirectsToTheServerBase() {
        assertEquals("https://jf.example.net/System/Info/Public", ServerUrl.resolveRedirect("http://jf.example.net/System/Info/Public", "https://jf.example.net/System/Info/Public"))
        assertEquals("http://host/web/x", ServerUrl.resolveRedirect("http://host/a/b", "/web/x"))
        assertEquals("https://jf.example.net", ServerUrl.baseFromFinal("https://jf.example.net/System/Info/Public", "/System/Info/Public"))
        assertEquals("https://example.net/jellyfin", ServerUrl.baseFromFinal("https://example.net/jellyfin/System/Info/Public?x=1", "/System/Info/Public"))
        assertNull(ServerUrl.baseFromFinal("https://example.net/login", "/System/Info/Public"))
    }

    @Test
    fun formatsJellyfinIds() {
        assertEquals("0123abcd-4567-89ef-0123-456789abcdef", JellyfinIds.toUuid("0123ABCD456789EF0123456789ABCDEF"))
        assertEquals("not-an-id", JellyfinIds.toUuid("not-an-id"))
        assertEquals(1_500L, JellyfinIds.ticksToMs(15_000_000L))
    }

    @Test
    fun buildsPlayerLinks() {
        assertEquals(
            "wholphin://play?itemId=0123abcd-4567-89ef-0123-456789abcdef&position=90000",
            PlayerLinks.wholphin("0123abcd456789ef0123456789abcdef", 90_000),
        )
        assertEquals("http://h:8096/Videos/abc/stream?static=true&api_key=t%26k", PlayerLinks.stream("http://h:8096", "abc", "t&k"))
        assertEquals(JellyfinPlayer.WHOLPHIN, JellyfinPlayer.fromStorage(null))
    }

    @Test
    fun seerrStatus() {
        assertEquals(SeerrStatus.AVAILABLE, SeerrStatus.fromCode(5))
        assertEquals(SeerrStatus.UNKNOWN, SeerrStatus.fromCode(null))
        assertTrue(SeerrStatus.UNKNOWN.canRequest)
        assertFalse(SeerrStatus.PENDING.canRequest)
    }
}
