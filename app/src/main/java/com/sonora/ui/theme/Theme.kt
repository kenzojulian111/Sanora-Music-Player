package com.sonora.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.*
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color

val SonoraWhite = Color(0xFFF5F5F7)
val SonoraSilver = Color(0xFFA1A1AA)
val SonoraAccent = Color(0xFFD8B76A)
val SonoraGlass = Color(0xC71C1C1E)
val SonoraBorder = Color(0x1AFFFFFF)

internal object GlassTokens {
    val panel = RoundedCornerShape(28.dp)
    val mini = RoundedCornerShape(16.dp)
    val gutter = 12.dp
    val gap = 6.dp
    val touch = 48.dp
    val elevation = 6.dp
    val rim = .75.dp
    val blur = 22.dp
    val fill = Color(0xC8141418)
    val opaque = Color(0xFF19191D)
    val selected = Color(0xFFFFE5AD)
    val inactive = Color(0xFFEEEEF2)
    const val tintMillis = 550
    const val damping = .86f
}

internal val LocalReducedEffects = staticCompositionLocalOf { android.os.Build.VERSION.SDK_INT < 31 }

@Composable
fun SonoraTheme(reducedEffects:Boolean = false, content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalReducedEffects provides (reducedEffects || android.os.Build.VERSION.SDK_INT < 31)) {
        DarkTheme(content)
    }
}

@Composable
private fun DarkTheme(content: @Composable () -> Unit) {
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
