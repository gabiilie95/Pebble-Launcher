package com.ilieinc.harborlauncher.layoutimport

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.util.Log
import com.ilieinc.harborlauncher.layoutimport.core.FrameSelector

/** A still image to analyse: a screenshot, or a frame picked from a screen recording. */
class SourceImage(val bitmap: Bitmap, val sourceIndex: Int, val frameTimeMs: Long?)

/**
 * Turns the picked media into still images. Screenshots are used as they are. Screen recordings are
 * sampled a few times a second, and [FrameSelector] keeps one frame for each moment the screen held
 * still (each home screen page, each opened folder). Everything stays on the device.
 */
object MediaFrames {
    private const val TAG = "MediaFrames"
    private const val SAMPLE_STEP_MS = 250L
    private const val MAX_SAMPLES = 240
    private const val MAX_VIDEO_MS = 3 * 60_000L
    private const val THUMB_W = 36
    private const val THUMB_H = 80

    fun load(context: Context, uris: List<Uri>): List<SourceImage> = uris.flatMapIndexed { index, uri ->
        val type = context.contentResolver.getType(uri).orEmpty()
        try {
            if (type.startsWith("video/")) videoFrames(context, uri, index) else listOfNotNull(image(context, uri, index))
        } catch (t: Throwable) {
            Log.w(TAG, "cannot read $uri", t)
            emptyList()
        }
    }

    private fun image(context: Context, uri: Uri, index: Int): SourceImage? {
        val bitmap = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, _, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
        } else {
            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) }
        } ?: return null
        return SourceImage(bitmap.toArgb(), index, null)
    }

    private fun videoFrames(context: Context, uri: Uri, index: Int): List<SourceImage> {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(context, uri)
            val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull()?.coerceAtMost(MAX_VIDEO_MS) ?: return emptyList()
            val step = maxOf(SAMPLE_STEP_MS, durationMs / MAX_SAMPLES)
            val samples = (0..durationMs step step).mapNotNull { t ->
                val frame = retriever.getFrameAtTime(t * 1000, MediaMetadataRetriever.OPTION_CLOSEST) ?: return@mapNotNull null
                val luma = frame.thumbnailLuma()
                frame.recycle()
                FrameSelector.Frame(t, luma, THUMB_W)
            }
            return FrameSelector.select(samples).mapNotNull { picked ->
                retriever.getFrameAtTime(picked.timeMs * 1000, MediaMetadataRetriever.OPTION_CLOSEST)
                    ?.let { SourceImage(it.toArgb(), index, picked.timeMs) }
            }
        } finally {
            retriever.release()
        }
    }

    private fun Bitmap.toArgb(): Bitmap = if (config == Bitmap.Config.ARGB_8888) this else copy(Bitmap.Config.ARGB_8888, false)

    /** A small grayscale copy for telling frames apart; big enough to see a page change. */
    private fun Bitmap.thumbnailLuma(): IntArray {
        val small = Bitmap.createScaledBitmap(this, THUMB_W, THUMB_H, true)
        val pixels = IntArray(THUMB_W * THUMB_H)
        small.getPixels(pixels, 0, THUMB_W, 0, 0, THUMB_W, THUMB_H)
        if (small !== this) small.recycle()
        return IntArray(pixels.size) { i ->
            val p = pixels[i]
            ((p shr 16 and 0xFF) * 299 + (p shr 8 and 0xFF) * 587 + (p and 0xFF) * 114) / 1000
        }
    }
}
