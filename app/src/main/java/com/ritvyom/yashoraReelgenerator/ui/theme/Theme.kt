package com.ritvyom.yashoraReelgenerator.ui.theme

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat

// 1. Neon Theme (Pro Studio Obsidian & Electric Neon Green - Default)
private val NeonColorScheme = darkColorScheme(
    primary = Color(0xFF00FF87),
    secondary = Color(0xFF00F0FF),
    tertiary = Color(0xFFFF2E93),
    background = Color(0xFF0B0F15),
    surface = Color(0xFF10161F),
    surfaceVariant = Color(0xFF1B2430),
    surfaceContainerLowest = Color(0xFF070A0E),
    surfaceContainerLow = Color(0xFF121822),
    surfaceContainer = Color(0xFF161E2A),
    surfaceContainerHigh = Color(0xFF1C2635),
    surfaceContainerHighest = Color(0xFF232F41),
    onPrimary = Color(0xFF021B0B),
    onSecondary = Color(0xFF002229),
    onTertiary = Color.White,
    onBackground = Color(0xFFF8FAFC),
    onSurface = Color(0xFFF8FAFC),
    onSurfaceVariant = Color(0xFF94A3B8),
    primaryContainer = Color(0xFF0A2E1D),
    onPrimaryContainer = Color(0xFF55FFA4),
    secondaryContainer = Color(0xFF082E38),
    onSecondaryContainer = Color(0xFF67E8F9),
    outline = Color(0xFF2B3A4E),
    outlineVariant = Color(0xFF1A2331)
)

// 2. Cyberpunk Theme (Hot pink & neon cyan)
private val CyberpunkColorScheme = darkColorScheme(
    primary = Color(0xFFFF2E93),
    secondary = Color(0xFF00F0FF),
    tertiary = Color(0xFFFFD600),
    background = Color(0xFF0D0618),
    surface = Color(0xFF140B24),
    surfaceVariant = Color(0xFF25173F),
    surfaceContainerLowest = Color(0xFF080410),
    surfaceContainerLow = Color(0xFF160D28),
    surfaceContainer = Color(0xFF1C1133),
    surfaceContainerHigh = Color(0xFF23163F),
    surfaceContainerHighest = Color(0xFF2B1C4D),
    onPrimary = Color.White,
    onSecondary = Color.Black,
    onTertiary = Color.Black,
    onBackground = Color(0xFFFCE7F3),
    onSurface = Color(0xFFFCE7F3),
    onSurfaceVariant = Color(0xFFC4B5FD),
    primaryContainer = Color(0xFF4A0028),
    onPrimaryContainer = Color(0xFFFF80BF),
    secondaryContainer = Color(0xFF0B2F3B),
    onSecondaryContainer = Color(0xFF67E8F9),
    outline = Color(0xFF5B21B6),
    outlineVariant = Color(0xFF341863)
)

// 3. AMOLED Black Theme (True #000000 OLED pitch black with crisp hairline depth & Arctic Cyan accent)
private val AmoledColorScheme = darkColorScheme(
    primary = Color(0xFF22D3EE),
    secondary = Color(0xFFA78BFA),
    tertiary = Color(0xFF34D399),
    background = Color(0xFF000000),
    surface = Color(0xFF000000),
    surfaceVariant = Color(0xFF14161D),
    surfaceContainerLowest = Color(0xFF000000),
    surfaceContainerLow = Color(0xFF0B0C10),
    surfaceContainer = Color(0xFF101218),
    surfaceContainerHigh = Color(0xFF14171F),
    surfaceContainerHighest = Color(0xFF1B1F29),
    onPrimary = Color(0xFF001F26),
    onSecondary = Color(0xFF1B0B3B),
    onTertiary = Color(0xFF022C22),
    onBackground = Color(0xFFF8FAFC),
    onSurface = Color(0xFFF8FAFC),
    onSurfaceVariant = Color(0xFF9CA3AF),
    primaryContainer = Color(0xFF082F3A),
    onPrimaryContainer = Color(0xFFA5F3FC),
    secondaryContainer = Color(0xFF21173D),
    onSecondaryContainer = Color(0xFFDDD6FE),
    outline = Color(0xFF2E3442),
    outlineVariant = Color(0xFF1D212B)
)

