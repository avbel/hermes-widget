package com.hermes.widget.render

import android.content.Context
import android.content.res.Configuration
import android.graphics.Color as AndroidColor
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import com.hermes.widget.core.model.FontWeightToken
import com.hermes.widget.core.model.TextStyleToken

data class WidgetPalette(
    val primary: Int,
    val secondary: Int,
    val tertiary: Int,
    val accent: Int,
    val surface: Int,
    val containerSurface: Int,
    val isDark: Boolean,
) {
    fun resolveColorInt(token: String?, accentFallback: String? = null): Int {
        if (token == null) {
            return if (accentFallback != null) resolveColorInt(accentFallback, null) else primary
        }
        return when (token) {
            "primary" -> primary
            "secondary" -> secondary
            "tertiary" -> tertiary
            "accent" -> if (accentFallback != null) resolveColorInt(accentFallback, null) else accent
            "surface" -> surface
            "positive", "green" -> if (isDark) 0xFF30D158.toInt() else 0xFF248A3D.toInt()
            "warning", "orange" -> if (isDark) 0xFFFF9F0A.toInt() else 0xFFC93400.toInt()
            "danger", "red" -> if (isDark) 0xFFFF453A.toInt() else 0xFFD70015.toInt()
            "blue" -> if (isDark) 0xFF0A84FF.toInt() else 0xFF007AFF.toInt()
            "purple" -> if (isDark) 0xFFBF5AF2.toInt() else 0xFFAF52DE.toInt()
            "pink" -> if (isDark) 0xFFFF375F.toInt() else 0xFFFF2D55.toInt()
            "yellow" -> if (isDark) 0xFFFFD60A.toInt() else 0xFFB25000.toInt()
            "teal" -> if (isDark) 0xFF40C8E0.toInt() else 0xFF00838F.toInt()
            "cyan" -> if (isDark) 0xFF64D2FF.toInt() else 0xFF007A99.toInt()
            "indigo" -> if (isDark) 0xFF5E5CE6.toInt() else 0xFF5856D6.toInt()
            "mint" -> if (isDark) 0xFF63E6E2.toInt() else 0xFF00897B.toInt()
            else -> parseHexColorInt(token) ?: primary
        }
    }

    fun resolveColor(token: String?, accentFallback: String? = null): Color =
        Color(resolveColorInt(token, accentFallback))

    companion object {
        fun fromContext(context: Context): WidgetPalette {
            val isDark = (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES
            val scheme: ColorScheme = if (isDark) {
                dynamicDarkColorScheme(context)
            } else {
                dynamicLightColorScheme(context)
            }
            return fromColorScheme(scheme, isDark)
        }

        fun fromColorScheme(scheme: ColorScheme, isDark: Boolean): WidgetPalette {
            val onSurface = scheme.onSurface.toArgb()
            val onSurfaceVariant = scheme.onSurfaceVariant.toArgb()
            return WidgetPalette(
                primary = onSurface,
                secondary = onSurfaceVariant,
                tertiary = withAlpha(onSurfaceVariant, 0.62f),
                accent = scheme.primary.toArgb(),
                surface = withAlpha(onSurface, 0.12f),
                containerSurface = scheme.surfaceContainerHigh.toArgb(),
                isDark = isDark,
            )
        }

        fun withAlpha(color: Int, alphaFraction: Float): Int {
            val a = (AndroidColor.alpha(color) * alphaFraction.coerceIn(0f, 1f)).toInt().coerceIn(0, 255)
            return AndroidColor.argb(a, AndroidColor.red(color), AndroidColor.green(color), AndroidColor.blue(color))
        }

        fun parseHexColorInt(hex: String): Int? {
            if (!hex.startsWith("#")) return null
            val raw = hex.substring(1)
            return when (raw.length) {
                6 -> {
                    val value = raw.toLongOrNull(16) ?: return null
                    val r = ((value shr 16) and 0xFF).toInt()
                    val g = ((value shr 8) and 0xFF).toInt()
                    val b = (value and 0xFF).toInt()
                    AndroidColor.argb(255, r, g, b)
                }
                8 -> {
                    // Schema uses #RRGGBBAA (matching CSS/Swift SemanticStyle)
                    val value = raw.toLongOrNull(16) ?: return null
                    val r = ((value shr 24) and 0xFF).toInt()
                    val g = ((value shr 16) and 0xFF).toInt()
                    val b = ((value shr 8) and 0xFF).toInt()
                    val a = (value and 0xFF).toInt()
                    AndroidColor.argb(a, r, g, b)
                }
                else -> null
            }
        }
    }
}

object SemanticTypography {
    fun spFor(style: TextStyleToken?): Float = when (style ?: TextStyleToken.BODY) {
        TextStyleToken.LARGE_TITLE -> 28f
        TextStyleToken.TITLE -> 22f
        TextStyleToken.TITLE2 -> 19f
        TextStyleToken.HEADLINE -> 15f
        TextStyleToken.SUBHEADLINE -> 14f
        TextStyleToken.BODY -> 14f
        TextStyleToken.CALLOUT -> 13f
        TextStyleToken.FOOTNOTE -> 12f
        TextStyleToken.CAPTION -> 11f
        TextStyleToken.CAPTION2 -> 10f
    }

    fun isBoldByDefault(style: TextStyleToken?): Boolean =
        style == TextStyleToken.HEADLINE || style == TextStyleToken.LARGE_TITLE || style == TextStyleToken.TITLE

    fun typefaceWeight(weight: FontWeightToken?, style: TextStyleToken? = null): Int =
        when (weight) {
            FontWeightToken.HEAVY -> 800
            FontWeightToken.BOLD -> 700
            FontWeightToken.SEMIBOLD -> 600
            FontWeightToken.MEDIUM -> 500
            FontWeightToken.REGULAR -> 400
            null -> if (isBoldByDefault(style)) 600 else 400
        }
}
