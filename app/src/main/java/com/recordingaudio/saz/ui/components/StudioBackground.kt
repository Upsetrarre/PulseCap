package com.recordingaudio.saz.ui.components

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.view.Surface
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.recordingaudio.saz.model.BackgroundTemplate
import com.recordingaudio.saz.model.BoxStyleTemplate
import com.recordingaudio.saz.model.UserSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * GPU-accelerated studio background with calm tilt-background-v2.js parallax smoothing.
 *
 * Physics behavior (matches tilt-background-v2.js):
 * - Active ONLY when the user selects an imported custom image (BackgroundTemplate.CUSTOM)
 * - Uses Sensor.TYPE_LINEAR_ACCELERATION (or high-pass filtered TYPE_ACCELEROMETER fallback)
 * - Sensitivity = 3.5, deadzone = 0.08, maxOffsetPx = 42, exponential smoothing lerp = 0.30/frame
 * - Dynamic overscan scale guarantees >= 42px margin on every edge so borders never clip
 * - Respects app & system reduced-motion settings
 */
@Composable
fun StudioBackground(
    settings: UserSettings,
    modifier: Modifier = Modifier,
    backgroundLayer: GraphicsLayer? = null,
    reducedMotion: Boolean = false,
    onCustomBackgroundReady: ((Boolean) -> Unit)? = null,
    content: @Composable BoxScope.() -> Unit
) {
    val bgPath = settings.customBackgroundPath
    val useCustom = settings.backgroundTemplate == BackgroundTemplate.CUSTOM &&
        !bgPath.isNullOrBlank() && File(bgPath).exists()

    val blurPercent = settings.backgroundBlurPercent.coerceIn(0, 100)
    var rawBitmap by remember(bgPath, useCustom) { mutableStateOf<Bitmap?>(null) }
    var displayBitmap by remember(bgPath, useCustom, blurPercent, Build.VERSION.SDK_INT) {
        mutableStateOf<Bitmap?>(null)
    }

    LaunchedEffect(bgPath, useCustom) {
        if (!useCustom || bgPath == null) {
            rawBitmap = null
            displayBitmap = null
            onCustomBackgroundReady?.invoke(true)
            return@LaunchedEffect
        }
        onCustomBackgroundReady?.invoke(false)
        rawBitmap = withContext(Dispatchers.IO) {
            decodeSampledBitmap(bgPath, 1080)
        }
    }

    LaunchedEffect(rawBitmap, blurPercent, useCustom) {
        if (!useCustom) return@LaunchedEffect
        val base = rawBitmap ?: run {
            displayBitmap = null
            return@LaunchedEffect
        }
        displayBitmap = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S && blurPercent > 0) {
            withContext(Dispatchers.Default) {
                legacySoftBlur(base, blurPercent)
            }
        } else {
            base
        }
        onCustomBackgroundReady?.invoke(true)
    }

    val (motionOffsetX, motionOffsetY) = rememberTiltParallaxOffset(
        enabled = useCustom && !reducedMotion,
        maxOffsetPx = TILT_MAX_OFFSET_PX
    )
    val shouldRecordBg = backgroundLayer != null &&
        settings.boxStyleTemplate != BoxStyleTemplate.STATIC &&
        !settings.lowPerformanceVisualizer

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        // Dedicated background layer recorded for real-time glassmorphism blur
        Box(
            modifier = Modifier
                .fillMaxSize()
                .then(
                    if (shouldRecordBg && backgroundLayer != null) {
                        Modifier.drawWithContent {
                            if (size.width > 0f && size.height > 0f && !backgroundLayer.isReleased) {
                                val recorded = runCatching {
                                    backgroundLayer.record {
                                        this@drawWithContent.drawContent()
                                    }
                                    drawLayer(backgroundLayer)
                                }.isSuccess
                                if (!recorded) {
                                    this@drawWithContent.drawContent()
                                }
                            } else {
                                this@drawWithContent.drawContent()
                            }
                        }
                    } else {
                        Modifier
                    }
                )
        ) {
            val useAmbientDarkGlow = !useCustom &&
                (settings.backgroundTemplate == BackgroundTemplate.DARK ||
                    settings.backgroundTemplate == BackgroundTemplate.CLEAN)
            val baseBgColor = MaterialTheme.colorScheme.background
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(baseBgColor)
                    .then(
                        if (useAmbientDarkGlow) {
                            val isClean = settings.backgroundTemplate == BackgroundTemplate.CLEAN
                            Modifier.drawWithCache {
                                // Smooth vertical matte charcoal gradient (lighter dark-grey at top, deep matte below)
                                val topTone = if (isClean) Color(0xFF3A3C42) else Color(0xFF333336)
                                val midTone = if (isClean) Color(0xFF282B33) else Color(0xFF222224)
                                val bottomTone = if (isClean) Color(0xFF1F222A) else Color(0xFF18181A)
                                val baseGrad = Brush.verticalGradient(
                                    0.0f to topTone,
                                    0.42f to midTone,
                                    1.0f to bottomTone
                                )
                                val maxDim = max(size.width, size.height).coerceAtLeast(1f)
                                // Primary upper-right neutral dark-grey atmospheric glow (behind the boxes)
                                val primaryGlow = Brush.radialGradient(
                                    0.0f to Color(0x88646468),
                                    0.38f to Color(0x4A48484C),
                                    0.75f to Color(0x142A2A2D),
                                    1.0f to Color.Transparent,
                                    center = Offset(size.width * 0.90f, size.height * 0.14f),
                                    radius = maxDim * 0.72f
                                )
                                // Soft secondary upper-left diffusion so top area has gentle ambient depth
                                val secondaryGlow = Brush.radialGradient(
                                    0.0f to Color(0x40525256),
                                    0.55f to Color(0x18343438),
                                    1.0f to Color.Transparent,
                                    center = Offset(size.width * 0.16f, size.height * 0.08f),
                                    radius = maxDim * 0.56f
                                )
                                // Subtle lower-right cool slate fade mirroring natural screen ambience
                                val lowerGlow = Brush.radialGradient(
                                    0.0f to Color(0x2E4A4A4E),
                                    0.65f to Color.Transparent,
                                    center = Offset(size.width * 0.95f, size.height * 0.72f),
                                    radius = maxDim * 0.52f
                                )
                                onDrawBehind {
                                    drawRect(brush = baseGrad)
                                    drawRect(brush = primaryGlow)
                                    drawRect(brush = secondaryGlow)
                                    drawRect(brush = lowerGlow)
                                }
                            }
                        } else {
                            Modifier
                        }
                    )
            )
            val bmp = displayBitmap
            if (useCustom && bmp != null) {
                val blurRadius = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && blurPercent > 0) {
                    ((blurPercent / 100f) * 32f).dp
                } else {
                    0.dp
                }
                // Apply blur on the static Image once, then translate/scale via outer GPU layer
                // so parallax motion never re-blurs the bitmap or triggers recomposition.
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            val safeScaleX = if (size.width > 0f) {
                                ((size.width + TILT_MAX_OFFSET_PX * 2f) / size.width).coerceAtLeast(1.06f)
                            } else {
                                INERTIA_OVERSCAN_SCALE
                            }
                            val safeScaleY = if (size.height > 0f) {
                                ((size.height + TILT_MAX_OFFSET_PX * 2f) / size.height).coerceAtLeast(1.06f)
                            } else {
                                INERTIA_OVERSCAN_SCALE
                            }
                            scaleX = safeScaleX
                            scaleY = safeScaleY
                            translationX = motionOffsetX.value
                            translationY = motionOffsetY.value
                        }
                ) {
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxSize()
                            .then(if (blurRadius > 0.dp) Modifier.blur(blurRadius) else Modifier)
                    )
                }
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.28f))
                )
            }
        }

        content()
    }
}

