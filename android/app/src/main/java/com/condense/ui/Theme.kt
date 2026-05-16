package com.condense.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.condense.data.ThemeMode

private val Light = lightColorScheme(
    primary = Color(0xFF0B3FCC),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDCE6FF),
    onPrimaryContainer = Color(0xFF001A52),
    secondary = Color(0xFF455065),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFD6E0F5),
    onSecondaryContainer = Color(0xFF101A2E),
    background = Color(0xFFFAFAFB),
    onBackground = Color(0xFF0F1115),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF0F1115),
    surfaceVariant = Color(0xFFEFF0F4),
    onSurfaceVariant = Color(0xFF454852),
    outline = Color(0xFFC4C7CF),
    outlineVariant = Color(0xFFE4E5EA),
)

private val Dark = darkColorScheme(
    primary = Color(0xFF92B1FF),
    onPrimary = Color(0xFF00237A),
    primaryContainer = Color(0xFF0033A8),
    onPrimaryContainer = Color(0xFFDCE6FF),
    secondary = Color(0xFFBAC4DC),
    onSecondary = Color(0xFF252F42),
    secondaryContainer = Color(0xFF3B4659),
    onSecondaryContainer = Color(0xFFD6E0F5),
    background = Color(0xFF0B0C0F),
    onBackground = Color(0xFFE3E4E8),
    surface = Color(0xFF131418),
    onSurface = Color(0xFFE3E4E8),
    surfaceVariant = Color(0xFF1B1D22),
    onSurfaceVariant = Color(0xFFB7BBC4),
    outline = Color(0xFF383B43),
    outlineVariant = Color(0xFF24272D),
)

private val AppTypography: Typography
    get() {
        val base = Typography()
        return base.copy(
            displaySmall = base.displaySmall.copy(fontWeight = FontWeight.SemiBold, letterSpacing = (-0.5).sp),
            headlineMedium = base.headlineMedium.copy(fontWeight = FontWeight.SemiBold, letterSpacing = (-0.4).sp),
            headlineSmall = base.headlineSmall.copy(fontWeight = FontWeight.SemiBold, letterSpacing = (-0.3).sp),
            titleLarge = base.titleLarge.copy(fontWeight = FontWeight.SemiBold, letterSpacing = (-0.2).sp),
            titleMedium = base.titleMedium.copy(fontWeight = FontWeight.SemiBold),
            titleSmall = base.titleSmall.copy(fontWeight = FontWeight.Medium),
            bodyLarge = base.bodyLarge.copy(fontSize = 16.sp, lineHeight = 24.sp),
            bodyMedium = base.bodyMedium.copy(fontSize = 14.sp, lineHeight = 21.sp),
            labelLarge = base.labelLarge.copy(fontWeight = FontWeight.Medium, letterSpacing = 0.2.sp),
            labelSmall = base.labelSmall.copy(letterSpacing = 0.4.sp),
        )
    }

@Composable
fun CondenseTheme(mode: ThemeMode = ThemeMode.SYSTEM, content: @Composable () -> Unit) {
    val isDark = when (mode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    MaterialTheme(
        colorScheme = if (isDark) Dark else Light,
        typography = AppTypography,
        content = content,
    )
}
