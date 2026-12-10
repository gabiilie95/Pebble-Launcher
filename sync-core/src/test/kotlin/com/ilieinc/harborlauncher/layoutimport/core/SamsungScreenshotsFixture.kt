package com.ilieinc.harborlauncher.layoutimport.core

import kotlin.math.max
import kotlin.math.min

/**
 * Samsung One UI screenshots from a Galaxy Z Fold: a home page with a weather widget, the Google
 * search bar above the dock, and a "Google" folder; and that folder opened, which One UI draws as
 * a panel under a large title, over a blurred home screen with no labels showing.
 *
 * [cover] is OCR of real cover screen screenshots (1248×1972), read with Tesseract like
 * [RecordingFixture] (the weather widget's city was replaced). [inner] is the same two screens as
 * the unfolded inner screen shows them (2176×1632), laid out from measurements of a screenshot of
 * Harbor's review screen: the home grid has 8 columns there, with the apps in the first four.
 */
object SamsungScreenshotsFixture {
    const val COVER_WIDTH = 1248
    const val COVER_HEIGHT = 1972
    const val INNER_WIDTH = 2176
    const val INNER_HEIGHT = 1632

    val homeApps = listOf("Store", "Gaming Hub", "Play Store", "Google")
    val folderApps = listOf("Google", "Gmail", "Maps", "YouTube", "Meet", "Photos", "Notebook")

    /** Home page, then the opened folder. */
    val cover: List<List<OcrLine>> by lazy {
        val text = javaClass.getResource("/layoutimport/samsung-cover-ocr.tsv")!!.readText()
        val frames = text.lines().filter { it.isNotBlank() }.map { it.split('\t') }
            .groupBy({ it[0] }) { c -> TextLine(c[1], Box(c[2].toFloat(), c[3].toFloat(), c[4].toFloat(), c[5].toFloat()), c[6].toFloat()) }
        listOf(joinLines(frames.getValue("home")), joinLines(frames.getValue("folder")))
    }

    /** Home page, then the opened folder. */
    val inner: List<List<OcrLine>> by lazy {
        val labelH = 26f
        fun label(text: String, x: Float, y: Float) = line(text, x - text.length * 7f, y - labelH / 2, labelH, 14f, 250f)
        val status = line("9:29", 40f, 30f, 30f, brightness = 250f)
        val home = listOf(
            status,
            line("45°", 190f, 360f, 50f, brightness = 252f),
            line("Set to current location", 189f, 430f, 26f, 14f, 251f),
            line("Springfield", 189f, 470f, 26f, 14f, 211f),
            line("Thu", 578f, 290f, 26f, brightness = 203f),
            line("54° 42°", 900f, 290f, 26f, brightness = 252f),
            line("Fri", 578f, 365f, 26f, brightness = 205f),
            line("53° 35°", 900f, 365f, 26f, brightness = 252f),
            line("Sat", 578f, 440f, 26f, brightness = 208f),
            line("52° 36°", 900f, 440f, 26f, brightness = 252f),
            line("Sun", 578f, 515f, 26f, brightness = 210f),
            line("58° 48°", 900f, 515f, 26f, brightness = 252f),
        ) + listOf(230f, 477f, 723f, 963f).zip(homeApps).map { (x, name) -> label(name, x, 1224f) }
        val folder = listOf(status, line("Google", 1088f - 75f, 168f, 50f, 25f, 250f)) +
            folderApps.mapIndexed { i, name -> label(name, 791f + (i % 3) * 294f, 639f + (i / 3) * 203f) }
        listOf(home, folder)
    }

    /** A line laid out word by word from its left edge. */
    private fun line(text: String, left: Float, top: Float, height: Float, charW: Float = height * 0.53f, brightness: Float? = null): OcrLine {
        var x = left
        val words = text.split(' ').map { w ->
            val box = Box(x, top, x + w.length * charW, top + height)
            x = box.right + charW * 0.6f
            TextLine(w, box, brightness)
        }
        return OcrLine(text, Box(left, top, words.last().box.right, top + height), words)
    }

    private fun joinLines(words: List<TextLine>): List<OcrLine> {
        val lines = mutableListOf<MutableList<TextLine>>()
        for (w in words.sortedBy { it.box.left }) {
            val line = lines.firstOrNull { l ->
                val last = l.last().box
                val overlap = min(last.bottom, w.box.bottom) - max(last.top, w.box.top)
                overlap > 0.5f * min(last.height, w.box.height) && w.box.left - last.right < 1.2f * max(last.height, w.box.height)
            }
            if (line != null) line += w else lines += mutableListOf(w)
        }
        return lines.map { l ->
            val box = Box(l.minOf { it.box.left }, l.minOf { it.box.top }, l.maxOf { it.box.right }, l.maxOf { it.box.bottom })
            OcrLine(l.joinToString(" ") { it.text }, box, l)
        }
    }
}
