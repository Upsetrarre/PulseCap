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
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.dp
import com.recordingaudio.saz.model.BackgroundTemplate
import com.recordingaudio.saz.model.BoxColorPreset
import com.recordingaudio.saz.model.UserSettings

@Immutable
data class AppScaling(
    val appIconScale: Float = 1.0f,
    val audioIconScale: Float = 1.0f,
    val fontScale: Float = 1.0f,
    val uiElementScale: Float = 1.0f
)

val LocalAppScaling = staticCompositionLocalOf { AppScaling() }

private val AppShapes = Shapes(
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

/**
 * Computes custom box surface colors using [preset] and [brightness] (0.01f..1.0f).
 * Preserves crisp contrast automatically for light vs dark box choices, even at 1% brightness.
 */
fun resolveBoxSurface(
    baseSurface: Color,
    baseSurfaceHigh: Color,
    baseOnSurface: Color,
    baseOnSecondary: Color,
    baseOutline: Color,
    preset: BoxColorPreset,
    brightness: Float,
    isCustomBackground: Boolean
): BoxSurfacePalette {
    val b = brightness.coerceIn(MIN_BOX_BRIGHTNESS, MAX_BOX_BRIGHTNESS)
    val surfaceAlpha = if (isCustomBackground) (0.12f + b * 0.82f).coerceIn(0.12f, 0.94f) else 1f
    if (preset == BoxColorPreset.DEFAULT) {
        val adjustedSurface = if (b < 0.85f) {
            lerp(Color(0xFF030305), baseSurface, (b / 0.85f).coerceIn(0.01f, 1f))
        } else {
            lerp(baseSurface, Color.White, ((b - 0.85f) / 0.15f) * 0.14f)
        }
        val adjustedHigh = if (b < 0.85f) {
            lerp(Color(0xFF06070A), baseSurfaceHigh, (b / 0.85f).coerceIn(0.03f, 1f))
        } else {
            lerp(baseSurfaceHigh, Color.White, ((b - 0.85f) / 0.15f) * 0.16f)
        }
        val outline = if (b < 0.25f) lerp(baseOutline, Color.White, 0.18f) else baseOutline
        return BoxSurfacePalette(
            surface = adjustedSurface.copy(alpha = surfaceAlpha),
            surfaceVariant = adjustedHigh.copy(alpha = (surfaceAlpha + 0.04f).coerceAtMost(1f)),
            onSurface = baseOnSurface,
            onSurfaceVariant = baseOnSecondary,
            outlineVariant = outline
        )
    }

    val raw = Color(preset.colorHex)
    val adjusted = if (preset.isLight) {
        lerp(Color(0xFF64748B), raw, (0.05f + b * 0.95f).coerceIn(0.05f, 1f))
    } else {
        if (b <= 0.75f) {
            lerp(Color(0xFF020304), raw, (0.02f + (b / 0.75f) * 0.98f).coerceIn(0.02f, 1f))
        } else {
            lerp(raw, Color.White, ((b - 0.75f) / 0.25f) * 0.22f)
        }
    }
    val adjustedHigh = if (preset.isLight) lerp(adjusted, Color.Black, 0.08f) else lerp(adjusted, Color.White, 0.10f)
    val outline = if (preset.isLight) Color(0xFFCBD5E1) else lerp(adjusted, Color.White, if (b < 0.25f) 0.28f else 0.20f)
    return BoxSurfacePalette(
        surface = adjusted.copy(alpha = surfaceAlpha),
        surfaceVariant = adjustedHigh.copy(alpha = (surfaceAlpha + 0.04f).coerceAtMost(1f)),
        onSurface = if (preset.isLight) OnLightPrimary else OnDarkPrimary,
        onSurfaceVariant = if (preset.isLight) OnLightSecondary else OnDarkSecondary,
        outlineVariant = outline
    )
}

const val MIN_BOX_BRIGHTNESS = 0.01f
const val MAX_BOX_BRIGHTNESS = 1.0f

data class BoxSurfacePalette(
    val surface: Color,
    val surfaceVariant: Color,
    val onSurface: Color,
    val onSurfaceVariant: Color,
    val outlineVariant: Color
)

@Composable
fun PulseCapTheme(
    settings: UserSettings = UserSettings(),
    content: @Composable () -> Unit
) {
    val isCustom = settings.backgroundTemplate == BackgroundTemplate.CUSTOM
    val baseScheme = when (settings.backgroundTemplate) {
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
            surface = TemplateCleanSurface,
            onSurface = OnDarkPrimary,
            surfaceVariant = TemplateCleanSurfaceHigh,
            onSurfaceVariant = OnDarkSecondary,
            outline = OnDarkOutline,
            outlineVariant = Color(0xFF3E4658)
        )
    }

    val boxPalette = resolveBoxSurface(
        baseSurface = baseScheme.surface,
        baseSurfaceHigh = baseScheme.surfaceVariant,
        baseOnSurface = baseScheme.onSurface,
        baseOnSecondary = baseScheme.onSurfaceVariant,
        baseOutline = baseScheme.outlineVariant,
        preset = settings.boxColorPreset,
        brightness = settings.boxBrightness,
        isCustomBackground = isCustom
    )

    val colorScheme = baseScheme.copy(
        surface = boxPalette.surface,
        surfaceVariant = boxPalette.surfaceVariant,
        onSurface = boxPalette.onSurface,
        onSurfaceVariant = boxPalette.onSurfaceVariant,
        outlineVariant = boxPalette.outlineVariant
    )

    val scaling = AppScaling(
        appIconScale = settings.appIconScale.coerceIn(0.70f, 1.40f),
        audioIconScale = settings.audioIconScale.coerceIn(0.70f, 1.40f),
        fontScale = settings.fontScale.coerceIn(0.70f, 1.35f),
        uiElementScale = settings.uiElementScale.coerceIn(0.70f, 1.40f)
    )

    CompositionLocalProvider(LocalAppScaling provides scaling) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = buildPulseCapTypography(scaling.fontScale),
            shapes = AppShapes,
            content = content
        )
    }
}
