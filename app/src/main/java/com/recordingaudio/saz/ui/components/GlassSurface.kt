package com.recordingaudio.saz.ui.components

import android.content.Context
import android.graphics.RenderEffect
import android.graphics.Shader
import android.os.Build
import android.provider.Settings
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.recordingaudio.saz.model.BoxStyleTemplate
import com.recordingaudio.saz.ui.theme.DEFAULT_BOX_BLUR
import com.recordingaudio.saz.ui.theme.LocalBoxStyleState
import com.recordingaudio.saz.ui.theme.OnDarkPrimary
import com.recordingaudio.saz.ui.theme.OnLightPrimary
import com.recordingaudio.saz.ui.theme.boxBlurToDp
import com.recordingaudio.saz.ui.theme.boxBlurToFallbackAlpha
import com.recordingaudio.saz.ui.theme.hsvToColor
import com.recordingaudio.saz.ui.theme.relativeLuminance
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Unified dark smoked-glassmorphism design tokens.
 * Consistent across Home, Saved Audio, Settings, secondary screens, and dialogs.
 */
object GlassDefaults {
    val SmokedFill = Color(0x661C1D20)           // Clean neutral ~40% smoked charcoal glass
    val SmokedFillFallback = Color(0xAD1C1D20)   // Higher opacity fallback (API < 31 / low-perf)
    val SmokedFillSubtle = Color(0x401E1F23)     // Inner nested chip/row fill
    val SmokedFillActive = Color(0x80282A2F)     // Selected/active neutral glass panel
    val DockFill = Color(0x7A1A1B1E)             // Soft translucent matte capsule fill
    val DockFillFallback = Color(0xCC1A1B1E)     // Opaque fallback for low-perf / API < 31
    val DialogFill = Color(0xE01A1B1E)           // Dense neutral smoked popup/dialog fill

    val Border = Color(0x12FFFFFF)               // Whisper-subtle neutral rim (no white glow)
    val DockBorder = Color(0x1FFFFFFF)           // Soft capsule rim
    val TopInnerHighlight = Color(0x14FFFFFF)    // Subtle inner rim fallback (no harsh white stripe)
    val BottomInnerRim = Color(0x06FFFFFF)       // Ultra-soft bottom edge
    val ActivePillFill = Color(0x26FFFFFF)       // Soft translucent active tab pill
    val ActivePillRim = Color(0x26FFFFFF)        // Subtle active pill outline

    val CardBlurRadius: Dp = 12.dp
    val DockBlurRadius: Dp = 16.dp
    val CardCornerRadius: Dp = 20.dp
    val HeroCornerRadius: Dp = 24.dp
    val DialogCornerRadius: Dp = 24.dp
}

/**
 * Holds shared GPU GraphicsLayers recorded from the root background and scrollable
 * content so cards and the floating dock can perform zero-recursion real-time blur.
 */
@Stable
class BackdropBlurState(
    val backgroundLayer: GraphicsLayer? = null,
    val contentLayer: GraphicsLayer? = null,
    val useRealTimeBlur: Boolean = false,
    val lowPerfMode: Boolean = false,
    val reducedMotion: Boolean = false,
    val boxBlur: Float = DEFAULT_BOX_BLUR
) {
    var rootOrigin by mutableStateOf(Offset.Zero)
}

val LocalBackdropBlurState = staticCompositionLocalOf { BackdropBlurState() }

/**
 * Tracks whether the app's reduced-motion setting or system animator duration scale
 * has disabled/reduced motion.
 */
val LocalReducedMotion = compositionLocalOf { false }

/**
 * Reads Android's global animator duration scale so system "Remove animations" is respected.
 */
@Composable
fun rememberSystemReducedMotion(): Boolean {
    val context = LocalContext.current
    return remember(context) { isSystemReducedMotionEnabled(context) }
}

fun isSystemReducedMotionEnabled(context: Context): Boolean {
    return runCatching {
        val scale = Settings.Global.getFloat(
            context.contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            1f
        )
        scale <= 0.01f
    }.getOrDefault(false)
}

/**
 * Unified dark smoked-glassmorphism container driven directly by the user's
 * "Buramkan Kotak" (1%–100%) slider:
 * - Android 12+ (API 31+): real-time GPU RenderEffect blur (0.dp at 1% .. 24.dp at 100%)
 * - Android 11- or low-performance mode: maps slider smoothly to glass opacity (0.38..0.90)
 * - Subtle 1dp white border, glossy inner top/bottom glass reflection, and soft shadow
 */
