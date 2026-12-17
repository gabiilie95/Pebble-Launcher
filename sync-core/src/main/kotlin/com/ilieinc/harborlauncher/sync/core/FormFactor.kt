package com.ilieinc.harborlauncher.sync.core

import java.util.Locale

/**
 * The kind of screen a device has. Launcher3 re-fits a synced layout to each device's grid, but a
 * phone layout on a tablet (or the other way round) still rarely looks right, so groups are
 * suggested per form factor and joining a group of another kind asks first.
 */
enum class FormFactor(val storageKey: String) {
    PHONE("phone"),
    FOLDABLE("foldable"),
    TABLET("tablet"),

    /** Harbor for TV (the `tv` module). TV groups sync favorites and app order, not a home screen grid. */
    TV("tv"),
    UNKNOWN("unknown"),
    ;

    companion object {
        fun fromStorage(value: String?): FormFactor = entries.firstOrNull { it.storageKey == value } ?: UNKNOWN
    }
}

/** Advice for picking a group: suggested names and form-factor mismatches. Pure, so it is unit-tested. */
object GroupAdvice {
    /** The plural name a new group for [formFactor] gets by default, before any number is added. */
    fun baseName(formFactor: FormFactor): String = when (formFactor) {
        FormFactor.PHONE -> "Phones"
        FormFactor.FOLDABLE -> "Foldables"
        FormFactor.TABLET -> "Tablets"
        FormFactor.TV -> "TVs"
        FormFactor.UNKNOWN -> "My devices"
    }

    /** A name for a new group that no existing group uses ("Phones", then "Phones 2", ...). */
    fun suggestName(state: AccountState, formFactor: FormFactor): String {
        val taken = state.groups.map { it.name.lowercase(Locale.ROOT) }.toSet()
        val base = baseName(formFactor)
        if (base.lowercase(Locale.ROOT) !in taken) return base
        var n = 2
        while ("$base $n".lowercase(Locale.ROOT) in taken) n++
        return "$base $n"
    }

    /** The form factors of [groupId]'s other members that differ from [formFactor]. Unknown ones never count. */
    fun mismatchedFormFactors(state: AccountState, groupId: String, deviceId: String, formFactor: FormFactor): Set<FormFactor> {
        if (formFactor == FormFactor.UNKNOWN) return emptySet()
        return state.membersOf(groupId)
            .filter { it.id != deviceId && it.formFactor != FormFactor.UNKNOWN && it.formFactor != formFactor }
            .map { it.formFactor }
            .toSet()
    }

    /** The group to recommend joining: the one whose members match [formFactor] best, most members first. */
    fun bestGroupFor(state: AccountState, deviceId: String, formFactor: FormFactor): SyncGroup? = state.groups
        .map { group ->
            val others = state.membersOf(group.id).filter { it.id != deviceId }
            group to others.count { it.formFactor == formFactor }
        }
        .filter { (_, matches) -> matches > 0 }
        .maxWithOrNull(compareBy<Pair<SyncGroup, Int>> { it.second }.thenBy { -it.first.createdAtMs })
        ?.first
}
