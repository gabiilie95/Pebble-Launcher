package com.ilieinc.harborlauncher.tv.core

/**
 * Three-way merge of TV states, so two TVs that changed different things both keep their changes
 * (the phone layout learned this the hard way, see sync-core `LayoutMerge`).
 *
 * [base] is what this TV last synced, [local] is what it has now and [remote] is the cloud copy.
 */
object TvMerge {
    fun merge(base: TvState?, local: TvState, remote: TvState): TvState {
        val b = base ?: TvState()
        return remote.copy(
            favorites = OrderedMerge.merge(b.favorites, local.favorites, remote.favorites),
            order = OrderedMerge.merge(b.order, local.order, remote.order),
            hidden = SetMerge.merge(b.hidden, local.hidden, remote.hidden),
            settings = mergeSettings(b.settings, local.settings, remote.settings),
            appLabels = TvCatalog.combine(remote.appLabels, local.appLabels),
        )
    }

    /** Each setting on its own: this TV's value where it changed it, otherwise the cloud's. */
    fun mergeSettings(base: TvSettings, local: TvSettings, remote: TvSettings): TvSettings {
        fun <T> pick(get: (TvSettings) -> T): T = if (get(local) != get(base)) get(local) else get(remote)
        return TvSettings(
            showAppNames = pick { it.showAppNames },
            clock = pick { it.clock },
            theme = pick { it.theme },
            accent = pick { it.accent },
            wallpaperDim = pick { it.wallpaperDim },
            wallpaperBlur = pick { it.wallpaperBlur },
            background = pick { it.background },
            continueWatching = pick { it.continueWatching },
            jellyfinUrl = pick { it.jellyfinUrl },
            seerrUrl = pick { it.seerrUrl },
        )
    }
}

/** Merges unordered lists: additions and removals from both sides are kept. */
object SetMerge {
    fun merge(base: List<String>, local: List<String>, remote: List<String>): List<String> {
        val removedLocally = base.toSet() - local.toSet()
        val addedLocally = local.filter { it !in base }
        return (remote.filter { it !in removedLocally } + addedLocally).distinct()
    }
}

/**
 * Merges ordered lists. The cloud's order is the starting point; items this device removed are dropped,
 * items it added are inserted after the item they follow here, and items it moved are moved the same way.
 */
object OrderedMerge {
    fun merge(base: List<String>, local: List<String>, remote: List<String>): List<String> {
        if (local == base) return remote.distinct()
        if (remote == base) return local.distinct()
        val baseSet = base.toSet()
        val localSet = local.toSet()
        val removedLocally = baseSet - localSet
        // Items whose place this device changed: added here, or now after a different neighbour.
        val movedLocally = local.filterIndexed { i, item ->
            item !in baseSet || predecessor(base, item) != local.getOrNull(i - 1)
        }.toSet()
        val result = remote.filter { it !in removedLocally && it !in movedLocally }.toMutableList()
        // Removed in the cloud but moved here: the cloud's removal wins.
        val removedRemotely = baseSet - remote.toSet()
        for ((i, item) in local.withIndex()) {
            if (item !in movedLocally || item in removedRemotely) continue
            val anchor = (i - 1 downTo 0).map { local[it] }.firstOrNull { it in result }
            val at = if (anchor == null) 0 else result.indexOf(anchor) + 1
            result.add(at, item)
        }
        return result.distinct()
    }

    private fun predecessor(list: List<String>, item: String): String? {
        val i = list.indexOf(item)
        return if (i <= 0) null else list[i - 1]
    }
}

/** One launchable app on this TV. */
data class TvApp(val packageName: String, val label: String)

/** What the home screen shows, in order. */
data class TvRows(val favorites: List<TvApp>, val apps: List<TvApp>)

object TvArrangement {
    /** Keep a synced app's place even before this TV installs it. Only local packages can launch. */
    fun arrange(installed: List<TvApp>, state: TvState): TvRows {
        val hidden = state.hidden.toSet()
        val visible = installed.filterNot { it.packageName in hidden }.associateByTo(linkedMapOf()) { it.packageName }
        for (pkg in state.order + state.favorites + state.appLabels.keys) {
            if (pkg !in hidden && pkg !in visible && TvState.isPackageName(pkg)) {
                visible[pkg] = TvApp(pkg, state.appLabels[pkg] ?: pkg)
            }
        }
        val favorites = state.favorites.distinct().mapNotNull(visible::get)
        val placed = state.order.distinct().mapNotNull(visible::remove)
        val rest = visible.values.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.label })
        return TvRows(favorites, placed + rest)
    }

    /**
     * Moves [packageName] by [delta] places among the apps this TV shows ([shown]) and returns the new saved list.
     * [saved] can name apps that are not installed here (another TV of the group has them); they keep their place, so
     * a move on one TV never drops another TV's favorites. Apps shown but not saved yet are pinned in their shown
     * order, so the move survives new installs.
     */
    fun move(saved: List<String>, shown: List<String>, packageName: String, delta: Int): List<String> {
        val from = shown.indexOf(packageName)
        if (from < 0) return saved
        val to = (from + delta).coerceIn(0, shown.lastIndex)
        if (to == from) return saved
        val full = (saved + shown.filter { it !in saved }).toMutableList()
        val neighbour = shown[to]
        full.remove(packageName)
        val at = full.indexOf(neighbour) + if (delta > 0) 1 else 0
        full.add(at, packageName)
        return full
    }

    fun toggleFavorite(state: TvState, packageName: String): TvState = if (packageName in state.favorites) {
        state.copy(favorites = state.favorites - packageName)
    } else {
        state.copy(favorites = (state.favorites + packageName).take(TvState.MAX_APPS))
    }

    fun setHidden(state: TvState, packageName: String, hide: Boolean): TvState = if (hide) {
        state.copy(hidden = (state.hidden + packageName).distinct(), favorites = state.favorites - packageName)
    } else {
        state.copy(hidden = state.hidden - packageName)
    }
}
