package com.ilieinc.harborlauncher.sync.core

import com.ilieinc.harborlauncher.sync.core.SystemAppRoles.Component
import com.ilieinc.harborlauncher.sync.core.SystemAppRoles.Role
import com.ilieinc.harborlauncher.sync.core.SystemAppRoles.Row
import com.ilieinc.harborlauncher.sync.core.SystemAppRoles.Swap
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SystemAppRolesTest {

    private val pixelCamera = Component("com.google.android.GoogleCamera", "com.android.camera.CameraLauncher")
    private val samsungCamera = Component("com.sec.android.app.camera", "com.sec.android.app.camera.Camera")
    private val googleDialer = Component("com.google.android.dialer", "com.google.android.dialer.extensions.GoogleDialtactsActivity")
    private val samsungPhone = Component("com.samsung.android.dialer", "com.samsung.android.dialer.DialtactsActivity")
    private val oldPhone = Component("com.android.contacts", "com.android.dialer.DialtactsActivity")
    private val oldContacts = Component("com.android.contacts", "com.android.contacts.activities.PeopleActivity")
    private val maps = Component("com.google.android.apps.maps", "com.google.android.maps.MapsActivity")
    private val wallet = Component("com.google.android.apps.walletnfcrel", "com.google.commerce.tapandpay.MainActivity")
    private val samsungWallet = Component("com.samsung.android.spay", "com.samsung.android.spay.Main")

    @Test
    fun componentsRoundTrip() {
        assertEquals(pixelCamera, Component.unflatten(pixelCamera.flatten()))
        assertEquals(Component("a.b", "a.b.Main"), Component.unflatten("a.b/.Main"))
        assertNull(Component.unflatten("nope"))
        assertNull(Component.unflatten("a.b/"))
    }

    @Test
    fun rolesAreTaggedOnTheDeviceThatFillsThem() {
        val tags = SystemAppRoles.tag(
            layout = listOf(pixelCamera, googleDialer, maps),
            holders = mapOf(Role.CAMERA to pixelCamera, Role.PHONE to googleDialer, Role.MAPS to maps),
            saved = emptyMap(),
        )
        assertEquals(
            mapOf(pixelCamera.flatten() to Role.CAMERA, googleDialer.flatten() to Role.PHONE, maps.flatten() to Role.MAPS),
            tags,
        )
    }

    @Test
    fun aSharedPackageOnlyTagsItsExactEntries() {
        // Phone and Contacts are one app on some phones: each entry gets its own role, nothing is guessed.
        val tags = SystemAppRoles.tag(
            layout = listOf(oldPhone, oldContacts),
            holders = mapOf(Role.PHONE to oldPhone, Role.CONTACTS to Component(oldContacts.pkg, "other.Activity")),
            saved = emptyMap(),
        )
        assertEquals(mapOf(oldPhone.flatten() to Role.PHONE), tags)
    }

    @Test
    fun anotherEntryOfARolePackageIsTagged() {
        val cameraHere = Component(pixelCamera.pkg, "com.android.camera.Camera")
        val tags = SystemAppRoles.tag(listOf(pixelCamera), mapOf(Role.CAMERA to cameraHere), emptyMap())
        assertEquals(mapOf(pixelCamera.flatten() to Role.CAMERA), tags)
    }

    @Test
    fun savedTagsTravelOnOnlyWhileTheAppIsInTheLayout() {
        val saved = mapOf(pixelCamera.flatten() to Role.CAMERA, googleDialer.flatten() to Role.PHONE)
        // The Samsung phone exports: its own apps are tagged, the Pixel's tags are kept for what is left.
        val tags = SystemAppRoles.tag(
            layout = listOf(pixelCamera, samsungPhone),
            holders = mapOf(Role.CAMERA to samsungCamera, Role.PHONE to samsungPhone),
            saved = saved,
        )
        assertEquals(mapOf(samsungPhone.flatten() to Role.PHONE, pixelCamera.flatten() to Role.CAMERA), tags)
    }

    private val samsungHolders = mapOf(Role.CAMERA to samsungCamera, Role.PHONE to samsungPhone)
    private val samsungInstalled = setOf(samsungCamera.pkg, samsungPhone.pkg, maps.pkg, samsungWallet.pkg)

    private fun planOnSamsung(rows: List<Row>, tags: Map<String, Role> = emptyMap(), rules: Map<String, Component> = emptyMap()) =
        SystemAppRoles.plan(rows, tags, { it in samsungInstalled }, rules, { samsungHolders[it] })

    @Test
    fun missingRoleAppsBecomeThisPhonesApps() {
        val rows = listOf(Row(1, pixelCamera), Row(2, googleDialer), Row(3, maps))
        val tags = mapOf(pixelCamera.flatten() to Role.CAMERA, googleDialer.flatten() to Role.PHONE)
        assertEquals(
            listOf(Swap(1, samsungCamera, Role.CAMERA), Swap(2, samsungPhone, Role.PHONE)),
            planOnSamsung(rows, tags),
        )
    }

    @Test
    fun knownSystemAppsMatchWithoutTags() {
        assertEquals(listOf(Swap(1, samsungCamera, Role.CAMERA)), planOnSamsung(listOf(Row(1, pixelCamera))))
    }

    @Test
    fun otherMissingAppsStayPlaceholders() {
        assertEquals(emptyList(), planOnSamsung(listOf(Row(1, wallet))))
    }

    @Test
    fun theDevicesOwnChoiceWinsAndNeedsAnInstalledApp() {
        val rows = listOf(Row(1, wallet), Row(2, pixelCamera))
        val rules = mapOf(wallet.pkg to samsungWallet, pixelCamera.pkg to maps)
        assertEquals(listOf(Swap(1, samsungWallet, null), Swap(2, maps, null)), planOnSamsung(rows, rules = rules))
        val gone = mapOf(wallet.pkg to Component("not.installed", "X"))
        assertEquals(emptyList(), planOnSamsung(listOf(Row(1, wallet)), rules = gone))
    }

    @Test
    fun noRoleAppHereKeepsThePlaceholder() {
        val rows = listOf(Row(1, Component("com.google.android.calculator", "Calc")))
        assertEquals(emptyList(), planOnSamsung(rows))
    }

    @Test
    fun installedAppsAreNeverTouched() {
        val rows = listOf(Row(1, samsungCamera), Row(2, maps))
        assertEquals(emptyList(), planOnSamsung(rows, mapOf(samsungCamera.flatten() to Role.CAMERA)))
    }

    @Test
    fun roleKeysRoundTrip() {
        Role.entries.forEach { assertEquals(it, Role.fromKey(it.key)) }
        assertNull(Role.fromKey("weather"))
    }
}
