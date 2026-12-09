package com.ilieinc.harborlauncher.sync.core

/**
 * Wallpaper sync: every sync group has one shared wallpaper (home and lock screen). The rules here
 * are pure so they can be unit-tested; the Android side reads and applies wallpapers and talks to
 * Firestore.
 *
 * Cloud layout (see firestore.rules):
 *
 *   users/{uid}/groups/{groupId}/wallpaper/current                  [WallpaperMeta]
 *   users/{uid}/groups/{groupId}/wallpaper/current/chunks/{sha}-{n}  i, sha256, data (the image bytes)
 *
 * Chunks are named after the image's hash, so an image that did not change is never uploaded twice
 * and a device that is still downloading the previous image is never handed half of the new one.
 */

/** What one screen (home or lock) shows. */
sealed interface WallpaperContent {
    /** A still image, stored as chunks named after [sha256]. */
    data class Image(
        val sha256: String,
        val size: Int,
        val chunks: Int,
        val width: Int,
        val height: Int,
    ) : WallpaperContent

    /**
     * A live wallpaper. Only its component name syncs: the wallpaper itself is an app, and a
     * launcher is not allowed to set a live wallpaper, so the other devices offer to open the
     * system's live wallpaper preview for it.
     */
    data class Live(val component: String, val label: String) : WallpaperContent

    /** The lock screen shows the home screen wallpaper. */
    data object SameAsHome : WallpaperContent

    fun toMap(): Map<String, Any> = when (this) {
        is Image -> mapOf(
            KIND to KIND_IMAGE,
            SHA256 to sha256,
            SIZE to size.toLong(),
            CHUNKS to chunks.toLong(),
            WIDTH to width.toLong(),
            HEIGHT to height.toLong(),
        )

        is Live -> mapOf(KIND to KIND_LIVE, COMPONENT to component, LABEL to label)

        SameAsHome -> mapOf(KIND to KIND_SAME)
    }

    companion object {
        const val KIND = "kind"
        const val KIND_IMAGE = "image"
        const val KIND_LIVE = "live"
        const val KIND_SAME = "same"
        const val SHA256 = "sha256"
        const val SIZE = "size"
        const val CHUNKS = "chunks"
        const val WIDTH = "width"
        const val HEIGHT = "height"
        const val COMPONENT = "component"
        const val LABEL = "label"

        fun fromMap(map: Map<*, *>?): WallpaperContent? {
            map ?: return null
            fun num(key: String) = (map[key] as? Number)?.toLong()
            return when (map[KIND]) {
                KIND_IMAGE -> {
                    val sha = map[SHA256] as? String ?: return null
                    val size = num(SIZE)?.toInt() ?: return null
                    val chunks = num(CHUNKS)?.toInt() ?: return null
                    val width = num(WIDTH)?.toInt() ?: return null
                    val height = num(HEIGHT)?.toInt() ?: return null
                    val image = Image(sha, size, chunks, width, height)
                    if (WallpaperRules.isValid(image)) image else null
                }

                KIND_LIVE -> {
                    val component = map[COMPONENT] as? String ?: return null
                    if (component.isBlank() || '/' !in component) return null
                    Live(component, map[LABEL] as? String ?: "")
                }

                KIND_SAME -> SameAsHome

                else -> null
            }
        }
    }
}

/** The group's shared wallpaper, as stored in `wallpaper/current`. */
data class WallpaperMeta(
    val revision: Long,
    val updatedAtMs: Long,
    val deviceId: String,
    val deviceName: String,
    val home: WallpaperContent,
    val lock: WallpaperContent,
    val schema: Int = SCHEMA_VERSION,
) {
    val images: List<WallpaperContent.Image> get() = listOf(home, lock).filterIsInstance<WallpaperContent.Image>().distinct()

    fun toMap(): Map<String, Any> = mapOf(
        REVISION to revision,
        UPDATED_AT_MS to updatedAtMs,
        DEVICE_ID to deviceId,
        DEVICE_NAME to deviceName,
        SCHEMA to schema.toLong(),
        HOME to home.toMap(),
        LOCK to lock.toMap(),
    )

    companion object {
        const val SCHEMA_VERSION = 1
        const val REVISION = "revision"
        const val UPDATED_AT_MS = "updatedAtMs"
        const val DEVICE_ID = "deviceId"
        const val DEVICE_NAME = "deviceName"
        const val SCHEMA = "schema"
        const val HOME = "home"
        const val LOCK = "lock"

        /** Parses a Firestore document. Returns null when a field is missing, invalid or from a newer format. */
        fun fromMap(map: Map<String, Any?>?): WallpaperMeta? {
            map ?: return null
            val revision = (map[REVISION] as? Number)?.toLong() ?: return null
            val updatedAt = (map[UPDATED_AT_MS] as? Number)?.toLong() ?: return null
            val deviceId = map[DEVICE_ID] as? String ?: return null
            val schema = (map[SCHEMA] as? Number)?.toInt() ?: return null
            if (revision < 1 || deviceId.isEmpty() || schema > SCHEMA_VERSION) return null
            val home = WallpaperContent.fromMap(map[HOME] as? Map<*, *>) ?: return null
            if (home == WallpaperContent.SameAsHome) return null
            val lock = WallpaperContent.fromMap(map[LOCK] as? Map<*, *>) ?: WallpaperContent.SameAsHome
            return WallpaperMeta(revision, updatedAt, deviceId, map[DEVICE_NAME] as? String ?: "", home, lock, schema)
        }
    }
}