// 4. Blue Theme (Deep oceanic navy & electric blue)
private val BlueColorScheme = darkColorScheme(
    primary = Color(0xFF3B82F6),
    secondary = Color(0xFF60A5FA),
    tertiary = Color(0xFF38BDF8),
    background = Color(0xFF0A192F),
    surface = Color(0xFF0F213E),
    surfaceVariant = Color(0xFF1B3056),
    surfaceContainerLowest = Color(0xFF071222),
    surfaceContainerLow = Color(0xFF112340),
    surfaceContainer = Color(0xFF162C50),
    surfaceContainerHigh = Color(0xFF1C355E),
    surfaceContainerHighest = Color(0xFF233F6F),
    onPrimary = Color.White,
    onSecondary = Color(0xFF06162E),
    onTertiary = Color(0xFF04202E),
    onBackground = Color(0xFFE2E8F0),
    onSurface = Color(0xFFE2E8F0),
    onSurfaceVariant = Color(0xFF94A3B8),
    primaryContainer = Color(0xFF1E3A8A),
    onPrimaryContainer = Color(0xFFBFDBFE),
    secondaryContainer = Color(0xFF172D5E),
    onSecondaryContainer = Color(0xFFDBEAFE),
    outline = Color(0xFF2D4B7A),
    outlineVariant = Color(0xFF1C3357)
)

// 5. Purple Theme (Royal velvet purple & electric magenta)
private val PurpleColorScheme = darkColorScheme(
    primary = Color(0xFFD946EF),
    secondary = Color(0xFFA78BFA),
    tertiary = Color(0xFF818CF8),
    background = Color(0xFF120521),
    surface = Color(0xFF1B0930),
    surfaceVariant = Color(0xFF2A1247),
    surfaceContainerLowest = Color(0xFF0C0317),
    surfaceContainerLow = Color(0xFF1D0C33),
    surfaceContainer = Color(0xFF23103D),
    surfaceContainerHigh = Color(0xFF2A1547),
    surfaceContainerHighest = Color(0xFF331B54),
    onPrimary = Color.White,
    onSecondary = Color(0xFF160B36),
    onTertiary = Color.White,
    onBackground = Color(0xFFF3E8FF),
    onSurface = Color(0xFFF3E8FF),
    onSurfaceVariant = Color(0xFFC4B5FD),
    primaryContainer = Color(0xFF4A044E),
    onPrimaryContainer = Color(0xFFF5D0FE),
    secondaryContainer = Color(0xFF2E1065),
    onSecondaryContainer = Color(0xFFE9D5FF),
    outline = Color(0xFF582C8A),
    outlineVariant = Color(0xFF381A59)
)

// 6. Green Theme (Deep Emerald Studio & Cyber Mint)
private val GreenColorScheme = darkColorScheme(
    primary = Color(0xFF10B981),
    secondary = Color(0xFF06B6D4),
    tertiary = Color(0xFFA3E635),
    background = Color(0xFF071410),
    surface = Color(0xFF0C1E18),
    surfaceVariant = Color(0xFF153329),
    surfaceContainerLowest = Color(0xFF040D0A),
    surfaceContainerLow = Color(0xFF0E231C),
    surfaceContainer = Color(0xFF122C23),
    surfaceContainerHigh = Color(0xFF17352B),
    surfaceContainerHighest = Color(0xFF1D4135),
    onPrimary = Color(0xFF012015),
    onSecondary = Color(0xFF011E24),
    onTertiary = Color.Black,
    onBackground = Color(0xFFF0FDF4),
    onSurface = Color(0xFFF0FDF4),
    onSurfaceVariant = Color(0xFF86EFAC),
    primaryContainer = Color(0xFF064E3B),
    onPrimaryContainer = Color(0xFFA7F3D0),
    secondaryContainer = Color(0xFF083344),
    onSecondaryContainer = Color(0xFF7DD3FC),
    outline = Color(0xFF1F5742),
    outlineVariant = Color(0xFF143A2B)
)