@Composable
fun GlassContainer(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(GlassDefaults.CardCornerRadius),
    fillColor: Color? = null,
    borderColor: Color = GlassDefaults.Border,
    borderWidth: Dp = 1.dp,
    blurRadius: Dp? = null,
    shadowElevation: Dp = 10.dp,
    includeContentLayerInBlur: Boolean = false,
    enableRealTimeBlur: Boolean = true,
    showGlossHighlights: Boolean = false,
    contentColor: Color = OnDarkPrimary,
    content: @Composable BoxScope.() -> Unit
) {
    val backdrop = LocalBackdropBlurState.current
    val boxStyle = LocalBoxStyleState.current
    val isStatic = boxStyle.template == BoxStyleTemplate.STATIC
    val isGlass = boxStyle.template == BoxStyleTemplate.GLASS
    val resolvedBlurRadius = blurRadius ?: boxBlurToDp(backdrop.boxBlur)
    // Performance: run real-time GPU RenderEffect blur only on the floating liquid-glass dock
    // (includeContentLayerInBlur = true). Regular cards use crisp translucent glass over the smooth
    // matte gradient or already-blurred custom image, cutting 6-10 full-res GPU blur passes per frame.
    val supportsGpuBlur = enableRealTimeBlur &&
        includeContentLayerInBlur &&
        !isStatic &&
        backdrop.useRealTimeBlur &&
        !backdrop.lowPerfMode &&
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
        backdrop.backgroundLayer != null
    val shouldDrawBlurEffect = supportsGpuBlur && resolvedBlurRadius >= 0.5.dp

    val baseTint = when {
        boxStyle.useCustomBoxColor -> hsvToColor(
            boxStyle.boxHue,
            boxStyle.boxSaturation,
            boxStyle.boxValue.coerceIn(0f, 1f)
        )
        isGlass -> Color(0xFFFFFFFF)
        isStatic -> Color(0xFF1D1E22)
        else -> Color(0xFF18191C)
    }

    val resolvedFill = fillColor ?: when {
        isStatic -> baseTint.copy(alpha = 1.0f)
        isGlass && supportsGpuBlur -> baseTint.copy(
            alpha = if (boxStyle.useCustomBoxColor) 0.24f else 0.14f
        )
        isGlass -> baseTint.copy(
            alpha = if (boxStyle.useCustomBoxColor) (0.28f + backdrop.boxBlur * 0.22f).coerceIn(0.22f, 0.55f) else (0.10f + backdrop.boxBlur * 0.16f).coerceIn(0.08f, 0.28f)
        )
        supportsGpuBlur -> {
            // Neutral translucent smoked fill (matches clean flat dark glass over ambient background glow)
            val norm = (resolvedBlurRadius.value / 24f).coerceIn(0f, 1f)
            baseTint.copy(alpha = 0.26f + norm * 0.22f)
        }
        else -> {
            // Fallback on Android 11- / low-perf mode maps slider directly to smoked-glass opacity
            baseTint.copy(alpha = boxBlurToFallbackAlpha(backdrop.boxBlur))
        }
    }

    val resolvedBorderColor = if (borderColor == GlassDefaults.Border && isGlass) {
        Color(0x26FFFFFF)
    } else {
        borderColor
    }
    val resolvedContentColor = if (contentColor == OnDarkPrimary && relativeLuminance(resolvedFill) > 0.60f && resolvedFill.alpha > 0.70f) {
        OnLightPrimary
    } else {
        contentColor
    }

    var selfOrigin by remember { mutableStateOf(Offset.Zero) }

    Box(
        modifier = modifier
            .then(
                if (shadowElevation > 0.dp) {
                    Modifier.shadow(
                        elevation = shadowElevation,
                        shape = shape,
                        clip = false,
                        ambientColor = Color.Black.copy(alpha = 0.42f),
                        spotColor = Color.Black.copy(alpha = 0.55f)
                    )
                } else {
                    Modifier
                }
            )
            .onGloballyPositioned { coords ->
                selfOrigin = coords.positionInRoot()
            }
            .clip(shape)
    ) {
        // Real-time GPU backdrop blur layer (Android 12+ / API 31+)
        if (shouldDrawBlurEffect) {
            val density = androidx.compose.ui.platform.LocalDensity.current
            val cachedBlurEffect = remember(resolvedBlurRadius, density) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    val raw = with(density) { resolvedBlurRadius.toPx() }
                    if (raw.isFinite()) {
                        val r = raw.coerceAtLeast(1f)
                        runCatching {
                            RenderEffect
                                .createBlurEffect(r, r, Shader.TileMode.CLAMP)
                                .asComposeRenderEffect()
                        }.getOrNull()
                    } else {
                        null
                    }
                } else {
                    null
                }
            }
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .graphicsLayer {
                        renderEffect = cachedBlurEffect
                    }
                    .drawBehind {
                        if (size.width <= 0f || size.height <= 0f) return@drawBehind
                        val dx = backdrop.rootOrigin.x - selfOrigin.x
                        val dy = backdrop.rootOrigin.y - selfOrigin.y
                        translate(left = dx, top = dy) {
                            val bg = backdrop.backgroundLayer
                            if (bg != null && !bg.isReleased && bg.size.width > 0 && bg.size.height > 0) {
                                runCatching { drawLayer(bg) }
                            }
                            if (includeContentLayerInBlur) {
                                val fg = backdrop.contentLayer
                                if (fg != null && !fg.isReleased && fg.size.width > 0 && fg.size.height > 0) {
                                    runCatching { drawLayer(fg) }
                                }
                            }
                        }
                    }
            )
        }

        // Clean smoked/frosted fill + subtle uniform rim (no white glossy top highlight on dark boxes)
        Box(
            modifier = Modifier
                .matchParentSize()
                .background(resolvedFill, shape)
                .then(
                    if (showGlossHighlights && isGlass) {
                        Modifier.drawWithContent {
                            drawContent()
                            drawRect(
                                brush = Brush.verticalGradient(
                                    0.0f to Color(0x10FFFFFF),
                                    0.25f to Color.Transparent,
                                    1.0f to Color.Transparent
                                )
                            )
                        }
                    } else {
                        Modifier
                    }
                )
                .border(BorderStroke(borderWidth, resolvedBorderColor), shape)
        )

        CompositionLocalProvider(LocalContentColor provides resolvedContentColor) {
            content()
        }
    }
}

