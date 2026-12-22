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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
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
 * GPU-accelerated studio background with optional sensor-driven parallax motion.
 *
 * Motion behavior:
 * - Active ONLY when the user selects an imported custom image (BackgroundTemplate.CUSTOM)
 * - Auto-detects Gyroscope and/or Accelerometer on each device; degrades silently to static if absent
 * - Remaps sensor axes using the active Display rotation (LocalView.current.display?.rotation)
 * - Applies scale (1.08f) + translation purely via GPU graphicsLayer so edges never clip
 * - Separates bitmap decoding from API 31+ blur so blur updates apply instantly on GPU
 */
@Composable
fun StudioBackground(
    settings: UserSettings,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    val bgPath = settings.customBackgroundPath
    val useCustom = settings.backgroundTemplate == BackgroundTemplate.CUSTOM &&
        !bgPath.isNullOrBlank() && File(bgPath).exists()

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        if (useCustom && bgPath != null) {
            val blurPercent = settings.backgroundBlurPercent.coerceIn(0, 100)
            var rawBitmap by remember(bgPath) { mutableStateOf<Bitmap?>(null) }
            var displayBitmap by remember(bgPath, blurPercent, Build.VERSION.SDK_INT) { mutableStateOf<Bitmap?>(null) }

            LaunchedEffect(bgPath) {
                rawBitmap = withContext(Dispatchers.IO) {
                    decodeSampledBitmap(bgPath, 1080)
                }
            }

            LaunchedEffect(rawBitmap, blurPercent) {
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
            }

            val motionOffset = rememberMotionParallaxOffset(enabled = true, maxShiftDp = 18f)

            val bmp = displayBitmap
            if (bmp != null) {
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
                        .background(Color.Black.copy(alpha = 0.34f))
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
    if (!enabled) return 0f to 0f

    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val view = LocalView.current
    val density = LocalDensity.current
    val maxShiftPx = remember(density, maxShiftDp) { with(density) { maxShiftDp.dp.toPx() } }

    var offsetX by remember { mutableFloatStateOf(0f) }
    var offsetY by remember { mutableFloatStateOf(0f) }

    DisposableEffect(context, lifecycleOwner, maxShiftPx) {
        val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        val gyro = sensorManager?.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
        val accel = sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)

        if (sensorManager == null || (gyro == null && accel == null)) {
            offsetX = 0f
            offsetY = 0f
            return@DisposableEffect onDispose {}
        }

        var smoothX = 0f
        var smoothY = 0f
        var gravityX = 0f
        var gravityY = 0f
        var gyroAccumX = 0f
        var gyroAccumY = 0f
        var lastGyroTsNs = 0L

        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                val rotation = view.display?.rotation ?: Surface.ROTATION_0
                when (event.sensor.type) {
                    Sensor.TYPE_GYROSCOPE -> {
                        val dt = if (lastGyroTsNs == 0L) {
                            0f
                        } else {
                            ((event.timestamp - lastGyroTsNs) * 1e-9f).coerceIn(0f, 0.1f)
                        }
                        lastGyroTsNs = event.timestamp
                        if (dt <= 0f) return

                        val (rx, ry) = remapMotionAxes(event.values[1], event.values[0], rotation)
                        // Gentle recentering decay so drift never pins background to an edge
                        gyroAccumX = (gyroAccumX + rx * dt * 1.15f) * 0.94f
                        gyroAccumY = (gyroAccumY + ry * dt * 1.15f) * 0.94f
                        val (cx, cy) = clampParallaxOffset(
                            dx = gyroAccumX * maxShiftPx,
                            dy = gyroAccumY * maxShiftPx,
                            maxPx = maxShiftPx
                        )
                        smoothX += (cx - smoothX) * 0.18f
                        smoothY += (cy - smoothY) * 0.18f
                        offsetX = smoothX
                        offsetY = smoothY
                    }

                    Sensor.TYPE_ACCELEROMETER -> {
                        // Use accelerometer directly if device has no gyroscope, capturing tilt & shake vibration
                        val ax = event.values[0]
                        val ay = event.values[1]
                        gravityX += (ax - gravityX) * 0.10f
                        gravityY += (ay - gravityY) * 0.10f
                        val dynX = (ax - gravityX) * 0.65f + gravityX * 0.35f
                        val dynY = (ay - gravityY) * 0.65f + gravityY * 0.35f
                        val (rx, ry) = remapMotionAxes(dynX, dynY, rotation)
                        val (cx, cy) = clampParallaxOffset(
                            dx = (rx / 6.0f) * maxShiftPx,
                            dy = -(ry / 6.0f) * maxShiftPx,
                            maxPx = maxShiftPx
                        )
                        smoothX += (cx - smoothX) * 0.14f
                        smoothY += (cy - smoothY) * 0.14f
                        offsetX = smoothX
                        offsetY = smoothY
                    }
                }
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }

        val activeSensor = gyro ?: accel
        var registered = false

        fun register() {
            if (!registered && activeSensor != null) {
                lastGyroTsNs = 0L
                registered = sensorManager.registerListener(listener, activeSensor, SensorManager.SENSOR_DELAY_GAME)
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

    return offsetX to offsetY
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

private const val PARALLAX_OVERSCAN_SCALE = 1.08f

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