@Composable
private fun rememberTiltParallaxOffset(
    enabled: Boolean,
    maxOffsetPx: Float
): Pair<State<Float>, State<Float>> {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val view = LocalView.current

    val targetOffsetX = remember { mutableFloatStateOf(0f) }
    val targetOffsetY = remember { mutableFloatStateOf(0f) }
    val smoothOffsetX = remember { mutableFloatStateOf(0f) }
    val smoothOffsetY = remember { mutableFloatStateOf(0f) }
    var lastImpulseAtMs by remember { mutableStateOf(0L) }

    // Return target cleanly to center (0f, 0f) if sensor stream pauses after a gesture
    LaunchedEffect(enabled, lastImpulseAtMs) {
        if (!enabled) return@LaunchedEffect
        delay(180L)
        if (System.currentTimeMillis() - lastImpulseAtMs >= 160L) {
            targetOffsetX.floatValue = 0f
            targetOffsetY.floatValue = 0f
        }
    }

    // Smooth calm exponential lerp matching tilt-background-v2.js (smoothing = 0.30, NO bounce)
    LaunchedEffect(enabled) {
        if (!enabled) {
            targetOffsetX.floatValue = 0f
            targetOffsetY.floatValue = 0f
            smoothOffsetX.floatValue = 0f
            smoothOffsetY.floatValue = 0f
            return@LaunchedEffect
        }
        snapshotFlow { targetOffsetX.floatValue to targetOffsetY.floatValue }
            .collectLatest { (tx, ty) ->
                while (abs(smoothOffsetX.floatValue - tx) >= TILT_SETTLE_EPSILON_PX ||
                    abs(smoothOffsetY.floatValue - ty) >= TILT_SETTLE_EPSILON_PX
                ) {
                    withFrameNanos {
                        val nextX = smoothOffsetX.floatValue + (tx - smoothOffsetX.floatValue) * TILT_SMOOTHING
                        val nextY = smoothOffsetY.floatValue + (ty - smoothOffsetY.floatValue) * TILT_SMOOTHING
                        smoothOffsetX.floatValue = if (abs(tx - nextX) < TILT_SETTLE_EPSILON_PX) tx else nextX
                        smoothOffsetY.floatValue = if (abs(ty - nextY) < TILT_SETTLE_EPSILON_PX) ty else nextY
                    }
                }
                smoothOffsetX.floatValue = tx
                smoothOffsetY.floatValue = ty
            }
    }

    DisposableEffect(enabled, context, lifecycleOwner, maxOffsetPx) {
        if (!enabled) {
            targetOffsetX.floatValue = 0f
            targetOffsetY.floatValue = 0f
            return@DisposableEffect onDispose {}
        }

        val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        val linearAccel = sensorManager?.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION)
        val rawAccel = sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        val activeSensor = linearAccel ?: rawAccel

        if (sensorManager == null || activeSensor == null) {
            targetOffsetX.floatValue = 0f
            targetOffsetY.floatValue = 0f
            return@DisposableEffect onDispose {}
        }

        // High-pass filter state for devices lacking TYPE_LINEAR_ACCELERATION
        var gravityX = 0f
        var gravityY = 0f
        var hasGravitySeed = false

        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                val rotation = view.display?.rotation ?: Surface.ROTATION_0
                val linX: Float
                val linY: Float

                when (event.sensor.type) {
                    Sensor.TYPE_LINEAR_ACCELERATION -> {
                        linX = event.values[0]
                        linY = event.values[1]
                    }
                    Sensor.TYPE_ACCELEROMETER -> {
                        val ax = event.values[0]
                        val ay = event.values[1]
                        if (!hasGravitySeed) {
                            gravityX = ax
                            gravityY = ay
                            hasGravitySeed = true
                            return
                        }
                        val alpha = 0.85f
                        gravityX = alpha * gravityX + (1f - alpha) * ax
                        gravityY = alpha * gravityY + (1f - alpha) * ay
                        linX = ax - gravityX
                        linY = ay - gravityY
                    }
                    else -> return
                }

                val magX = abs(linX)
                val magY = abs(linY)
                if (magX < TILT_DEADZONE && magY < TILT_DEADZONE) {
                    if (targetOffsetX.floatValue != 0f) targetOffsetX.floatValue = 0f
                    if (targetOffsetY.floatValue != 0f) targetOffsetY.floatValue = 0f
                    return
                }

                val (dx, dy) = computeTiltOffset(
                    linearX = if (magX >= TILT_DEADZONE) linX else 0f,
                    linearY = if (magY >= TILT_DEADZONE) linY else 0f,
                    rotation = rotation,
                    sensitivity = TILT_SENSITIVITY,
                    maxPx = maxOffsetPx
                )
                if (abs(dx - targetOffsetX.floatValue) >= 0.2f || abs(dy - targetOffsetY.floatValue) >= 0.2f) {
                    targetOffsetX.floatValue = dx
                    targetOffsetY.floatValue = dy
                    lastImpulseAtMs = System.currentTimeMillis()
                }
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }

        var registered = false

        fun register() {
            if (!registered) {
                hasGravitySeed = false
                registered = sensorManager.registerListener(
                    listener,
                    activeSensor,
                    SensorManager.SENSOR_DELAY_GAME
                )
            }
        }

        fun unregister() {
            if (registered) {
                sensorManager.unregisterListener(listener)
                registered = false
                targetOffsetX.floatValue = 0f
                targetOffsetY.floatValue = 0f
            }
        }

        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> register()
                Lifecycle.Event.ON_PAUSE -> unregister()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
            register()
        }

        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            unregister()
        }
    }

    return smoothOffsetX to smoothOffsetY
}

