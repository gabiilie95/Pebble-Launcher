package com.ilieinc.harborlauncher.sync.core

import java.util.Locale

/** A named set of devices that share one synced home screen layout, e.g. "Work phone" or "Tablet". */
data class SyncGroup(val id: String, val name: String, val createdAtMs: Long) {
    fun toMap(): Map<String, Any> = mapOf(NAME to name, CREATED_AT_MS to createdAtMs)

    companion object {
        const val NAME = "name"
        const val CREATED_AT_MS = "createdAtMs"

        fun fromMap(id: String, map: Map<String, Any?>): SyncGroup? = SyncGroup(
            id = id.takeIf { it.isNotEmpty() } ?: return null,
            name = map[NAME] as? String ?: return null,
            createdAtMs = (map[CREATED_AT_MS] as? Number)?.toLong() ?: 0L,
        )
    }
}

/**
 * One signed-in device. [groupId] is the single group it belongs to; membership is stored only
 * here (never as a list on the group), so a device cannot be in two groups.
 */
data class DeviceRecord(
    val id: String,
    val name: String,
    val groupId: String?,
    val lastSeenMs: Long,
    val model: String = "",
    /** Phone, foldable or tablet; [FormFactor.UNKNOWN] for records written by older versions. */
    val formFactor: FormFactor = FormFactor.UNKNOWN,
) {
    /**
     * [includeFormFactor] is false only as a fallback for a project whose published security rules
     * predate the field (they reject unknown keys).
     */
    fun toMap(includeFormFactor: Boolean = true): Map<String, Any?> = buildMap {
        put(NAME, name)
        put(GROUP_ID, groupId)
        put(LAST_SEEN_MS, lastSeenMs)
        put(MODEL, model)
        if (includeFormFactor && formFactor != FormFactor.UNKNOWN) put(FORM_FACTOR, formFactor.storageKey)
    }

    companion object {
        const val NAME = "name"
        const val GROUP_ID = "groupId"
        const val LAST_SEEN_MS = "lastSeenMs"
        const val MODEL = "model"
        const val FORM_FACTOR = "formFactor"

        fun fromMap(id: String, map: Map<String, Any?>): DeviceRecord? = DeviceRecord(
            id = id.takeIf { it.isNotEmpty() } ?: return null,
            name = map[NAME] as? String ?: return null,
            groupId = (map[GROUP_ID] as? String)?.takeIf { it.isNotEmpty() },
            lastSeenMs = (map[LAST_SEEN_MS] as? Number)?.toLong() ?: 0L,
            model = map[MODEL] as? String ?: "",
            formFactor = FormFactor.fromStorage(map[FORM_FACTOR] as? String),
        )
    }
}

/** Everything the account knows about its groups and devices. */
data class AccountState(
    val groups: List<SyncGroup> = emptyList(),
    val devices: List<DeviceRecord> = emptyList(),
) {
    fun group(id: String): SyncGroup? = groups.firstOrNull { it.id == id }

    fun device(id: String): DeviceRecord? = devices.firstOrNull { it.id == id }

    /** The group [deviceId] belongs to. A record pointing at a deleted group counts as unassigned. */
    fun groupOf(deviceId: String): SyncGroup? = device(deviceId)?.groupId?.let(::group)

    fun membersOf(groupId: String): List<DeviceRecord> =
        devices.filter { it.groupId == groupId }.sortedBy { it.name.lowercase(Locale.ROOT) }

    fun unassigned(): List<DeviceRecord> =
        devices.filter { it.groupId == null || group(it.groupId) == null }

    /** Invariants every operation in [GroupRules] preserves; used by tests and as a sanity check on downloaded data. */
    fun isConsistent(): Boolean =
        groups.map { it.id }.toSet().size == groups.size &&
            devices.map { it.id }.toSet().size == devices.size &&
            devices.all { it.groupId == null || group(it.groupId) != null }
}

enum class GroupError {
    INVALID_NAME,
    DUPLICATE_NAME,
    UNKNOWN_GROUP,
    UNKNOWN_DEVICE,
    TOO_MANY_GROUPS,
    CANNOT_REMOVE_SELF,
}

sealed interface GroupResult {
    /** [groupId] is the group that was created, when the operation created one. */
    data class Ok(val state: AccountState, val groupId: String? = null) : GroupResult

    data class Failed(val error: GroupError) : GroupResult
}

/**
 * The rules for managing groups. Each function returns a new [AccountState] or a [GroupError];
 * the Firestore layer applies the same change transactionally.
 */
object GroupRules {
    const val MAX_NAME_LENGTH = 40
    const val MAX_GROUPS = 10

    /** Trims, collapses whitespace, drops control characters. Null when empty or too long. */
    fun normalizeName(raw: String): String? {
        val cleaned = raw.filter { !it.isISOControl() }.trim().replace(Regex("\\s+"), " ")
        if (cleaned.isEmpty() || cleaned.codePointCount(0, cleaned.length) > MAX_NAME_LENGTH) return null
        return cleaned
    }

    private fun key(name: String) = name.lowercase(Locale.ROOT)

