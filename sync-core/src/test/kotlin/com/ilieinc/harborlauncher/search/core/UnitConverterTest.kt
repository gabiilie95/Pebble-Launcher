package com.ilieinc.harborlauncher.search.core

import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class UnitConverterTest {
    private fun conv(q: String) = UnitConverter.convert(q, Locale.US)

    @Test
    fun explicitTarget() {
        assertEquals("3.1069 mi", conv("5 km to mi")?.output)
        assertEquals("2.2046 lb", conv("1 kg in pounds")?.output)
        assertEquals("37.7778 °C", conv("100 f to c")?.output)
        assertEquals("212 °F", conv("100 celsius to fahrenheit")?.output)
        assertEquals("1000 MB", conv("1 gb to mb")?.output)
    }

    @Test
    fun defaultTarget() {
        assertEquals("16.0934 km", conv("10 miles")?.output)
        assertEquals("21.1111 °C", conv("70°f")?.output)
        assertEquals("10 mi", conv("16.09344 km")?.output)
        assertEquals("473.1765 ml", conv("2 cups")?.output)
    }

    @Test
    fun inputIsEchoed() {
        assertEquals("5 km", conv("5 kilometers to miles")?.input)
    }

    @Test
    fun rejectsNonConversions() {
        assertNull(conv("weather"))
        assertNull(conv("5 + 3"))
        assertNull(conv("5 km to kg"))
        assertNull(conv("5 k"))
        assertNull(conv("2 pizzas"))
        assertNull(conv("km to mi"))
    }

    @Test
    fun commaDecimalInput() {
        assertEquals("1.6093 km", conv("1,0 mi")?.output)
    }

    @Test
    fun formatting() {
        assertEquals("0.001", UnitConverter.format(0.001))
        assertEquals("1.5", UnitConverter.format(1.5))
        assertEquals("1,5", UnitConverter.format(1.5, Locale.GERMANY))
    }
}
