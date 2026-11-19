package com.ritvyom.yashoraReelgenerator.engine.text

import android.content.Context
import android.graphics.Typeface
import android.util.Log
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.core.content.res.ResourcesCompat
import com.ritvyom.yashoraReelgenerator.R
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Robust Font Management system for Yashora Video Editor.
 * Supports:
 * - Bundled Google Fonts (Anton, Montserrat, Bebas Neue, Poppins, Pacifico)
 * - System standard fonts (Sans-Serif, Serif, Monospace)
 * - Custom fonts loaded from files/assets
 * - Hindi Unicode + Devanagari script fallback
 * - Jetpack Compose FontFamily bindings
 * - Graceful fallback on missing fonts (never crashes)
 */
object FontManager {
    private const val TAG = "FontManager"

    // Thread-safe typeface cache
    private val typefaceCache = ConcurrentHashMap<String, Typeface>()

    val AVAILABLE_FONTS = listOf(
        "Anton (Impact)",
        "Montserrat (Bold)",
        "Bebas Neue (Cinematic)",
        "Poppins (TikTok Style)",
        "Pacifico (Creative)",
        "Sans-Serif",
        "Serif",
        "Monospace",
        "TikTok Style",
        "Modern Bold"
    )

    // Jetpack Compose FontFamily definitions for UI preview
    val AntonFontFamily = FontFamily(Font(R.font.anton, FontWeight.Bold))
    val BebasNeueFontFamily = FontFamily(Font(R.font.bebas_neue, FontWeight.Bold))
    val MontserratFontFamily = FontFamily(Font(R.font.montserrat, FontWeight.Bold))
    val PoppinsFontFamily = FontFamily(Font(R.font.poppins, FontWeight.SemiBold))
    val PacificoFontFamily = FontFamily(Font(R.font.pacifico, FontWeight.Normal))

    /**
     * Resolves Compose FontFamily for live subtitle & caption previews in the editor.
     */
    fun getComposeFontFamily(fontName: String?): FontFamily {
        val safe = fontName?.trim() ?: ""
        return when {
            safe.contains("Anton", ignoreCase = true) -> AntonFontFamily
            safe.contains("Bebas", ignoreCase = true) -> BebasNeueFontFamily
            safe.contains("Montserrat", ignoreCase = true) -> MontserratFontFamily
            safe.contains("Poppins", ignoreCase = true) -> PoppinsFontFamily
            safe.contains("Pacifico", ignoreCase = true) -> PacificoFontFamily
            safe.equals("Serif", ignoreCase = true) || safe.contains("Serif Elegant", ignoreCase = true) -> FontFamily.Serif
            safe.equals("Monospace", ignoreCase = true) || safe.contains("Cyberpunk", ignoreCase = true) -> FontFamily.Monospace
            else -> FontFamily.SansSerif
        }
    }

    /**
     * Resolves a [Typeface] by font name and requested styling (bold/italic).
     * Guaranteed to return a valid Typeface (never null) with graceful fallback to system default.
     */
    fun getTypeface(context: Context?, fontName: String?, isBold: Boolean = false, isItalic: Boolean = false): Typeface {
        val safeName = fontName?.trim() ?: "Default"
        val styleKey = "$safeName|b:$isBold|i:$isItalic"

        typefaceCache[styleKey]?.let { return it }

        val style = when {
            isBold && isItalic -> Typeface.BOLD_ITALIC
            isBold -> Typeface.BOLD
            isItalic -> Typeface.ITALIC
            else -> Typeface.NORMAL
        }

        // 1. Try loading bundled Google Fonts from res/font/ via ResourcesCompat
        if (context != null) {
            val resFontId = when {
                safeName.contains("Anton", ignoreCase = true) -> R.font.anton
                safeName.contains("Bebas", ignoreCase = true) -> R.font.bebas_neue
                safeName.contains("Montserrat", ignoreCase = true) -> R.font.montserrat
                safeName.contains("Poppins", ignoreCase = true) -> R.font.poppins
                safeName.contains("Pacifico", ignoreCase = true) -> R.font.pacifico
                else -> null
            }

            if (resFontId != null) {
                try {
                    val fontTf = ResourcesCompat.getFont(context, resFontId)
                    if (fontTf != null) {
                        val styledTf = Typeface.create(fontTf, style)
                        typefaceCache[styleKey] = styledTf
                        return styledTf
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "Failed loading bundled font resource for $safeName", e)
                }
            }
        }

        // 2. Try to load custom font file if safeName points to a file path
        if (safeName.startsWith("/") || safeName.startsWith("file://")) {
            try {
                val cleanPath = if (safeName.startsWith("file://")) safeName.removePrefix("file://") else safeName
                val fontFile = File(cleanPath)
                if (fontFile.exists() && fontFile.canRead()) {
                    val tf = Typeface.createFromFile(fontFile)
                    val styledTf = Typeface.create(tf, style)
                    typefaceCache[styleKey] = styledTf
                    return styledTf
                }
            } catch (e: Exception) {
                Log.w(TAG, "Failed loading custom font file from $safeName, falling back", e)
            }
        }

        // 3. Try loading from assets if context is available
        if (context != null) {
            try {
                val assetCandidates = listOf("fonts/$safeName.ttf", "fonts/$safeName.otf")
                for (candidate in assetCandidates) {
                    try {
                        val tf = Typeface.createFromAsset(context.assets, candidate)
                        val styledTf = Typeface.create(tf, style)
                        typefaceCache[styleKey] = styledTf
                        return styledTf
                    } catch (_: Exception) {}
                }
            } catch (e: Exception) {
                Log.w(TAG, "Asset font lookup failed for $safeName", e)
            }
        }

        // 4. Map recognized font styles to system typography
        val baseTypeface = when {
            safeName.contains("TikTok", ignoreCase = true) || safeName.contains("Modern Bold", ignoreCase = true) || safeName.contains("Impact", ignoreCase = true) -> Typeface.DEFAULT_BOLD
            safeName.contains("Serif", ignoreCase = true) -> Typeface.SERIF
            safeName.contains("Monospace", ignoreCase = true) || safeName.contains("Cyberpunk", ignoreCase = true) -> Typeface.MONOSPACE
            safeName.contains("Handwritten", ignoreCase = true) || safeName.contains("Cursive", ignoreCase = true) -> Typeface.SANS_SERIF
            safeName.contains("Sans", ignoreCase = true) -> Typeface.SANS_SERIF
            else -> Typeface.DEFAULT
        }

        val finalTypeface = try {
            Typeface.create(baseTypeface, style)
        } catch (e: Exception) {
            Log.w(TAG, "Failed creating styled typeface for $safeName, falling back to DEFAULT", e)
            Typeface.DEFAULT
        }

        typefaceCache[styleKey] = finalTypeface
        return finalTypeface
    }

    /**
     * Clears cached typefaces to free memory.
     */
    fun clearCache() {
        typefaceCache.clear()
    }
}
