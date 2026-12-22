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
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * GPU-accelerated studio background with smooth sensor-driven parallax motion.
 *
 * Motion behavior:
 * - Active ONLY when the user selects an imported custom image (BackgroundTemplate.CUSTOM)
 * - Respects app & system reduced-motion settings
 * - Prefers fused TYPE_ROTATION_VECTOR / TYPE_GRAVITY before low-pass filtered TYPE_ACCELEROMETER
 * - Smooths target X/Y with animateFloatAsState(spring(NoBouncy, VeryLow)) to prevent jitter
 * - Applies overscan scale (1.09f) + translation purely via GPU graphicsLayer so edges never leak
 * - Records the rendered backdrop into [backgroundLayer] so glass cards/dock can blur it in real time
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

    val motionOffset = rememberMotionParallaxOffset(
        enabled = useCustom && !reducedMotion,
        maxShiftDp = PARALLAX_MAX_SHIFT_DP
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
                            scaleX = PARALLAX_OVERSCAN_SCALE
                            scaleY = PARALLAX_OVERSCAN_SCALE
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
private fun rememberMotionParallaxOffset(
    enabled: Boolean,
    maxShiftDp: Float
): Pair<Float, Float> {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val view = LocalView.current
    val density = LocalDensity.current
    val maxShiftPx = remember(density, maxShiftDp) { with(density) { maxShiftDp.dp.toPx() } }

    var targetOffsetX by remember { mutableFloatStateOf(0f) }
    var targetOffsetY by remember { mutableFloatStateOf(0f) }

    DisposableEffect(enabled, context, lifecycleOwner, maxShiftPx) {
        if (!enabled) {
            targetOffsetX = 0f
            targetOffsetY = 0f
            return@DisposableEffect onDispose {}
        }

        val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        val rotationVector = sensorManager?.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
        val gravity = sensorManager?.getDefaultSensor(Sensor.TYPE_GRAVITY)
        val accelerometer = sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        val gyro = sensorManager?.getDefaultSensor(Sensor.TYPE_GYROSCOPE)

        val activeSensor = rotationVector ?: gravity ?: accelerometer ?: gyro
        if (sensorManager == null || activeSensor == null) {
            targetOffsetX = 0f
            targetOffsetY = 0f
            return@DisposableEffect onDispose {}
        }

        var baselinePitch = 0f
        var baselineRoll = 0f
        var hasBaseline = false
        val rotationMatrix = FloatArray(9)
        val orientationAngles = FloatArray(3)

        var filteredX = 0f
        var filteredY = 0f
        var gyroAccumX = 0f
        var gyroAccumY = 0f
        var lastGyroTsNs = 0L

        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                val rotation = view.display?.rotation ?: Surface.ROTATION_0
                when (event.sensor.type) {
                    Sensor.TYPE_ROTATION_VECTOR -> {
                        SensorManager.getRotationMatrixFromVector(rotationMatrix, event.values)
                        SensorManager.getOrientation(rotationMatrix, orientationAngles)
                        val pitch = orientationAngles[1]
                        val roll = orientationAngles[2]
                        if (!hasBaseline) {
                            baselinePitch = pitch
                            baselineRoll = roll
                            hasBaseline = true
                        } else {
                            // Ultra-gentle baseline drift tracking so holding phone at any angle feels centered
                            baselinePitch += (pitch - baselinePitch) * 0.008f
                            baselineRoll += (roll - baselineRoll) * 0.008f
                        }
                        val deltaRoll = roll - baselineRoll
                        val deltaPitch = pitch - baselinePitch
                        val (rx, ry) = remapMotionAxes(deltaRoll, deltaPitch, rotation)
                        val (cx, cy) = clampParallaxOffset(
                            dx = (rx / 0.35f) * maxShiftPx,
                            dy = (ry / 0.35f) * maxShiftPx,
                            maxPx = maxShiftPx
                        )
                        // Low-pass filter before feeding into very-low-stiffness spring
                        filteredX += (cx - filteredX) * 0.08f
                        filteredY += (cy - filteredY) * 0.08f
                        targetOffsetX = filteredX
                        targetOffsetY = filteredY
                    }

                    Sensor.TYPE_GRAVITY -> {
                        val gx = event.values[0]
                        val gy = event.values[1]
                        val (rx, ry) = remapMotionAxes(gx, gy, rotation)
                        val (cx, cy) = clampParallaxOffset(
                            dx = (rx / 5.5f) * maxShiftPx,
                            dy = -(ry / 5.5f) * maxShiftPx,
                            maxPx = maxShiftPx
                        )
                        filteredX += (cx - filteredX) * 0.08f
                        filteredY += (cy - filteredY) * 0.08f
                        targetOffsetX = filteredX
                        targetOffsetY = filteredY
                    }

                    Sensor.TYPE_ACCELEROMETER -> {
                        // Strong low-pass filter strips raw accelerometer jitter on mid-range sensors (e.g. SM-A155F)
                        val ax = event.values[0]
                        val ay = event.values[1]
                        val (rx, ry) = remapMotionAxes(ax, ay, rotation)
                        val (cx, cy) = clampParallaxOffset(
                            dx = (rx / 6.5f) * maxShiftPx,
                            dy = -(ry / 6.5f) * maxShiftPx,
                            maxPx = maxShiftPx
                        )
                        filteredX += (cx - filteredX) * 0.06f
                        filteredY += (cy - filteredY) * 0.06f
                        targetOffsetX = filteredX
                        targetOffsetY = filteredY
                    }

                    Sensor.TYPE_GYROSCOPE -> {
                        val dt = if (lastGyroTsNs == 0L) {
                            0f
                        } else {
                            ((event.timestamp - lastGyroTsNs) * 1e-9f).coerceIn(0f, 0.1f)
                        }
                        lastGyroTsNs = event.timestamp
                        if (dt <= 0f) return
                        val (rx, ry) = remapMotionAxes(event.values[1], event.values[0], rotation)
                        gyroAccumX = (gyroAccumX + rx * dt * 0.75f) * 0.96f
                        gyroAccumY = (gyroAccumY + ry * dt * 0.75f) * 0.96f
                        val (cx, cy) = clampParallaxOffset(
                            dx = gyroAccumX * maxShiftPx,
                            dy = gyroAccumY * maxShiftPx,
                            maxPx = maxShiftPx
                        )
                        filteredX += (cx - filteredX) * 0.10f
                        filteredY += (cy - filteredY) * 0.10f
                        targetOffsetX = filteredX
                        targetOffsetY = filteredY
                    }
                }
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }

        var registered = false

        fun register() {
            if (!registered) {
                lastGyroTsNs = 0L
                hasBaseline = false
                registered = sensorManager.registerListener(
                    listener,
                    activeSensor,
                    SensorManager.SENSOR_DELAY_UI
                )
            }
        }

        fun unregister() {
            if (registered) {
                sensorManager.unregisterListener(listener)
                registered = false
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

    // Smooth critically damped spring removes remaining micro-jitter for silky flowing parallax
    val smoothX by animateFloatAsState(
        targetValue = if (enabled) targetOffsetX else 0f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessVeryLow
        ),
        label = "parallax_offset_x"
    )
    val smoothY by animateFloatAsState(
        targetValue = if (enabled) targetOffsetY else 0f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessVeryLow
        ),
        label = "parallax_offset_y"
    )

    return smoothX to smoothY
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

    fun detectPreferredMotionSensor(
        hasRotationVector: Boolean,
        hasGravity: Boolean,
        hasAccelerometer: Boolean,
        hasGyroscope: Boolean
    ): String = when {
        hasRotationVector -> "ROTATION_VECTOR"
        hasGravity -> "GRAVITY"
        hasAccelerometer -> "ACCELEROMETER"
        hasGyroscope -> "GYROSCOPE"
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

private const val PARALLAX_OVERSCAN_SCALE = 1.09f
private const val PARALLAX_MAX_SHIFT_DP = 16f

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
    return Bitmap.createScaledBitmap(small, source.width, source.height, true)
}
