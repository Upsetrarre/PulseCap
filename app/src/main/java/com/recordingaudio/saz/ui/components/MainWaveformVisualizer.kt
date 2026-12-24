package com.recordingaudio.saz.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.PictureInPictureAlt
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.recordingaudio.saz.model.CaptureDiagnostics
import com.recordingaudio.saz.model.CaptureSignalState
import com.recordingaudio.saz.model.RecordingState
import com.recordingaudio.saz.model.VisualizationMode
import com.recordingaudio.saz.model.VisualizationSettings
import com.recordingaudio.saz.ui.theme.SignalAmber
import com.recordingaudio.saz.ui.theme.SignalCoral
import com.recordingaudio.saz.ui.theme.StatusEmerald
import com.recordingaudio.saz.ui.theme.hsvToColor
import java.util.Locale
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Full-width, studio-sized main application audio visualizer.
 *
 * Strictly independent from the compact draggable floating waveform overlay:
 * - Preserves generous 136 dp default height across the full card width
 * - Supports 3 distinct genuine modes driven by the shared PCM pipeline:
 *   1. TIME_DOMAIN_WAVEFORM: scrolling mono PCM envelope (NO frequency labels)
 *   2. FREQUENCY_SPECTRUM: genuine FFT magnitudes with Hz/kHz axis labels
 *   3. STEREO_WAVEFORM: separate L / R channel PCM envelopes (truthfully marks MONO if 1ch)
 */
