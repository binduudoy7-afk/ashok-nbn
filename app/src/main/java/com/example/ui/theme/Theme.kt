package com.example.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val DarkColorScheme = darkColorScheme(
    primary = AccentPink,
    secondary = AccentPink,
    background = NowPlayingBgBottom,
    surface = NowPlayingBgTop,
    onPrimary = Color.White,
    onBackground = Color.White,
    onSurface = Color.White,
    outline = DividerLine
)

private val LightColorScheme = lightColorScheme(
    primary = AccentPink,
    secondary = AccentPink,
    background = LibraryBackground,
    surface = ListRowBackground,
    surfaceVariant = TopBarBackground,
    onPrimary = Color.White,
    onBackground = TextPrimaryBlack,
    onSurface = TextPrimaryBlack,
    onSurfaceVariant = TextSecondaryGrey,
    outline = DividerLine
)

@Composable
fun IMusicTheme(
    darkTheme: Boolean = false,
    content: @Composable () -> Unit,
) {
    val colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme
    MaterialTheme(
        colorScheme = colorScheme,
        typography = Typography,
        content = content
    )
}
