package com.recordingaudio.saz.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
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
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.recordingaudio.saz.R
import com.recordingaudio.saz.ui.theme.hsvToColor
import kotlin.math.roundToInt

/**
 * Collapsible HSV Hue + Saturation + Value (Black ↔ Bright/White) picker.
 *
 * Performance & UX guarantees:
 * - Spectrum bars remain collapsed until the user explicitly taps "Selebihnya" / "More".
 * - Dragging any bar updates ONLY local draft state inside this composable (zero global
 *   theme recomposition or DataStore writes mid-drag).
 * - Selected HSV values are committed ONLY when the user taps "Selesai" / "Done".
 * - Tapping "Batal" / "Cancel" restores the previous saved color and closes the editor.
 */
@Composable
fun ColorSpectrumSection(
    title: String,
    enabled: Boolean,
    hue: Float,
    saturation: Float,
    value: Float = 0.96f,
    testTagPrefix: String,
    onToggleEnabled: (Boolean) -> Unit,
    onApplyColor: (hue: Float, saturation: Float, value: Float) -> Unit,
    modifier: Modifier = Modifier
) {
    var expanded by remember { mutableStateOf(false) }
    var draftHue by remember { mutableFloatStateOf(hue.coerceIn(0f, 360f)) }
    var draftSat by remember { mutableFloatStateOf(saturation.coerceIn(0f, 1f)) }
    var draftVal by remember { mutableFloatStateOf(value.coerceIn(0f, 1f)) }

    // Keep draft aligned with committed upstream props whenever the editor is closed
    LaunchedEffect(hue, saturation, value, expanded) {
        if (!expanded) {
            draftHue = hue.coerceIn(0f, 360f)
            draftSat = saturation.coerceIn(0f, 1f)
            draftVal = value.coerceIn(0f, 1f)
        }
    }

    val shownHue = if (expanded) draftHue else hue.coerceIn(0f, 360f)
    val shownSat = if (expanded) draftSat else saturation.coerceIn(0f, 1f)
    val shownVal = if (expanded) draftVal else value.coerceIn(0f, 1f)
    val previewColor = hsvToColor(shownHue, shownSat, shownVal)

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
    val satBrush = remember(draftHue, draftVal) {
        Brush.horizontalGradient(
            listOf(
                hsvToColor(draftHue, 0f, draftVal.coerceAtLeast(0.05f)),
                hsvToColor(draftHue, 1f, draftVal.coerceAtLeast(0.05f))
            )
        )
    }
    val valueBrush = remember(draftHue, draftSat) {
        Brush.horizontalGradient(
            listOf(
                Color.Black,
                hsvToColor(draftHue, draftSat, 1f)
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
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        modifier = Modifier
                            .size(24.dp)
                            .clip(CircleShape)
                            .background(if (enabled || expanded) previewColor else Color.White.copy(alpha = 0.25f))
                            .border(BorderStroke(1.dp, Color.White.copy(alpha = 0.45f)), CircleShape)
                    )
                    Column {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = if (enabled || expanded) {
                                "H ${shownHue.roundToInt()}° · S ${(shownSat * 100f).roundToInt()}% · V ${(shownVal * 100f).roundToInt()}%"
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
                    onCheckedChange = { next ->
                        onToggleEnabled(next)
                        if (!next) expanded = false
                    },
                    modifier = Modifier.testTag("${testTagPrefix}_custom_color_switch")
                )
            }

            if (!expanded) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(
                        onClick = {
                            draftHue = hue.coerceIn(0f, 360f)
                            draftSat = saturation.coerceIn(0f, 1f)
                            draftVal = value.coerceIn(0f, 1f)
                            expanded = true
                        },
                        modifier = Modifier.testTag("${testTagPrefix}_color_more_button")
                    ) {
                        Text(
                            text = stringResource(R.string.color_spectrum_more),
                            style = MaterialTheme.typography.labelLarge
                        )
                    }
                }
            }

            AnimatedVisibility(
                visible = expanded,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut()
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = stringResource(R.string.color_spectrum_hue),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    SpectrumBar(
                        fraction = (draftHue / 360f).coerceIn(0f, 1f),
                        brush = hueBrush,
                        onFractionChange = { f -> draftHue = (f * 360f).coerceIn(0f, 360f) },
                        modifier = Modifier.testTag("${testTagPrefix}_hue_bar")
                    )

                    Text(
                        text = stringResource(R.string.color_spectrum_saturation),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    SpectrumBar(
                        fraction = draftSat.coerceIn(0f, 1f),
                        brush = satBrush,
                        onFractionChange = { f -> draftSat = f.coerceIn(0f, 1f) },
                        modifier = Modifier.testTag("${testTagPrefix}_saturation_bar")
                    )

                    Text(
                        text = stringResource(R.string.color_spectrum_value),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    SpectrumBar(
                        fraction = draftVal.coerceIn(0f, 1f),
                        brush = valueBrush,
                        onFractionChange = { f -> draftVal = f.coerceIn(0f, 1f) },
                        modifier = Modifier.testTag("${testTagPrefix}_value_bar")
                    )

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                draftHue = hue.coerceIn(0f, 360f)
                                draftSat = saturation.coerceIn(0f, 1f)
                                draftVal = value.coerceIn(0f, 1f)
                                expanded = false
                            },
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("${testTagPrefix}_color_cancel_button")
                        ) {
                            Text(stringResource(R.string.action_cancel))
                        }
                        Button(
                            onClick = {
                                onApplyColor(draftHue, draftSat, draftVal)
                                expanded = false
                            },
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("${testTagPrefix}_color_done_button")
                        ) {
                            Text(stringResource(R.string.action_done))
                        }
                    }
                }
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
    val currentOnFractionChange by rememberUpdatedState(onFractionChange)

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
                        if (size.width > 0) {
                            currentOnFractionChange((start.x / size.width.toFloat()).coerceIn(0f, 1f))
                        }
                    },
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
