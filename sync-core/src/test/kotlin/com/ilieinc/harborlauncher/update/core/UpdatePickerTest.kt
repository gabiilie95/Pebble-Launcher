package com.ilieinc.harborlauncher.update.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class UpdatePickerTest {
    private fun asset(name: String) = ReleaseAsset(name, "https://dl/$name", "https://api/$name", 1, null)

    private fun release(tag: String, prerelease: Boolean = tag.contains('-'), target: String = "abc1234", draft: Boolean = false, apk: String? = "Harbor-$tag.apk") = ReleaseInfo(
        tag = tag,
        name = tag,
        prerelease = prerelease,
        draft = draft,
        targetCommitish = target,
        publishedAt = "",
        body = "",
        assets = listOfNotNull(apk?.let(::asset)),
    )

    private fun installedRelease(tag: String) = InstalledBuild(isDevBuild = false, releaseTag = tag, commit = "0000000", runNumber = 0)

    private val releases = listOf(
        release("dev-latest", prerelease = true, apk = "Harbor-dev-7-ffffff1-debug.apk"),
        release("v0.1.0-rc3"),
        release("v0.1.0-rc2"),
        release("v0.1.0-rc1"),
    )

    @Test
    fun versionsOrder() {
        fun v(s: String) = ReleaseVersion.parse(s)!!
        assertTrue(v("v0.1.0") > v("v0.1.0-rc9"))
        assertTrue(v("v0.1.0-rc10") > v("v0.1.0-rc9"))
        assertTrue(v("v0.1.0-rc1") > v("v0.1.0-beta2"))
        assertTrue(v("v0.2.0-rc1") > v("v0.1.5"))
        assertTrue(v("v1.0") > v("v0.9.9"))
        assertEquals(0, v("v0.1.0-RC1").compareTo(v("0.1.0-rc1")))
        assertNull(ReleaseVersion.parse("dev-latest"))
        assertNull(ReleaseVersion.parse(""))
    }

    @Test
    fun releaseBuildGetsNewestPrerelease() {
        val c = UpdatePicker.pick(releases, installedRelease("v0.1.0-rc1"), includePrereleases = true)!!
        assertEquals("v0.1.0-rc3", c.release.tag)
        assertEquals("0.1.0-rc3", c.displayVersion)
    }

    @Test
    fun upToDateReleaseGetsNothing() {
        assertNull(UpdatePicker.pick(releases, installedRelease("v0.1.0-rc3"), includePrereleases = true))
    }

    @Test
    fun stableOnlySkipsPrereleases() {
        assertNull(UpdatePicker.pick(releases, installedRelease("v0.1.0-rc1"), includePrereleases = false))
        val withStable = releases + release("v0.1.0", prerelease = false) + release("v0.2.0-rc1")
        assertEquals("v0.1.0", UpdatePicker.pick(withStable, installedRelease("v0.1.0-rc1"), includePrereleases = false)!!.release.tag)
        assertEquals("v0.2.0-rc1", UpdatePicker.pick(withStable, installedRelease("v0.1.0-rc1"), includePrereleases = true)!!.release.tag)
    }

    @Test
    fun picksLauncherApkNotHarborFeed() {
        val r = release("v0.2.0").copy(assets = listOf(asset("HarborFeed-v0.2.0.apk"), asset("Harbor-v0.2.0.apk")))
        val c = UpdatePicker.pick(listOf(r), installedRelease("v0.1.0"), includePrereleases = true)!!
        assertEquals("Harbor-v0.2.0.apk", c.asset.name)
        val feedOnly = release("v0.3.0", apk = "HarborFeed-v0.3.0.apk")
        assertNull(UpdatePicker.pick(listOf(feedOnly), installedRelease("v0.1.0"), includePrereleases = true))
    }

    @Test
    fun neverPicksTheTvApk() {
        val r = release("v0.2.0").copy(assets = listOf(asset("HarborTV-v0.2.0.apk"), asset("Harbor-v0.2.0.apk")))
        assertEquals("Harbor-v0.2.0.apk", UpdatePicker.pick(listOf(r), installedRelease("v0.1.0"), includePrereleases = true)!!.asset.name)
        // TV releases are tagged tv-v*, which is not a version the phone app reads.
        val tvOnly = release("tv-v0.3.0", apk = "HarborTV-v0.3.0.apk")
        assertNull(UpdatePicker.pick(listOf(tvOnly), installedRelease("v0.1.0"), includePrereleases = true))
    }

    @Test
    fun skipsDraftsAndReleasesWithoutApk() {
        val list = listOf(release("v0.3.0", draft = true), release("v0.2.0", apk = null), release("v0.1.1"))
        assertEquals("v0.1.1", UpdatePicker.pick(list, installedRelease("v0.1.0"), includePrereleases = true)!!.release.tag)
    }

    @Test
    fun localReleaseBuildIsNotNagged() {
        assertNull(UpdatePicker.pick(releases, installedRelease(""), includePrereleases = true))
    }

    @Test
    fun devBuildFollowsDevLatest() {
        val dev = InstalledBuild(isDevBuild = true, releaseTag = "", commit = "aaaaaaa", runNumber = 5)
        val c = UpdatePicker.pick(releases.map { if (it.tag == "dev-latest") it.copy(targetCommitish = "ffffff1234567") else it }, dev, includePrereleases = false)!!
        assertEquals("dev-latest", c.release.tag)
        assertEquals("dev build 7", c.displayVersion)
    }

    @Test
    fun devBuildAtSameCommitIsCurrent() {
        val list = releases.map { if (it.tag == "dev-latest") it.copy(targetCommitish = "ffffff1234567") else it }
        val dev = InstalledBuild(isDevBuild = true, releaseTag = "", commit = "ffffff1", runNumber = 7)
        assertNull(UpdatePicker.pick(list, dev, includePrereleases = true))
    }

    @Test
    fun devBuildNeverGoesBackwards() {
        val list = releases.map { if (it.tag == "dev-latest") it.copy(targetCommitish = "ffffff1234567") else it }
        val newer = InstalledBuild(isDevBuild = true, releaseTag = "", commit = "bbbbbbb", runNumber = 9)
        assertNull(UpdatePicker.pick(list, newer, includePrereleases = true))
    }

    @Test
    fun keyChangesPerUpdate() {
        val a = UpdatePicker.pick(releases, installedRelease("v0.1.0-rc1"), true)!!
        val b = UpdatePicker.pick(releases, installedRelease("v0.1.0-rc2"), true)!!
        assertEquals(a.key, b.key)
        assertEquals("v0.1.0-rc3@Harbor-v0.1.0-rc3.apk", a.key)
    }
}
