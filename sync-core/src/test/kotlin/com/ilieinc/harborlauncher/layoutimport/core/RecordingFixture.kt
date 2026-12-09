package com.ilieinc.harborlauncher.layoutimport.core

import kotlin.math.max
import kotlin.math.min

/**
 * OCR of the frames a real screen recording (860×1918, Pixel Launcher) yields: home pages, opened
 * folders (named, unnamed and big ones paged sideways). Words were read with Tesseract on the
 * frames, which is noisier than ML Kit: it misreads icon art as text and splits lines. Words are
 * joined into lines here the way ML Kit groups them. Each word carries its brightness (the 95th
 * percentile of luma in its box), as the analyzer measures it. Contact names on a widget were
 * replaced.
 */
object RecordingFixture {
    const val WIDTH = 860
    const val HEIGHT = 1918

    /** Frame time in seconds to the frame's OCR lines, in time order. */
    val frames: List<Pair<String, List<OcrLine>>> by lazy {
        val text = javaClass.getResource("/layoutimport/recording-ocr.tsv")!!.readText()
        text.lines().filter { it.isNotBlank() }.map { it.split('\t') }
            .groupBy({ it[0] }) { c -> TextLine(c[1], Box(c[2].toFloat(), c[3].toFloat(), c[4].toFloat(), c[5].toFloat()), c[6].toFloat()) }
            .map { (time, words) -> time to joinLines(words) }
            .sortedBy { it.first.toFloat() }
    }

    fun frame(time: String): List<OcrLine> = frames.first { it.first == time }.second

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
