package com.ritvyom.yashoraReelgenerator.engine.text

import android.content.Context
import androidx.annotation.Keep

@Keep
enum class TextType {
    TEXT,
    CAPTION,
    TITLE,
    SUBTITLE
}

@Keep
enum class TextAlignment {
    LEFT,
    CENTER,
    RIGHT
}

@Keep
enum class TextAnimationType {
    NONE,
    FADE,
    POP,
    SCALE_POP,
    SLIDE_UP,
    SLIDE_DOWN,
    SLIDE_LEFT,
    SLIDE_RIGHT,
    BOUNCE,
    TYPEWRITER,
    WORD_POP,
    WORD_FADE;

    companion object {
        fun fromString(name: String?): TextAnimationType {
            if (name.isNullOrBlank()) return NONE
            return try {
                valueOf(name.uppercase().trim().replace(" ", "_").replace("-", "_"))
            } catch (_: Exception) {
                NONE
            }
        }
    }
}

@Keep
data class TextStyleSpec(
    val fontName: String = "Classic",
    val fontSizeSp: Float = 24f,
    val textColorHex: String = "#FFFFFF",
    val backgroundColorHex: String = "#99000000",
    val strokeColorHex: String? = null,
    val strokeWidthDp: Float = 0f,
    val shadowColorHex: String? = "#80000000",
    val shadowRadiusDp: Float = 4f,
    val letterSpacingEm: Float = 0f,
    val isUnderline: Boolean = false,
    val maxWidthFraction: Float = 0.9f,
    val alignment: TextAlignment = TextAlignment.CENTER,
    val lineSpacingMultiplier: Float = 1.1f,
    val hasBackground: Boolean = false,
    val backgroundPaddingDp: Float = 8f
) {
    companion object {
        val CLASSIC = TextStyleSpec()
        val BOLD_CAPTION = TextStyleSpec(
            fontSizeSp = 28f,
            textColorHex = "#FFEB3B",
            strokeColorHex = "#000000",
            strokeWidthDp = 2f
        )
    }
}

class TextRasterizer(private val context: Context) {
    fun rasterizeText(
        text: String,
        style: TextStyleSpec,
        viewportWidth: Int,
        density: Float
    ): Int {
        return 0
    }

    fun release() {
        // cleanup textures
    }
}