/**
 * Convenience smoked-glass card following the user's "Buramkan Kotak" blur setting.
 */
@Composable
fun GlassCard(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(GlassDefaults.CardCornerRadius),
    fillColor: Color? = null,
    borderColor: Color = GlassDefaults.Border,
    blurRadius: Dp? = null,
    shadowElevation: Dp = 10.dp,
    enableRealTimeBlur: Boolean = true,
    content: @Composable BoxScope.() -> Unit
) {
    GlassContainer(
        modifier = modifier,
        shape = shape,
        fillColor = fillColor,
        borderColor = borderColor,
        blurRadius = blurRadius,
        shadowElevation = shadowElevation,
        enableRealTimeBlur = enableRealTimeBlur,
        content = content
    )
}

/**
 * Lightweight dark glass pill / nested inner panel (no nested RenderEffect blur
 * to stay silky smooth on mid-range GPUs like SM-A155F).
 */
@Composable
fun GlassSubtleBox(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(14.dp),
    fillColor: Color = GlassDefaults.SmokedFillSubtle,
    borderColor: Color = GlassDefaults.Border.copy(alpha = 0.16f),
    content: @Composable BoxScope.() -> Unit
) {
    Box(
        modifier = modifier
            .clip(shape)
            .background(fillColor, shape)
            .border(BorderStroke(1.dp, borderColor), shape)
    ) {
        CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface) {
            content()
        }
    }
}

/**
 * Animated dark smoked-glass popup dialog with spring scale (0.85f -> 1.0f) + fade.
 * Respects reduced-motion settings automatically.
 */
