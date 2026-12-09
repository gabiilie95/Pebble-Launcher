package com.ilieinc.harborlauncher.layoutimport.core

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

class WidgetRegionsTest {
    private val geometry = GridGeometry(
        width = 1280, height = 2856, columns = 4, columnPitch = 302f, rowPitch = 329f, firstRowLabelY = 490f, labelHeight = 40f,
    )
    private val cells = WidgetRegions.Cells(geometry, 6)
    private val scale = 0.25f

    /** A busy wallpaper: smooth colour waves with noise, and no long straight lines. */
    private fun wallpaper(): IntArray {
        val w = 320
        val h = 714
        val random = Random(7)
        return IntArray(w * h) { i ->
            val x = i % w
            val y = i / w
            val n = random.nextInt(-10, 10)
            fun wave(a: Double, b: Double, c: Double) = (128 + 90 * kotlin.math.sin(x * a + y * b + c) + n).toInt().coerceIn(0, 255)
            (wave(0.05, 0.03, 0.0) shl 16) or (wave(0.02, 0.07, 1.0) shl 8) or wave(0.06, -0.04, 2.0)
        }
    }

    private fun IntArray.fillRect(box: Box, inset: Float, color: Int) {
        val l = ((box.left + inset) * scale).toInt()
        val t = ((box.top + inset) * scale).toInt()
        val r = ((box.right - inset) * scale).toInt()
        val b = ((box.bottom - inset) * scale).toInt()
        for (y in t until b) for (x in l until r) this[y * 320 + x] = color
    }

    private fun IntArray.fillCircle(cx: Float, cy: Float, radius: Float, color: Int) {
        for (y in 0 until 714) for (x in 0 until 320) {
            val dx = x - cx * scale
            val dy = y - cy * scale
            if (dx * dx + dy * dy <= radius * radius * scale * scale) this[y * 320 + x] = color
        }
    }

    private fun rect(c0: Int, r0: Int, c1: Int, r1: Int) = cells.box(WidgetRegions.CellRect(c0, r0, c1, r1))

    private fun line(text: String, box: Box) = TextLine(text, box)

    @Test
    fun `two widgets side by side and a row widget below are told apart, apps are left alone`() {
        val pixels = wallpaper()
        pixels.fillRect(rect(0, 0, 1, 1), 24f, 0x102010)
        pixels.fillRect(rect(2, 0, 3, 1), 24f, 0x30283A)
        pixels.fillRect(rect(0, 2, 3, 2), 30f, 0x202020)
        val apps = mutableSetOf<Cell>()
        for (row in 3..5) for (col in 0..3) {
            apps += Cell(col, row)
            pixels.fillCircle(geometry.columnCenterX(col), geometry.labelCenterY(row) - 140f, 90f, 0xE0E0E0)
        }
        val text = listOf(
            line("Cryptocurrencies", Box(90f, 470f, 520f, 520f)),
            line("Connect", Box(850f, 650f, 1050f, 700f)),
            line("Ana", Box(170f, 1110f, 260f, 1145f)),
            line("Ben", Box(450f, 1110f, 540f, 1145f)),
        )
        val found = WidgetRegions.find(Raster(320, 714, pixels, scale), geometry, 6, apps, text)
        assertEquals(
            listOf(Triple(Cell(0, 0), 2, 2), Triple(Cell(2, 0), 2, 2), Triple(Cell(0, 2), 4, 1)),
            found.map { Triple(it.cell, it.spanX, it.spanY) },
        )
        assertEquals(listOf("Connect"), found[1].text)
    }

    @Test
    fun `At a Glance on the top row is not a widget, and empty cells stay empty`() {
        val pixels = wallpaper()
        val text = listOf(line("Sat, Nov 28", Box(90f, 320f, 400f, 370f)), line("Today 62°F", Box(90f, 400f, 400f, 440f)))
        val found = WidgetRegions.find(Raster(320, 714, pixels, scale), geometry, 6, emptySet(), text)
        assertEquals(emptyList(), found)
    }
}