// 7. Orange Theme (Sunset ember & warm amber)
private val OrangeColorScheme = darkColorScheme(
    primary = Color(0xFFFB923C),
    secondary = Color(0xFFFBBF24),
    tertiary = Color(0xFFF43F5E),
    background = Color(0xFF160B06),
    surface = Color(0xFF211109),
    surfaceVariant = Color(0xFF331B10),
    surfaceContainerLowest = Color(0xFF0E0703),
    surfaceContainerLow = Color(0xFF24130B),
    surfaceContainer = Color(0xFF2C170D),
    surfaceContainerHigh = Color(0xFF351D11),
    surfaceContainerHighest = Color(0xFF402315),
    onPrimary = Color(0xFF451A03),
    onSecondary = Color(0xFF451A03),
    onTertiary = Color.White,
    onBackground = Color(0xFFFFEDD5),
    onSurface = Color(0xFFFFEDD5),
    onSurfaceVariant = Color(0xFFFDBA74),
    primaryContainer = Color(0xFF7C2D12),
    onPrimaryContainer = Color(0xFFFED7AA),
    secondaryContainer = Color(0xFF4A2508),
    onSecondaryContainer = Color(0xFFFEF3C7),
    outline = Color(0xFF78350F),
    outlineVariant = Color(0xFF4A210B)
)

// 8. Red Theme (Crimson ruby & dark rose)
private val RedColorScheme = darkColorScheme(
    primary = Color(0xFFF87171),
    secondary = Color(0xFFFB7185),
    tertiary = Color(0xFFF43F5E),
    background = Color(0xFF160808),
    surface = Color(0xFF210C0C),
    surfaceVariant = Color(0xFF321313),
    surfaceContainerLowest = Color(0xFF0E0505),
    surfaceContainerLow = Color(0xFF240F0F),
    surfaceContainer = Color(0xFF2B1212),
    surfaceContainerHigh = Color(0xFF341616),
    surfaceContainerHighest = Color(0xFF3E1B1B),
    onPrimary = Color(0xFF450A0A),
    onSecondary = Color(0xFF450A0A),
    onTertiary = Color.White,
    onBackground = Color(0xFFFFE4E6),
    onSurface = Color(0xFFFFE4E6),
    onSurfaceVariant = Color(0xFFFDA4AF),
    primaryContainer = Color(0xFF7F1D1D),
    onPrimaryContainer = Color(0xFFFECDD3),
    secondaryContainer = Color(0xFF4C0D19),
    onSecondaryContainer = Color(0xFFFFE4E6),
    outline = Color(0xFF7F1D1D),
    outlineVariant = Color(0xFF4A1515)
)

// 9. Pro Studio Dark Theme (Calm Charcoal Slate & Refined Studio Blue)
private val DarkColorScheme = darkColorScheme(
    primary = Color(0xFF60A5FA),
    secondary = Color(0xFF818CF8),
    tertiary = Color(0xFF2DD4BF),
    background = Color(0xFF0F1117),
    surface = Color(0xFF141720),
    surfaceVariant = Color(0xFF202532),
    surfaceContainerLowest = Color(0xFF0B0D12),
    surfaceContainerLow = Color(0xFF161A23),
    surfaceContainer = Color(0xFF1B202B),
    surfaceContainerHigh = Color(0xFF222836),
    surfaceContainerHighest = Color(0xFF2A3142),
    onPrimary = Color(0xFF06162E),
    onSecondary = Color(0xFF0D1138),
    onTertiary = Color(0xFF042F2E),
    onBackground = Color(0xFFF1F5F9),
    onSurface = Color(0xFFF1F5F9),
    onSurfaceVariant = Color(0xFF94A3B8),
    primaryContainer = Color(0xFF172554),
    onPrimaryContainer = Color(0xFFDBEAFE),
    secondaryContainer = Color(0xFF1E1B4B),
    onSecondaryContainer = Color(0xFFE0E7FF),
    outline = Color(0xFF334155),
    outlineVariant = Color(0xFF232A3A)
)