    private fun failed(error: GroupError) = GroupResult.Failed(error)

    /**
     * Adds or refreshes this device's record. A known device keeps its name and group. An unknown
     * [formFactor] never overwrites a known one.
     */
    fun registerDevice(
        state: AccountState,
        deviceId: String,
        defaultName: String,
        model: String,
        nowMs: Long,
        formFactor: FormFactor = FormFactor.UNKNOWN,
    ): AccountState {
        val existing = state.device(deviceId)
        return if (existing == null) {
            val name = normalizeName(defaultName) ?: "Device"
            state.copy(devices = state.devices + DeviceRecord(deviceId, name, null, nowMs, model, formFactor))
        } else {
            state.copy(devices = state.devices.map {
                if (it.id == deviceId) {
                    it.copy(lastSeenMs = nowMs, model = model, formFactor = if (formFactor == FormFactor.UNKNOWN) it.formFactor else formFactor)
                } else {
                    it
                }
            })
        }
    }

    fun renameDevice(state: AccountState, deviceId: String, rawName: String): GroupResult {
        if (state.device(deviceId) == null) return failed(GroupError.UNKNOWN_DEVICE)
        val name = normalizeName(rawName) ?: return failed(GroupError.INVALID_NAME)
        return GroupResult.Ok(state.copy(devices = state.devices.map { if (it.id == deviceId) it.copy(name = name) else it }))
    }

    /** Creates a group and moves [deviceId] into it, leaving whatever group it was in. */
    fun createGroup(state: AccountState, deviceId: String, rawName: String, newGroupId: String, nowMs: Long): GroupResult {
        if (state.device(deviceId) == null) return failed(GroupError.UNKNOWN_DEVICE)
        val name = normalizeName(rawName) ?: return failed(GroupError.INVALID_NAME)
        if (state.groups.size >= MAX_GROUPS) return failed(GroupError.TOO_MANY_GROUPS)
        if (state.groups.any { key(it.name) == key(name) }) return failed(GroupError.DUPLICATE_NAME)
        val next = state.copy(
            groups = state.groups + SyncGroup(newGroupId, name, nowMs),
            devices = state.devices.map { if (it.id == deviceId) it.copy(groupId = newGroupId) else it },
        )
        return GroupResult.Ok(next, groupId = newGroupId)
    }

    /** Moves [deviceId] into an existing group, leaving its current one. Joining the group it is already in is a no-op. */
    fun joinGroup(state: AccountState, deviceId: String, groupId: String): GroupResult {
        if (state.device(deviceId) == null) return failed(GroupError.UNKNOWN_DEVICE)
        if (state.group(groupId) == null) return failed(GroupError.UNKNOWN_GROUP)
        return GroupResult.Ok(state.copy(devices = state.devices.map { if (it.id == deviceId) it.copy(groupId = groupId) else it }))
    }

    /** The device stops syncing but keeps its record. */
    fun leaveGroup(state: AccountState, deviceId: String): GroupResult {
        if (state.device(deviceId) == null) return failed(GroupError.UNKNOWN_DEVICE)
        return GroupResult.Ok(state.copy(devices = state.devices.map { if (it.id == deviceId) it.copy(groupId = null) else it }))
    }

    fun renameGroup(state: AccountState, groupId: String, rawName: String): GroupResult {
        if (state.group(groupId) == null) return failed(GroupError.UNKNOWN_GROUP)
        val name = normalizeName(rawName) ?: return failed(GroupError.INVALID_NAME)
        if (state.groups.any { it.id != groupId && key(it.name) == key(name) }) return failed(GroupError.DUPLICATE_NAME)
        return GroupResult.Ok(state.copy(groups = state.groups.map { if (it.id == groupId) it.copy(name = name) else it }))
    }

    /** Deletes the group; its devices become unassigned. The caller deletes the group's synced layout too. */
    fun deleteGroup(state: AccountState, groupId: String): GroupResult {
        if (state.group(groupId) == null) return failed(GroupError.UNKNOWN_GROUP)
        return GroupResult.Ok(
            AccountState(
                groups = state.groups.filter { it.id != groupId },
                devices = state.devices.map { if (it.groupId == groupId) it.copy(groupId = null) else it },
            ),
        )
    }

    /** Forgets another device (for example one that was sold). A device cannot remove itself this way; it signs out. */
    fun removeDevice(state: AccountState, deviceId: String, currentDeviceId: String): GroupResult {
        if (deviceId == currentDeviceId) return failed(GroupError.CANNOT_REMOVE_SELF)
        if (state.device(deviceId) == null) return failed(GroupError.UNKNOWN_DEVICE)
        return GroupResult.Ok(state.copy(devices = state.devices.filter { it.id != deviceId }))
    }
}

/**
 * Starting over with a (new) group: the cloud revision we tracked belonged to the old group, so
 * forget it. The next sync then offers the "use the group's layout / keep this device's" choice.
 */
fun SyncLocal.forGroupChange(): SyncLocal = copy(
    baseRevision = 0,
    dirty = false,
    fingerprint = null,
    settlePending = false,
    pendingMergeRevision = 0,
    lastSyncedAtMs = 0,
)
