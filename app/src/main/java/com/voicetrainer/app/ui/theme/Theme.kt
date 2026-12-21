package com.voicetrainer.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable

private val VoiceTrainerColorScheme = darkColorScheme(
    primary = CyanPrimary,
    onPrimary = NavyDeep,
    primaryContainer = CyanSoft,
    onPrimaryContainer = TextPrimary,
    secondary = PurpleAccent,
    onSecondary = TextPrimary,
    secondaryContainer = PurpleSoft,
    onSecondaryContainer = TextPrimary,
    tertiary = EmeraldSuccess,
    background = NavyDeep,
    onBackground = TextPrimary,
    surface = NavySurface,
    onSurface = TextPrimary,
    surfaceVariant = NavyCard,
    onSurfaceVariant = TextSecondary,
    outline = NavyBorder,
    error = CoralError,
    onError = TextPrimary
)

@Composable
fun VoiceTrainerTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = VoiceTrainerColorScheme,
        typography = VoiceTrainerTypography,
        content = content
    )
}