// 10. System Adaptive Dark Theme (Clean Neutral Graphite & Soft Sky Blue)
private val SystemDarkColorScheme = darkColorScheme(
    primary = Color(0xFF90CAF9),
    secondary = Color(0xFF80CBC4),
    tertiary = Color(0xFFA5B4FC),
    background = Color(0xFF111316),
    surface = Color(0xFF16191D),
    surfaceVariant = Color(0xFF22262C),
    surfaceContainerLowest = Color(0xFF0C0E10),
    surfaceContainerLow = Color(0xFF181B20),
    surfaceContainer = Color(0xFF1D2127),
    surfaceContainerHigh = Color(0xFF242930),
    surfaceContainerHighest = Color(0xFF2C323B),
    onPrimary = Color(0xFF071D33),
    onSecondary = Color(0xFF052421),
    onTertiary = Color(0xFF10163B),
    onBackground = Color(0xFFF3F4F6),
    onSurface = Color(0xFFF3F4F6),
    onSurfaceVariant = Color(0xFF9CA3AF),
    primaryContainer = Color(0xFF16324F),
    onPrimaryContainer = Color(0xFFD6EAFF),
    secondaryContainer = Color(0xFF123330),
    onSecondaryContainer = Color(0xFFCCFBF1),
    outline = Color(0xFF374151),
    outlineVariant = Color(0xFF252A33)
)

// 11. Clean Light Theme (Sapphire blue & crisp daylight surface hierarchy)
private val LightColorScheme = lightColorScheme(
    primary = Color(0xFF1D4ED8),
    secondary = Color(0xFF0284C7),
    tertiary = Color(0xFF0D9488),
    background = Color(0xFFF8FAFC),
    surface = Color(0xFFFFFFFF),
    surfaceVariant = Color(0xFFE2E8F0),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF1F5F9),
    surfaceContainer = Color(0xFFEBF0F5),
    surfaceContainerHigh = Color(0xFFFFFFFF),
    surfaceContainerHighest = Color(0xFFE2E8F0),
    onPrimary = Color.White,
    onSecondary = Color.White,
    onTertiary = Color.White,
    onBackground = Color(0xFF0F172A),
    onSurface = Color(0xFF0F172A),
    onSurfaceVariant = Color(0xFF475569),
    primaryContainer = Color(0xFFDBEAFE),
    onPrimaryContainer = Color(0xFF1E3A8A),
    secondaryContainer = Color(0xFFE0F2FE),
    onSecondaryContainer = Color(0xFF075985),
    outline = Color(0xFFCBD5E1),
    outlineVariant = Color(0xFFE2E8F0)
)

@Composable
fun YashoraTheme(
    themeName: String = "Neon",
    darkTheme: Boolean = true,
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit
) {
    val systemIsDark = isSystemInDarkTheme()
    val cleanName = themeName.trim().lowercase()

    val isLightPalette = cleanName == "light" ||
        (cleanName == "system" && !systemIsDark) ||
        (cleanName.contains("light") && cleanName != "system")

    val colorScheme = when {
        cleanName == "light" -> LightColorScheme
        cleanName == "dark" -> DarkColorScheme
        cleanName == "neon" -> NeonColorScheme
        cleanName == "cyberpunk" -> CyberpunkColorScheme
        cleanName == "amoled" || cleanName.contains("amoled") -> AmoledColorScheme
        cleanName == "blue" -> BlueColorScheme
        cleanName == "purple" -> PurpleColorScheme
        cleanName == "green" -> GreenColorScheme
        cleanName == "orange" -> OrangeColorScheme
        cleanName == "red" -> RedColorScheme
        cleanName == "system" -> if (systemIsDark) SystemDarkColorScheme else LightColorScheme
        cleanName.contains("light") -> LightColorScheme
        else -> NeonColorScheme
    }

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            val insetsController = WindowCompat.getInsetsController(window, view)
            insetsController.isAppearanceLightStatusBars = isLightPalette
            insetsController.isAppearanceLightNavigationBars = isLightPalette
        }
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = Typography(),
        content = content
    )
}
