package com.recordingaudio.saz.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Equalizer
import androidx.compose.material.icons.outlined.RestartAlt
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.recordingaudio.saz.R
import com.recordingaudio.saz.model.FrequencyUnit
import com.recordingaudio.saz.model.VisualizationColorPreset
import com.recordingaudio.saz.model.VisualizationMode
import com.recordingaudio.saz.model.VisualizationSettings
import com.recordingaudio.saz.model.WaveformScrollDirection
import com.recordingaudio.saz.ui.theme.LocalAppScaling
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Dedicated Settings → Audio Visualization card.
 * Changes apply immediately to both main and floating visualizations without restarting capture.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AudioVisualizationSettingsCard(
    visualization: VisualizationSettings,
    onUpdate: (VisualizationSettings) -> Unit,
    modifier: Modifier = Modifier
) {
    val scaling = LocalAppScaling.current
    val appIconSize = (22f * scaling.appIconScale).dp

    GlassCard(
        shape = RoundedCornerShape(GlassDefaults.CardCornerRadius),
        modifier = modifier
            .fillMaxWidth()
            .testTag("audio_visualization_settings_card")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Icon(
                    imageVector = Icons.Outlined.Equalizer,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(appIconSize)
                )
                Column {
                    Text(
                        text = stringResource(R.string.vis_title),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = stringResource(R.string.vis_subtitle),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // Visualization Mode Selector
            Text(
                text = stringResource(R.string.vis_mode),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                VisualizationMode.entries.forEach { mode ->
                    FilterChip(
                        selected = visualization.mode == mode,
                        onClick = { onUpdate(visualization.copy(mode = mode)) },
                        label = { Text(mode.label) },
                        modifier = Modifier.testTag("vis_mode_${mode.name.lowercase()}")
                    )
                }
            }

            // Unified RoundBars VN Preset settings (shared by Time-Domain & Stereo Waveform modes)
            if (visualization.mode != VisualizationMode.FREQUENCY_SPECTRUM) {
                Text(
                    text = stringResource(R.string.vis_scroll_direction),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    WaveformScrollDirection.entries.forEach { dir ->
                        FilterChip(
                            selected = visualization.scrollDirection == dir,
                            onClick = { onUpdate(visualization.copy(scrollDirection = dir)) },
                            label = { Text(dir.label) },
                            modifier = Modifier.testTag("vis_scroll_${dir.name.lowercase()}")
                        )
                    }
                }
                Text(
                    text = if (visualization.scrollDirection == WaveformScrollDirection.RIGHT_TO_LEFT) {
                        stringResource(R.string.vis_scroll_rtl_hint)
                    } else {
                        stringResource(R.string.vis_scroll_ltr_hint)
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "RoundBars VN Preset",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    TextButton(
                        onClick = {
                            onUpdate(
                                visualization.copy(
                                    vnBarCount = VisualizationSettings.DEFAULT_VN_BAR_COUNT,
                                    vnSensitivity = VisualizationSettings.DEFAULT_VN_SENSITIVITY,
                                    vnBarWidthPx = VisualizationSettings.DEFAULT_VN_BAR_WIDTH_PX,
                                    vnScrollSpeed = VisualizationSettings.DEFAULT_VN_SCROLL_SPEED,
                                    vnSilenceThreshold = VisualizationSettings.DEFAULT_VN_SILENCE_THRESHOLD,
                                    vnSmoothing = VisualizationSettings.DEFAULT_VN_SMOOTHING
                                )
                            )
                        },
                        modifier = Modifier.testTag("vis_reset_vn_preset_button")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.RestartAlt,
                            contentDescription = "Reset RoundBars VN preset",
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = " Reset",
                            style = MaterialTheme.typography.labelMedium
                        )
                    }
                }

                // 1. Jumlah Batang (even values 24..120, dots every 12 even milestone)
                EvenDotPresetSliderRow(
                    label = "Jumlah Batang",
                    valueText = "${visualization.vnBarCount}",
                    value = visualization.vnBarCount.toFloat(),
                    range = VisualizationSettings.MIN_VN_BAR_COUNT.toFloat()..VisualizationSettings.MAX_VN_BAR_COUNT.toFloat(),
                    evenTickValues = listOf(24f, 36f, 48f, 60f, 72f, 84f, 96f, 108f, 120f),
                    testTag = "vis_vn_bar_count_slider",
                    onChange = { raw ->
                        val even = ((raw / 2f).roundToInt() * 2)
                            .coerceIn(VisualizationSettings.MIN_VN_BAR_COUNT, VisualizationSettings.MAX_VN_BAR_COUNT)
                        onUpdate(visualization.copy(vnBarCount = even))
                    }
                )

                // 2. Sensitivitas (0.2..2.0, step 0.1, dots on even tenths 0.2, 0.4, ..., 2.0)
                EvenDotPresetSliderRow(
                    label = "Sensitivitas",
                    valueText = String.format(Locale.US, "%.1f", visualization.vnSensitivity),
                    value = visualization.vnSensitivity,
                    range = VisualizationSettings.MIN_VN_SENSITIVITY..VisualizationSettings.MAX_VN_SENSITIVITY,
                    evenTickValues = listOf(0.2f, 0.4f, 0.6f, 0.8f, 1.0f, 1.2f, 1.4f, 1.6f, 1.8f, 2.0f),
                    testTag = "vis_vn_sensitivity_slider",
                    onChange = { raw ->
                        val snapped = ((raw * 10f).roundToInt() / 10f)
                            .coerceIn(VisualizationSettings.MIN_VN_SENSITIVITY, VisualizationSettings.MAX_VN_SENSITIVITY)
                        onUpdate(visualization.copy(vnSensitivity = snapped))
                    }
                )

                // 3. Tebal Batang (1.0..8.0 px, step 0.5, dots on even integers 2, 4, 6, 8)
                EvenDotPresetSliderRow(
                    label = "Tebal Batang",
                    valueText = "${String.format(Locale.US, "%.1f", visualization.vnBarWidthPx)} px",
                    value = visualization.vnBarWidthPx,
                    range = VisualizationSettings.MIN_VN_BAR_WIDTH_PX..VisualizationSettings.MAX_VN_BAR_WIDTH_PX,
                    evenTickValues = listOf(2f, 4f, 6f, 8f),
                    testTag = "vis_vn_bar_width_slider",
                    onChange = { raw ->
                        val snapped = ((raw * 2f).roundToInt() / 2f)
                            .coerceIn(VisualizationSettings.MIN_VN_BAR_WIDTH_PX, VisualizationSettings.MAX_VN_BAR_WIDTH_PX)
                        onUpdate(visualization.copy(vnBarWidthPx = snapped))
                    }
                )

                // 4. Kecepatan Aliran (1..8 pt/frame, dots on even integers 2, 4, 6, 8)
                EvenDotPresetSliderRow(
                    label = "Kecepatan Aliran",
                    valueText = "${visualization.vnScrollSpeed} pt/f",
                    value = visualization.vnScrollSpeed.toFloat(),
                    range = VisualizationSettings.MIN_VN_SCROLL_SPEED.toFloat()..VisualizationSettings.MAX_VN_SCROLL_SPEED.toFloat(),
                    evenTickValues = listOf(2f, 4f, 6f, 8f),
                    testTag = "vis_vn_scroll_speed_slider",
                    onChange = { raw ->
                        val snapped = raw.roundToInt()
                            .coerceIn(VisualizationSettings.MIN_VN_SCROLL_SPEED, VisualizationSettings.MAX_VN_SCROLL_SPEED)
                        onUpdate(visualization.copy(vnScrollSpeed = snapped))
                    }
                )

                // 5. Ambang Senyap (0.000..0.060, step 0.005, dots on even hundredths 0.00, 0.02, 0.04, 0.06)
                EvenDotPresetSliderRow(
                    label = "Ambang Senyap",
                    valueText = String.format(Locale.US, "%.3f", visualization.vnSilenceThreshold),
                    value = visualization.vnSilenceThreshold,
                    range = VisualizationSettings.MIN_VN_SILENCE_THRESHOLD..VisualizationSettings.MAX_VN_SILENCE_THRESHOLD,
                    evenTickValues = listOf(0.0f, 0.02f, 0.04f, 0.06f),
                    testTag = "vis_vn_silence_threshold_slider",
                    onChange = { raw ->
                        val snapped = ((raw / 0.005f).roundToInt() * 0.005f)
                            .coerceIn(VisualizationSettings.MIN_VN_SILENCE_THRESHOLD, VisualizationSettings.MAX_VN_SILENCE_THRESHOLD)
                        onUpdate(visualization.copy(vnSilenceThreshold = snapped))
                    }
                )

                // 6. Kehalusan (0.10..0.90, step 0.05, dots on even tenths 0.2, 0.4, 0.6, 0.8)
                EvenDotPresetSliderRow(
                    label = "Kehalusan",
                    valueText = String.format(Locale.US, "%.2f", visualization.vnSmoothing),
                    value = visualization.vnSmoothing,
                    range = VisualizationSettings.MIN_VN_SMOOTHING..VisualizationSettings.MAX_VN_SMOOTHING,
                    evenTickValues = listOf(0.2f, 0.4f, 0.6f, 0.8f),
                    testTag = "vis_vn_smoothing_slider",
                    onChange = { raw ->
                        val snapped = ((raw / 0.05f).roundToInt() * 0.05f)
                            .coerceIn(VisualizationSettings.MIN_VN_SMOOTHING, VisualizationSettings.MAX_VN_SMOOTHING)
                        onUpdate(visualization.copy(vnSmoothing = snapped))
                    }
                )
            } else {
                // Frequency Spectrum FFT settings
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

                Text(
                    text = "FFT Size",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    VisualizationSettings.ALLOWED_FFT_SIZES.forEach { size ->
                        FilterChip(
                            selected = visualization.fftSize == size,
                            onClick = { onUpdate(visualization.copy(fftSize = size)) },
                            label = { Text("$size") },
                            modifier = Modifier.testTag("vis_fft_$size")
                        )
                    }
                }

                Text(
                    text = "Frequency Unit",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FrequencyUnit.entries.forEach { unit ->
                        FilterChip(
                            selected = visualization.frequencyUnit == unit,
                            onClick = { onUpdate(visualization.copy(frequencyUnit = unit)) },
                            label = { Text(unit.label) },
                            modifier = Modifier.testTag("vis_unit_${unit.name.lowercase()}")
                        )
                    }
                }

                VisSliderRow(
                    label = "Min Frequency",
                    valueText = VisualizationSettings.formatFrequency(visualization.freqMinHz, visualization.frequencyUnit),
                    value = visualization.freqMinHz.toFloat(),
                    range = 20f..2000f,
                    testTag = "vis_freq_min_slider",
                    onChange = { raw ->
                        val nextMin = raw.roundToInt().coerceIn(20, 2000)
                        val safeMax = maxOf(visualization.freqMaxHz, nextMin + 200).coerceAtMost(24000)
                        onUpdate(visualization.copy(freqMinHz = nextMin, freqMaxHz = safeMax))
                    }
                )

                VisSliderRow(
                    label = "Max Frequency",
                    valueText = VisualizationSettings.formatFrequency(visualization.freqMaxHz, visualization.frequencyUnit),
                    value = visualization.freqMaxHz.toFloat(),
                    range = 2000f..24000f,
                    testTag = "vis_freq_max_slider",
                    onChange = { raw ->
                        val nextMax = raw.roundToInt().coerceIn(maxOf(2000, visualization.freqMinHz + 200), 24000)
                        onUpdate(visualization.copy(freqMaxHz = nextMax))
                    }
                )

                VisSliderRow(
                    label = "Spectrum Bars",
                    valueText = "${visualization.spectrumBarCount}",
                    value = visualization.spectrumBarCount.toFloat(),
                    range = 16f..64f,
                    testTag = "vis_spectrum_bars_slider",
                    onChange = { raw ->
                        onUpdate(visualization.copy(spectrumBarCount = raw.roundToInt().coerceIn(16, 64)))
                    }
                )

                VisSliderRow(
                    label = "Spectrum Smoothing",
                    valueText = "${(visualization.spectrumSmoothing * 100f).roundToInt()}%",
                    value = visualization.spectrumSmoothing,
                    range = 0f..0.95f,
                    testTag = "vis_spectrum_smooth_slider",
                    onChange = { raw ->
                        onUpdate(visualization.copy(spectrumSmoothing = raw.coerceIn(0f, 0.95f)))
                    }
                )
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

            // Shared appearance tuning (legacy thickness/scale kept only for Spectrum mode; VN modes use preset sliders above)
            if (visualization.mode == VisualizationMode.FREQUENCY_SPECTRUM) {
                VisSliderRow(
                    label = stringResource(R.string.vis_thickness),
                    valueText = "${String.format(Locale.US, "%.1f", visualization.waveformThickness)}x",
                    value = visualization.waveformThickness,
                    range = 0.5f..1.8f,
                    testTag = "vis_thickness_slider",
                    onChange = { onUpdate(visualization.copy(waveformThickness = it.coerceIn(0.5f, 1.8f))) }
                )

                VisSliderRow(
                    label = stringResource(R.string.vis_scale),
                    valueText = "${String.format(Locale.US, "%.1f", visualization.waveformAmplitudeScale)}x",
                    value = visualization.waveformAmplitudeScale,
                    range = 0.5f..2.5f,
                    testTag = "vis_scale_slider",
                    onChange = { onUpdate(visualization.copy(waveformAmplitudeScale = it.coerceIn(0.5f, 2.5f))) }
                )
            }

            VisSliderRow(
                label = stringResource(R.string.vis_bg_opacity),
                valueText = "${(visualization.backgroundOpacity * 100f).roundToInt()}%",
                value = visualization.backgroundOpacity,
                range = 0.10f..0.95f,
                testTag = "vis_bg_opacity_slider",
                onChange = { onUpdate(visualization.copy(backgroundOpacity = it.coerceIn(0.10f, 0.95f))) }
            )

            Text(
                text = stringResource(R.string.vis_color),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                VisualizationColorPreset.entries.forEach { preset ->
                    val selected = !visualization.useCustomColor && visualization.colorPreset == preset
                    val swatchColor = Color(preset.primaryHex)
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .clickable {
                                onUpdate(
                                    visualization.copy(
                                        colorPreset = preset,
                                        useCustomColor = false
                                    )
                                )
                            }
                            .testTag("vis_color_${preset.name.lowercase()}"),
                        contentAlignment = Alignment.Center
                    ) {
                        Box(
                            modifier = Modifier
                                .size(30.dp)
                                .clip(CircleShape)
                                .background(swatchColor)
                                .then(
                                    if (selected) {
                                        Modifier.border(2.5.dp, MaterialTheme.colorScheme.onSurface, CircleShape)
                                    } else {
                                        Modifier.border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape)
                                    }
                                )
                        )
                    }
                }
            }

            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .padding(end = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.vis_full_color_title),
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = stringResource(R.string.vis_full_color_desc),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = visualization.fullColorMode,
                            onCheckedChange = { enabled ->
                                onUpdate(visualization.copy(fullColorMode = enabled))
                            },
                            modifier = Modifier.testTag("vis_full_color_switch")
                        )
                    }

                    if (visualization.fullColorMode) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))

                        VisSliderRow(
                            label = stringResource(R.string.vis_fc_contrast),
                            valueText = String.format(Locale.US, "%.1f", visualization.fullColorContrast),
                            value = visualization.fullColorContrast,
                            range = VisualizationSettings.MIN_FULL_COLOR_CONTRAST..VisualizationSettings.MAX_FULL_COLOR_CONTRAST,
                            testTag = "vis_fc_contrast_slider",
                            onChange = { raw ->
                                onUpdate(
                                    visualization.copy(
                                        fullColorContrast = raw.coerceIn(
                                            VisualizationSettings.MIN_FULL_COLOR_CONTRAST,
                                            VisualizationSettings.MAX_FULL_COLOR_CONTRAST
                                        )
                                    )
                                )
                            }
                        )

                        VisSliderRow(
                            label = stringResource(R.string.vis_fc_low_boost),
                            valueText = String.format(Locale.US, "%.2fx", visualization.fullColorLowBoost),
                            value = visualization.fullColorLowBoost,
                            range = VisualizationSettings.MIN_FULL_COLOR_LOW_BOOST..VisualizationSettings.MAX_FULL_COLOR_LOW_BOOST,
                            testTag = "vis_fc_low_boost_slider",
                            onChange = { raw ->
                                onUpdate(
                                    visualization.copy(
                                        fullColorLowBoost = raw.coerceIn(
                                            VisualizationSettings.MIN_FULL_COLOR_LOW_BOOST,
                                            VisualizationSettings.MAX_FULL_COLOR_LOW_BOOST
                                        )
                                    )
                                )
                            }
                        )

                        VisSliderRow(
                            label = stringResource(R.string.vis_fc_smoothing),
                            valueText = String.format(Locale.US, "%.2f", visualization.fullColorSmoothing),
                            value = visualization.fullColorSmoothing,
                            range = VisualizationSettings.MIN_FULL_COLOR_SMOOTHING..VisualizationSettings.MAX_FULL_COLOR_SMOOTHING,
                            testTag = "vis_fc_smoothing_slider",
                            onChange = { raw ->
                                onUpdate(
                                    visualization.copy(
                                        fullColorSmoothing = raw.coerceIn(
                                            VisualizationSettings.MIN_FULL_COLOR_SMOOTHING,
                                            VisualizationSettings.MAX_FULL_COLOR_SMOOTHING
                                        )
                                    )
                                )
                            }
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End
                        ) {
                            TextButton(
                                onClick = {
                                    onUpdate(
                                        visualization.copy(
                                            fullColorContrast = VisualizationSettings.DEFAULT_FULL_COLOR_CONTRAST,
                                            fullColorLowBoost = VisualizationSettings.DEFAULT_FULL_COLOR_LOW_BOOST,
                                            fullColorSmoothing = VisualizationSettings.DEFAULT_FULL_COLOR_SMOOTHING
                                        )
                                    )
                                },
                                modifier = Modifier.testTag("vis_fc_reset_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.RestartAlt,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = stringResource(R.string.vis_fc_reset),
                                    modifier = Modifier.padding(start = 6.dp)
                                )
                            }
                        }
                    }
                }
            }

            ColorSpectrumSection(
                title = stringResource(R.string.vis_custom_hsv_title),
                enabled = visualization.useCustomColor,
                hue = visualization.customHue,
                saturation = visualization.customSaturation,
                value = visualization.customValue,
                testTagPrefix = "waveform",
                onToggleEnabled = { enabled ->
                    onUpdate(visualization.copy(useCustomColor = enabled))
                },
                onApplyColor = { hue, sat, value ->
                    onUpdate(
                        visualization.copy(
                            useCustomColor = true,
                            customHue = hue,
                            customSaturation = sat,
                            customValue = value
                        )
                    )
                }
            )
        }
    }
}

