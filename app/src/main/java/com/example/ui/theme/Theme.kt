package com.example.ui.theme

import android.app.Activity
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat

private val AgentDarkColorScheme = darkColorScheme(
    primary = TealAccentDark,
    onPrimary = TealOnPrimaryDark,
    primaryContainer = TealContainerDark,
    onPrimaryContainer = TealOnContainerDark,
    secondary = MutedTealSecondaryDark,
    onSecondary = TealOnPrimaryDark,
    secondaryContainer = MutedTealContainerDark,
    onSecondaryContainer = MutedTealOnContainerDark,
    tertiary = WarmSandTertiaryDark,
    onTertiary = CharcoalBg,
    tertiaryContainer = WarmSandContainerDark,
    onTertiaryContainer = WarmSandOnContainerDark,
    error = SoftErrorDark,
    onError = CharcoalBg,
    errorContainer = SoftErrorContainerDark,
    onErrorContainer = SoftErrorOnContainerDark,
    background = CharcoalBg,
    onBackground = SoftWhiteTextDark,
    surface = GraphiteSurface,
    onSurface = SoftWhiteTextDark,
    surfaceVariant = GraphiteSurfaceAlt,
    onSurfaceVariant = SoftMutedTextDark,
    outline = GraphiteOutline,
    outlineVariant = GraphiteOutline.copy(alpha = 0.6f)
)

private val AgentLightColorScheme = lightColorScheme(
    primary = TealAccentLight,
    onPrimary = Color.White,
    primaryContainer = TealContainerLight,
    onPrimaryContainer = TealOnContainerLight,
    secondary = MutedTealSecondaryLight,
    onSecondary = Color.White,
    secondaryContainer = MutedTealContainerLight,
    onSecondaryContainer = MutedTealOnContainerLight,
    tertiary = WarmSandTertiaryLight,
    onTertiary = Color.White,
    tertiaryContainer = WarmSandContainerLight,
    onTertiaryContainer = WarmSandOnContainerLight,
    error = SoftErrorLight,
    onError = Color.White,
    errorContainer = SoftErrorContainerLight,
    onErrorContainer = SoftErrorOnContainerLight,
    background = WarmPaperBg,
    onBackground = InkTextLight,
    surface = WarmStoneSurface,
    onSurface = InkTextLight,
    surfaceVariant = WarmStoneSurfaceAlt,
    onSurfaceVariant = InkMutedLight,
    outline = WarmStoneOutline,
    outlineVariant = WarmStoneOutline.copy(alpha = 0.6f)
)

val AgentShapes = Shapes(
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun AiAgentEnvironmentTheme(
    darkTheme: Boolean = true,
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) AgentDarkColorScheme else AgentLightColorScheme
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window
            if (window != null) {
                val controller = WindowCompat.getInsetsController(window, view)
                controller.isAppearanceLightStatusBars = !darkTheme
                controller.isAppearanceLightNavigationBars = !darkTheme
            }
        }
    }

    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = AgentTypography,
            shapes = AgentShapes,
            content = content
        )
    }
}
