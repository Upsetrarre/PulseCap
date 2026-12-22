package com.recordingaudio.saz.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.recordingaudio.saz.model.AudioQualityPreset
import com.recordingaudio.saz.model.CodecCapability
import com.recordingaudio.saz.ui.theme.SignalAmber
import com.recordingaudio.saz.ui.theme.SignalCoral
import com.recordingaudio.saz.ui.theme.StatusEmerald

@Composable
fun AudioQualityDialog(
    selectedPreset: AudioQualityPreset,
    capabilities: List<CodecCapability>,
    onSelect: (AudioQualityPreset) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = GlassDefaults.DialogFill,
        shape = RoundedCornerShape(GlassDefaults.DialogCornerRadius),
        title = { Text("Audio Quality & Codec") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Each option uses real encoding verified on this device. Extensions always match the actual encoded format.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                AudioQualityPreset.entries.forEach { preset ->
                    val cap = capabilities.firstOrNull { it.preset == preset }
                    val supported = cap?.isSupported ?: true
                    val selected = selectedPreset == preset

                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = if (selected) {
                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                        } else {
                            GlassDefaults.SmokedFillSubtle
                        },
                        border = BorderStroke(
                            width = 1.dp,
                            color = if (selected) MaterialTheme.colorScheme.primary else GlassDefaults.Border
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .alpha(if (supported) 1f else 0.55f)
                            .clip(RoundedCornerShape(14.dp))
                            .clickable(enabled = supported) { onSelect(preset) }
                            .testTag("quality_option_${preset.name.lowercase()}")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 10.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.Top
                        ) {
                            RadioButton(
                                selected = selected,
                                onClick = if (supported) ({ onSelect(preset) }) else null,
                                enabled = supported
                            )
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(start = 4.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        text = "${preset.label} · ${preset.codecLabel}",
                                        style = MaterialTheme.typography.titleMedium,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Surface(
                                        shape = RoundedCornerShape(6.dp),
                                        color = if (preset.isLossless) {
                                            StatusEmerald.copy(alpha = 0.18f)
                                        } else {
                                            SignalAmber.copy(alpha = 0.18f)
                                        }
                                    ) {
                                        Text(
                                            text = preset.compressionTag,
                                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                            color = if (preset.isLossless) StatusEmerald else SignalAmber,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                        )
                                    }
                                }
                                Text(
                                    text = preset.description,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = if (supported) {
                                        "Backend: ${cap?.backendName ?: "Available"}"
                                    } else {
                                        "Unavailable: ${cap.note}"
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (supported) StatusEmerald else SignalCoral
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Done")
            }
        }
    )
}
