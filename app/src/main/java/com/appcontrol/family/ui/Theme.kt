package com.appcontrol.family.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

private val Light = lightColorScheme(
    primary = Color(0xFF1F5E4B), onPrimary = Color.White,
    primaryContainer = Color(0xFFCFE8DC), onPrimaryContainer = Color(0xFF0B3527),
    secondary = Color(0xFF55675F), onSecondary = Color.White,
    secondaryContainer = Color(0xFFDDE8E1), onSecondaryContainer = Color(0xFF1B2C24),
    tertiary = Color(0xFF8A5A00), onTertiary = Color.White,
    tertiaryContainer = Color(0xFFFFE7BF), onTertiaryContainer = Color(0xFF4A2F00),
    error = Color(0xFFB3372B), onError = Color.White,
    errorContainer = Color(0xFFFBE0DB), onErrorContainer = Color(0xFF6B1A11),
    background = Color(0xFFF4F6F3), onBackground = Color(0xFF17211C),
    surface = Color(0xFFF4F6F3), onSurface = Color(0xFF17211C),
    surfaceVariant = Color(0xFFE4EAE5), onSurfaceVariant = Color(0xFF4B5952),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color.White,
    surfaceContainer = Color(0xFFEBEFEB), surfaceContainerHigh = Color(0xFFE6EBE7),
    surfaceContainerHighest = Color(0xFFDFE6E1),
    outline = Color(0xFF76857D), outlineVariant = Color(0xFFD0D9D3),
)

private val Dark = darkColorScheme(
    primary = Color(0xFF8FD3B8), onPrimary = Color(0xFF05382A),
    primaryContainer = Color(0xFF1C4B3B), onPrimaryContainer = Color(0xFFCBECDD),
    secondary = Color(0xFFB4C8BD), onSecondary = Color(0xFF1F322A),
    secondaryContainer = Color(0xFF2B3A33), onSecondaryContainer = Color(0xFFD5E4DB),
    tertiary = Color(0xFFF3BE62), onTertiary = Color(0xFF432C00),
    tertiaryContainer = Color(0xFF4F3705), onTertiaryContainer = Color(0xFFFFE0AC),
    error = Color(0xFFF2A79C), onError = Color(0xFF5C130B),
    errorContainer = Color(0xFF65241C), onErrorContainer = Color(0xFFFFDAD4),
    background = Color(0xFF101613), onBackground = Color(0xFFE0E7E2),
    surface = Color(0xFF101613), onSurface = Color(0xFFE0E7E2),
    surfaceVariant = Color(0xFF2A342F), onSurfaceVariant = Color(0xFFAFBEB6),
    surfaceContainerLowest = Color(0xFF0B100E), surfaceContainerLow = Color(0xFF19211D),
    surfaceContainer = Color(0xFF1C2521), surfaceContainerHigh = Color(0xFF242E29),
    surfaceContainerHighest = Color(0xFF2E3934),
    outline = Color(0xFF85958C), outlineVariant = Color(0xFF38443E),
)

private val Type = Typography().run {
    copy(
        headlineMedium = headlineMedium.copy(fontWeight = FontWeight.SemiBold),
        headlineSmall = headlineSmall.copy(fontWeight = FontWeight.SemiBold),
        titleLarge = titleLarge.copy(fontWeight = FontWeight.SemiBold),
        titleMedium = titleMedium.copy(fontWeight = FontWeight.SemiBold),
    )
}

@Composable
fun AppTheme(content: @Composable () -> Unit) = MaterialTheme(
    colorScheme = if (isSystemInDarkTheme()) Dark else Light,
    typography = Type,
    shapes = Shapes(medium = RoundedCornerShape(14.dp), large = RoundedCornerShape(20.dp)),
    content = content,
)
