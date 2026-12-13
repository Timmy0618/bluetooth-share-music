package com.soundlink.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val InkBackground = Color(0xFF0B0F17)
val SurfaceCard = Color(0xFF141B29)
val SurfaceElevated = Color(0xFF1D2638)
val AccentCyan = Color(0xFF38BDF8)
val AccentMint = Color(0xFF34D399)
val AccentAmber = Color(0xFFFBBF24)
val AccentRose = Color(0xFFFB7185)
val TextPrimary = Color(0xFFF1F5F9)
val TextMuted = Color(0xFF94A3B8)

private val SoundLinkDarkScheme = darkColorScheme(
    primary = AccentCyan,
    onPrimary = Color(0xFF042030),
    secondary = AccentMint,
    onSecondary = Color(0xFF04261B),
    tertiary = AccentAmber,
    background = InkBackground,
    onBackground = TextPrimary,
    surface = SurfaceCard,
    onSurface = TextPrimary,
    surfaceVariant = SurfaceElevated,
    onSurfaceVariant = TextMuted,
    error = AccentRose,
    onError = Color(0xFF310710)
)

@Composable
fun SoundLinkTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = SoundLinkDarkScheme,
        content = content
    )
}
