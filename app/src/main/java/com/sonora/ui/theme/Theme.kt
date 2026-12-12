package com.sonora.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

@Composable
fun SonoraTheme(dark: Boolean = true, content: @Composable () -> Unit) {
    val colors = if (dark) darkColorScheme(
        primary = Color(0xFFFF5D79), onPrimary = Color(0xFF250910),
        secondary = Color(0xFFCBC9D0), onSecondary = Color(0xFF352C1D),
        background = Color(0xFF000000), surface = Color(0xFF000000),
        surfaceContainer = Color(0xC71C1C1E), surfaceVariant = Color(0xFF292A2E),
        onSurface = Color(0xFFF8F8FA), onBackground = Color(0xFFF8F8FA),
        onSurfaceVariant = Color(0xFF9C9CA4), outline = Color(0xFF77747D),
        outlineVariant = Color(0xFF37363C)) else lightColorScheme(
        primary = Color(0xFFBB2945), secondary = Color(0xFF857143),
        background = Color(0xFFF9F9FB), surface = Color(0xFFF9F9FB),
        surfaceVariant = Color(0xFFE2DED5), onSurface = Color(0xFF292A2C),
        onBackground = Color(0xFF292A2C))
    MaterialTheme(colorScheme = colors, typography = Typography(
        headlineLarge = TextStyle(fontFamily=FontFamily.SansSerif,fontSize=32.sp,lineHeight=38.sp,fontWeight=FontWeight.SemiBold),
        headlineMedium = TextStyle(fontFamily=FontFamily.SansSerif,fontSize=27.sp,lineHeight=34.sp,fontWeight=FontWeight.Medium),
        titleLarge = TextStyle(fontFamily=FontFamily.SansSerif,fontSize=22.sp,lineHeight=28.sp,fontWeight=FontWeight.Medium),
        titleMedium = TextStyle(fontFamily=FontFamily.SansSerif,fontSize=16.sp,lineHeight=22.sp,fontWeight=FontWeight.Medium),
        bodyMedium = TextStyle(fontFamily=FontFamily.SansSerif,fontSize=14.sp,lineHeight=21.sp),
        labelSmall = TextStyle(fontFamily=FontFamily.SansSerif,fontFeatureSettings="tnum",fontSize=11.sp,lineHeight=16.sp,letterSpacing=0.sp)
    ), content = content)
}
