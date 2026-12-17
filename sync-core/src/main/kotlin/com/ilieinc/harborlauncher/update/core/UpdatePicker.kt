package com.ilieinc.harborlauncher.update.core

/** One APK attached to a GitHub release. */
data class ReleaseAsset(
    val name: String,
    /** Public download link (works without credentials only for public repositories). */
    val browserDownloadUrl: String,
    /** API link; with a token and `Accept: application/octet-stream` it downloads private assets. */
    val apiUrl: String,
    val size: Long,
    /** Lower-case hex SHA-256 from GitHub's `digest` field, when GitHub reports one. */
    val sha256: String?,
)

/** The parts of a GitHub release the update check needs. */
data class ReleaseInfo(
    val tag: String,
    val name: String,
    val prerelease: Boolean,
    val draft: Boolean,
    val targetCommitish: String,
    val publishedAt: String,
    val body: String,
    val assets: List<ReleaseAsset>,
)

/**
 * What is installed.
 * - Debug builds follow the rolling [DEV_TAG] pre-release and are matched by commit.
 * - Release builds follow the `v*` releases and are matched by [releaseTag].
 */
data class InstalledBuild(
    val isDevBuild: Boolean,
    /** The tag this build was made from, for example `v0.1.0-rc3`; blank for local builds. */
    val releaseTag: String,
    /** Short or full commit hash of the build. */
    val commit: String,
    /** CI run number of a dev build (0 when unknown). */
    val runNumber: Int,
)

/** An update that can be offered. [key] identifies it, so a notification is shown once per update. */
data class UpdateCandidate(
    val release: ReleaseInfo,
    val asset: ReleaseAsset,
    val displayVersion: String,
) {
    val key: String get() = "${release.tag}@${asset.name}"
}

/**
 * A `vMAJOR.MINOR.PATCH[-suffix]` version. A version without a suffix ranks above any suffixed one
 * (0.1.0 > 0.1.0-rc9), and suffixes compare by their letter and number runs (rc10 > rc9 > beta2).
 */
data class ReleaseVersion(val major: Int, val minor: Int, val patch: Int, val suffix: String) : Comparable<ReleaseVersion> {
    override fun compareTo(other: ReleaseVersion): Int {
        compareValues(major, other.major).let { if (it != 0) return it }
        compareValues(minor, other.minor).let { if (it != 0) return it }
        compareValues(patch, other.patch).let { if (it != 0) return it }
        if (suffix == other.suffix) return 0
        if (suffix.isEmpty()) return 1
        if (other.suffix.isEmpty()) return -1
        return compareSuffix(suffix, other.suffix)
    }

    override fun toString() = "$major.$minor.$patch" + if (suffix.isEmpty()) "" else "-$suffix"

    companion object {
        private val PATTERN = Regex("""^[vV]?(\d+)\.(\d+)(?:\.(\d+))?(?:-([0-9A-Za-z.\-]+))?$""")

        fun parse(tag: String): ReleaseVersion? {
            val m = PATTERN.matchEntire(tag.trim()) ?: return null
            return ReleaseVersion(
                major = m.groupValues[1].toIntOrNull() ?: return null,
                minor = m.groupValues[2].toIntOrNull() ?: return null,
                patch = m.groupValues[3].ifEmpty { "0" }.toIntOrNull() ?: return null,
                suffix = m.groupValues[4].lowercase(),
            )
        }

        private val TOKEN = Regex("""\d+|[a-z]+""")

        private fun compareSuffix(a: String, b: String): Int {
            val ta = TOKEN.findAll(a).map { it.value }.toList()
            val tb = TOKEN.findAll(b).map { it.value }.toList()
            for (i in 0 until minOf(ta.size, tb.size)) {
                val x = ta[i]
                val y = tb[i]
                val c = if (x[0].isDigit() && y[0].isDigit()) {
                    compareValues(x.toBigInteger(), y.toBigInteger())
                } else {
                    x.compareTo(y)
                }
                if (c != 0) return c
            }
            return compareValues(ta.size, tb.size)
        }
    }
}

object UpdatePicker {
    const val DEV_TAG = "dev-latest"
    const val TV_APK_PREFIX = "HarborTV"
    private const val FEED_APK_PREFIX = FeedPicker.ASSET_PREFIX

    private val DEV_RUN = Regex("""^Harbor-dev-(\d+)-""")

    /**
     * Picks the update to offer, or null when the installed build is current.
     *
     * @param includePrereleases release builds only: also offer `-rc`/`-beta` style pre-releases.
     */
    fun pick(releases: List<ReleaseInfo>, installed: InstalledBuild, includePrereleases: Boolean): UpdateCandidate? = if (installed.isDevBuild) pickDev(releases, installed) else pickRelease(releases, installed, includePrereleases)

    private fun pickDev(releases: List<ReleaseInfo>, installed: InstalledBuild): UpdateCandidate? {
        val dev = releases.firstOrNull { it.tag == DEV_TAG && !it.draft } ?: return null
        val asset = launcherApk(dev.assets) ?: return null
        val commit = installed.commit.trim().lowercase()
        val target = dev.targetCommitish.trim().lowercase()
        // A local build has no commit we can trust to compare against; don't nag it.
        if (commit.isEmpty() || target.isEmpty()) return null
        if (target.startsWith(commit) || commit.startsWith(target)) return null
        // Never "update" to an older dev build than the one installed.
        val run = DEV_RUN.find(asset.name)?.groupValues?.get(1)?.toIntOrNull()
        if (run != null && installed.runNumber > 0 && run <= installed.runNumber) return null
        val label = if (run != null) "dev build $run" else "dev build ${target.take(7)}"
        return UpdateCandidate(dev, asset, label)
    }

    /**
     * The launcher APK of a release; releases also carry the Harbor Feed companion APK (`HarborFeed-*.apk`). Harbor
     * for TV (`HarborTV-*.apk`, same package and key) is published in its own `tv-*` releases, and skipped here too.
     */
    private fun launcherApk(assets: List<ReleaseAsset>): ReleaseAsset? = assets.firstOrNull {
        it.name.endsWith(".apk", ignoreCase = true) &&
            !it.name.startsWith(FEED_APK_PREFIX, ignoreCase = true) &&
            !it.name.startsWith(TV_APK_PREFIX, ignoreCase = true)
    }

    private fun pickRelease(releases: List<ReleaseInfo>, installed: InstalledBuild, includePrereleases: Boolean): UpdateCandidate? {
        // A build without a release tag (built locally) has no version to compare.
        val current = ReleaseVersion.parse(installed.releaseTag) ?: return null
        return releases.asSequence()
            .filter { !it.draft && it.tag != DEV_TAG }
            .filter { includePrereleases || !it.prerelease }
            .mapNotNull { r -> ReleaseVersion.parse(r.tag)?.let { v -> r to v } }
            .filter { (_, v) -> v > current }
            .mapNotNull { (r, v) ->
                launcherApk(r.assets)?.let { Triple(r, v, it) }
            }
            .maxByOrNull { it.second }
            ?.let { (r, v, a) -> UpdateCandidate(r, a, v.toString()) }
    }
}
