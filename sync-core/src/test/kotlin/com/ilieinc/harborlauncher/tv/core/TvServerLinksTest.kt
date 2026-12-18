package com.ilieinc.harborlauncher.tv.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TvServerLinksTest {
    @Test
    fun linksRoundTripAndMergeIndependently() {
        val local = TvSettings(jellyfinUrl = "http://192.168.1.5:8096")
        val other = TvSettings(seerrUrl = "https://media.example.org/seerr")
        val state = TvState(settings = TvMerge.mergeSettings(TvSettings(), local, other))
        assertEquals(local.copy(seerrUrl = other.seerrUrl), state.settings)
        assertEquals(state, TvState.fromMap(state.toMap()))
        assertEquals("http://[fd00::4]:5055", ServerUrl.shareable("http://[fd00::4]:5055/"))
        assertEquals(TvSettings(), TvSettings.fromMap(emptyMap<String, String>()))
    }

    @Test
    fun rejectsSecretsAndMalformedValuesOnBothSidesOfSync() {
        for (url in listOf(
            "https://alice:secret@server", "http://server/?api_key=secret", "https://host#secret",
            "https://server/token/secret", "https://host/%73ecret", "https://server:70000", "file:///private",
            "http://secret@host", "http://host:123/secret", "http://example/back\\slash", "https://host:0",
        )) {
            assertNull(ServerUrl.shareable(url))
            val encoded = TvSettings(jellyfinUrl = url, seerrUrl = url).toMap()
            assertFalse(encoded.containsKey(TvSettings.JELLYFIN_URL))
            assertFalse(encoded.containsKey(TvSettings.SEERR_URL))
            val fromCloud = mapOf(TvSettings.JELLYFIN_URL to url, TvSettings.SEERR_URL to url)
            assertEquals(TvSettings(), TvSettings.fromMap(fromCloud))
        }
    }

    @Test
    fun credentialsNeverFollowRedirectsToAnotherOrigin() {
        val start = "https://server/jellyfin"
        assertTrue(ServerUrl.sameOrigin(start, "https://SERVER:443/jellyfin/"))
        assertFalse(ServerUrl.sameOrigin(start, "https://server:5055"))
        assertFalse(ServerUrl.sameOrigin(start, "http://server"))
        assertFalse(ServerUrl.sameOrigin(start, "https://other"))
        assertFalse(ServerUrl.sameOrigin(start, "https://user@server/"))
    }
}
