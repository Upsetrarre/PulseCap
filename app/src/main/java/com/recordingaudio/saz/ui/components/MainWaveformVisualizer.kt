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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.recordingaudio.saz.model.CaptureDiagnostics
import com.recordingaudio.saz.model.CaptureSignalState
import com.recordingaudio.saz.model.RecordingState
import com.recordingaudio.saz.ui.theme.SignalAmber
import com.recordingaudio.saz.ui.theme.SignalCoral
import com.recordingaudio.saz.ui.theme.StatusEmerald
import com.recordingaudio.saz.ui.theme.StudioCyan
import java.util.Locale

private val MainWaveformTeal = Color(0xFF2DD4BF)

/**
 * Full-width, studio-sized main application time-domain PCM waveform visualizer.
 *
 * Strictly independent from the compact draggable floating waveform overlay:
 * - Uses full available card width and a generous 136 dp default height
 * - Displays genuine time-domain PCM amplitude bars whenever capture is active
 *   (both in live preview before recording starts AND during recording/pause)
 * - No frequency-spectrum axis or Hz labels
 * - Clean flat baseline during IDLE (inactive capture), SILENCE, or NO DATA
 */
@Composable
fun MainWaveformVisualizer(
    bars: List<Float>,
    recordingState: RecordingState,
    isCaptureActive: Boolean,
    diagnostics: CaptureDiagnostics,
    lowPerformanceMode: Boolean,
    isFloatingWaveformVisible: Boolean,
    onToggleFloatingWaveform: (() -> Unit)? = null,
    height: Dp = DEFAULT_HEIGHT,
    modifier: Modifier = Modifier
) {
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

    val showLiveSignal = isCaptureActive && diagnostics.signalState == CaptureSignalState.AUDIO_DETECTED
    val centerLineColor = when {
        !isCaptureActive -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.72f)
        diagnostics.signalState == CaptureSignalState.AUDIO_DETECTED -> MainWaveformTeal.copy(alpha = 0.45f)
        diagnostics.signalState == CaptureSignalState.SILENCE -> SignalAmber.copy(alpha = 0.65f)
        else -> SignalCoral.copy(alpha = 0.65f)
    }
    val guideLineColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.28f)
    val effectiveHeight = height.coerceAtLeast(MIN_HEIGHT)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("main_waveform_visualizer"),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // Header row: Signal status pill + RMS/Peak metrics + Floating waveform toggle
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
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
                                MainWaveformTeal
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
            val level = if (isCaptureActive) diagnostics.currentRms.coerceIn(0f, 1f) else 0f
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
                        .background(signalColor)
                )
            }
        } else {
            // Full-width, studio-height main waveform container
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(effectiveHeight)
                    .clip(RoundedCornerShape(16.dp))
                    .background(MaterialTheme.colorScheme.background.copy(alpha = 0.60f))
                    .testTag("main_waveform_canvas_container"),
                contentAlignment = Alignment.Center
            ) {
                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(effectiveHeight)
                        .padding(horizontal = 14.dp, vertical = 12.dp)
                ) {
                    val cy = size.height / 2f

                    // Subtle symmetrical amplitude reference guides (no frequency labels)
                    drawLine(
                        color = guideLineColor,
                        start = Offset(0f, size.height * 0.25f),
                        end = Offset(size.width, size.height * 0.25f),
                        strokeWidth = 1f
                    )
                    drawLine(
                        color = guideLineColor,
                        start = Offset(0f, size.height * 0.75f),
                        end = Offset(size.width, size.height * 0.75f),
                        strokeWidth = 1f
                    )

                    // Center baseline (clean flat line during silence / NO DATA / preview off)
                    drawLine(
                        color = centerLineColor,
                        start = Offset(0f, cy),
                        end = Offset(size.width, cy),
                        strokeWidth = 2.5f,
                        cap = StrokeCap.Round
                    )

                    if (!showLiveSignal || bars.isEmpty()) return@Canvas

                    val count = bars.size
                    val gap = 3.dp.toPx()
                    val barWidth = ((size.width - gap * (count - 1)) / count).coerceAtLeast(3f)
                    val maxBarHeight = size.height * 0.94f
                    val minBarHeight = 4.dp.toPx()

                    val brush = Brush.verticalGradient(
                        colors = listOf(MainWaveformTeal, StudioCyan, MainWaveformTeal),
                        startY = 0f,
                        endY = size.height
                    )

                    for (i in 0 until count) {
                        val amp = bars[i].coerceIn(0f, 1f)
                        if (amp <= 0.008f) continue
                        val barH = (amp * maxBarHeight).coerceAtLeast(minBarHeight)
                        val x = i * (barWidth + gap)
                        val top = cy - barH / 2f
                        drawRoundRect(
                            brush = brush,
                            topLeft = Offset(x, top),
                            size = Size(barWidth, barH),
                            cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f)
                        )
                    }
                }
            }
        }
    }
}

object MainWaveformDefaults {
    val DEFAULT_HEIGHT: Dp = 136.dp
    val MIN_HEIGHT: Dp = 112.dp
}

private val DEFAULT_HEIGHT: Dp = MainWaveformDefaults.DEFAULT_HEIGHT
private val MIN_HEIGHT: Dp = MainWaveformDefaults.MIN_HEIGHT
