package com.ilieinc.harborlauncher.update.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FeedPickerTest {
    private fun asset(name: String) = ReleaseAsset(name, "https://dl/$name", "https://api/$name", 1, null)

    private fun release(tag: String, vararg apks: String) = ReleaseInfo(tag, tag, tag.contains('-'), false, "abc", "", "", apks.map(::asset))

    private fun launcher(tag: String) = InstalledBuild(isDevBuild = false, releaseTag = tag, commit = "abc", runNumber = 0)

    private val releases = listOf(
        release("v0.1.0-rc11", "Harbor-v0.1.0-rc11.apk", "HarborFeed-v0.1.0-rc11.apk"),
        release("v0.1.0-rc10", "Harbor-v0.1.0-rc10.apk", "HarborFeed-v0.1.0-rc10.apk"),
    )

    @Test
    fun picksTheFeedFromTheLaunchersOwnRelease() {
        assertEquals("HarborFeed-v0.1.0-rc10.apk", FeedPicker.pick(releases, launcher("v0.1.0-rc10"), "1.1")?.name)
        assertEquals("HarborFeed-v0.1.0-rc10.apk", FeedPicker.pick(releases, launcher("v0.1.0-rc10"), null)?.name)
    }

    @Test
    fun matchingFeedNeedsNothing() {
        assertFalse(FeedPicker.needsUpdate(launcher("v0.1.0-rc10"), "v0.1.0-rc10"))
        assertNull(FeedPicker.pick(releases, launcher("v0.1.0-rc10"), "v0.1.0-rc10"))
    }

    @Test
    fun devAndLocalBuildsNeverAsk() {
        assertFalse(FeedPicker.needsUpdate(InstalledBuild(true, "", "abc", 7), null))
        assertFalse(FeedPicker.needsUpdate(launcher(""), null))
        assertTrue(FeedPicker.needsUpdate(launcher("v0.1.0-rc10"), null))
    }

    @Test
    fun missingReleaseOrAssetGivesNothing() {
        assertNull(FeedPicker.pick(releases, launcher("v0.1.0-rc9"), null))
        assertNull(FeedPicker.pick(listOf(release("v0.1.0-rc10", "Harbor-v0.1.0-rc10.apk")), launcher("v0.1.0-rc10"), null))
    }
}
