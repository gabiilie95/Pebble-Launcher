package com.ilieinc.harborlauncher.layoutimport.core

import java.io.File
import javax.imageio.ImageIO
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test

/**
 * Runs widget detection on the real screenshots behind [PixelScreenshotsFixture], when they are on
 * disk (HARBOR_IMPORT_SAMPLES=dir with page0.png..page3.png). They are personal, so not committed.
 */
class WidgetRegionsSamplesTest {
    @Test
    fun printsWidgetsOnRealScreenshots() {
        val dir = System.getenv("HARBOR_IMPORT_SAMPLES")?.let(::File)
        assumeTrue(dir != null && File(dir, "page0.png").exists())
        val fixture = PixelScreenshotsFixture
        val read = FrameReader.read(fixture.WIDTH, fixture.HEIGHT, fixture.pages)
        read.forEachIndexed { i, content ->
            val home = content as FrameContent.Home
            val apps = home.grid.labels.filter { !it.wide && it.text in fixture.expected[i] }.map { it.cell }.toSet()
            val labelBoxes = home.grid.labels.filter { it.cell in apps }.map { it.labelBox }.toSet()
            val text = fixture.pages[i].flatMap { GridDetector.splitAtGaps(it.words) }
                .filter { it.box.centerY > fixture.HEIGHT * 0.05f }
                .filterNot { line -> labelBoxes.any { it.left <= line.box.centerX && line.box.centerX <= it.right && it.top <= line.box.centerY && line.box.centerY <= it.bottom } }
            val raster = SampleRaster.load(File(dir, "page$i.png"))
            val found = WidgetRegions.find(raster, home.grid.geometry, 6, apps, text)
            println("page $i: " + found.joinToString { "${it.cell} ${it.spanX}x${it.spanY} ${it.text}" })
        }
        // A frame of the screen recording showing page 0.
        val video = File(dir, "video0.png")
        if (video.exists()) {
            val home = FrameReader.read(fixture.VIDEO_WIDTH, fixture.VIDEO_HEIGHT, fixture.videoHome)[0] as FrameContent.Home
            val apps = home.grid.labels.filter { !it.wide && it.text in fixture.expected[0] }.map { it.cell }.toSet()
            val labelBoxes = home.grid.labels.filter { it.cell in apps }.map { it.labelBox }.toSet()
            val text = fixture.videoHome[0].flatMap { GridDetector.splitAtGaps(it.words) }
                .filter { it.box.centerY > fixture.VIDEO_HEIGHT * 0.05f }
                .filterNot { line -> labelBoxes.any { it.left <= line.box.centerX && line.box.centerX <= it.right && it.top <= line.box.centerY && line.box.centerY <= it.bottom } }
            val found = WidgetRegions.find(SampleRaster.load(video), home.grid.geometry, 6, apps, text)
            println("video page 0: " + found.joinToString { "${it.cell} ${it.spanX}x${it.spanY} ${it.text}" })
        }
    }
}

object SampleRaster {
    fun load(file: File, width: Int = 320): Raster {
        val image = ImageIO.read(file)
        val height = image.height * width / image.width
        val scaled = java.awt.image.BufferedImage(width, height, java.awt.image.BufferedImage.TYPE_INT_RGB)
        val g = scaled.createGraphics()
        g.setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION, java.awt.RenderingHints.VALUE_INTERPOLATION_BILINEAR)
        g.setRenderingHint(java.awt.RenderingHints.KEY_RENDERING, java.awt.RenderingHints.VALUE_RENDER_QUALITY)
        g.drawImage(image.getScaledInstance(width, height, java.awt.Image.SCALE_AREA_AVERAGING), 0, 0, null)
        g.dispose()
        val pixels = IntArray(width * height)
        scaled.getRGB(0, 0, width, height, pixels, 0, width)
        return Raster(width, height, pixels.map { it and 0xFFFFFF }.toIntArray(), width.toFloat() / image.width)
    }
}
