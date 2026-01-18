package com.example.appsdas.ui.theme

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat

private val DarkColorScheme = darkColorScheme(
    primary = MetallicLight,
    onPrimary = Color.White,
    primaryContainer = MetallicMid,
    onPrimaryContainer = Color.White,
    secondary = RedAccent,
    onSecondary = Color.White,
    secondaryContainer = RedAccentDark,
    onSecondaryContainer = Color.White,
    tertiary = MetallicDark,
    onTertiary = Color.White,
    tertiaryContainer = MetallicDarkest,
    onTertiaryContainer = Color.White,
    background = BackgroundDark,
    onBackground = Color.White,
    surface = SurfaceDark,
    onSurface = Color.White,
    surfaceVariant = SurfaceVariantDark,
    onSurfaceVariant = Color.White,
    error = RedAccentLight,
    onError = Color.Black,
    errorContainer = RedAccentDark,
    onErrorContainer = Color.White
)

private val LightColorScheme = lightColorScheme(
    primary = MetallicMid,
    onPrimary = Color.White,
    primaryContainer = MetallicLight,
    onPrimaryContainer = Color.White,
    secondary = RedAccent,
    onSecondary = Color.White,
    secondaryContainer = RedAccentLight,
    onSecondaryContainer = Color.Black,
    tertiary = MetallicDark,
    onTertiary = Color.White,
    tertiaryContainer = MetallicMid,
    onTertiaryContainer = Color.White,
    background = BackgroundLight,
    onBackground = Color.Black,
    surface = SurfaceLight,
    onSurface = Color.Black,
    surfaceVariant = SurfaceVariantLight,
    onSurfaceVariant = Color.Black,
    error = RedAccentDark,
    onError = Color.White,
    errorContainer = RedAccentLight,
    onErrorContainer = Color.Black
)

@Composable
fun AppsdasTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme
    val view = LocalView.current
    
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as Activity).window
            window.statusBarColor = colorScheme.primary.toArgb()
            WindowCompat.getInsetsController(window, view).isAppearanceLightStatusBars = !darkTheme
        }
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = Typography,
        content = content
    )
}