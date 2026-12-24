package com.recordingaudio.saz.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.recordingaudio.saz.ui.theme.hsvToColor
import kotlin.math.roundToInt

/**
 * Reusable HSV Hue Spectrum + Saturation picker for independent Theme, Box, and Waveform color tuning.
 */
@Composable
fun ColorSpectrumSection(
    title: String,
    enabled: Boolean,
    hue: Float,
    saturation: Float,
    previewValue: Float = 0.92f,
    testTagPrefix: String,
    onToggleEnabled: (Boolean) -> Unit,
    onColorChange: (hue: Float, saturation: Float) -> Unit,
    modifier: Modifier = Modifier
) {
    val previewColor = hsvToColor(hue, saturation, previewValue)

    GlassSubtleBox(
        shape = RoundedCornerShape(14.dp),
        modifier = modifier
            .fillMaxWidth()
            .testTag("${testTagPrefix}_color_section")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(22.dp)
                            .clip(CircleShape)
                            .background(if (enabled) previewColor else Color.White.copy(alpha = 0.25f))
                            .border(BorderStroke(1.dp, Color.White.copy(alpha = 0.45f)), CircleShape)
                    )
                    Column {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = if (enabled) {
                                "H ${hue.roundToInt()}° · S ${(saturation * 100f).roundToInt()}%"
                            } else {
                                "Default"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Switch(
                    checked = enabled,
                    onCheckedChange = onToggleEnabled,
                    modifier = Modifier.testTag("${testTagPrefix}_custom_color_switch")
                )
            }

            if (enabled) {
                Text(
                    text = "Spektrum Warna (Hue)",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                SpectrumBar(
                    fraction = (hue / 360f).coerceIn(0f, 1f),
                    brush = Brush.horizontalGradient(
                        listOf(
                            Color.Red,
                            Color.Yellow,
                            Color.Green,
                            Color.Cyan,
                            Color.Blue,
                            Color.Magenta,
                            Color.Red
                        )
                    ),
                    onFractionChange = { f -> onColorChange((f * 360f).coerceIn(0f, 360f), saturation) },
                    modifier = Modifier.testTag("${testTagPrefix}_hue_bar")
                )

                Text(
                    text = "Saturasi",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                SpectrumBar(
                    fraction = saturation.coerceIn(0f, 1f),
                    brush = Brush.horizontalGradient(
                        listOf(
                            hsvToColor(hue, 0f, previewValue),
                            hsvToColor(hue, 1f, previewValue)
                        )
                    ),
                    onFractionChange = { f -> onColorChange(hue, f.coerceIn(0f, 1f)) },
                    modifier = Modifier.testTag("${testTagPrefix}_saturation_bar")
                )
            }
        }
    }
}

@Composable
private fun SpectrumBar(
    fraction: Float,
    brush: Brush,
    onFractionChange: (Float) -> Unit,
    modifier: Modifier = Modifier
) {
    val clamped = fraction.coerceIn(0f, 1f)
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(48.dp)
            .pointerInput(Unit) {
                detectTapGestures { pos ->
                    if (size.width > 0) {
                        onFractionChange((pos.x / size.width.toFloat()).coerceIn(0f, 1f))
                    }
                }
            }
            .pointerInput(Unit) {
                detectHorizontalDragGestures { change, _ ->
                    change.consume()
                    if (size.width > 0) {
                        onFractionChange((change.position.x / size.width.toFloat()).coerceIn(0f, 1f))
                    }
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(22.dp)
                .clip(RoundedCornerShape(11.dp))
        ) {
            drawRoundRect(
                brush = brush,
                cornerRadius = CornerRadius(size.height / 2f, size.height / 2f)
            )
            drawRoundRect(
                color = Color.White.copy(alpha = 0.25f),
                cornerRadius = CornerRadius(size.height / 2f, size.height / 2f),
                style = Stroke(width = 1.dp.toPx())
            )
            val thumbR = size.height * 0.44f
            val cx = (thumbR + clamped * (size.width - thumbR * 2f)).coerceIn(thumbR, size.width - thumbR)
            val cy = size.height / 2f
            drawCircle(
                color = Color.Black.copy(alpha = 0.40f),
                radius = thumbR + 1.5.dp.toPx(),
                center = Offset(cx, cy)
            )
            drawCircle(
                color = Color.White,
                radius = thumbR,
                center = Offset(cx, cy),
                style = Stroke(width = 2.5.dp.toPx())
            )
        }
    }
}