/** What this device remembers about wallpaper sync (kept in its own preferences). */
data class WallpaperLocal(
    val deviceId: String,
    /** The cloud revision this device last pushed or applied; 0 = never synced in this group. */
    val baseRevision: Long = 0,
    /** The system's wallpaper ids when this device last synced; null until the first check. */
    val syncedIds: WallpaperIds? = null,
    /** When this device first noticed that its wallpaper changed since the last sync. */
    val changedAtMs: Long = 0,
) {
    fun forGroupChange(): WallpaperLocal = copy(baseRevision = 0, changedAtMs = 0)
}

/**
 * Android numbers every wallpaper it sets (`WallpaperManager.getWallpaperId`), which tells a
 * launcher that the wallpaper changed without needing permission to read it. A lock id below 0
 * means the lock screen shows the home wallpaper.
 */
data class WallpaperIds(val home: Int, val lock: Int)

sealed interface WallpaperAction {
    data object None : WallpaperAction

    /** Upload this device's wallpaper as the group's. */
    data object Push : WallpaperAction

    /** Apply the group's wallpaper here. */
    data class Pull(val meta: WallpaperMeta) : WallpaperAction

    /** The cloud copy is this device's own (for example after reinstalling); just remember its revision. */
    data class Adopt(val meta: WallpaperMeta) : WallpaperAction

    /** This device changed its wallpaper but cannot read it (no permission): the user can pick the image instead. */
    data object ChangedButUnreadable : WallpaperAction
}

object WallpaperDecider {
    /**
     * @param current the system's wallpaper ids right now.
     * @param canRead whether this device may read its own wallpaper to upload it.
     */
    fun decide(local: WallpaperLocal, current: WallpaperIds, remote: WallpaperMeta?, canRead: Boolean): WallpaperAction {
        val firstLook = local.syncedIds == null
        val changed = !firstLook && !sameIds(local.syncedIds!!, current)
        val remoteIsNew = remote != null && remote.revision > local.baseRevision

        if (remote == null) {
            // Nobody has shared a wallpaper in this group yet: this device seeds it.
            return when {
                canRead -> WallpaperAction.Push
                changed -> WallpaperAction.ChangedButUnreadable
                else -> WallpaperAction.None
            }
        }
        if (remoteIsNew) {
            if (remote.deviceId == local.deviceId && !changed) return WallpaperAction.Adopt(remote)
            // Both changed: the most recent change wins, like the layout.
            val localWins = changed && local.changedAtMs > remote.updatedAtMs
            return when {
                !localWins -> WallpaperAction.Pull(remote)
                canRead -> WallpaperAction.Push
                else -> WallpaperAction.Pull(remote)
            }
        }
        return when {
            !changed -> WallpaperAction.None
            canRead -> WallpaperAction.Push
            else -> WallpaperAction.ChangedButUnreadable
        }
    }

    /** Lock ids below 0 all mean "same as home", whichever negative number the platform used. */
    fun sameIds(a: WallpaperIds, b: WallpaperIds): Boolean =
        a.home == b.home && (a.lock == b.lock || (a.lock < 0 && b.lock < 0))
}

object WallpaperRules {
    /** Bytes per chunk document; Firestore caps a document at 1 MiB and the rules at 900 000 bytes. */
    const val CHUNK_SIZE = 700_000

    /** Most chunks one image may use (the rules allow the same). */
    const val MAX_CHUNKS = 8

    /** Largest encoded image this app uploads; leaves room under [MAX_CHUNKS] chunks. */
    const val MAX_BYTES = 4_000_000

    /** Longest side of an uploaded image. Big enough for an unfolded foldable or a tablet. */
    const val MAX_LONG_EDGE = 3200

    /** JPEG qualities tried in turn until the image fits [MAX_BYTES]. */
    val QUALITY_STEPS = listOf(92, 85, 75, 65)

    fun isValid(image: WallpaperContent.Image): Boolean =
        image.sha256.length == 64 &&
            image.sha256.all { it in '0'..'9' || it in 'a'..'f' } &&
            image.size in 1..(MAX_CHUNKS * CHUNK_SIZE) &&
            image.chunks in 1..MAX_CHUNKS &&
            image.chunks == chunkCount(image.size) &&
            image.width > 0 && image.height > 0

    fun chunkCount(size: Int): Int = maxOf(1, (size + CHUNK_SIZE - 1) / CHUNK_SIZE)

    fun chunkId(sha256: String, index: Int): String = "$sha256-$index"

    /**
     * Size to encode a [width] x [height] wallpaper at: never upscaled, and scaled down evenly so
     * the long side is at most [maxLongEdge]. After a failed attempt at the smallest quality the
     * caller shrinks [maxLongEdge] and tries again.
     */
    fun scaledSize(width: Int, height: Int, maxLongEdge: Int = MAX_LONG_EDGE): Pair<Int, Int> {
        require(width > 0 && height > 0 && maxLongEdge > 0)
        val longEdge = maxOf(width, height)
        if (longEdge <= maxLongEdge) return width to height
        val scale = maxLongEdge.toDouble() / longEdge
        return maxOf(1, Math.round(width * scale).toInt()) to maxOf(1, Math.round(height * scale).toInt())
    }

    /**
     * Images this device has to download to apply [meta]: the ones it does not already show.
     * [localShas] are the hashes of what this device last pushed or applied.
     */
    fun imagesToFetch(meta: WallpaperMeta, localShas: Set<String>): List<WallpaperContent.Image> =
        meta.images.filter { it.sha256 !in localShas }

    /** Chunk documents that no screen of [meta] uses any more, to delete after it is written. */
    fun staleChunkIds(existingIds: Collection<String>, meta: WallpaperMeta): List<String> {
        val keep = meta.images.flatMap { image -> (0 until image.chunks).map { chunkId(image.sha256, it) } }.toSet()
        return existingIds.filter { it !in keep }
    }
}
