package com.ilieinc.harborlauncher.sync.core

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WidgetBindingsTest {

    private val clock = "com.google.android.deskclock/com.android.alarmclock.DigitalAppWidgetProvider"
    private val weather = "com.google.android.apps.weather/.widget.WeatherWidgetProvider"

    @Test
    fun keepsWidgetStillBoundToSameProvider() {
        assertTrue(WidgetBindings.isStillBound(12, clock, hostIds = setOf(12, 13), boundProvider = clock))
    }

    @Test
    fun resetsWidgetNotBoundHere() {
        // A layout from another phone: its widget id is not one of this launcher's.
        assertFalse(WidgetBindings.isStillBound(40, clock, hostIds = setOf(12, 13), boundProvider = null))
        // Same number, but this launcher no longer holds it.
        assertFalse(WidgetBindings.isStillBound(12, clock, hostIds = emptySet(), boundProvider = clock))
    }

    @Test
    fun resetsWidgetBoundToDifferentProvider() {
        assertFalse(WidgetBindings.isStillBound(12, clock, hostIds = setOf(12), boundProvider = weather))
    }

    @Test
    fun resetsInvalidRows() {
        assertFalse(WidgetBindings.isStillBound(-1, clock, hostIds = setOf(-1), boundProvider = clock))
        assertFalse(WidgetBindings.isStillBound(12, null, hostIds = setOf(12), boundProvider = clock))
    }
}
