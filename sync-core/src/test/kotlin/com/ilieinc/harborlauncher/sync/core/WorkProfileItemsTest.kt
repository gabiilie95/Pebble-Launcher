package com.ilieinc.harborlauncher.sync.core

import com.ilieinc.harborlauncher.sync.core.WorkProfileItems.Marker
import com.ilieinc.harborlauncher.sync.core.WorkProfileItems.Row
import kotlin.test.Test
import kotlin.test.assertEquals

class WorkProfileItemsTest {

    private val teams = "com.microsoft.teams"
    private val maps = "com.google.android.apps.maps"

    @Test
    fun workRowsFromThePhoneWithAWorkProfileBecomeMarkers() {
        // Main profile serial 0, work profile serial 10 on the phone that wrote the layout.
        val rows = listOf(Row(1, maps, 0), Row(2, teams, 10), Row(3, null, 0))
        assertEquals(listOf(Marker(2, teams)), WorkProfileItems.collect(rows, 0, emptyList()))
        assertEquals(listOf(2L), WorkProfileItems.rowsToMove(rows, 0))
    }

    @Test
    fun markersCarriedByALayoutFromAPhoneWithoutAWorkProfileAreKept() {
        // The other phone moved Teams to its main profile and kept the marker.
        val rows = listOf(Row(1, maps, 5), Row(2, teams, 5))
        assertEquals(listOf(Marker(2, teams)), WorkProfileItems.collect(rows, 5, listOf(Marker(2, teams))))
        assertEquals(emptyList(), WorkProfileItems.rowsToMove(rows, 5))
    }

    @Test
    fun staleMarkersAreDropped() {
        // Teams was removed there, and id 2 now holds another app; id 9 is gone.
        val rows = listOf(Row(2, maps, 0))
        val saved = listOf(Marker(2, teams), Marker(9, teams))
        assertEquals(emptyList(), WorkProfileItems.collect(rows, 0, saved))
    }

    @Test
    fun aRowIsMarkedOnce() {
        val rows = listOf(Row(2, teams, 10))
        assertEquals(listOf(Marker(2, teams)), WorkProfileItems.collect(rows, 0, listOf(Marker(2, teams))))
    }

    @Test
    fun onlyMarkersWhoseRowSurvivedTheRestoreRemain() {
        val markers = listOf(Marker(2, teams), Marker(4, teams))
        val rows = listOf(Row(2, teams, 0), Row(3, maps, 0))
        assertEquals(listOf(Marker(2, teams)), WorkProfileItems.stillPresent(markers, rows))
    }
}
