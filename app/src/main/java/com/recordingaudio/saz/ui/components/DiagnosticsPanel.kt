package com.recordingaudio.saz.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.recordingaudio.saz.model.CaptureDiagnostics
import com.recordingaudio.saz.model.CaptureSignalState
import com.recordingaudio.saz.storage.RecordingFileManager
import com.recordingaudio.saz.ui.theme.SignalAmber
import com.recordingaudio.saz.ui.theme.SignalCoral
import com.recordingaudio.saz.ui.theme.StatusEmerald
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Live audio capture diagnostics panel exposing every real AudioRecord, PCM,
 * signal classification, and encoder byte metric.
 */
@Composable
fun DiagnosticsPanel(
    diagnostics: CaptureDiagnostics,
    initiallyExpanded: Boolean = true,
    modifier: Modifier = Modifier
) {
    var expanded by remember { mutableStateOf(initiallyExpanded) }
    val stateColor = when (diagnostics.signalState) {
        CaptureSignalState.AUDIO_DETECTED -> StatusEmerald
        CaptureSignalState.SILENCE -> SignalAmber
        CaptureSignalState.NO_DATA -> SignalCoral
        CaptureSignalState.CAPTURE_ERROR -> SignalCoral
    }

    val errTime = remember(diagnostics.lastErrorTimestampMs) {
        diagnostics.lastErrorTimestampMs?.let {
            SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(Date(it))
        }
    }

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier
            .fillMaxWidth()
            .testTag("diagnostics_panel")
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .clickable { expanded = !expanded }
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "Live Capture Diagnostics",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = stateColor.copy(alpha = 0.16f)
                    ) {
                        Text(
                            text = diagnostics.signalState.label,
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                            color = stateColor,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
                Icon(
                    imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = if (expanded) "Collapse diagnostics" else "Expand diagnostics",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            AnimatedVisibility(visible = expanded) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 16.dp, bottom = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                    DiagRow("AudioRecord Init", diagnostics.audioRecordInitState)
                    DiagRow("Recording State", diagnostics.audioRecordRecordingState)
                    DiagRow("Capture Signal", diagnostics.signalState.label, valueColor = stateColor)
                    DiagRow("Sample Rate / Ch", "${diagnostics.sampleRate} Hz · ${diagnostics.channelCount}ch")
                    DiagRow("PCM Format", "${diagnostics.pcmFormat} (buf ${RecordingFileManager.formatFileSize(diagnostics.bufferSizeBytes.toLong())})")
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                    DiagRow("PCM Samples Rx", diagnostics.pcmSamplesReceived.toString())
                    DiagRow("Captured PCM Bytes", RecordingFileManager.formatFileSize(diagnostics.totalCapturedBytes))
                    DiagRow("RMS Amplitude", "${String.format(Locale.US, "%.4f", diagnostics.currentRms)} (${String.format(Locale.US, "%.1f", diagnostics.currentRmsDb)} dBFS)")
                    DiagRow("Peak Amplitude", String.format(Locale.US, "%.4f", diagnostics.currentPeak))
                    DiagRow("Zero-Filled Buffers", diagnostics.zeroFilledBuffers.toString())
                    DiagRow("Non-Silent Buffers", diagnostics.nonSilentBuffers.toString())
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                    DiagRow("Encoder Input Bytes", "${diagnostics.encoderInputBytes} B (${RecordingFileManager.formatFileSize(diagnostics.encoderInputBytes)})")
                    DiagRow("Encoder Output Bytes", "${diagnostics.encoderOutputBytes} B (${RecordingFileManager.formatFileSize(diagnostics.encoderOutputBytes)})")
                    DiagRow(
                        "Dropped Enc Chunks",
                        diagnostics.droppedEncoderChunks.toString(),
                        valueColor = if (diagnostics.droppedEncoderChunks > 0L) SignalCoral else StatusEmerald
                    )
                    if (!diagnostics.lastError.isNullOrBlank()) {
                        HorizontalDivider(color = SignalCoral.copy(alpha = 0.35f))
                        Text(
                            text = "Last Error${if (errTime != null) " ($errTime)" else ""}: ${diagnostics.lastError}",
                            style = MaterialTheme.typography.labelSmall,
                            color = SignalCoral
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DiagRow(
    label: String,
    value: String,
    valueColor: androidx.compose.ui.graphics.Color = MaterialTheme.colorScheme.onSurface
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = MaterialTheme.typography.labelMedium,
            color = valueColor
        )
    }
}
