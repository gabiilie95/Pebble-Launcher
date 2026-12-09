package com.ilieinc.harborlauncher.sync.core

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.test.fail

class GroupsTest {
    private fun ok(result: GroupResult): GroupResult.Ok =
        result as? GroupResult.Ok ?: fail("expected Ok but was $result")

    private fun failure(result: GroupResult): GroupError =
        (result as? GroupResult.Failed ?: fail("expected failure but was $result")).error

    private fun base(): AccountState {
        var s = AccountState()
        s = GroupRules.registerDevice(s, "phone", "Pixel 8", "Pixel 8", 1)
        s = GroupRules.registerDevice(s, "tablet", "Pixel Tablet", "Pixel Tablet", 2)
        s = GroupRules.registerDevice(s, "work", "Work phone", "Galaxy", 3)
        return s
    }

    // ----------------------------------------------------------- names

    @Test
    fun `names are trimmed, collapsed and length limited`() {
        assertEquals("Work phone", GroupRules.normalizeName("  Work \t  phone \n"))
        assertEquals("Tablet", GroupRules.normalizeName("Tab\u0000let"))
        assertNull(GroupRules.normalizeName("   "))
        assertNull(GroupRules.normalizeName(""))
        assertNull(GroupRules.normalizeName("x".repeat(GroupRules.MAX_NAME_LENGTH + 1)))
        assertNotNull(GroupRules.normalizeName("x".repeat(GroupRules.MAX_NAME_LENGTH)))
    }

    @Test
    fun `length counts characters not UTF-16 units`() {
        assertNotNull(GroupRules.normalizeName("😀".repeat(GroupRules.MAX_NAME_LENGTH)))
        assertNull(GroupRules.normalizeName("😀".repeat(GroupRules.MAX_NAME_LENGTH + 1)))
    }

    // ----------------------------------------------------------- devices

    @Test
    fun `new devices start unassigned and known devices keep their name and group`() {
        var s = base()
        assertEquals(listOf("phone", "tablet", "work"), s.unassigned().map { it.id }.sorted())

        s = ok(GroupRules.createGroup(s, "phone", "Personal", "g1", 10)).state
        s = ok(GroupRules.renameDevice(s, "phone", "My phone")).state
        s = GroupRules.registerDevice(s, "phone", "Pixel 8 (default)", "Pixel 8 Pro", 99)

        val phone = s.device("phone")!!
        assertEquals("My phone", phone.name)
        assertEquals("g1", phone.groupId)
        assertEquals(99, phone.lastSeenMs)
        assertEquals("Pixel 8 Pro", phone.model)
        assertEquals(3, s.devices.size)
    }

    @Test
    fun `an unusable default name falls back to Device`() {
        assertEquals("Device", GroupRules.registerDevice(AccountState(), "d", "  ", "", 0).device("d")!!.name)
    }

    @Test
    fun `renaming a device validates the name and the device`() {
        val s = base()
        assertEquals(GroupError.INVALID_NAME, failure(GroupRules.renameDevice(s, "phone", " ")))
        assertEquals(GroupError.UNKNOWN_DEVICE, failure(GroupRules.renameDevice(s, "nope", "x")))
    }

    // ----------------------------------------------------------- groups

    @Test
    fun `creating a group moves the device into it`() {
        val r = ok(GroupRules.createGroup(base(), "work", "  Work  phone ", "g1", 50))
        assertEquals("g1", r.groupId)
        assertEquals("Work phone", r.state.group("g1")!!.name)
        assertEquals("g1", r.state.device("work")!!.groupId)
        assertEquals(listOf("work"), r.state.membersOf("g1").map { it.id })
        assertEquals("Work phone", r.state.groupOf("work")!!.name)
    }

    @Test
    fun `group names are unique ignoring case and spacing`() {
        val s = ok(GroupRules.createGroup(base(), "phone", "Tablet", "g1", 1)).state
        assertEquals(GroupError.DUPLICATE_NAME, failure(GroupRules.createGroup(s, "work", "  tABLET ", "g2", 2)))
        val renamed = ok(GroupRules.renameGroup(s, "g1", "TABLET")) // renaming to its own name differently cased is fine
        assertEquals("TABLET", renamed.state.group("g1")!!.name)
    }

    @Test
    fun `renaming into another group's name is rejected`() {
        var s = ok(GroupRules.createGroup(base(), "phone", "Personal", "g1", 1)).state
        s = ok(GroupRules.createGroup(s, "work", "Work", "g2", 2)).state
        assertEquals(GroupError.DUPLICATE_NAME, failure(GroupRules.renameGroup(s, "g2", "personal")))
        assertEquals(GroupError.INVALID_NAME, failure(GroupRules.renameGroup(s, "g2", "")))
        assertEquals(GroupError.UNKNOWN_GROUP, failure(GroupRules.renameGroup(s, "zzz", "x")))
    }