@Composable
private fun VisSliderRow(
    label: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    testTag: String,
    onChange: (Float) -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = valueText,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary
            )
        }
        Slider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = onChange,
            valueRange = range,
            modifier = Modifier
                .fillMaxWidth()
                .testTag(testTag)
        )
    }
}

/**
 * Editable preset slider row that renders crisp tick dots directly beneath/along the track
 * at every specified even value so users can read and hit even milestones accurately.
 */
@Composable
private fun EvenDotPresetSliderRow(
    label: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    evenTickValues: List<Float>,
    testTag: String,
    onChange: (Float) -> Unit
) {
    val activeDotColor = MaterialTheme.colorScheme.primary
    val inactiveDotColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
    val clamped = value.coerceIn(range.start, range.endInclusive)
    val span = (range.endInclusive - range.start).coerceAtLeast(0.0001f)

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = valueText,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary
            )
        }
        Box(modifier = Modifier.fillMaxWidth()) {
            Slider(
                value = clamped,
                onValueChange = onChange,
                valueRange = range,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag(testTag)
            )
            // Even-value tick dots aligned cleanly with Material 3 Slider track endpoints (10.dp inset)
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(10.dp)
                    .align(Alignment.BottomCenter)
                    .padding(horizontal = 10.dp)
            ) {
                val cy = size.height / 2f
                val r = 2.4.dp.toPx()
                evenTickValues.forEach { tick ->
                    val frac = ((tick - range.start) / span).coerceIn(0f, 1f)
                    val cx = frac * size.width
                    val isReached = clamped >= tick - 0.0005f
                    drawCircle(
                        color = if (isReached) activeDotColor else inactiveDotColor,
                        radius = r,
                        center = Offset(cx, cy)
                    )
                }
            }
        }
    }
}