@Composable
fun MainWaveformVisualizer(
    bars: List<Float>,
    leftBars: List<Float>,
    rightBars: List<Float>,
    spectrumBars: List<Float>,
    visualization: VisualizationSettings,
    recordingState: RecordingState,
    isCaptureActive: Boolean,
    diagnostics: CaptureDiagnostics,
    lowPerformanceMode: Boolean,
    isFloatingWaveformVisible: Boolean,
    onToggleFloatingWaveform: (() -> Unit)? = null,
    height: Dp = MainWaveformDefaults.DEFAULT_HEIGHT,
    roundBars: List<Float> = emptyList(),
    modifier: Modifier = Modifier
) {
    val primaryColor = if (visualization.useCustomColor) {
        hsvToColor(visualization.customHue, visualization.customSaturation, 0.98f)
    } else if (visualization.mode == VisualizationMode.TIME_DOMAIN_WAVEFORM) {
        Color.White
    } else {
        Color(visualization.colorPreset.primaryHex)
    }
    val secondaryColor = if (visualization.useCustomColor) {
        hsvToColor((visualization.customHue + 28f) % 360f, (visualization.customSaturation * 0.92f).coerceIn(0f, 1f), 0.95f)
    } else if (visualization.mode == VisualizationMode.TIME_DOMAIN_WAVEFORM) {
        Color.White
    } else {
        Color(visualization.colorPreset.secondaryHex)
    }

    val signalColor = when {
        !isCaptureActive && recordingState == RecordingState.IDLE -> MaterialTheme.colorScheme.outline
        diagnostics.signalState == CaptureSignalState.AUDIO_DETECTED -> StatusEmerald
        diagnostics.signalState == CaptureSignalState.SILENCE -> SignalAmber
        diagnostics.signalState == CaptureSignalState.CAPTURE_ERROR -> SignalCoral
        else -> SignalCoral
    }

    val signalLabel = when {
        !isCaptureActive && recordingState == RecordingState.IDLE -> "PREVIEW OFF"
        isCaptureActive && recordingState == RecordingState.IDLE -> "LIVE • ${diagnostics.signalState.label}"
        else -> diagnostics.signalState.label
    }

    val isMonoSource = diagnostics.channelCount < 2
    val showLiveSignal = isCaptureActive && diagnostics.signalState == CaptureSignalState.AUDIO_DETECTED
    val centerLineColor = when {
        !isCaptureActive -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.72f)
        diagnostics.signalState == CaptureSignalState.AUDIO_DETECTED -> primaryColor.copy(alpha = 0.45f)
        diagnostics.signalState == CaptureSignalState.SILENCE -> SignalAmber.copy(alpha = 0.65f)
        else -> SignalCoral.copy(alpha = 0.65f)
    }
    val guideLineColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.28f)
    val effectiveHeight = height.coerceAtLeast(MainWaveformDefaults.MIN_HEIGHT)
    val bgAlpha = visualization.backgroundOpacity.coerceIn(0.10f, 0.95f)
    val gain = visualization.waveformAmplitudeScale.coerceIn(0.5f, 2.5f)
    val thickness = visualization.waveformThickness.coerceIn(0.5f, 1.8f)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("main_waveform_visualizer"),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // Header row: Signal status pill + Mode badge + RMS/Peak + Floating toggle
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = signalColor.copy(alpha = 0.16f),
                    border = BorderStroke(1.dp, signalColor.copy(alpha = 0.45f))
                ) {
                    Text(
                        text = signalLabel,
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                        color = signalColor,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
                if (visualization.mode == VisualizationMode.STEREO_WAVEFORM && isMonoSource) {
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = SignalAmber.copy(alpha = 0.16f),
                        border = BorderStroke(1.dp, SignalAmber.copy(alpha = 0.45f))
                    ) {
                        Text(
                            text = "MONO",
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                            color = SignalAmber,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp)
                        )
                    }
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "RMS ${String.format(Locale.US, "%.1f", diagnostics.currentRmsDb)} dB",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = "PK ${String.format(Locale.US, "%.2f", diagnostics.currentPeak)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (onToggleFloatingWaveform != null) {
                    IconButton(
                        onClick = onToggleFloatingWaveform,
                        modifier = Modifier.testTag("toggle_floating_waveform_inline_button")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.PictureInPictureAlt,
                            contentDescription = if (isFloatingWaveformVisible) {
                                "Hide floating waveform"
                            } else {
                                "Show floating waveform"
                            },
                            tint = if (isFloatingWaveformVisible) {
                                primaryColor
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }

        if (lowPerformanceMode) {
            val level = if (isCaptureActive) (diagnostics.currentRms * gain).coerceIn(0f, 1f) else 0f
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(14.dp)
                    .clip(RoundedCornerShape(7.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(level)
                        .height(14.dp)
                        .clip(RoundedCornerShape(7.dp))
                        .background(primaryColor)
                )
            }
        } else {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(effectiveHeight)
                    .graphicsLayer()
                    .clip(RoundedCornerShape(16.dp))
                    .background(MaterialTheme.colorScheme.background.copy(alpha = bgAlpha))
                    .testTag("main_waveform_canvas_container"),
                contentAlignment = Alignment.Center
            ) {
                when (visualization.mode) {
                    VisualizationMode.TIME_DOMAIN_WAVEFORM -> {
                        // RoundBars VN preset: 72 mirrored round bars, flat_dots idle state, right-to-left scrolling
                        Canvas(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(effectiveHeight)
                                .padding(horizontal = 12.dp, vertical = 12.dp)
                        ) {
                            val cy = size.height / 2f
                            val sourceBars = if (roundBars.isNotEmpty()) roundBars else bars
                            val count = if (sourceBars.isNotEmpty()) sourceBars.size else 72
                            val slotW = size.width / count.toFloat()
                            val barWidth = (3.dp.toPx() * thickness).coerceIn(2f, (slotW * 0.82f).coerceAtLeast(2f))
                            val dotRadius = (barWidth * 0.52f).coerceIn(1.5f, 4.5f)
                            val maxBarHeight = size.height * 0.92f
                            val dotColor = if (isCaptureActive) {
                                primaryColor.copy(alpha = 0.82f)
                            } else {
                                primaryColor.copy(alpha = 0.34f)
                            }
                            val brush = if (visualization.useCustomColor) {
                                Brush.verticalGradient(listOf(primaryColor, secondaryColor, primaryColor), 0f, size.height)
                            } else {
                                Brush.verticalGradient(listOf(primaryColor, primaryColor), 0f, size.height)
                            }

                            for (i in 0 until count) {
                                val rawAmp = if (showLiveSignal && i < sourceBars.size) {
                                    (sourceBars[i] * gain).coerceIn(0f, 1f)
                                } else {
                                    0f
                                }
                                val cx = i * slotW + slotW / 2f
                                if (rawAmp <= 0.002f) {
                                    drawCircle(
                                        color = dotColor,
                                        radius = dotRadius,
                                        center = Offset(cx, cy)
                                    )
                                } else {
                                    val barH = (rawAmp * maxBarHeight).coerceAtLeast(barWidth)
                                    drawRoundRect(
                                        brush = brush,
                                        topLeft = Offset(cx - barWidth / 2f, cy - barH / 2f),
                                        size = Size(barWidth, barH),
                                        cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f)
                                    )
                                }
                            }
                        }
                    }

                    VisualizationMode.STEREO_WAVEFORM -> {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(effectiveHeight)
                                .padding(horizontal = 14.dp, vertical = 10.dp)
                        ) {
                            Canvas(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(effectiveHeight)
                            ) {
                                val topLaneCy = if (isMonoSource) size.height / 2f else size.height * 0.27f
                                val bottomLaneCy = size.height * 0.73f
                                val laneMaxH = if (isMonoSource) size.height * 0.88f else size.height * 0.42f

                                if (!isMonoSource) {
                                    drawLine(guideLineColor, Offset(0f, size.height * 0.5f), Offset(size.width, size.height * 0.5f), 1.5f)
                                }
                                drawLine(centerLineColor, Offset(0f, topLaneCy), Offset(size.width, topLaneCy), 2f, StrokeCap.Round)
                                if (!isMonoSource) {
                                    drawLine(centerLineColor, Offset(0f, bottomLaneCy), Offset(size.width, bottomLaneCy), 2f, StrokeCap.Round)
                                }

                                if (!showLiveSignal || leftBars.isEmpty()) return@Canvas

                                val count = leftBars.size
                                val slotW = size.width / count.toFloat()
                                val barWidth = (slotW * 0.62f * thickness).coerceIn(2.5f, (slotW * 0.92f).coerceAtLeast(2.5f))
                                val minBarH = 3.dp.toPx()

                                for (i in 0 until count) {
                                    val lAmp = (leftBars[i] * gain).coerceIn(0f, 1f)
                                    val x = i * slotW + (slotW - barWidth) / 2f
                                    if (lAmp > 0.008f) {
                                        val lh = (lAmp * laneMaxH).coerceAtLeast(minBarH)
                                        drawRoundRect(
                                            color = primaryColor,
                                            topLeft = Offset(x, topLaneCy - lh / 2f),
                                            size = Size(barWidth, lh),
                                            cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f)
                                        )
                                    }
                                    if (!isMonoSource && i < rightBars.size) {
                                        val rAmp = (rightBars[i] * gain).coerceIn(0f, 1f)
                                        if (rAmp > 0.008f) {
                                            val rh = (rAmp * laneMaxH).coerceAtLeast(minBarH)
                                            drawRoundRect(
                                                color = secondaryColor,
                                                topLeft = Offset(x, bottomLaneCy - rh / 2f),
                                                size = Size(barWidth, rh),
                                                cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f)
                                            )
                                        }
                                    }
                                }
                            }

                            if (!isMonoSource) {
                                Text(
                                    text = "L",
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                    color = primaryColor.copy(alpha = 0.85f),
                                    modifier = Modifier.align(Alignment.TopStart)
                                )
                                Text(
                                    text = "R",
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                    color = secondaryColor.copy(alpha = 0.85f),
                                    modifier = Modifier.align(Alignment.BottomStart)
                                )
                            }
                        }
                    }

                    VisualizationMode.FREQUENCY_SPECTRUM -> {
                        Canvas(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(effectiveHeight)
                                .padding(horizontal = 14.dp, vertical = 12.dp)
                        ) {
                            drawLine(guideLineColor, Offset(0f, size.height * 0.25f), Offset(size.width, size.height * 0.25f), 1f)
                            drawLine(guideLineColor, Offset(0f, size.height * 0.50f), Offset(size.width, size.height * 0.50f), 1f)
                            drawLine(guideLineColor, Offset(0f, size.height * 0.75f), Offset(size.width, size.height * 0.75f), 1f)
                            drawLine(centerLineColor, Offset(0f, size.height), Offset(size.width, size.height), 2f, StrokeCap.Round)

                            if (!showLiveSignal || spectrumBars.isEmpty()) return@Canvas

                            val count = spectrumBars.size
                            val slotW = size.width / count.toFloat()
                            val barWidth = (slotW * 0.68f * thickness).coerceIn(2f, (slotW * 0.94f).coerceAtLeast(2f))
                            val maxH = size.height * 0.96f
                            val minH = 3.dp.toPx()
                            val brush = Brush.verticalGradient(listOf(primaryColor, secondaryColor), 0f, size.height)

                            for (i in 0 until count) {
                                val amp = (spectrumBars[i] * gain).coerceIn(0f, 1f)
                                if (amp <= 0.006f) continue
                                val bh = (amp * maxH).coerceAtLeast(minH)
                                val x = i * slotW + (slotW - barWidth) / 2f
                                drawRoundRect(
                                    brush = brush,
                                    topLeft = Offset(x, size.height - bh),
                                    size = Size(barWidth, bh),
                                    cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f)
                                )
                            }
                        }
                    }
                }
            }
        }

        // Frequency axis labels MUST ONLY appear in Frequency Spectrum mode
        if (!lowPerformanceMode && visualization.mode == VisualizationMode.FREQUENCY_SPECTRUM) {
            val minF = visualization.freqMinHz.coerceAtLeast(10).toDouble()
            val maxF = visualization.freqMaxHz.coerceAtLeast(visualization.freqMinHz + 100).toDouble()
            val ticks = listOf(0.0, 0.25, 0.5, 0.75, 1.0).map { t ->
                val hz = (minF * (maxF / minF).pow(t)).roundToInt()
                VisualizationSettings.formatFrequency(hz, visualization.frequencyUnit)
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp)
                    .testTag("spectrum_frequency_labels_row"),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                ticks.forEach { label ->
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

object MainWaveformDefaults {
    val DEFAULT_HEIGHT: Dp = 136.dp
    val MIN_HEIGHT: Dp = 112.dp
}
