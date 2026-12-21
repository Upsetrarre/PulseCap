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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.TextFields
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
import com.recordingaudio.saz.model.BackgroundTemplate
import com.recordingaudio.saz.model.ScalePreset
import com.recordingaudio.saz.model.UserSettings
import com.recordingaudio.saz.model.VisualizationSettings
import com.recordingaudio.saz.ui.components.AudioVisualizationSettingsCard
import com.recordingaudio.saz.ui.theme.LocalAppScaling
import com.recordingaudio.saz.ui.theme.SignalCoral
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    settings: UserSettings,
    isOverlayPermissionGranted: Boolean,
    onBack: () -> Unit,
    onSelectTemplate: (BackgroundTemplate) -> Unit,
    onPickCustomImage: () -> Unit,
    onRemoveCustomImage: () -> Unit,
    onBlurChange: (Int) -> Unit,
    onSelectAnimation: (AnimationPreset) -> Unit,
    onToggleLowPerfVisualizer: (Boolean) -> Unit,
    onUpdateVisualization: (VisualizationSettings) -> Unit,
    onOpenQualityDialog: () -> Unit,
    onSelectScalePreset: (ScalePreset) -> Unit,
    onCustomScaleChange: (appIcon: Float, audioIcon: Float, font: Float, ui: Float) -> Unit,
    onToggleFloatingControls: (Boolean) -> Unit,
    onToggleFloatingWaveform: (Boolean) -> Unit,
    onOpenOverlaySettings: () -> Unit,
    onOpenPermissions: () -> Unit,
    onOpenLogs: () -> Unit,
    onOpenAbout: () -> Unit,
    modifier: Modifier = Modifier
) {
    BackHandler(onBack = onBack)

    val scaling = LocalAppScaling.current
    val uiScale = scaling.uiElementScale
    val appIconSize = (22f * scaling.appIconScale).dp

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
                bottom = 36.dp
            ),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Top bar
            item(key = "topbar") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.testTag("settings_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = stringResource(R.string.cd_back),
                            tint = MaterialTheme.colorScheme.onBackground,
                            modifier = Modifier.size(appIconSize)
                        )
                    }
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = "Settings",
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

                    // Custom Image Picker Row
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
                                text = if (settings.customBackgroundPath != null) "Replace Image" else "Import JPG / PNG"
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
                                Text("Remove")
                            }
                        }
                    }

                    // Background Blur Slider (active when custom image is selected)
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
                                text = "${settings.backgroundBlurPercent}%",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        Slider(
                            value = settings.backgroundBlurPercent.toFloat(),
                            onValueChange = { onBlurChange(it.roundToInt()) },
                            valueRange = 0f..100f,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("background_blur_slider")
                        )
                        Text(
                            text = "Applies to the background image only. Foreground text, icons, and controls remain sharp.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            // 3.2 Animation Settings
            item(key = "animation") {
                SettingsCard(
                    icon = Icons.Outlined.Animation,
                    title = "Animations",
                    subtitle = "Targets device refresh rate without unnecessary background churn"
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
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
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

            // 3.4 UI Scaling / DPI Settings
            item(key = "ui_scaling") {
                SettingsCard(
                    icon = Icons.Outlined.TextFields,
                    title = "UI Scaling / DPI",
                    subtitle = "App-local scaling only; system display density stays unchanged"
                ) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        ScalePreset.entries.forEach { preset ->
                            FilterChip(
                                selected = settings.scalePreset == preset,
                                onClick = { onSelectScalePreset(preset) },
                                label = { Text(preset.label) },
                                modifier = Modifier.testTag("scale_preset_${preset.name.lowercase()}")
                            )
                        }
                    }

                    Spacer(Modifier.height(10.dp))

                    ScaleSliderRow(
                        label = "Application Icons",
                        value = settings.appIconScale,
                        testTag = "scale_app_icons_slider",
                        onChange = {
                            onCustomScaleChange(it, settings.audioIconScale, settings.fontScale, settings.uiElementScale)
                        }
                    )
                    ScaleSliderRow(
                        label = "Audio Icons",
                        value = settings.audioIconScale,
                        testTag = "scale_audio_icons_slider",
                        onChange = {
                            onCustomScaleChange(settings.appIconScale, it, settings.fontScale, settings.uiElementScale)
                        }
                    )
                    ScaleSliderRow(
                        label = "Font Sizes",
                        value = settings.fontScale,
                        testTag = "scale_font_slider",
                        onChange = {
                            onCustomScaleChange(settings.appIconScale, settings.audioIconScale, it, settings.uiElementScale)
                        }
                    )
                    ScaleSliderRow(
                        label = "General UI Elements",
                        value = settings.uiElementScale,
                        testTag = "scale_ui_slider",
                        onChange = {
                            onCustomScaleChange(settings.appIconScale, settings.audioIconScale, settings.fontScale, it)
                        }
                    )
                }
            }

            // Floating Quick Control Toggle
            item(key = "floating_controls") {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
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

            // 3.5 Permissions Manager
            item(key = "permissions_nav") {
                NavigationSettingsRow(
                    icon = Icons.Outlined.Security,
                    title = "Application Permissions",
                    subtitle = "Microphone, Notifications, Battery usage, Display over other apps",
                    testTag = "open_permissions_button",
                    onClick = onOpenPermissions
                )
            }

            // Diagnostic Logs
            item(key = "logs_nav") {
                NavigationSettingsRow(
                    icon = Icons.Outlined.Article,
                    title = "Application Logs",
                    subtitle = "Local rotating logs in Documents/com.recordingaudio.saz/",
                    testTag = "settings_open_logs_button",
                    onClick = onOpenLogs
                )
            }

            // About
            item(key = "about_nav") {
                NavigationSettingsRow(
                    icon = Icons.Outlined.Info,
                    title = "About PulseCap",
                    subtitle = "Credits, repository attribution, license, and version",
                    testTag = "open_about_button",
                    onClick = onOpenAbout
                )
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
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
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
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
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
