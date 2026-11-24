package com.autonomous.aitrading.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable

private val TradingDarkColorScheme = darkColorScheme(
    primary = EmeraldAccent,
    onPrimary = PrimaryCanvas,
    background = PrimaryCanvas,
    onBackground = TextPrimary,
    surface = CardSurface,
    onSurface = TextPrimary,
    surfaceVariant = ElevatedSubSurface,
    onSurfaceVariant = TextSecondary,
    error = AlertRed,
    outline = CardBorder
)

@Composable
fun AutonomousAITradingTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = TradingDarkColorScheme,
        content = content
    )
}