@Composable
fun GlassAnimatedPopupDialog(
    onDismissRequest: () -> Unit,
    transformOrigin: TransformOrigin = TransformOrigin(0.5f, 0.35f),
    content: @Composable () -> Unit
) {
    val reducedMotion = LocalReducedMotion.current
    var visible by remember { mutableStateOf(reducedMotion) }
    var isDismissing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        visible = true
    }

    fun dismissWithAnimation() {
        if (isDismissing) return
        isDismissing = true
        if (reducedMotion) {
            onDismissRequest()
            return
        }
        scope.launch {
            visible = false
            delay(170L)
            onDismissRequest()
        }
    }

    Dialog(
        onDismissRequest = { dismissWithAnimation() },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 22.dp, vertical = 24.dp),
            contentAlignment = Alignment.Center
        ) {
            AnimatedVisibility(
                visible = visible,
                enter = if (reducedMotion) {
                    fadeIn(snap())
                } else {
                    fadeIn(tween(190)) + scaleIn(
                        initialScale = 0.85f,
                        transformOrigin = transformOrigin,
                        animationSpec = spring(
                            dampingRatio = 0.65f,
                            stiffness = Spring.StiffnessMediumLow
                        )
                    )
                },
                exit = if (reducedMotion) {
                    fadeOut(snap())
                } else {
                    fadeOut(tween(140)) + scaleOut(
                        targetScale = 0.85f,
                        transformOrigin = transformOrigin,
                        animationSpec = spring(
                            dampingRatio = 0.65f,
                            stiffness = Spring.StiffnessMediumLow
                        )
                    )
                }
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .shadow(22.dp, RoundedCornerShape(GlassDefaults.DialogCornerRadius))
                        .clip(RoundedCornerShape(GlassDefaults.DialogCornerRadius))
                        .background(GlassDefaults.DialogFill, RoundedCornerShape(GlassDefaults.DialogCornerRadius))
                        .border(BorderStroke(1.dp, GlassDefaults.Border), RoundedCornerShape(GlassDefaults.DialogCornerRadius))
                ) {
                    CompositionLocalProvider(LocalContentColor provides OnDarkPrimary) {
                        content()
                    }
                }
            }
        }
    }
}

/**
 * Tactile jelly-press container for popup tool items:
 * - Scales down to 0.92f while pressed
 * - Bounces back to 1.0f with Spring.DampingRatioLowBouncy
 * - Flashes a crisp white translucent glass highlight before firing [onClick]
 */
@Composable
fun JellyPressBox(
    enabled: Boolean = true,
    shape: Shape = RoundedCornerShape(14.dp),
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    val reducedMotion = LocalReducedMotion.current
    var pressed by remember { mutableStateOf(false) }
    var flashActive by remember { mutableStateOf(false) }
    val currentOnClick by androidx.compose.runtime.rememberUpdatedState(onClick)
    val scope = rememberCoroutineScope()

    androidx.compose.runtime.LaunchedEffect(enabled, reducedMotion) {
        if (!enabled) {
            pressed = false
            flashActive = false
        }
    }

    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled && !reducedMotion) 0.92f else 1.0f,
        animationSpec = if (reducedMotion) {
            snap()
        } else {
            spring(
                dampingRatio = Spring.DampingRatioLowBouncy,
                stiffness = Spring.StiffnessMedium
            )
        },
        label = "jelly_press_scale"
    )
    val flashAlpha by animateFloatAsState(
        targetValue = if (flashActive && enabled) 0.28f else 0f,
        animationSpec = if (reducedMotion) snap() else tween(if (flashActive) 65 else 160),
        label = "jelly_press_flash"
    )

    Box(
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(shape)
            .semantics { role = Role.Button }
            .pointerInput(enabled, reducedMotion) {
                if (!enabled) return@pointerInput
                try {
                    detectTapGestures(
                        onPress = {
                            pressed = true
                            flashActive = true
                            val released = tryAwaitRelease()
                            pressed = false
                            if (released) {
                                scope.launch {
                                    if (!reducedMotion) delay(90L)
                                    flashActive = false
                                    currentOnClick()
                                }
                            } else {
                                flashActive = false
                            }
                        }
                    )
                } finally {
                    pressed = false
                    flashActive = false
                }
            }
    ) {
        content()
        if (flashAlpha > 0.005f) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(Color.White.copy(alpha = flashAlpha), shape)
            )
        }
    }
}

/**
 * Helper to draw a glossy inner capsule highlight used by the floating dock.
 */
fun Modifier.liquidGlassRim(
    topColor: Color = GlassDefaults.TopInnerHighlight,
    bottomColor: Color = GlassDefaults.BottomInnerRim
): Modifier = drawBehind {
    val radius = size.height / 2f
    val inset = 1.dp.toPx()
    val strokeW = 1.1.dp.toPx()
    drawRoundRect(
        brush = Brush.verticalGradient(
            0f to topColor,
            0.35f to Color.Transparent,
            0.70f to Color.Transparent,
            1f to bottomColor
        ),
        topLeft = Offset(inset, inset),
        size = Size(
            (size.width - inset * 2f).coerceAtLeast(0f),
            (size.height - inset * 2f).coerceAtLeast(0f)
        ),
        cornerRadius = CornerRadius(radius, radius),
        style = Stroke(width = strokeW)
    )
}

@Immutable
data class GlassLaunchMotion(
    val alpha: Float = 1f,
    val scale: Float = 1f,
    val translationYPx: Float = 0f
)
