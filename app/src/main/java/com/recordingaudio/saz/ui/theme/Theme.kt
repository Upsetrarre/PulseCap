package com.recordingaudio.saz.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.recordingaudio.saz.model.BackgroundTemplate
import com.recordingaudio.saz.model.UserSettings

@Immutable
data class AppScaling(
    val appIconScale: Float = 1.0f,
    val audioIconScale: Float = 1.0f,
    val fontScale: Float = 1.0f,
    val uiElementScale: Float = 1.0f
)

val LocalAppScaling = staticCompositionLocalOf { AppScaling() }

private val PulseCapShapes = Shapes(
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun PulseCapTheme(
    settings: UserSettings = UserSettings(),
    content: @Composable () -> Unit
) {
    val isCustom = settings.backgroundTemplate == BackgroundTemplate.CUSTOM
    val colorScheme = when (settings.backgroundTemplate) {
        BackgroundTemplate.LIGHT -> lightColorScheme(
            primary = StudioCyanDim,
            onPrimary = Color.White,
            primaryContainer = Color(0xFFE0F2FE),
            onPrimaryContainer = Color(0xFF0C4A6E),
            secondary = StatusEmerald,
            onSecondary = Color.White,
            error = SignalCoral,
            onError = Color.White,
            background = TemplateLightBg,
            onBackground = OnLightPrimary,
            surface = TemplateLightSurface,
            onSurface = OnLightPrimary,
            surfaceVariant = TemplateLightSurfaceHigh,
            onSurfaceVariant = OnLightSecondary,
            outline = OnLightOutline,
            outlineVariant = Color(0xFFE2E8F0)
        )
        BackgroundTemplate.DARK -> darkColorScheme(
            primary = StudioCyan,
            onPrimary = Color(0xFF082F49),
            primaryContainer = Color(0xFF0C4A6E),
            onPrimaryContainer = Color(0xFFE0F2FE),
            secondary = StatusEmerald,
            onSecondary = Color(0xFF022C22),
            error = SignalCoral,
            onError = Color.White,
            background = TemplateDarkBg,
            onBackground = OnDarkPrimary,
            surface = TemplateDarkSurface,
            onSurface = OnDarkPrimary,
            surfaceVariant = TemplateDarkSurfaceHigh,
            onSurfaceVariant = OnDarkSecondary,
            outline = OnDarkOutline,
            outlineVariant = Color(0xFF323742)
        )
        BackgroundTemplate.DARK_AMOLED -> darkColorScheme(
            primary = StudioCyan,
            onPrimary = Color(0xFF082F49),
            primaryContainer = Color(0xFF082F49),
            onPrimaryContainer = Color(0xFFBAE6FD),
            secondary = StatusEmerald,
            onSecondary = Color(0xFF022C22),
            error = SignalCoral,
            onError = Color.White,
            background = TemplateAmoledBg,
            onBackground = OnDarkPrimary,
            surface = TemplateAmoledSurface,
            onSurface = OnDarkPrimary,
            surfaceVariant = TemplateAmoledSurfaceHigh,
            onSurfaceVariant = OnDarkSecondary,
            outline = Color(0xFF334155),
            outlineVariant = Color(0xFF1F2937)
        )
        BackgroundTemplate.CLEAN, BackgroundTemplate.CUSTOM -> darkColorScheme(
            primary = StudioCyan,
            onPrimary = Color(0xFF082F49),
            primaryContainer = Color(0xFF164E63),
            onPrimaryContainer = Color(0xFFE0F2FE),
            secondary = StatusEmerald,
            onSecondary = Color(0xFF022C22),
            error = SignalCoral,
            onError = Color.White,
            background = if (isCustom) Color(0xFF171C26) else TemplateCleanBg,
            onBackground = OnDarkPrimary,
            surface = if (isCustom) TemplateCleanSurface.copy(alpha = 0.78f) else TemplateCleanSurface,
            onSurface = OnDarkPrimary,
            surfaceVariant = if (isCustom) TemplateCleanSurfaceHigh.copy(alpha = 0.80f) else TemplateCleanSurfaceHigh,
            onSurfaceVariant = OnDarkSecondary,
            outline = OnDarkOutline,
            outlineVariant = Color(0xFF3E4658)
        )
    }

    val scaling = AppScaling(
        appIconScale = settings.appIconScale,
        audioIconScale = settings.audioIconScale,
        fontScale = settings.fontScale,
        uiElementScale = settings.uiElementScale
    )

    CompositionLocalProvider(LocalAppScaling provides scaling) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = buildPulseCapTypography(settings.fontScale),
            shapes = PulseCapShapes,
            content = content
        )
    }
}
