package com.recordingaudio.saz.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Animation
import androidx.compose.material.icons.outlined.Article
import androidx.compose.material.icons.outlined.BugReport
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.TextFields
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.recordingaudio.saz.R
import com.recordingaudio.saz.model.AnimationPreset
import com.recordingaudio.saz.model.AppLanguage
import com.recordingaudio.saz.model.BackgroundTemplate
import com.recordingaudio.saz.model.BoxColorPreset
import com.recordingaudio.saz.model.BoxStyleTemplate
import com.recordingaudio.saz.model.ScalePreset
import com.recordingaudio.saz.model.UpdateCheckResult
import com.recordingaudio.saz.model.UpdateDownloadState
import com.recordingaudio.saz.model.UserSettings
import com.recordingaudio.saz.model.VisualizationSettings
import com.recordingaudio.saz.ui.components.AudioVisualizationSettingsCard
import com.recordingaudio.saz.ui.components.BoxStyleSettingsCard
import com.recordingaudio.saz.ui.components.ColorSpectrumSection
import com.recordingaudio.saz.ui.components.GitHubUpdatesSettingsCard
import com.recordingaudio.saz.ui.components.GlassAnimatedPopupDialog
import com.recordingaudio.saz.ui.components.GlassCard
import com.recordingaudio.saz.ui.components.GlassDefaults
import com.recordingaudio.saz.ui.components.LanguageSettingsCard
import com.recordingaudio.saz.ui.components.PresetBackupSettingsCard
import com.recordingaudio.saz.ui.components.PresetStatusFeedback
import com.recordingaudio.saz.ui.theme.LocalAppScaling
import com.recordingaudio.saz.ui.theme.SignalCoral
import kotlin.math.abs
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    settings: UserSettings,
    isOverlayPermissionGranted: Boolean,
    updateResult: UpdateCheckResult,
    onBack: () -> Unit,
    onSelectLanguage: (AppLanguage) -> Unit,
    onSelectTemplate: (BackgroundTemplate) -> Unit,
    onPickCustomImage: () -> Unit,
    onUseCustomImage: () -> Unit = {},
    onRemoveCustomImage: () -> Unit,
    onBlurChange: (Int) -> Unit,
    onThemeColorChange: (enabled: Boolean, hue: Float, saturation: Float, value: Float) -> Unit = { _, _, _, _ -> },
    onSelectBoxColorPreset: (BoxColorPreset) -> Unit,
    onSelectBoxStyleTemplate: (BoxStyleTemplate) -> Unit = {},
    onBoxCustomColorChange: (enabled: Boolean, hue: Float, saturation: Float, value: Float) -> Unit = { _, _, _, _ -> },
    onBoxBlurChange: (Float) -> Unit,
    onSelectAnimation: (AnimationPreset) -> Unit,
    onToggleLowPerfVisualizer: (Boolean) -> Unit,
    onUpdateVisualization: (VisualizationSettings) -> Unit,
    onOpenQualityDialog: () -> Unit,
    onSelectScalePreset: (ScalePreset) -> Unit,
    onCustomScaleChange: (appIcon: Float, audioIcon: Float, font: Float, ui: Float) -> Unit,
    onToggleFloatingControls: (Boolean) -> Unit,
    onToggleFloatingWaveform: (Boolean) -> Unit,
    onOpenOverlaySettings: () -> Unit,
    onToggleAutoCheckUpdates: (Boolean) -> Unit,
    onToggleEnableUpdateDownload: (Boolean) -> Unit = {},
    onSaveUpdateRepo: (String) -> Unit,
    onCheckForUpdates: () -> Unit,
    updateDownloadState: UpdateDownloadState = UpdateDownloadState(),
    onDownloadUpdateApk: () -> Unit = {},
    onCancelUpdateDownload: () -> Unit = {},
    onInstallReadyApk: () -> Unit = {},
    onOpenInstallPermission: () -> Unit = {},
    onOpenReleaseUrl: (String) -> Unit,
    onToggleDeveloperLogging: (Boolean) -> Unit = {},
    onOpenPermissions: () -> Unit,
    onOpenLogs: () -> Unit,
    onOpenAbout: () -> Unit,
    hasPresetBackup: Boolean = false,
    presetFeedback: PresetStatusFeedback? = null,
    onExportPresetJson: () -> Unit = {},
    onImportPresetJson: () -> Unit = {},
    onRestorePresetBackup: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    BackHandler(onBack = onBack)

    val scaling = LocalAppScaling.current
    val uiScale = scaling.uiElementScale
    val appIconSize = (22f * scaling.appIconScale).dp

    // Staged DPI / scale state — applied ONLY when user explicitly taps Done / Selesai
    var pendingScalePreset by remember(settings.scalePreset) { mutableStateOf(settings.scalePreset) }
    var pendingAppIconScale by remember(settings.appIconScale) { mutableFloatStateOf(settings.appIconScale) }
    var pendingAudioIconScale by remember(settings.audioIconScale) { mutableFloatStateOf(settings.audioIconScale) }
    var pendingFontScale by remember(settings.fontScale) { mutableFloatStateOf(settings.fontScale) }
    var pendingUiScale by remember(settings.uiElementScale) { mutableFloatStateOf(settings.uiElementScale) }
    val hasPendingScaleChanges = pendingScalePreset != settings.scalePreset ||
        abs(pendingAppIconScale - settings.appIconScale) > 0.005f ||
        abs(pendingAudioIconScale - settings.audioIconScale) > 0.005f ||
        abs(pendingFontScale - settings.fontScale) > 0.005f ||
        abs(pendingUiScale - settings.uiElementScale) > 0.005f

    // Staged background blur & box color/brightness — applied ONLY on Done / Selesai
    var pendingBlurPercent by remember(settings.backgroundBlurPercent) {
        mutableIntStateOf(settings.backgroundBlurPercent)
    }
    val hasPendingBlurChanges = pendingBlurPercent != settings.backgroundBlurPercent

    var pendingBoxBlur by remember(settings.boxBlur) {
        mutableFloatStateOf(settings.boxBlur)
    }

    var showDebugConfirmDialog by remember { mutableStateOf(false) }

    val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 680.dp),
            contentPadding = PaddingValues(
                start = (18f * uiScale).dp,
                end = (18f * uiScale).dp,
                top = 10.dp,
                bottom = 108.dp + navBarBottom
            ),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Top bar
            item(key = "topbar") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(R.string.settings_title),
                        style = MaterialTheme.typography.headlineMedium,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                }
            }

            // 3.1 Appearance Settings
            item(key = "appearance") {
                SettingsCard(
                    icon = Icons.Outlined.Palette,
                    title = "Appearance",
                    subtitle = "Built-in studio templates or custom JPG/PNG backdrop"
                ) {
                    val templates = listOf(
                        BackgroundTemplate.CLEAN,
                        BackgroundTemplate.DARK,
                        BackgroundTemplate.DARK_AMOLED,
                        BackgroundTemplate.LIGHT
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        templates.forEach { tpl ->
                            val selected = settings.backgroundTemplate == tpl
                            FilterChip(
                                selected = selected,
                                onClick = { onSelectTemplate(tpl) },
                                label = { Text(tpl.label) },
                                leadingIcon = {
                                    Box(
                                        modifier = Modifier
                                            .size(16.dp)
                                            .clip(CircleShape)
                                            .background(Color(tpl.colorHex))
                                            .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape)
                                    )
                                },
                                modifier = Modifier.testTag("template_${tpl.name.lowercase()}")
                            )
                        }
                    }

                    Spacer(Modifier.height(10.dp))

                    // Custom Image Picker Row + "Use Image" button when another template is active
                    if (settings.customBackgroundPath != null && settings.backgroundTemplate != BackgroundTemplate.CUSTOM) {
                        Button(
                            onClick = onUseCustomImage,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("use_background_image_button")
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Image,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.action_use_image))
                        }
                        Spacer(Modifier.height(8.dp))
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        FilledTonalButton(
                            onClick = onPickCustomImage,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("import_background_button")
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Image,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = if (settings.customBackgroundPath != null) {
                                    stringResource(R.string.action_replace_image)
                                } else {
                                    stringResource(R.string.action_import_image)
                                }
                            )
                        }
                        if (settings.customBackgroundPath != null) {
                            OutlinedButton(
                                onClick = onRemoveCustomImage,
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = SignalCoral),
                                modifier = Modifier.testTag("remove_background_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.DeleteOutline,
                                    contentDescription = "Remove custom background",
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(Modifier.width(4.dp))
                                Text(stringResource(R.string.action_remove))
                            }
                        }
                    }

                    Spacer(Modifier.height(10.dp))

                    // Independent Theme Accent Color HSV Spectrum (collapsed under "Selebihnya", commit on "Selesai")
                    ColorSpectrumSection(
                        title = stringResource(R.string.settings_theme_hsv_title),
                        enabled = settings.useCustomThemeColor,
                        hue = settings.themeHue,
                        saturation = settings.themeSaturation,
                        value = settings.themeValue,
                        testTagPrefix = "theme",
                        onToggleEnabled = { enabled ->
                            onThemeColorChange(enabled, settings.themeHue, settings.themeSaturation, settings.themeValue)
                        },
                        onApplyColor = { hue, sat, value ->
                            onThemeColorChange(true, hue, sat, value)
                        }
                    )

                    // Background Blur Slider (staged safely until Done / Selesai; active only on custom image)
                    if (settings.backgroundTemplate == BackgroundTemplate.CUSTOM && settings.customBackgroundPath != null) {
                        Spacer(Modifier.height(10.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "Background Blur",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "$pendingBlurPercent%",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        Slider(
                            value = pendingBlurPercent.toFloat(),
                            onValueChange = { pendingBlurPercent = it.roundToInt().coerceIn(0, 100) },
                            valueRange = 0f..100f,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("background_blur_slider")
                        )
                        Text(
                            text = stringResource(R.string.motion_bg_active_hint),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = "Applies to the background image only. Foreground text, icons, and controls remain sharp.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (hasPendingBlurChanges) {
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = stringResource(R.string.settings_appearance_pending),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                            Spacer(Modifier.height(6.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedButton(
                                    onClick = { pendingBlurPercent = settings.backgroundBlurPercent },
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("cancel_blur_button")
                                ) {
                                    Text(stringResource(R.string.action_cancel))
                                }
                                Button(
                                    onClick = { onBlurChange(pendingBlurPercent) },
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("apply_blur_done_button")
                                ) {
                                    Text(stringResource(R.string.action_done))
                                }
                            }
                        }
                    }
                }
            }

            // Language Selection (English / Bahasa Indonesia)
            item(key = "language") {
                LanguageSettingsCard(
                    selectedLanguage = settings.language,
                    onSelectLanguage = onSelectLanguage
                )
            }

            // Box Color & Blur (1%–100% -> 0..24dp, staged until Done / Selesai)
            item(key = "box_style") {
                BoxStyleSettingsCard(
                    selectedPreset = settings.boxColorPreset,
                    selectedTemplate = settings.boxStyleTemplate,
                    brightness = pendingBoxBlur,
                    useCustomBoxColor = settings.useCustomBoxColor,
                    boxHue = settings.boxHue,
                    boxSaturation = settings.boxSaturation,
                    boxValue = settings.boxValue,
                    isCustomBackground = settings.backgroundTemplate == BackgroundTemplate.CUSTOM &&
                        settings.customBackgroundPath != null,
                    hasPendingChanges = abs(pendingBoxBlur - settings.boxBlur) > 0.005f,
                    onSelectPreset = { onSelectBoxColorPreset(it) },
                    onSelectTemplate = onSelectBoxStyleTemplate,
                    onBrightnessChange = { pendingBoxBlur = it },
                    onBoxCustomColorChange = onBoxCustomColorChange,
                    onApply = {
                        onBoxBlurChange(pendingBoxBlur)
                    },
                    onCancel = {
                        pendingBoxBlur = settings.boxBlur
                    }
                )
            }

            // 3.2 Animation Settings
            item(key = "animation") {
                SettingsCard(
                    icon = Icons.Outlined.Animation,
                    title = stringResource(R.string.settings_animations_title),
                    subtitle = stringResource(R.string.settings_animations_subtitle)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        AnimationPreset.entries.forEach { preset ->
                            val selected = settings.animationPreset == preset
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = if (selected) {
                                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)
                                } else {
                                    MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
                                },
                                border = BorderStroke(
                                    1.dp,
                                    if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable { onSelectAnimation(preset) }
                                    .testTag("anim_preset_${preset.name.lowercase()}")
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 14.dp, vertical = 12.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column {
                                        Text(
                                            text = preset.label,
                                            style = MaterialTheme.typography.titleMedium,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                        Text(
                                            text = if (preset.reducedMotion) {
                                                "${preset.targetFpsLabel} · Reduced motion enabled"
                                            } else {
                                                "${preset.targetFpsLabel} · Smooth spring curves"
                                            },
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    if (selected) {
                                        Text(
                                            text = "ACTIVE",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Low-Performance Visualizer Fallback Toggle
            item(key = "low_perf_visualizer") {
                GlassCard(
                    shape = RoundedCornerShape(GlassDefaults.CardCornerRadius),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Speed,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(appIconSize)
                            )
                            Column {
                                Text(
                                    text = "Low-Performance Visualizer",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = "Replaces the compact waveform bars with a lightweight RMS bar to lower CPU/GPU load.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        Switch(
                            checked = settings.lowPerformanceVisualizer,
                            onCheckedChange = onToggleLowPerfVisualizer,
                            modifier = Modifier.testTag("low_perf_visualizer_switch")
                        )
                    }
                }
            }

            // Audio Visualization Mode, Scroll Direction, FFT & Styling
            item(key = "audio_visualization") {
                AudioVisualizationSettingsCard(
                    visualization = settings.visualization,
                    onUpdate = onUpdateVisualization
                )
            }

            // 3.3 Audio Quality Popup Trigger
            item(key = "audio_quality") {
                NavigationSettingsRow(
                    icon = Icons.Outlined.GraphicEq,
                    title = "Audio Quality & Codec",
                    subtitle = "${settings.audioQualityPreset.label} · ${settings.audioQualityPreset.codecLabel} (${settings.audioQualityPreset.compressionTag}, ${settings.audioQualityPreset.bitrateKbps} kbps)",
                    testTag = "open_audio_quality_button",
                    onClick = onOpenQualityDialog
                )
            }

            // 3.4 UI Scaling / DPI Settings (staged safely until user taps Done / Selesai)
            item(key = "ui_scaling") {
                SettingsCard(
                    icon = Icons.Outlined.TextFields,
                    title = stringResource(R.string.settings_scaling_title),
                    subtitle = stringResource(R.string.settings_scaling_subtitle)
                ) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        ScalePreset.entries.forEach { preset ->
                            FilterChip(
                                selected = pendingScalePreset == preset,
                                onClick = {
                                    pendingScalePreset = preset
                                    if (preset != ScalePreset.CUSTOM) {
                                        val safe = preset.factor.coerceIn(0.70f, 1.35f)
                                        pendingAppIconScale = safe
                                        pendingAudioIconScale = safe
                                        pendingFontScale = safe
                                        pendingUiScale = safe
                                    }
                                },
                                label = { Text(preset.label) },
                                modifier = Modifier.testTag("scale_preset_${preset.name.lowercase()}")
                            )
                        }
                    }

                    Spacer(Modifier.height(10.dp))

                    ScaleSliderRow(
                        label = "Application Icons",
                        value = pendingAppIconScale,
                        testTag = "scale_app_icons_slider",
                        onChange = {
                            pendingScalePreset = ScalePreset.CUSTOM
                            pendingAppIconScale = it
                        }
                    )
                    ScaleSliderRow(
                        label = "Audio Icons",
                        value = pendingAudioIconScale,
                        testTag = "scale_audio_icons_slider",
                        onChange = {
                            pendingScalePreset = ScalePreset.CUSTOM
                            pendingAudioIconScale = it
                        }
                    )
                    ScaleSliderRow(
                        label = "Font Sizes",
                        value = pendingFontScale,
                        testTag = "scale_font_slider",
                        onChange = {
                            pendingScalePreset = ScalePreset.CUSTOM
                            pendingFontScale = it.coerceIn(0.70f, 1.35f)
                        }
                    )
                    ScaleSliderRow(
                        label = "General UI Elements",
                        value = pendingUiScale,
                        testTag = "scale_ui_slider",
                        onChange = {
                            pendingScalePreset = ScalePreset.CUSTOM
                            pendingUiScale = it
                        }
                    )

                    if (hasPendingScaleChanges) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = stringResource(R.string.settings_scaling_pending),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Spacer(Modifier.height(6.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = {
                                    pendingScalePreset = settings.scalePreset
                                    pendingAppIconScale = settings.appIconScale
                                    pendingAudioIconScale = settings.audioIconScale
                                    pendingFontScale = settings.fontScale
                                    pendingUiScale = settings.uiElementScale
                                },
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("cancel_dpi_button")
                            ) {
                                Text(stringResource(R.string.action_cancel))
                            }
                            Button(
                                onClick = {
                                    if (pendingScalePreset != ScalePreset.CUSTOM) {
                                        onSelectScalePreset(pendingScalePreset)
                                    } else {
                                        onCustomScaleChange(
                                            pendingAppIconScale,
                                            pendingAudioIconScale,
                                            pendingFontScale.coerceIn(0.70f, 1.35f),
                                            pendingUiScale
                                        )
                                    }
                                },
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("apply_dpi_done_button")
                            ) {
                                Text(stringResource(R.string.action_done))
                            }
                        }
                    }
                }
            }

            // Floating Quick Control Toggle
            item(key = "floating_controls") {
                GlassCard(
                    shape = RoundedCornerShape(GlassDefaults.CardCornerRadius),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Layers,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(appIconSize)
                                )
                                Column {
                                    Text(
                                        text = "Floating Quick Control",
                                        style = MaterialTheme.typography.titleMedium,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = if (isOverlayPermissionGranted) {
                                            "Compact draggable bubble that expands into Start/Resume, Pause, Stop, and Waveform controls."
                                        } else {
                                            "Requires 'Display over other apps' permission before showing overlay."
                                        },
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            Switch(
                                checked = settings.floatingControlsEnabled,
                                onCheckedChange = onToggleFloatingControls,
                                modifier = Modifier.testTag("floating_controls_switch")
                            )
                        }

                        if (isOverlayPermissionGranted) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "Floating Waveform",
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = "Compact draggable live PCM waveform over other apps with smooth edge docking.",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Switch(
                                    checked = settings.floatingWaveformVisible,
                                    onCheckedChange = onToggleFloatingWaveform,
                                    modifier = Modifier.testTag("floating_waveform_switch")
                                )
                            }
                        } else {
                            OutlinedButton(
                                onClick = onOpenOverlaySettings,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("open_overlay_settings_button")
                            ) {
                                Text("Open Overlay Settings")
                            }
                        }
                    }
                }
            }

            // Preset JSON Export / Import (strict allowlist + validation + auto-backup)
            item(key = "preset_backup") {
                PresetBackupSettingsCard(
                    hasBackup = hasPresetBackup,
                    statusFeedback = presetFeedback,
                    onExportJson = onExportPresetJson,
                    onImportJson = onImportPresetJson,
                    onRestoreBackup = onRestorePresetBackup
                )
            }

            // 3.5 Permissions Manager
            item(key = "permissions_nav") {
                NavigationSettingsRow(
                    icon = Icons.Outlined.Security,
                    title = stringResource(R.string.settings_permissions_title),
                    subtitle = stringResource(R.string.settings_permissions_subtitle),
                    testTag = "open_permissions_button",
                    onClick = onOpenPermissions
                )
            }

            // GitHub Releases Background Update Check
            item(key = "github_updates") {
                GitHubUpdatesSettingsCard(
                    autoCheckEnabled = settings.autoCheckUpdates,
                    enableUpdateDownload = settings.enableUpdateDownload,
                    repoSlug = settings.updateRepo,
                    updateResult = updateResult,
                    downloadState = updateDownloadState,
                    onToggleAutoCheck = onToggleAutoCheckUpdates,
                    onToggleEnableDownload = onToggleEnableUpdateDownload,
                    onSaveRepo = onSaveUpdateRepo,
                    onCheckNow = onCheckForUpdates,
                    onDownloadUpdate = onDownloadUpdateApk,
                    onCancelDownload = onCancelUpdateDownload,
                    onInstallReadyApk = onInstallReadyApk,
                    onOpenInstallPermission = onOpenInstallPermission,
                    onOpenReleaseUrl = onOpenReleaseUrl
                )
            }

            // Developer Menu: Logging (Default OFF)
            item(key = "developer_logging") {
                SettingsCard(
                    icon = Icons.Outlined.BugReport,
                    title = stringResource(R.string.settings_dev_logging_title),
                    subtitle = stringResource(R.string.settings_dev_logging_subtitle)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = stringResource(R.string.settings_dev_logging_warning),
                            style = MaterialTheme.typography.labelSmall,
                            color = SignalCoral,
                            modifier = Modifier
                                .weight(1f)
                                .padding(end = 12.dp)
                        )
                        Switch(
                            checked = settings.developerLoggingEnabled,
                            onCheckedChange = { checked ->
                                if (checked && !settings.developerLoggingEnabled) {
                                    showDebugConfirmDialog = true
                                } else {
                                    onToggleDeveloperLogging(false)
                                }
                            },
                            modifier = Modifier.testTag("developer_logging_switch")
                        )
                    }
                }
            }

            // Bug Report & Diagnostic Logs
            item(key = "logs_nav") {
                NavigationSettingsRow(
                    icon = Icons.Outlined.Article,
                    title = stringResource(R.string.settings_bug_report_title),
                    subtitle = stringResource(R.string.settings_bug_report_subtitle),
                    testTag = "settings_open_logs_button",
                    onClick = onOpenLogs
                )
            }

            // About
            item(key = "about_nav") {
                NavigationSettingsRow(
                    icon = Icons.Outlined.Info,
                    title = stringResource(R.string.settings_about_title),
                    subtitle = stringResource(R.string.settings_about_subtitle),
                    testTag = "open_about_button",
                    onClick = onOpenAbout
                )
            }
        }
    }

    if (showDebugConfirmDialog) {
        GlassAnimatedPopupDialog(
            onDismissRequest = { showDebugConfirmDialog = false }
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = stringResource(R.string.dev_logging_confirm_title),
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = stringResource(R.string.dev_logging_confirm_body),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = { showDebugConfirmDialog = false },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("dev_logging_cancel_button")
                    ) {
                        Text(stringResource(R.string.action_cancel))
                    }
                    Button(
                        onClick = {
                            showDebugConfirmDialog = false
                            onToggleDeveloperLogging(true)
                        },
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = SignalCoral,
                            contentColor = Color.White
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("dev_logging_confirm_button")
                    ) {
                        Text(stringResource(R.string.dev_logging_confirm_yes))
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    content: @Composable () -> Unit
) {
    GlassCard(
        shape = RoundedCornerShape(GlassDefaults.CardCornerRadius),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size((22f * LocalAppScaling.current.appIconScale).dp)
                )
                Column {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            content()
        }
    }
}

@Composable
private fun NavigationSettingsRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    testTag: String,
    onClick: () -> Unit
) {
    GlassCard(
        shape = RoundedCornerShape(GlassDefaults.CardCornerRadius),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(GlassDefaults.CardCornerRadius))
            .clickable(onClick = onClick)
            .testTag(testTag)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size((22f * LocalAppScaling.current.appIconScale).dp)
            )
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun ScaleSliderRow(
    label: String,
    value: Float,
    testTag: String,
    onChange: (Float) -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = "${(value * 100f).roundToInt()}%",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary
            )
        }
        Slider(
            value = value,
            onValueChange = onChange,
            valueRange = 0.70f..1.40f,
            modifier = Modifier
                .fillMaxWidth()
                .testTag(testTag)
        )
    }
}