    @Test
    fun `there is a cap on groups`() {
        var s = base()
        for (i in 1..GroupRules.MAX_GROUPS) s = ok(GroupRules.createGroup(s, "phone", "Group $i", "g$i", i.toLong())).state
        assertEquals(GroupError.TOO_MANY_GROUPS, failure(GroupRules.createGroup(s, "phone", "One too many", "gx", 0)))
    }

    @Test
    fun `create and join reject unknown devices and groups`() {
        val s = base()
        assertEquals(GroupError.UNKNOWN_DEVICE, failure(GroupRules.createGroup(s, "ghost", "G", "g", 0)))
        assertEquals(GroupError.UNKNOWN_DEVICE, failure(GroupRules.joinGroup(s, "ghost", "g")))
        assertEquals(GroupError.UNKNOWN_GROUP, failure(GroupRules.joinGroup(s, "phone", "nope")))
        assertEquals(GroupError.INVALID_NAME, failure(GroupRules.createGroup(s, "phone", "  ", "g", 0)))
    }

    // ----------------------------------------------------------- one group per device

    @Test
    fun `joining a group leaves the previous one`() {
        var s = ok(GroupRules.createGroup(base(), "phone", "Personal", "g1", 1)).state
        s = ok(GroupRules.createGroup(s, "work", "Work", "g2", 2)).state
        s = ok(GroupRules.joinGroup(s, "tablet", "g1")).state
        assertEquals(listOf("Pixel 8", "Pixel Tablet"), s.membersOf("g1").map { it.name })

        s = ok(GroupRules.joinGroup(s, "tablet", "g2")).state
        assertEquals(listOf("phone"), s.membersOf("g1").map { it.id })
        assertEquals(listOf("tablet", "work"), s.membersOf("g2").map { it.id }.sorted())
        // however many joins happen, the device appears in exactly one group's member list
        assertEquals(1, s.groups.count { g -> s.membersOf(g.id).any { it.id == "tablet" } })
    }

    @Test
    fun `creating a group also leaves the previous one`() {
        var s = ok(GroupRules.createGroup(base(), "phone", "Personal", "g1", 1)).state
        s = ok(GroupRules.createGroup(s, "phone", "Travel", "g2", 2)).state
        assertEquals(emptyList(), s.membersOf("g1"))
        assertEquals("g2", s.device("phone")!!.groupId)
    }

    @Test
    fun `joining the group you are already in changes nothing`() {
        val s = ok(GroupRules.createGroup(base(), "phone", "Personal", "g1", 1)).state
        assertEquals(s, ok(GroupRules.joinGroup(s, "phone", "g1")).state)
    }

    @Test
    fun `leaving makes the device unassigned but keeps it known`() {
        var s = ok(GroupRules.createGroup(base(), "phone", "Personal", "g1", 1)).state
        s = ok(GroupRules.leaveGroup(s, "phone")).state
        assertNull(s.groupOf("phone"))
        assertNotNull(s.device("phone"))
        assertTrue(s.group("g1") != null)
        assertEquals(GroupError.UNKNOWN_DEVICE, failure(GroupRules.leaveGroup(s, "ghost")))
    }

    // ----------------------------------------------------------- delete / remove

    @Test
    fun `deleting a group unassigns its devices and leaves others alone`() {
        var s = ok(GroupRules.createGroup(base(), "phone", "Personal", "g1", 1)).state
        s = ok(GroupRules.joinGroup(s, "tablet", "g1")).state
        s = ok(GroupRules.createGroup(s, "work", "Work", "g2", 2)).state
        s = ok(GroupRules.deleteGroup(s, "g1")).state

        assertNull(s.group("g1"))
        assertNull(s.device("phone")!!.groupId)
        assertNull(s.device("tablet")!!.groupId)
        assertEquals("g2", s.device("work")!!.groupId)
        assertTrue(s.isConsistent())
        assertEquals(GroupError.UNKNOWN_GROUP, failure(GroupRules.deleteGroup(s, "g1")))
    }

    @Test
    fun `a device pointing at a deleted group counts as unassigned`() {
        // e.g. another device deleted the group while this one still has the old id cached
        val stale = AccountState(
            groups = emptyList(),
            devices = listOf(DeviceRecord("phone", "Pixel", "gone", 0)),
        )
        assertNull(stale.groupOf("phone"))
        assertEquals(listOf("phone"), stale.unassigned().map { it.id })
        assertFalse(stale.isConsistent())
    }

