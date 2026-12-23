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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.drawWithContent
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

    val motionOffset = rememberInertiaJellyOffset(
        enabled = useCustom && !reducedMotion,
        maxShiftDp = INERTIA_MAX_SHIFT_DP
    )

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
                    if (backgroundLayer != null) {
                        Modifier.drawWithContent {
                            backgroundLayer.record {
                                this@drawWithContent.drawContent()
                            }
                            drawLayer(backgroundLayer)
                        }
                    } else {
                        Modifier
                    }
                )
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.background)
            )
            val bmp = displayBitmap
            if (useCustom && bmp != null) {
                val blurRadius = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && blurPercent > 0) {
                    ((blurPercent / 100f) * 32f).dp
                } else {
                    0.dp
                }
                Image(
                    bitmap = bmp.asImageBitmap(),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            scaleX = INERTIA_OVERSCAN_SCALE
                            scaleY = INERTIA_OVERSCAN_SCALE
                            translationX = motionOffset.first
                            translationY = motionOffset.second
                        }
                        .then(if (blurRadius > 0.dp) Modifier.blur(blurRadius) else Modifier)
                )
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
): Pair<Float, Float> {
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
                    targetOffsetX = 0f
                    targetOffsetY = 0f
                    return
                }

                val (dx, dy) = computeInertiaOffset(
                    linearX = if (magX >= INERTIA_DEADZONE) linX else 0f,
                    linearY = if (magY >= INERTIA_DEADZONE) linY else 0f,
                    rotation = rotation,
                    sensitivityPx = sensitivityPxPerMs2,
                    maxPx = maxShiftPx
                )
                targetOffsetX = dx
                targetOffsetY = dy
                lastImpulseAtMs = System.currentTimeMillis()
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

    // Playful bouncy jelly spring back to center (0f, 0f)
    val smoothX by animateFloatAsState(
        targetValue = if (enabled) targetOffsetX else 0f,
        animationSpec = spring(
            dampingRatio = INERTIA_SPRING_DAMPING,
            stiffness = Spring.StiffnessLow
        ),
        label = "inertia_jelly_x"
    )
    val smoothY by animateFloatAsState(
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
