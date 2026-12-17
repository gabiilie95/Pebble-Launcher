package com.ilieinc.harborlauncher.tv.ui

import android.graphics.Bitmap
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.scale
import androidx.tv.material3.ColorScheme
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.darkColorScheme
import androidx.tv.material3.lightColorScheme
import com.ilieinc.harborlauncher.tv.core.AccentColor
import com.ilieinc.harborlauncher.tv.core.TvSettings
import com.ilieinc.harborlauncher.tv.core.TvTheme

/** Harbor's teal, the accent when nothing else is chosen. */
val HarborTeal = Color(0xFF1597A0)
val HarborDeep = Color(0xFF0B3D5C)

/** Accent colours offered in settings, besides the default and "from wallpaper". */
val AccentPresets = listOf(0xFF1597A0, 0xFF4285F4, 0xFF7C4DFF, 0xFFE91E63, 0xFFFF7043, 0xFFFBC02D, 0xFF43A047)

/** Resolves the accent setting (phone format) to a colour. */
fun resolveAccent(accent: String, wallpaper: Bitmap?): Color {
    AccentColor.argb(accent)?.let { return Color(it.toInt()) }
    return when (accent) {
        "wallpaper_primary", "system_accent" -> wallpaper?.let(::dominantColor) ?: HarborTeal
        else -> HarborTeal
    }
}

/** A lively colour from the wallpaper: the average of its most saturated part, brightened enough to read on dark. */
private fun dominantColor(bitmap: Bitmap): Color {
    val small = bitmap.scale(24, 24)
    val hsl = FloatArray(3)
    var best: FloatArray? = null
    var bestScore = -1f
    for (y in 0 until small.height) {
        for (x in 0 until small.width) {
            ColorUtils.colorToHSL(small.getPixel(x, y), hsl)
            val score = hsl[1] * (1f - kotlin.math.abs(hsl[2] - 0.5f) * 2f)
            if (score > bestScore) {
                bestScore = score
                best = hsl.copyOf()
            }
        }
    }
    val chosen = best ?: return HarborTeal
    if (chosen[1] < 0.15f) return HarborTeal
    chosen[2] = chosen[2].coerceIn(0.45f, 0.65f)
    return Color(ColorUtils.HSLToColor(chosen))
}

@Composable
fun HarborTvTheme(settings: TvSettings, wallpaper: Bitmap?, content: @Composable () -> Unit) {
    val accent = remember(settings.accent, wallpaper) { resolveAccent(settings.accent, wallpaper) }
    val scheme: ColorScheme = remember(accent, settings.theme) {
        val onAccent = if (accent.luminance() > 0.5f) Color.Black else Color.White
        when (settings.theme) {
            TvTheme.DARK -> darkColorScheme(
                primary = accent,
                onPrimary = onAccent,
                secondary = accent,
                surface = Color(0xFF1B1F23),
                onSurface = Color(0xFFE6E9EC),
                surfaceVariant = Color(0xFF2A3035),
                onSurfaceVariant = Color(0xFFC0C7CD),
                background = Color(0xFF0E1215),
                border = accent,
            )

            TvTheme.LIGHT -> lightColorScheme(
                primary = accent,
                onPrimary = onAccent,
                secondary = accent,
                surface = Color(0xFFF4F6F8),
                onSurface = Color(0xFF15191C),
                surfaceVariant = Color(0xFFE1E6EA),
                onSurfaceVariant = Color(0xFF41484D),
                background = Color(0xFFE9EDF0),
                border = accent,
            )
        }
    }
    MaterialTheme(colorScheme = scheme, content = content)
}
