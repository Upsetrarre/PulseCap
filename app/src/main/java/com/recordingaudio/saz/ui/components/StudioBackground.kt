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
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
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
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * GPU-accelerated studio background with inertia + jelly-bounce shake physics.
 *
 * Physics behavior:
 * - Active ONLY when the user selects an imported custom image (BackgroundTemplate.CUSTOM)
 * - Does NOT follow static phone tilt/gravity
 * - Uses Sensor.TYPE_LINEAR_ACCELERATION (or high-pass filtered TYPE_ACCELEROMETER fallback)
 * - Moves OPPOSITE to shake direction (inertia: shake left -> image shifts right)
 * - Clamped to ±24dp with 1.12f overscan scale so edges never clip during bounce
 * - Drives translationX/Y via animateFloatAsState(spring(dampingRatio = 0.45f, StiffnessLow))
 *   for a playful jelly bounce that settles back to center (0f, 0f) when still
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

    val (motionOffsetX, motionOffsetY) = rememberInertiaJellyOffset(
        enabled = useCustom && !reducedMotion,
        maxShiftDp = INERTIA_MAX_SHIFT_DP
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
                // so shake bounce never re-blurs the bitmap or triggers recomposition.
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            scaleX = INERTIA_OVERSCAN_SCALE
                            scaleY = INERTIA_OVERSCAN_SCALE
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
private fun rememberInertiaJellyOffset(
    enabled: Boolean,
    maxShiftDp: Float
): Pair<State<Float>, State<Float>> {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val view = LocalView.current
    val density = LocalDensity.current
    val maxShiftPx = remember(density, maxShiftDp) { with(density) { maxShiftDp.dp.toPx() } }
    val sensitivityPxPerMs2 = remember(density) {
        with(density) { INERTIA_SENSITIVITY.dp.toPx() }
    }

    var targetOffsetX by remember { mutableFloatStateOf(0f) }
    var targetOffsetY by remember { mutableFloatStateOf(0f) }
    var lastImpulseAtMs by remember { mutableStateOf(0L) }

    // Return target smoothly to exact center (0f, 0f) when no shake impulse occurs for a moment
    LaunchedEffect(enabled, lastImpulseAtMs) {
        if (!enabled) return@LaunchedEffect
        delay(120L)
        if (System.currentTimeMillis() - lastImpulseAtMs >= 110L) {
            targetOffsetX = 0f
            targetOffsetY = 0f
        }
    }

    DisposableEffect(enabled, context, lifecycleOwner, maxShiftPx, sensitivityPxPerMs2) {
        if (!enabled) {
            targetOffsetX = 0f
            targetOffsetY = 0f
            return@DisposableEffect onDispose {}
        }

        val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        val linearAccel = sensorManager?.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION)
        val rawAccel = sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        val activeSensor = linearAccel ?: rawAccel

        if (sensorManager == null || activeSensor == null) {
            targetOffsetX = 0f
            targetOffsetY = 0f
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
                        // High-pass filter strips static gravity/tilt so only sudden hand shakes pass through
                        val alpha = 0.85f
                        gravityX = alpha * gravityX + (1f - alpha) * ax
                        gravityY = alpha * gravityY + (1f - alpha) * ay
                        linX = ax - gravityX
                        linY = ay - gravityY
                    }
                    else -> return
                }

                // Dead-zone suppresses resting sensor noise so background stays still on a table
                val magX = abs(linX)
                val magY = abs(linY)
                if (magX < INERTIA_DEADZONE && magY < INERTIA_DEADZONE) {
                    if (targetOffsetX != 0f) targetOffsetX = 0f
                    if (targetOffsetY != 0f) targetOffsetY = 0f
                    return
                }

                val (dx, dy) = computeInertiaOffset(
                    linearX = if (magX >= INERTIA_DEADZONE) linX else 0f,
                    linearY = if (magY >= INERTIA_DEADZONE) linY else 0f,
                    rotation = rotation,
                    sensitivityPx = sensitivityPxPerMs2,
                    maxPx = maxShiftPx
                )
                if (abs(dx - targetOffsetX) >= 0.5f || abs(dy - targetOffsetY) >= 0.5f) {
                    targetOffsetX = dx
                    targetOffsetY = dy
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
                targetOffsetX = 0f
                targetOffsetY = 0f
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

    // Playful bouncy jelly spring back to center (0f, 0f) — returned as State<Float> so only GPU layer reads it
    val smoothX = animateFloatAsState(
        targetValue = if (enabled) targetOffsetX else 0f,
        animationSpec = spring(
            dampingRatio = INERTIA_SPRING_DAMPING,
            stiffness = Spring.StiffnessLow
        ),
        label = "inertia_jelly_x"
    )
    val smoothY = animateFloatAsState(
        targetValue = if (enabled) targetOffsetY else 0f,
        animationSpec = spring(
            dampingRatio = INERTIA_SPRING_DAMPING,
            stiffness = Spring.StiffnessLow
        ),
        label = "inertia_jelly_y"
    )

    return smoothX to smoothY
}

/**
 * Pure helper mapping physical linear acceleration into opposite-direction inertia offsets.
 * Shake phone left (+ax) -> background shifts right (-dx), then springs back to center.
 */
fun computeInertiaOffset(
    linearX: Float,
    linearY: Float,
    rotation: Int,
    sensitivityPx: Float,
    maxPx: Float
): Pair<Float, Float> {
    val (rx, ry) = remapMotionAxes(linearX, linearY, rotation)
    // Opposite direction for genuine physical inertia (Y axis inverted relative to screen coordinates)
    return clampParallaxOffset(
        dx = -rx * sensitivityPx,
        dy = ry * sensitivityPx,
        maxPx = maxPx
    )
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
const val INERTIA_MAX_SHIFT_DP = 24f
const val INERTIA_SENSITIVITY = 4.2f
const val INERTIA_SPRING_DAMPING = 0.45f
private const val INERTIA_DEADZONE = 0.28f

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
