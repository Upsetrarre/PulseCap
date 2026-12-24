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
import androidx.compose.material.icons.outlined.Equalizer
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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

            // Scroll Direction & Duration (Time-Domain & Stereo Waveform modes only)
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

                val windowSecText = "${String.format(Locale.US, "%.2f", visualization.waveformWindowMs / 1000f)}s (${visualization.waveformWindowMs} ms)"
                VisSliderRow(
                    label = stringResource(R.string.vis_scroll_duration),
                    valueText = windowSecText,
                    value = visualization.waveformWindowMs.toFloat(),
                    range = VisualizationSettings.MIN_WINDOW_MS.toFloat()..VisualizationSettings.MAX_WINDOW_MS.toFloat(),
                    testTag = "vis_window_duration_slider",
                    onChange = { raw ->
                        val snapped = ((raw / 50f).roundToInt() * 50)
                            .coerceIn(VisualizationSettings.MIN_WINDOW_MS, VisualizationSettings.MAX_WINDOW_MS)
                        onUpdate(visualization.copy(waveformWindowMs = snapped))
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

            // Shared appearance tuning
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

            ColorSpectrumSection(
                title = stringResource(R.string.vis_custom_hsv_title),
                enabled = visualization.useCustomColor,
                hue = visualization.customHue,
                saturation = visualization.customSaturation,
                previewValue = 0.98f,
                testTagPrefix = "waveform",
                onToggleEnabled = { enabled ->
                    onUpdate(visualization.copy(useCustomColor = enabled))
                },
                onColorChange = { hue, sat ->
                    onUpdate(
                        visualization.copy(
                            useCustomColor = true,
                            customHue = hue,
                            customSaturation = sat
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
