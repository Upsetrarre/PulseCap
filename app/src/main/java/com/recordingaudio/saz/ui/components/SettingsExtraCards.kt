package com.recordingaudio.saz.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.recordingaudio.saz.BuildConfig
import com.recordingaudio.saz.R
import com.recordingaudio.saz.model.AppLanguage
import com.recordingaudio.saz.model.BoxColorPreset
import com.recordingaudio.saz.model.BoxStyleTemplate
import com.recordingaudio.saz.model.UpdateCheckResult
import com.recordingaudio.saz.model.UpdateDownloadState
import com.recordingaudio.saz.ui.theme.BoxStyleState
import com.recordingaudio.saz.ui.theme.LocalAppScaling
import com.recordingaudio.saz.ui.theme.LocalBoxStyleState
import com.recordingaudio.saz.ui.theme.MAX_BOX_BLUR
import com.recordingaudio.saz.ui.theme.MIN_BOX_BLUR
import com.recordingaudio.saz.ui.theme.StatusEmerald
import com.recordingaudio.saz.ui.theme.boxBlurToDp
import com.recordingaudio.saz.ui.theme.boxBlurToFallbackAlpha
import com.recordingaudio.saz.ui.theme.resolveBoxSurface
import java.util.Locale
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LanguageSettingsCard(
    selectedLanguage: AppLanguage,
    onSelectLanguage: (AppLanguage) -> Unit,
    modifier: Modifier = Modifier
) {
    val iconSize = (22f * LocalAppScaling.current.appIconScale).dp
    GlassCard(
        shape = RoundedCornerShape(GlassDefaults.CardCornerRadius),
        modifier = modifier
            .fillMaxWidth()
            .testTag("language_settings_card")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = Icons.Outlined.Language,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(iconSize)
                )
                Column {
                    Text(
                        text = stringResource(R.string.settings_language_title),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = stringResource(R.string.settings_language_subtitle),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                AppLanguage.entries.forEach { lang ->
                    FilterChip(
                        selected = selectedLanguage == lang,
                        onClick = { onSelectLanguage(lang) },
                        label = { Text(lang.label) },
                        modifier = Modifier.testTag("language_option_${lang.name.lowercase()}")
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BoxStyleSettingsCard(
    selectedPreset: BoxColorPreset,
    selectedTemplate: BoxStyleTemplate = BoxStyleTemplate.SMOKED,
    brightness: Float,
    useCustomBoxColor: Boolean = false,
    boxHue: Float = 220f,
    boxSaturation: Float = 0.38f,
    boxValue: Float = 0.28f,
    isCustomBackground: Boolean = false,
    hasPendingChanges: Boolean = false,
    onSelectPreset: (BoxColorPreset) -> Unit,
    onSelectTemplate: (BoxStyleTemplate) -> Unit = {},
    onBrightnessChange: (Float) -> Unit,
    onBoxCustomColorChange: (enabled: Boolean, hue: Float, saturation: Float, value: Float) -> Unit = { _, _, _, _ -> },
    onApply: () -> Unit = {},
    onCancel: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val iconSize = (22f * LocalAppScaling.current.appIconScale).dp
    val clampedBlur = brightness.coerceIn(MIN_BOX_BLUR, MAX_BOX_BLUR)
    val previewBlurDp = if (selectedTemplate == BoxStyleTemplate.STATIC) 0.dp else boxBlurToDp(clampedBlur)
    val previewPalette = resolveBoxSurface(
        baseSurface = MaterialTheme.colorScheme.surface,
        baseSurfaceHigh = MaterialTheme.colorScheme.surfaceVariant,
        baseOnSurface = MaterialTheme.colorScheme.onSurface,
        baseOnSecondary = MaterialTheme.colorScheme.onSurfaceVariant,
        baseOutline = MaterialTheme.colorScheme.outlineVariant,
        preset = selectedPreset,
        brightness = clampedBlur,
        isCustomBackground = isCustomBackground,
        template = selectedTemplate,
        useCustomBoxColor = useCustomBoxColor,
        boxHue = boxHue,
        boxSaturation = boxSaturation,
        boxValue = boxValue
    )
    val previewBoxStyle = BoxStyleState(
        template = selectedTemplate,
        useCustomBoxColor = useCustomBoxColor,
        boxHue = boxHue,
        boxSaturation = boxSaturation,
        boxValue = boxValue,
        isLightPreset = !useCustomBoxColor && selectedPreset.isLight
    )

    GlassCard(
        shape = RoundedCornerShape(GlassDefaults.CardCornerRadius),
        modifier = modifier
            .fillMaxWidth()
            .testTag("box_style_settings_card")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = Icons.Outlined.Palette,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(iconSize)
                )
                Column {
                    Text(
                        text = stringResource(R.string.settings_box_style_title),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = stringResource(R.string.settings_box_style_subtitle),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // Live mini preview box reflecting the PENDING template, preset, HSV & blur
            CompositionLocalProvider(LocalBoxStyleState provides previewBoxStyle) {
                GlassContainer(
                    shape = RoundedCornerShape(12.dp),
                    fillColor = if (selectedPreset == BoxColorPreset.DEFAULT && !useCustomBoxColor && selectedTemplate == BoxStyleTemplate.SMOKED) {
                        Color(0xFF0F141E).copy(alpha = boxBlurToFallbackAlpha(clampedBlur) * 0.85f)
                    } else {
                        previewPalette.surface
                    },
                    borderColor = previewPalette.outlineVariant,
                    blurRadius = previewBlurDp,
                    shadowElevation = 0.dp,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = stringResource(R.string.settings_box_preview),
                            style = MaterialTheme.typography.bodyMedium,
                            color = previewPalette.onSurface
                        )
                        val modeDetail = if (selectedTemplate == BoxStyleTemplate.STATIC) {
                            "${selectedTemplate.label} · 100%"
                        } else {
                            "${selectedTemplate.label} · ${(clampedBlur * 100f).roundToInt()}% (${String.format(Locale.US, "%.0f", previewBlurDp.value)} dp)"
                        }
                        Text(
                            text = modeDetail,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }

            // Box Surface Template Selector (Smoked / Glass / Static Color)
            Text(
                text = stringResource(R.string.settings_box_template_label),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                BoxStyleTemplate.entries.forEach { tpl ->
                    FilterChip(
                        selected = selectedTemplate == tpl,
                        onClick = { onSelectTemplate(tpl) },
                        label = {
                            Text(
                                when (tpl) {
                                    BoxStyleTemplate.SMOKED -> stringResource(R.string.box_template_smoked)
                                    BoxStyleTemplate.GLASS -> stringResource(R.string.box_template_glass)
                                    BoxStyleTemplate.STATIC -> stringResource(R.string.box_template_static)
                                }
                            )
                        },
                        modifier = Modifier.testTag("box_template_${tpl.name.lowercase()}")
                    )
                }
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                BoxColorPreset.entries.forEach { preset ->
                    val selected = selectedPreset == preset
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .clickable { onSelectPreset(preset) }
                            .testTag("box_color_${preset.name.lowercase()}"),
                        contentAlignment = Alignment.Center
                    ) {
                        Box(
                            modifier = Modifier
                                .size(30.dp)
                                .clip(CircleShape)
                                .background(Color(preset.colorHex))
                                .then(
                                    if (selected) {
                                        Modifier.border(2.5.dp, MaterialTheme.colorScheme.primary, CircleShape)
                                    } else {
                                        Modifier.border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape)
                                    }
                                )
                        )
                    }
                }
            }

            ColorSpectrumSection(
                title = stringResource(R.string.settings_box_hsv_title),
                enabled = useCustomBoxColor,
                hue = boxHue,
                saturation = boxSaturation,
                value = boxValue,
                testTagPrefix = "box",
                onToggleEnabled = { enabled ->
                    onBoxCustomColorChange(enabled, boxHue, boxSaturation, boxValue)
                },
                onApplyColor = { hue, sat, value ->
                    onBoxCustomColorChange(true, hue, sat, value)
                }
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (selectedTemplate == BoxStyleTemplate.STATIC) {
                        stringResource(R.string.settings_box_static_tone)
                    } else {
                        stringResource(R.string.settings_box_brightness)
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = if (selectedTemplate == BoxStyleTemplate.STATIC) {
                        "${(clampedBlur * 100f).roundToInt()}% (Solid)"
                    } else {
                        "${(clampedBlur * 100f).roundToInt()}% · ${String.format(Locale.US, "%.1f", previewBlurDp.value)} dp"
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            Slider(
                value = clampedBlur,
                onValueChange = { onBrightnessChange(it.coerceIn(MIN_BOX_BLUR, MAX_BOX_BLUR)) },
                valueRange = MIN_BOX_BLUR..MAX_BOX_BLUR,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("box_blur_slider")
            )

            if (hasPendingChanges) {
                Text(
                    text = stringResource(R.string.settings_appearance_pending),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = onCancel,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("cancel_box_style_button")
                    ) {
                        Text(stringResource(R.string.action_cancel))
                    }
                    Button(
                        onClick = onApply,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("apply_box_style_done_button")
                    ) {
                        Text(stringResource(R.string.action_done))
                    }
                }
            }
        }
    }
}

@Composable
fun GitHubUpdatesSettingsCard(
    autoCheckEnabled: Boolean,
    enableUpdateDownload: Boolean = false,
    repoSlug: String,
    updateResult: UpdateCheckResult,
    downloadState: UpdateDownloadState = UpdateDownloadState(),
    onToggleAutoCheck: (Boolean) -> Unit,
    onToggleEnableDownload: (Boolean) -> Unit = {},
    @Suppress("UNUSED_PARAMETER") onSaveRepo: (String) -> Unit = {},
    onCheckNow: () -> Unit,
    onDownloadUpdate: () -> Unit = {},
    onCancelDownload: () -> Unit = {},
    onInstallReadyApk: () -> Unit = {},
    onOpenInstallPermission: () -> Unit = {},
    onOpenReleaseUrl: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val iconSize = (22f * LocalAppScaling.current.appIconScale).dp

    GlassCard(
        shape = RoundedCornerShape(GlassDefaults.CardCornerRadius),
        modifier = modifier
            .fillMaxWidth()
            .testTag("github_updates_card")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = Icons.Outlined.SystemUpdate,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(iconSize)
                )
                Column {
                    Text(
                        text = stringResource(R.string.settings_updates_title),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = stringResource(R.string.settings_updates_subtitle),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = stringResource(R.string.settings_updates_auto),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f)
                )
                Switch(
                    checked = autoCheckEnabled,
                    onCheckedChange = onToggleAutoCheck,
                    modifier = Modifier.testTag("auto_check_updates_switch")
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                    Text(
                        text = stringResource(R.string.settings_updates_enable_download),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = stringResource(R.string.settings_updates_enable_download_note),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = enableUpdateDownload,
                    onCheckedChange = onToggleEnableDownload,
                    modifier = Modifier.testTag("enable_update_download_switch")
                )
            }

            OutlinedTextField(
                value = repoSlug,
                onValueChange = {},
                readOnly = true,
                enabled = false,
                label = { Text(stringResource(R.string.settings_updates_repo)) },
                supportingText = { Text("https://github.com/${repoSlug.trim()}/releases/") },
                trailingIcon = {
                    Icon(
                        imageVector = Icons.Outlined.Lock,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("update_repo_input")
            )

            // Current status line
            val statusText = when {
                updateResult.isChecking -> stringResource(R.string.settings_updates_checking)
                updateResult.isUpdateAvailable && updateResult.latestVersion != null ->
                    stringResource(R.string.settings_updates_available, updateResult.latestVersion)
                updateResult.errorMessage != null -> updateResult.errorMessage
                updateResult.checkedAtMs > 0L -> stringResource(R.string.settings_updates_up_to_date)
                else -> "v${BuildConfig.VERSION_NAME} (Build ${BuildConfig.BUILD_LABEL})"
            }
            val statusColor = when {
                updateResult.isUpdateAvailable -> StatusEmerald
                updateResult.errorMessage != null -> MaterialTheme.colorScheme.error
                else -> MaterialTheme.colorScheme.onSurfaceVariant
            }
            Text(
                text = statusText,
                style = MaterialTheme.typography.labelMedium,
                color = statusColor
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = { onCheckNow() },
                    enabled = !updateResult.isChecking && !downloadState.isDownloading,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("check_updates_button")
                ) {
                    if (updateResult.isChecking) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary
                        )
                    } else {
                        Text(stringResource(R.string.action_check_now))
                    }
                }

                val releaseUrl = updateResult.releaseUrl
                if (updateResult.isUpdateAvailable && !releaseUrl.isNullOrBlank()) {
                    OutlinedButton(
                        onClick = { onOpenReleaseUrl(releaseUrl) },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("open_github_release_button")
                    ) {
                        Text(stringResource(R.string.action_open_github))
                    }
                }
            }

            if (enableUpdateDownload) {
                if (downloadState.isDownloading) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (downloadState.totalBytes > 0L) {
                            LinearProgressIndicator(
                                progress = { downloadState.progress },
                                modifier = Modifier.fillMaxWidth()
                            )
                        } else {
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        }
                        val progressMb = "%.1f MB".format(downloadState.downloadedBytes / (1024f * 1024f))
                        val totalMb = if (downloadState.totalBytes > 0L) {
                            " / %.1f MB".format(downloadState.totalBytes / (1024f * 1024f))
                        } else {
                            ""
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "${stringResource(R.string.settings_updates_downloading)} $progressMb$totalMb",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            OutlinedButton(
                                onClick = onCancelDownload,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.testTag("cancel_update_download_button")
                            ) {
                                Text(stringResource(R.string.action_cancel))
                            }
                        }
                    }
                } else if (updateResult.isUpdateAvailable && !updateResult.apkAssetUrl.isNullOrBlank()) {
                    FilledTonalButton(
                        onClick = onDownloadUpdate,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("download_update_apk_button")
                    ) {
                        Text(
                            text = if (downloadState.readyApkPath != null) {
                                stringResource(R.string.settings_updates_redownload_apk)
                            } else {
                                stringResource(R.string.settings_updates_download_apk)
                            }
                        )
                    }
                }

                if (downloadState.readyApkPath != null && !downloadState.isDownloading) {
                    if (downloadState.needsInstallPermission) {
                        Button(
                            onClick = onOpenInstallPermission,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("grant_install_permission_button")
                        ) {
                            Text(stringResource(R.string.settings_updates_allow_install))
                        }
                    }
                    Button(
                        onClick = onInstallReadyApk,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("install_downloaded_apk_button")
                    ) {
                        Text(stringResource(R.string.settings_updates_install_now))
                    }
                }

                val feedback = downloadState.errorMessage ?: downloadState.statusMessage
                if (!feedback.isNullOrBlank()) {
                    Text(
                        text = feedback,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (downloadState.errorMessage != null) {
                            MaterialTheme.colorScheme.error
                        } else {
                            StatusEmerald
                        },
                        modifier = Modifier.testTag("update_download_status_text")
                    )
                }
            }
        }
    }
}
