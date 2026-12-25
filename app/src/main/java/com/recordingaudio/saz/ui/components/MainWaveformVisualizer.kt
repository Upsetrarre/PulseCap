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
import androidx.compose.runtime.remember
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
import com.recordingaudio.saz.audio.AudioSignalAnalyzer
import com.recordingaudio.saz.audio.SeratoRgbMath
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
    roundLeftBars: List<Float> = emptyList(),
    roundRightBars: List<Float> = emptyList(),
    roundHues: List<Float> = emptyList(),
    roundLeftHues: List<Float> = emptyList(),
    roundRightHues: List<Float> = emptyList(),
    roundBandLow: List<Float> = emptyList(),
    roundBandMid: List<Float> = emptyList(),
    roundBandHigh: List<Float> = emptyList(),
    roundLeftBandLow: List<Float> = emptyList(),
    roundLeftBandMid: List<Float> = emptyList(),
    roundLeftBandHigh: List<Float> = emptyList(),
    roundRightBandLow: List<Float> = emptyList(),
    roundRightBandMid: List<Float> = emptyList(),
    roundRightBandHigh: List<Float> = emptyList(),
    modifier: Modifier = Modifier
) {
    val fullColor = visualization.fullColorMode
    val fcContrast = visualization.fullColorContrast
    val fcLowBoost = visualization.fullColorLowBoost
    val isRoundBarsMode = visualization.mode == VisualizationMode.TIME_DOMAIN_WAVEFORM ||
        visualization.mode == VisualizationMode.STEREO_WAVEFORM
    val customV = visualization.customValue.coerceIn(0f, 1f)
    val primaryColor = if (visualization.useCustomColor) {
        hsvToColor(visualization.customHue, visualization.customSaturation, customV)
    } else if (isRoundBarsMode) {
        Color.White
    } else {
        Color(visualization.colorPreset.primaryHex)
    }
    val secondaryColor = if (visualization.useCustomColor) {
        hsvToColor((visualization.customHue + 28f) % 360f, (visualization.customSaturation * 0.92f).coerceIn(0f, 1f), (customV * 0.96f).coerceIn(0f, 1f))
    } else if (visualization.mode == VisualizationMode.STEREO_WAVEFORM) {
        Color.White.copy(alpha = 0.78f)
    } else if (isRoundBarsMode) {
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
                        // RoundBars VN preset: mirrored round bars, flat_dots idle state, no guide line
                        val dotColor = if (fullColor) {
                            if (isCaptureActive) Color.White.copy(alpha = 0.55f) else Color.White.copy(alpha = 0.28f)
                        } else if (isCaptureActive) {
                            primaryColor.copy(alpha = 0.82f)
                        } else {
                            primaryColor.copy(alpha = 0.34f)
                        }
                        val customBrush = remember(primaryColor, secondaryColor, visualization.useCustomColor, fullColor) {
                            if (!fullColor && visualization.useCustomColor) {
                                Brush.verticalGradient(listOf(primaryColor, secondaryColor, primaryColor))
                            } else {
                                null
                            }
                        }
                        val vnWidthDp = visualization.vnBarWidthPx.coerceIn(1.0f, 8.0f).dp
                        Canvas(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(effectiveHeight)
                                .padding(horizontal = 12.dp, vertical = 12.dp)
                        ) {
                            val cy = size.height / 2f
                            val sourceBars = if (roundBars.isNotEmpty()) roundBars else bars
                            val count = if (sourceBars.isNotEmpty()) sourceBars.size else visualization.vnBarCount
                            val slotW = size.width / count.toFloat()
                            val barWidth = vnWidthDp.toPx().coerceIn(1.5f, (slotW * 0.86f).coerceAtLeast(1.5f))
                            val dotRadius = (barWidth * 0.52f).coerceIn(1.4f, 4.5f)
                            val maxBarHeight = size.height * 0.92f

                            for (i in 0 until count) {
                                // Drain already-entered bars smoothly to flat dots when silence arrives
                                val rawAmp = if (isCaptureActive && i < sourceBars.size) {
                                    sourceBars[i].coerceIn(0f, 1f)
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
                                    if (fullColor) {
                                        val bLow = if (i < roundBandLow.size) roundBandLow[i] else 0f
                                        val bMid = if (i < roundBandMid.size) roundBandMid[i] else 0f
                                        val bHigh = if (i < roundBandHigh.size) roundBandHigh[i] else 0f
                                        val topY = cy - barH / 2f
                                        val gradColors = SeratoRgbMath.computeGradientColors(
                                            low = bLow,
                                            mid = bMid,
                                            high = bHigh,
                                            contrast = fcContrast,
                                            lowBoost = fcLowBoost,
                                            alpha = 240
                                        )
                                        val tipColor = Color(gradColors.tipArgb)
                                        val coreColor = Color(gradColors.coreArgb)
                                        drawRoundRect(
                                            brush = Brush.verticalGradient(
                                                colors = listOf(tipColor, coreColor, tipColor),
                                                startY = topY,
                                                endY = topY + barH
                                            ),
                                            topLeft = Offset(cx - barWidth / 2f, topY),
                                            size = Size(barWidth, barH),
                                            cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f)
                                        )
                                    } else if (customBrush != null) {
                                        drawRoundRect(
                                            brush = customBrush,
                                            topLeft = Offset(cx - barWidth / 2f, cy - barH / 2f),
                                            size = Size(barWidth, barH),
                                            cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f)
                                        )
                                    } else {
                                        drawRoundRect(
                                            color = primaryColor,
                                            topLeft = Offset(cx - barWidth / 2f, cy - barH / 2f),
                                            size = Size(barWidth, barH),
                                            cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f)
                                        )
                                    }
                                }
                            }
                        }
                    }

                    VisualizationMode.STEREO_WAVEFORM -> {
                        // Unified with RoundBars VN preset: separate L/R channels with flat_dots idle & no guide lines
                        val dotColorL = if (fullColor) {
                            if (isCaptureActive) Color.White.copy(alpha = 0.55f) else Color.White.copy(alpha = 0.28f)
                        } else if (isCaptureActive) {
                            primaryColor.copy(alpha = 0.82f)
                        } else {
                            primaryColor.copy(alpha = 0.34f)
                        }
                        val dotColorR = if (fullColor) {
                            if (isCaptureActive) Color.White.copy(alpha = 0.50f) else Color.White.copy(alpha = 0.24f)
                        } else if (isCaptureActive) {
                            secondaryColor.copy(alpha = 0.78f)
                        } else {
                            secondaryColor.copy(alpha = 0.30f)
                        }
                        val vnWidthDp = visualization.vnBarWidthPx.coerceIn(1.0f, 8.0f).dp
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(effectiveHeight)
                                .padding(horizontal = 12.dp, vertical = 10.dp)
                        ) {
                            Canvas(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(effectiveHeight)
                            ) {
                                val topLaneCy = if (isMonoSource) size.height / 2f else size.height * 0.27f
                                val bottomLaneCy = size.height * 0.73f
                                val laneMaxH = if (isMonoSource) size.height * 0.88f else size.height * 0.42f

                                val srcL = if (roundLeftBars.isNotEmpty()) roundLeftBars else leftBars
                                val srcR = if (roundRightBars.isNotEmpty()) roundRightBars else rightBars
                                val count = if (srcL.isNotEmpty()) srcL.size else visualization.vnBarCount
                                val slotW = size.width / count.toFloat()
                                val barWidth = vnWidthDp.toPx().coerceIn(1.5f, (slotW * 0.86f).coerceAtLeast(1.5f))
                                val dotRadius = (barWidth * 0.52f).coerceIn(1.4f, 4.2f)

                                for (i in 0 until count) {
                                    val cx = i * slotW + slotW / 2f
                                    // Drain already-entered stereo bars smoothly to flat dots when silence arrives
                                    val lAmp = if (isCaptureActive && i < srcL.size) srcL[i].coerceIn(0f, 1f) else 0f
                                    if (lAmp <= 0.002f) {
                                        drawCircle(color = dotColorL, radius = dotRadius, center = Offset(cx, topLaneCy))
                                    } else {
                                        val lh = (lAmp * laneMaxH).coerceAtLeast(barWidth)
                                        val topY = topLaneCy - lh / 2f
                                        if (fullColor) {
                                            val bLow = if (i < roundLeftBandLow.size) roundLeftBandLow[i] else 0f
                                            val bMid = if (i < roundLeftBandMid.size) roundLeftBandMid[i] else 0f
                                            val bHigh = if (i < roundLeftBandHigh.size) roundLeftBandHigh[i] else 0f
                                            val gradColors = SeratoRgbMath.computeGradientColors(
                                                low = bLow,
                                                mid = bMid,
                                                high = bHigh,
                                                contrast = fcContrast,
                                                lowBoost = fcLowBoost,
                                                alpha = 240
                                            )
                                            val tipColor = Color(gradColors.tipArgb)
                                            val coreColor = Color(gradColors.coreArgb)
                                            drawRoundRect(
                                                brush = Brush.verticalGradient(
                                                    colors = listOf(tipColor, coreColor, tipColor),
                                                    startY = topY,
                                                    endY = topY + lh
                                                ),
                                                topLeft = Offset(cx - barWidth / 2f, topY),
                                                size = Size(barWidth, lh),
                                                cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f)
                                            )
                                        } else {
                                            drawRoundRect(
                                                color = primaryColor,
                                                topLeft = Offset(cx - barWidth / 2f, topY),
                                                size = Size(barWidth, lh),
                                                cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f)
                                            )
                                        }
                                    }
                                    if (!isMonoSource) {
                                        val rAmp = if (isCaptureActive && i < srcR.size) srcR[i].coerceIn(0f, 1f) else 0f
                                        if (rAmp <= 0.002f) {
                                            drawCircle(color = dotColorR, radius = dotRadius, center = Offset(cx, bottomLaneCy))
                                        } else {
                                            val rh = (rAmp * laneMaxH).coerceAtLeast(barWidth)
                                            val topY = bottomLaneCy - rh / 2f
                                            if (fullColor) {
                                                val bLow = if (i < roundRightBandLow.size) roundRightBandLow[i] else 0f
                                                val bMid = if (i < roundRightBandMid.size) roundRightBandMid[i] else 0f
                                                val bHigh = if (i < roundRightBandHigh.size) roundRightBandHigh[i] else 0f
                                                val gradColors = SeratoRgbMath.computeGradientColors(
                                                    low = bLow,
                                                    mid = bMid,
                                                    high = bHigh,
                                                    contrast = fcContrast,
                                                    lowBoost = fcLowBoost,
                                                    alpha = 232
                                                )
                                                val tipColor = Color(gradColors.tipArgb)
                                                val coreColor = Color(gradColors.coreArgb)
                                                drawRoundRect(
                                                    brush = Brush.verticalGradient(
                                                        colors = listOf(tipColor, coreColor, tipColor),
                                                        startY = topY,
                                                        endY = topY + rh
                                                    ),
                                                    topLeft = Offset(cx - barWidth / 2f, topY),
                                                    size = Size(barWidth, rh),
                                                    cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f)
                                                )
                                            } else {
                                                drawRoundRect(
                                                    color = secondaryColor,
                                                    topLeft = Offset(cx - barWidth / 2f, topY),
                                                    size = Size(barWidth, rh),
                                                    cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f)
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            if (!isMonoSource) {
                                Text(
                                    text = "L",
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                    color = primaryColor.copy(alpha = 0.72f),
                                    modifier = Modifier.align(Alignment.TopStart)
                                )
                                Text(
                                    text = "R",
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                    color = secondaryColor.copy(alpha = 0.72f),
                                    modifier = Modifier.align(Alignment.BottomStart)
                                )
                            }
                        }
                    }

                    VisualizationMode.FREQUENCY_SPECTRUM -> {
                        val spectrumBrush = remember(primaryColor, secondaryColor) {
                            Brush.verticalGradient(listOf(primaryColor, secondaryColor))
                        }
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
                            val minF = visualization.freqMinHz.coerceAtLeast(10).toDouble()
                            val maxF = visualization.freqMaxHz.coerceAtLeast(visualization.freqMinHz + 100).toDouble()

                            for (i in 0 until count) {
                                val amp = (spectrumBars[i] * gain).coerceIn(0f, 1f)
                                if (amp <= 0.006f) continue
                                val bh = (amp * maxH).coerceAtLeast(minH)
                                val x = i * slotW + (slotW - barWidth) / 2f
                                if (fullColor) {
                                    val freqHz = minF * (maxF / minF).pow((i + 0.5) / count.toDouble())
                                    drawRoundRect(
                                        color = Color(SeratoRgbMath.spectrumBandArgb(freqHz)),
                                        topLeft = Offset(x, size.height - bh),
                                        size = Size(barWidth, bh),
                                        cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f)
                                    )
                                } else {
                                    drawRoundRect(
                                        brush = spectrumBrush,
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