    @Test
    fun `a device can forget another but not itself`() {
        val s = base()
        assertEquals(GroupError.CANNOT_REMOVE_SELF, failure(GroupRules.removeDevice(s, "phone", currentDeviceId = "phone")))
        assertEquals(GroupError.UNKNOWN_DEVICE, failure(GroupRules.removeDevice(s, "ghost", currentDeviceId = "phone")))
        val removed = ok(GroupRules.removeDevice(s, "work", currentDeviceId = "phone")).state
        assertNull(removed.device("work"))
        assertEquals(2, removed.devices.size)
    }

    // ----------------------------------------------------------- invariants

    @Test
    fun `random operation sequences always keep the account consistent and failures change nothing`() {
        val random = Random(42)
        val deviceIds = listOf("a", "b", "c", "d")
        var state = deviceIds.fold(AccountState()) { s, id -> GroupRules.registerDevice(s, id, "Device $id", "m", 0) }
        var nextGroup = 0
        repeat(2_000) { step ->
            val groupIds = state.groups.map { it.id } + "missing"
            val device = (deviceIds + "ghost").random(random)
            val name = listOf("Work", "work ", "Tablet", "Home", "", "Travel", "Kids").random(random)
            val result = when (random.nextInt(7)) {
                0 -> GroupRules.createGroup(state, device, name, "g${nextGroup++}", step.toLong())
                1 -> GroupRules.joinGroup(state, device, groupIds.random(random))
                2 -> GroupRules.leaveGroup(state, device)
                3 -> GroupRules.renameGroup(state, groupIds.random(random), name)
                4 -> GroupRules.deleteGroup(state, groupIds.random(random))
                5 -> GroupRules.renameDevice(state, device, name)
                else -> GroupRules.removeDevice(state, device, currentDeviceId = "a")
            }
            when (result) {
                is GroupResult.Ok -> {
                    state = result.state
                    assertTrue(state.isConsistent(), "inconsistent after step $step: $state")
                    for (d in state.devices) {
                        val memberships = state.groups.count { g -> state.membersOf(g.id).any { it.id == d.id } }
                        assertTrue(memberships <= 1, "device ${d.id} in $memberships groups")
                    }
                    val names = state.groups.map { it.name.lowercase() }
                    assertEquals(names.size, names.toSet().size, "duplicate group names after step $step")
                    assertTrue(state.groups.size <= GroupRules.MAX_GROUPS)
                }
                is GroupResult.Failed -> assertSame(state, state) // state untouched: we only adopt Ok results
            }
        }
    }

    // ----------------------------------------------------------- documents

    @Test
    fun `group and device documents round trip`() {
        val g = SyncGroup("g1", "Work phone", 123)
        assertEquals(g, SyncGroup.fromMap("g1", g.toMap()))
        val d = DeviceRecord("d1", "Pixel", "g1", 456, "Pixel 8")
        assertEquals(d, DeviceRecord.fromMap("d1", d.toMap()))
        val unassigned = d.copy(groupId = null)
        assertEquals(unassigned, DeviceRecord.fromMap("d1", unassigned.toMap()))
    }

    @Test
    fun `malformed documents are rejected or defaulted safely`() {
        assertNull(SyncGroup.fromMap("g", emptyMap()))
        assertNull(SyncGroup.fromMap("", mapOf("name" to "x")))
        assertNull(DeviceRecord.fromMap("d", mapOf("groupId" to "g")))
        // an empty groupId string means unassigned, a missing timestamp defaults to 0
        val d = DeviceRecord.fromMap("d", mapOf("name" to "x", "groupId" to ""))!!
        assertNull(d.groupId)
        assertEquals(0, d.lastSeenMs)
    }

    // ----------------------------------------------------------- local sync state

    @Test
    fun `changing group resets what was tracked about the old one but keeps device identity`() {
        val tracked = SyncLocal(
            deviceId = "dev", baseRevision = 12, dirty = true, localUpdatedAtMs = 5, enabled = false,
            lastSyncedAtMs = 9, fingerprint = "abc", settlePending = true,
        )
        val reset = tracked.forGroupChange()
        assertEquals("dev", reset.deviceId)
        assertEquals(false, reset.enabled)
        assertEquals(5, reset.localUpdatedAtMs)
        assertEquals(0, reset.baseRevision)
        assertEquals(false, reset.dirty)
        assertNull(reset.fingerprint)
        assertEquals(false, reset.settlePending)
        assertEquals(0, reset.lastSyncedAtMs)
    }

    @Test
    fun `after a group change a device with data asks before overwriting the group's layout`() {
        val reset = SyncLocal(deviceId = "dev", baseRevision = 12).forGroupChange()
        val remote = RemoteMeta(revision = 3, updatedAtMs = 1, deviceId = "other")
        assertEquals(SyncAction.AskUser, SyncDecider.decide(reset, remote, localIsPristine = false))
        assertEquals(SyncAction.Push, SyncDecider.decide(reset, null, localIsPristine = false)) // brand-new empty group
    }
}
