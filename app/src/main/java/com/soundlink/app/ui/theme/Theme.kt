package com.soundlink.app.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

private val SoundLinkDarkScheme = darkColorScheme(
    primary = Color(0xFF38BDF8),
    onPrimary = Color(0xFF042030),
    primaryContainer = Color(0xFF0C364D),
    onPrimaryContainer = Color(0xFFC2EBFF),
    secondary = Color(0xFF34D399),
    onSecondary = Color(0xFF04261B),
    secondaryContainer = Color(0xFF0B3B2B),
    onSecondaryContainer = Color(0xFFBDF7DF),
    tertiary = Color(0xFFFBBF24),
    onTertiary = Color(0xFF332200),
    tertiaryContainer = Color(0xFF473306),
    onTertiaryContainer = Color(0xFFFFE5A3),
    background = Color(0xFF0B0F17),
    onBackground = Color(0xFFF1F5F9),
    surface = Color(0xFF0B0F17),
    onSurface = Color(0xFFF1F5F9),
    surfaceVariant = Color(0xFF1D2638),
    onSurfaceVariant = Color(0xFF94A3B8),
    surfaceContainerLow = Color(0xFF101622),
    surfaceContainer = Color(0xFF141B29),
    surfaceContainerHigh = Color(0xFF1D2638),
    surfaceContainerHighest = Color(0xFF273349),
    outline = Color(0xFF475569),
    outlineVariant = Color(0xFF273349),
    error = Color(0xFFFB7185),
    onError = Color(0xFF310710),
    errorContainer = Color(0xFF521220),
    onErrorContainer = Color(0xFFFFD9DF)
)

private val SoundLinkLightScheme = lightColorScheme(
    primary = Color(0xFF026AA2),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFD6EFFF),
    onPrimaryContainer = Color(0xFF002033),
    secondary = Color(0xFF047857),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFCFFAEA),
    onSecondaryContainer = Color(0xFF022C20),
    tertiary = Color(0xFF9A5B00),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFFFE7BA),
    onTertiaryContainer = Color(0xFF331C00),
    background = Color(0xFFF6F8FC),
    onBackground = Color(0xFF0F172A),
    surface = Color(0xFFF6F8FC),
    onSurface = Color(0xFF0F172A),
    surfaceVariant = Color(0xFFE2E8F0),
    onSurfaceVariant = Color(0xFF475569),
    surfaceContainerLow = Color(0xFFFFFFFF),
    surfaceContainer = Color(0xFFFFFFFF),
    surfaceContainerHigh = Color(0xFFEBF0F7),
    surfaceContainerHighest = Color(0xFFDFE6F0),
    outline = Color(0xFF64748B),
    outlineVariant = Color(0xFFCBD5E1),
    error = Color(0xFFBE123C),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFE0E6),
    onErrorContainer = Color(0xFF4C0519)
)

@Composable
fun SoundLinkTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = true,
    content: @Composable () -> Unit
) {
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val context = LocalContext.current
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        darkTheme -> SoundLinkDarkScheme
        else -> SoundLinkLightScheme
    }

    MaterialTheme(
        colorScheme = colorScheme,
        content = content
    )
}
