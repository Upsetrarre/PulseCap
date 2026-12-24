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
import androidx.compose.foundation.shape.RoundedCornerShape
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
import kotlin.math.roundToInt

/**
 * Real-time FFT multi-band audio spectrum visualizer.
 *
 * Strictly truthful:
 * - Zero artificial animation or placeholder wave bars
 * - Displays actual FFT magnitudes from AudioSignalAnalyzer
 * - Shows distinct state badge: NO DATA | SILENCE | AUDIO DETECTED | CAPTURE ERROR
 * - Supports low-performance fallback (simple numeric RMS/Peak bar, zero FFT Canvas churn)
 */
@Composable
fun SpectrumVisualizer(
    bars: List<Float>,
    recordingState: RecordingState,
    diagnostics: CaptureDiagnostics,
    lowPerformanceMode: Boolean,
    isCaptureActive: Boolean = false,
    height: Dp = 96.dp,
    modifier: Modifier = Modifier
) {
    val isLive = isCaptureActive || recordingState == RecordingState.RECORDING
    val signalColor = when {
        !isLive && recordingState == RecordingState.IDLE -> MaterialTheme.colorScheme.outline
        diagnostics.signalState == CaptureSignalState.AUDIO_DETECTED -> StatusEmerald
        diagnostics.signalState == CaptureSignalState.SILENCE -> SignalAmber
        diagnostics.signalState == CaptureSignalState.CAPTURE_ERROR -> SignalCoral
        else -> SignalCoral
    }
    val signalLabel = when {
        !isLive && recordingState == RecordingState.IDLE && diagnostics.pcmSamplesReceived == 0L -> "IDLE"
        else -> diagnostics.signalState.label
    }

    val baselineColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
    val lowColor = StudioCyan
    val midColor = StatusEmerald
    val highColor = SignalCoral

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // State + live numeric readout strip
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

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = if (diagnostics.dominantFrequencyHz > 1f) {
                        "${diagnostics.dominantFrequencyHz.roundToInt()} Hz"
                    } else {
                        "-- Hz"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary
                )
                Text(
                    text = "RMS ${String.format(java.util.Locale.US, "%.1f", diagnostics.currentRmsDb)} dB",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = "PK ${String.format(java.util.Locale.US, "%.2f", diagnostics.currentPeak)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        if (lowPerformanceMode) {
            // Low-performance fallback: lightweight level meter bar without FFT Canvas drawing
            val level = if (isLive) diagnostics.currentRms.coerceIn(0f, 1f) else 0f
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(14.dp)
                    .clip(RoundedCornerShape(7.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(level)
                        .height(14.dp)
                        .clip(RoundedCornerShape(7.dp))
                        .background(signalColor)
                )
            }
            Text(
                text = "Low-performance visualizer active (FFT spectrum disabled to save CPU/GPU).",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else {
            // Real FFT spectrum Canvas
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.background.copy(alpha = 0.55f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp)) {
                    Canvas(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(height)
                    ) {
                        val bottomY = size.height
                        // Reference grid lines (-24 dB, -48 dB)
                        drawLine(
                            color = baselineColor,
                            start = Offset(0f, size.height * 0.33f),
                            end = Offset(size.width, size.height * 0.33f),
                            strokeWidth = 1f
                        )
                        drawLine(
                            color = baselineColor,
                            start = Offset(0f, size.height * 0.66f),
                            end = Offset(size.width, size.height * 0.66f),
                            strokeWidth = 1f
                        )
                        drawLine(
                            color = baselineColor,
                            start = Offset(0f, bottomY),
                            end = Offset(size.width, bottomY),
                            strokeWidth = 1.5f
                        )

                        if (bars.isEmpty()) return@Canvas
                        val count = bars.size
                        val gap = 3.dp.toPx()
                        val barWidth = ((size.width - gap * (count - 1)) / count).coerceAtLeast(2f)

                        val brush = Brush.verticalGradient(
                            colors = listOf(highColor, midColor, lowColor),
                            startY = 0f,
                            endY = bottomY
                        )

                        for (i in 0 until count) {
                            val mag = if (isLive) {
                                bars[i].coerceIn(0f, 1f)
                            } else {
                                0f
                            }
                            if (mag <= 0.002f) continue
                            val barH = (mag * size.height).coerceAtLeast(2f)
                            val x = i * (barWidth + gap)
                            val top = bottomY - barH
                            drawRoundRect(
                                brush = brush,
                                topLeft = Offset(x, top),
                                size = Size(barWidth, barH),
                                cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f)
                            )
                        }
                    }

                    // Frequency axis markers
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("30Hz", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("250Hz", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("1kHz", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("4kHz", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("18kHz", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}
