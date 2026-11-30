package com.ilieinc.harborlauncher.sync.core

import com.ilieinc.harborlauncher.sync.core.WidgetReuse.Widget
import kotlin.test.Test
import kotlin.test.assertEquals

class WidgetReuseTest {

    private val clock = "com.google.android.deskclock/com.android.alarmclock.DigitalAppWidgetProvider"
    private val weather = "com.google.android.apps.weather/.widget.WeatherWidgetProvider"
    private val desktop = -100

    private fun w(key: Long, id: Int, provider: String, screen: Int = 0, x: Int = 0, y: Int = 0, profile: Long = 0, container: Int = desktop) =
        Widget(key, id, provider, profile, container, screen, x, y)

    @Test
    fun layoutFromOtherDeviceReusesThisDevicesWidgets() {
        // The other phone's ids (40, 41) are not bound here; this phone has its own clock and weather.
        val layout = listOf(w(1, 40, clock), w(2, 41, weather, y = 2))
        val local = listOf(w(10, 7, weather, y = 2), w(11, 8, clock))
        assertEquals(mapOf(1L to 8, 2L to 7), WidgetReuse.match(layout, local))
    }

    @Test
    fun sameIdWinsOverPosition() {
        val layout = listOf(w(1, 8, clock, screen = 1))
        val local = listOf(w(10, 7, clock, screen = 1), w(11, 8, clock, screen = 0))
        assertEquals(mapOf(1L to 8), WidgetReuse.match(layout, local))
    }

    @Test
    fun twoOfTheSameKindKeepTheirOwnPages() {
        val layout = listOf(w(1, 40, clock, screen = 2), w(2, 41, clock, screen = 0))
        val local = listOf(w(10, 7, clock, screen = 0), w(11, 8, clock, screen = 2))
        assertEquals(mapOf(1L to 8, 2L to 7), WidgetReuse.match(layout, local))
    }

    @Test
    fun eachLocalWidgetIsUsedOnce() {
        val layout = listOf(w(1, 40, clock), w(2, 41, clock, screen = 1))
        val local = listOf(w(10, 7, clock))
        assertEquals(mapOf(1L to 7), WidgetReuse.match(layout, local))
    }

    @Test
    fun noMatchAcrossProvidersOrProfiles() {
        val layout = listOf(w(1, 40, clock), w(2, 41, weather, profile = 10))
        val local = listOf(w(10, 7, weather), w(11, 8, clock, profile = 10))
        assertEquals(emptyMap(), WidgetReuse.match(layout, local))
    }
}
