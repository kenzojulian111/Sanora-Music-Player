package com.sonora.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val SonoraWhite = Color(0xFFF5F5F7)
val SonoraSilver = Color(0xFFA1A1AA)
val SonoraAccent = Color(0xFFD8B76A)
val SonoraGlass = Color(0xC71C1C1E)
val SonoraBorder = Color(0x1AFFFFFF)

@Composable
fun SonoraTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = SonoraAccent, onPrimary = Color(0xFF1B170D),
            secondary = Color(0xFFCEC9D1), onSecondary = Color(0xFF26232B),
            background = Color(0xFF000000), surface = Color(0xFF111113),
            surfaceContainer = SonoraGlass, surfaceContainerHigh = Color(0xFF252528),
            surfaceVariant = Color(0xFF1C1C1E),
            onSurface = SonoraWhite, onBackground = SonoraWhite,
            onSurfaceVariant = SonoraSilver, outline = Color(0xFF73737C),
            outlineVariant = Color(0xFF303034), error = Color(0xFFFFA8B7),
        ),
        typography = SonoraTypography, content = content,
    )
}
