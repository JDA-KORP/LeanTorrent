package com.iniquity.leantorrent.ui.theme

import android.os.Build
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

object LeanColors {
    val ObsidianBg = Color(0xFF0B0F14)
    val CardSurface = Color(0xFF121821)
    val CardElevated = Color(0xFF1A2230)
    val HairlineBorder = Color(0xFF1F2937)
    val CyanAccent = Color(0xFF38BDF8)
    val TealAccent = Color(0xFF2DD4BF)
    val EmeraldAccent = Color(0xFF34D399)
    val AmberAccent = Color(0xFFFBBF24)
    val CrimsonAccent = Color(0xFFEF4444)
    val SlateMuted = Color(0xFF64748B)
    val TextPrimary = Color(0xFFF8FAFC)
    val TextSecondary = Color(0xFF94A3B8)
}

private val LightColors = lightColorScheme(
    primary = Color(0xFF0F766E),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFCCFBF1),
    onPrimaryContainer = Color(0xFF042F2E),
    secondary = Color(0xFF0284C7),
    onSecondary = Color.White,
    background = Color(0xFFF8FAFC),
    surface = Color(0xFFFFFFFF),
    surfaceVariant = Color(0xFFE2E8F0),
    outline = Color(0xFFCBD5E1)
)

private val DarkColors = darkColorScheme(
    primary = LeanColors.TealAccent,
    onPrimary = Color(0xFF042F2E),
    primaryContainer = Color(0xFF134E4A),
    onPrimaryContainer = Color(0xFFCCFBF1),
    secondary = LeanColors.CyanAccent,
    onSecondary = Color(0xFF082F49),
    secondaryContainer = Color(0xFF0C4A6E),
    onSecondaryContainer = Color(0xFFE0F2FE),
    background = LeanColors.ObsidianBg,
    onBackground = LeanColors.TextPrimary,
    surface = LeanColors.CardSurface,
    onSurface = LeanColors.TextPrimary,
    surfaceVariant = LeanColors.CardElevated,
    onSurfaceVariant = LeanColors.TextSecondary,
    outline = LeanColors.HairlineBorder,
    outlineVariant = LeanColors.HairlineBorder,
    surfaceContainerLowest = LeanColors.ObsidianBg,
    surfaceContainerLow = LeanColors.CardSurface,
    surfaceContainer = LeanColors.CardSurface,
    surfaceContainerHigh = LeanColors.CardElevated,
    surfaceContainerHighest = LeanColors.CardElevated,
    error = LeanColors.CrimsonAccent
)

private val AmoledColors = DarkColors.copy(
    background = Color.Black,
    surface = Color.Black,
    surfaceVariant = Color(0xFF0D1117),
    outline = Color(0xFF1F2937),
    outlineVariant = Color(0xFF1F2937),
    surfaceContainerLowest = Color.Black,
    surfaceContainerLow = Color.Black,
    surfaceContainer = Color(0xFF07090C),
    surfaceContainerHigh = Color(0xFF0D1117),
    surfaceContainerHighest = Color(0xFF121821)
)

@Composable
fun LeanTorrentTheme(
    darkTheme: Boolean = true,
    amoled: Boolean = false,
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit
) {
    val colorScheme = when {
        amoled -> AmoledColors
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val context = LocalContext.current
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        darkTheme -> DarkColors
        else -> LightColors
    }

    MaterialTheme(
        colorScheme = colorScheme,
        content = content
    )
}
