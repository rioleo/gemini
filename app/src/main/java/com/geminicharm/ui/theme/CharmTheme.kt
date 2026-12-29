package com.geminicharm.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import com.geminicharm.model.AvatarPalette

@Composable
fun GeminiCharmTheme(
    palette: AvatarPalette = AvatarPalette.GEMINI_SAPPHIRE,
    content: @Composable () -> Unit
) {
    val scheme = darkColorScheme(
        primary = palette.primary,
        secondary = palette.secondary,
        tertiary = palette.glow,
        background = Color.Black,
        surface = Color(0xFF0E0F16),
        surfaceVariant = Color(0xFF171926),
        onPrimary = Color.Black,
        onSecondary = Color.Black,
        onBackground = Color(0xFFF3F6FF),
        onSurface = Color(0xFFF3F6FF),
        onSurfaceVariant = Color(0xFFA6B0C9)
    )

    MaterialTheme(
        colorScheme = scheme,
        content = content
    )
}
