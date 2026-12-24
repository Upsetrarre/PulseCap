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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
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
 *
 * Uses local immediate state + [rememberUpdatedState] inside gesture handlers so dragging
 * Hue never resets Saturation (and vice versa), and never snaps back to an initial value
 * while preferences persist asynchronously.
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
    var localHue by remember { mutableFloatStateOf(hue.coerceIn(0f, 360f)) }
    var localSat by remember { mutableFloatStateOf(saturation.coerceIn(0f, 1f)) }
    var isDraggingHue by remember { mutableStateOf(false) }
    var isDraggingSat by remember { mutableStateOf(false) }
    val isDragging = isDraggingHue || isDraggingSat

    // Sync from upstream props only when the user isn't actively dragging a bar
    LaunchedEffect(hue, isDragging) {
        if (!isDragging) {
            localHue = hue.coerceIn(0f, 360f)
        }
    }
    LaunchedEffect(saturation, isDragging) {
        if (!isDragging) {
            localSat = saturation.coerceIn(0f, 1f)
        }
    }

    val currentHue by rememberUpdatedState(localHue)
    val currentSat by rememberUpdatedState(localSat)
    val currentOnColorChange by rememberUpdatedState(onColorChange)

    val previewColor = hsvToColor(localHue, localSat, previewValue)
    val hueBrush = remember {
        Brush.horizontalGradient(
            listOf(
                Color.Red,
                Color.Yellow,
                Color.Green,
                Color.Cyan,
                Color.Blue,
                Color.Magenta,
                Color.Red
            )
        )
    }
    val satBrush = remember(localHue, previewValue) {
        Brush.horizontalGradient(
            listOf(
                hsvToColor(localHue, 0f, previewValue),
                hsvToColor(localHue, 1f, previewValue)
            )
        )
    }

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
                                "H ${localHue.roundToInt()}° · S ${(localSat * 100f).roundToInt()}%"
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
                    fraction = (localHue / 360f).coerceIn(0f, 1f),
                    brush = hueBrush,
                    onDragStateChange = { dragging -> isDraggingHue = dragging },
                    onFractionChange = { f ->
                        val nextHue = (f * 360f).coerceIn(0f, 360f)
                        localHue = nextHue
                        currentOnColorChange(nextHue, currentSat)
                    },
                    modifier = Modifier.testTag("${testTagPrefix}_hue_bar")
                )

                Text(
                    text = "Saturasi",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                SpectrumBar(
                    fraction = localSat.coerceIn(0f, 1f),
                    brush = satBrush,
                    onDragStateChange = { dragging -> isDraggingSat = dragging },
                    onFractionChange = { f ->
                        val nextSat = f.coerceIn(0f, 1f)
                        localSat = nextSat
                        currentOnColorChange(currentHue, nextSat)
                    },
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
    onDragStateChange: (Boolean) -> Unit,
    onFractionChange: (Float) -> Unit,
    modifier: Modifier = Modifier
) {
    val clamped = fraction.coerceIn(0f, 1f)
    val currentOnFractionChange by rememberUpdatedState(onFractionChange)
    val currentOnDragStateChange by rememberUpdatedState(onDragStateChange)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(48.dp)
            .pointerInput(Unit) {
                detectTapGestures { pos ->
                    if (size.width > 0) {
                        currentOnFractionChange((pos.x / size.width.toFloat()).coerceIn(0f, 1f))
                    }
                }
            }
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onDragStart = { start ->
                        currentOnDragStateChange(true)
                        if (size.width > 0) {
                            currentOnFractionChange((start.x / size.width.toFloat()).coerceIn(0f, 1f))
                        }
                    },
                    onDragEnd = { currentOnDragStateChange(false) },
                    onDragCancel = { currentOnDragStateChange(false) },
                    onHorizontalDrag = { change, _ ->
                        change.consume()
                        if (size.width > 0) {
                            currentOnFractionChange((change.position.x / size.width.toFloat()).coerceIn(0f, 1f))
                        }
                    }
                )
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
