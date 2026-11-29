package com.ilieinc.harborlauncher.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import com.ilieinc.harborlauncher.font.SystemFontFamilies

/**
 * [Harbor] Settings typography that follows the system font instead of the bundled Google Sans Flex.
 *
 * Each Material role first tries the platform's `variable-<role>` family (Google Sans Flex on Pixels
 * running Android 16), then the older `google-sans*` families, and otherwise uses the device's
 * default UI font with the role's normal weight.
 */
internal object SystemTypography {

    private enum class Kind(
        val prefix: String,
        val fallback: String,
        val emphasizedFallback: String,
    ) {
        DISPLAY("display", "google-sans", "google-sans-medium"),
        HEADLINE("headline", "google-sans", "google-sans-medium"),
        TITLE("title", "google-sans-medium", "google-sans-medium"),
        BODY("body", "google-sans-text", "google-sans-text-medium"),
        LABEL("label", "google-sans-text-medium", "google-sans-text-medium"),
    }

    private fun family(kind: Kind, size: String, emphasized: Boolean): FontFamily {
        val variable = "variable-${kind.prefix}-$size" + if (emphasized) "-emphasized" else ""
        val fallback = if (emphasized) kind.emphasizedFallback else kind.fallback
        val typeface = SystemFontFamilies.firstInstalled(variable, fallback) ?: return FontFamily.Default
        return FontFamily(typeface)
    }

    private fun TextStyle.system(kind: Kind, size: String, emphasized: Boolean = false) = copy(fontFamily = family(kind, size, emphasized))

    fun create(base: Typography = Typography()): Typography = Typography(
        displayLarge = base.displayLarge.system(Kind.DISPLAY, "large"),
        displayMedium = base.displayMedium.system(Kind.DISPLAY, "medium"),
        displaySmall = base.displaySmall.system(Kind.DISPLAY, "small"),
        headlineLarge = base.headlineLarge.system(Kind.HEADLINE, "large"),
        headlineMedium = base.headlineMedium.system(Kind.HEADLINE, "medium"),
        headlineSmall = base.headlineSmall.system(Kind.HEADLINE, "small"),
        titleLarge = base.titleLarge.system(Kind.TITLE, "large"),
        titleMedium = base.titleMedium.system(Kind.TITLE, "medium"),
        titleSmall = base.titleSmall.system(Kind.TITLE, "small"),
        bodyLarge = base.bodyLarge.system(Kind.BODY, "large"),
        bodyMedium = base.bodyMedium.system(Kind.BODY, "medium"),
        bodySmall = base.bodySmall.system(Kind.BODY, "small"),
        labelLarge = base.labelLarge.system(Kind.LABEL, "large"),
        labelMedium = base.labelMedium.system(Kind.LABEL, "medium"),
        labelSmall = base.labelSmall.system(Kind.LABEL, "small"),
        displayLargeEmphasized = base.displayLargeEmphasized.system(Kind.DISPLAY, "large", true),
        displayMediumEmphasized = base.displayMediumEmphasized.system(Kind.DISPLAY, "medium", true),
        displaySmallEmphasized = base.displaySmallEmphasized.system(Kind.DISPLAY, "small", true),
        headlineLargeEmphasized = base.headlineLargeEmphasized.system(Kind.HEADLINE, "large", true),
        headlineMediumEmphasized = base.headlineMediumEmphasized.system(Kind.HEADLINE, "medium", true),
        headlineSmallEmphasized = base.headlineSmallEmphasized.system(Kind.HEADLINE, "small", true),
        titleLargeEmphasized = base.titleLargeEmphasized.system(Kind.TITLE, "large", true),
        titleMediumEmphasized = base.titleMediumEmphasized.system(Kind.TITLE, "medium", true),
        titleSmallEmphasized = base.titleSmallEmphasized.system(Kind.TITLE, "small", true),
        bodyLargeEmphasized = base.bodyLargeEmphasized.system(Kind.BODY, "large", true),
        bodyMediumEmphasized = base.bodyMediumEmphasized.system(Kind.BODY, "medium", true),
        bodySmallEmphasized = base.bodySmallEmphasized.system(Kind.BODY, "small", true),
        labelLargeEmphasized = base.labelLargeEmphasized.system(Kind.LABEL, "large", true),
        labelMediumEmphasized = base.labelMediumEmphasized.system(Kind.LABEL, "medium", true),
        labelSmallEmphasized = base.labelSmallEmphasized.system(Kind.LABEL, "small", true),
    )
}