/**
 * Pure helper matching tilt-background-v2.js exact offset formula:
 * dx = clamp(-rx / sensitivity, -1, 1) * maxPx
 * dy = clamp(ry / sensitivity, -1, 1) * maxPx
 */
fun computeTiltOffset(
    linearX: Float,
    linearY: Float,
    rotation: Int,
    sensitivity: Float = TILT_SENSITIVITY,
    maxPx: Float = TILT_MAX_OFFSET_PX
): Pair<Float, Float> {
    val safeSens = sensitivity.coerceAtLeast(0.1f)
    val safeMax = maxPx.coerceAtLeast(0f)
    val (rx, ry) = remapMotionAxes(linearX, linearY, rotation)
    val nx = (-rx / safeSens).coerceIn(-1f, 1f)
    val ny = (ry / safeSens).coerceIn(-1f, 1f)
    return (nx * safeMax) to (ny * safeMax)
}

/**
 * Pure helper mapping raw sensor X/Y signals into screen coordinates for all 4 display rotations.
 */
object MotionParallaxMath {
    fun detectPreferredSensorLabel(hasGyroscope: Boolean, hasAccelerometer: Boolean): String = when {
        hasGyroscope -> "GYROSCOPE"
        hasAccelerometer -> "ACCELEROMETER"
        else -> "NONE"
    }

