package com.ilieinc.harborlauncher.font

import android.content.Context
import android.graphics.Typeface
import androidx.annotation.Keep
import androidx.compose.ui.text.font.FontFamily
import com.android.launcher3.R
import org.json.JSONObject

/**
 * [Harbor] "System default" font choice, the default for every launcher font slot.
 *
 * When this is selected, [FontManager] leaves text views alone, so each view keeps the font the
 * platform resolves for it: Google Sans (`google-sans*` / `variable-*` families) on Pixels, and
 * the device's own UI font everywhere else. This matches how Pixel Launcher picks its fonts.
 */
class SystemDefaultFont(context: Context) : FontCache.TypefaceFont(Typeface.DEFAULT) {

    override val fullDisplayName: String = context.getString(R.string.harbor_font_system_default)
    override val displayName get() = fullDisplayName
    override val composeFontFamily: FontFamily = FontFamily.Default

    override fun equals(other: Any?) = other is SystemDefaultFont

    override fun hashCode() = "SystemDefaultFont".hashCode()

    companion object {
        @Keep
        @JvmStatic
        fun fromJson(context: Context, obj: JSONObject): FontCache.Font = SystemDefaultFont(context)
    }
}
