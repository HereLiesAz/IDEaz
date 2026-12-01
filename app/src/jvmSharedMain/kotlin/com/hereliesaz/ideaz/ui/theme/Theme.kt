package com.hereliesaz.ideaz.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import com.hereliesaz.aznavrail.AzTextBoxDefaults

internal val DarkColorScheme = darkColorScheme(
    primary = White,
    secondary = LightGrey,
    tertiary = MediumGrey,
    background = Black,
    surface = DarkGrey,
    onPrimary = White,
    onSecondary = White,
    onTertiary = White,
    onBackground = White,
    onSurface = White,
)

internal val LightColorScheme = lightColorScheme(
    primary = Black,
    secondary = MediumGrey,
    tertiary = LightGrey,
    background = White,
    surface = OffWhite,
    onPrimary = White,
    onSecondary = Black,
    onTertiary = Black,
    onBackground = Black,
    onSurface = Black,
)

@Composable
fun IDEazTheme(
    darkTheme: Boolean = true,
    // Dynamic color is available on Android 12+
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit
) {
    val dynamicScheme = if (dynamicColor) com.hereliesaz.ideaz.ui.platformDynamicColorScheme(darkTheme) else null
    val colorScheme = when {
        dynamicScheme != null -> dynamicScheme
        darkTheme -> DarkColorScheme
        else -> LightColorScheme
    }

    // AzNavRail 11.20's AzTextBox default fill is Color.Transparent, which it then
    // copies to backgroundOpacity (1.0): transparent black becomes opaque black. Every
    // text box rendered as a black slab, invisible in dark mode and hiding its own black
    // text in light mode. Set the fill to the page background so it reads as the page.
    SideEffect { AzTextBoxDefaults.setBackgroundColor(colorScheme.background) }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = Typography,
        content = content
    )
}