    fun detectPreferredInertiaSensor(
        hasLinearAcceleration: Boolean,
        hasAccelerometer: Boolean
    ): String = when {
        hasLinearAcceleration -> "LINEAR_ACCELERATION"
        hasAccelerometer -> "ACCELEROMETER_HPF"
        else -> "NONE"
    }
}

fun remapMotionAxes(rawX: Float, rawY: Float, rotation: Int): Pair<Float, Float> = when (rotation) {
    Surface.ROTATION_90 -> -rawY to rawX
    Surface.ROTATION_180 -> -rawX to -rawY
    Surface.ROTATION_270 -> rawY to -rawX
    else -> rawX to rawY
}

fun clampParallaxOffset(dx: Float, dy: Float, maxPx: Float): Pair<Float, Float> {
    val limit = maxPx.coerceAtLeast(0f)
    return dx.coerceIn(-limit, limit) to dy.coerceIn(-limit, limit)
}

const val INERTIA_OVERSCAN_SCALE = 1.12f
const val TILT_MAX_OFFSET_PX = 42f
const val TILT_SMOOTHING = 0.30f
const val TILT_DEADZONE = 0.08f
const val TILT_SENSITIVITY = 3.5f
private const val TILT_SETTLE_EPSILON_PX = 0.05f

private fun decodeSampledBitmap(path: String, maxDim: Int): Bitmap? {
    return runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        var sampleSize = 1
        while (bounds.outWidth / sampleSize > maxDim || bounds.outHeight / sampleSize > maxDim) {
            sampleSize *= 2
        }
        val opts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
        BitmapFactory.decodeFile(path, opts)
    }.getOrNull()
}

private fun legacySoftBlur(source: Bitmap, blurPercent: Int): Bitmap {
    val factor = 1f - (blurPercent / 100f) * 0.90f
    val smallW = max(12, (source.width * factor * 0.35f).roundToInt())
    val smallH = max(12, (source.height * factor * 0.35f).roundToInt())
    val small = Bitmap.createScaledBitmap(source, smallW, smallH, true)
    return try {
        Bitmap.createScaledBitmap(small, source.width, source.height, true)
    } finally {
        if (small != source && !small.isRecycled) {
            small.recycle()
        }
    }
}
