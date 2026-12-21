package com.recordingaudio.saz.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import com.recordingaudio.saz.MainActivity
import com.recordingaudio.saz.logging.LogManager
import com.recordingaudio.saz.model.CaptureSignalState
import com.recordingaudio.saz.model.LogSeverity
import com.recordingaudio.saz.model.RecordingSnapshot
import com.recordingaudio.saz.model.RecordingState
import com.recordingaudio.saz.service.AudioRecordingService
import com.recordingaudio.saz.storage.RecordingFileManager
import kotlin.math.abs

/**
 * Repaired optional draggable floating quick-control overlay.
 *
 * Fixes applied:
 * - Removes FLAG_LAYOUT_NO_LIMITS (preventing offscreen placement on Android 12–16)
 * - Adds FLAG_NOT_TOUCH_MODAL and display cutout handling
 * - Clamps drag coordinates inside actual display bounds
 * - Adds explicit Close button (✕) alongside Start/Pause/Resume and Stop
 * - Syncs strictly to real AudioRecordingService state and never fakes status
 * - Logs exact WindowManager lifecycle errors with stack traces locally
 */
class FloatingControlManager(
    private val context: Context,
    private val logManager: LogManager,
    private val onAction: (String) -> Unit,
    private val onCloseRequested: () -> Unit
) {
    private val windowManager: WindowManager? =
        context.applicationContext.getSystemService(Context.WINDOW_SERVICE) as? WindowManager

    private var rootView: LinearLayout? = null
    private var statusDot: View? = null
    private var stateText: TextView? = null
    private var timerText: TextView? = null
    private var primaryActionBtn: TextView? = null
    private var stopActionBtn: TextView? = null
    private var params: WindowManager.LayoutParams? = null

    val isShowing: Boolean
        get() = rootView != null && rootView?.isAttachedToWindow == true

    @SuppressLint("ClickableViewAccessibility")
    fun show(snapshot: RecordingSnapshot): Boolean {
        if (!Settings.canDrawOverlays(context)) {
            logManager.log(
                LogSeverity.WARN,
                "Overlay",
                "Cannot display floating overlay: SYSTEM_ALERT_WINDOW permission not granted"
            )
            hide()
            return false
        }

        val wm = windowManager
        if (wm == null) {
            logManager.log(LogSeverity.ERROR, "Overlay", "WindowManager system service returned null")
            return false
        }

        if (rootView != null) {
            if (rootView?.isAttachedToWindow == true) {
                update(snapshot)
                return true
            } else {
                hide()
            }
        }

        val layoutType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            layoutType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dp(16)
            y = dp(120)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }

        val container = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(7), dp(8), dp(7))
            elevation = dp(10).toFloat()
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(24).toFloat()
                setColor(Color.parseColor("#EB1A202C"))
                setStroke(dp(1), Color.parseColor("#6638BDF8"))
            }
        }

        val dot = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(9), dp(9)).apply {
                marginEnd = dp(7)
            }
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#64748B"))
            }
        }

        val metaColumn = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, dp(8), 0)
        }

        val timer = TextView(context).apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.MONOSPACE
            text = "00:00"
        }

        val statusLabel = TextView(context).apply {
            setTextColor(Color.parseColor("#94A3B8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 9f)
            typeface = Typeface.MONOSPACE
            text = "IDLE"
        }

        metaColumn.addView(timer)
        metaColumn.addView(statusLabel)

        val primaryBtn = createActionChip("Start", "#38BDF8") {
            when (AudioRecordingService.snapshot.value.state) {
                RecordingState.RECORDING -> onAction(AudioRecordingService.ACTION_PAUSE)
                RecordingState.PAUSED -> onAction(AudioRecordingService.ACTION_RESUME)
                RecordingState.IDLE -> {
                    val openIntent = Intent(context, MainActivity::class.java).apply {
                        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                        putExtra(MainActivity.EXTRA_TRIGGER_START, true)
                    }
                    runCatching { context.startActivity(openIntent) }
                        .onFailure { err -> logManager.logException("Overlay", "Failed launching MainActivity from overlay", err) }
                }
                else -> Unit
            }
        }

        val stopBtn = createActionChip("Stop", "#F43F5E") {
            onAction(AudioRecordingService.ACTION_STOP)
        }.apply {
            layoutParams = (layoutParams as LinearLayout.LayoutParams).apply {
                marginStart = dp(5)
            }
        }

        val closeBtn = createActionChip("✕", "#64748B") {
            onCloseRequested()
        }.apply {
            minWidth = dp(34)
            setPadding(dp(8), dp(6), dp(8), dp(6))
            layoutParams = (layoutParams as LinearLayout.LayoutParams).apply {
                marginStart = dp(5)
            }
            contentDescription = "Close floating overlay"
        }

        container.addView(dot)
        container.addView(metaColumn)
        container.addView(primaryBtn)
        container.addView(stopBtn)
        container.addView(closeBtn)

        // Smooth drag handling clamped to visible display bounds
        var initialX = 0
        var initialY = 0
        var downX = 0f
        var downY = 0f
        var dragged = false

        container.setOnTouchListener { view, event ->
            val currentLp = params ?: return@setOnTouchListener false
            val dm = context.resources.displayMetrics
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = currentLp.x
                    initialY = currentLp.y
                    downX = event.rawX
                    downY = event.rawY
                    dragged = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - downX).toInt()
                    val dy = (event.rawY - downY).toInt()
                    if (abs(dx) > 6 || abs(dy) > 6) {
                        dragged = true
                        val maxX = (dm.widthPixels - view.width).coerceAtLeast(0)
                        val maxY = (dm.heightPixels - view.height).coerceAtLeast(0)
                        currentLp.x = (initialX + dx).coerceIn(0, maxX)
                        currentLp.y = (initialY + dy).coerceIn(0, maxY)
                        runCatching { wm.updateViewLayout(container, currentLp) }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> dragged
                else -> false
            }
        }

        return try {
            wm.addView(container, lp)
            rootView = container
            params = lp
            statusDot = dot
            stateText = statusLabel
            timerText = timer
            primaryActionBtn = primaryBtn
            stopActionBtn = stopBtn
            update(snapshot)
            logManager.log(
                LogSeverity.INFO,
                "Overlay",
                "Overlay attached (type=$layoutType, x=${lp.x}, y=${lp.y}, canDraw=${Settings.canDrawOverlays(context)})"
            )
            true
        } catch (e: Exception) {
            logManager.logException("Overlay", "WindowManager.addView failed", e)
            hide()
            false
        }
    }

    fun update(snapshot: RecordingSnapshot) {
        val view = rootView ?: return
        if (!Settings.canDrawOverlays(context)) {
            logManager.log(LogSeverity.WARN, "Overlay", "Overlay permission revoked; detaching floating pill")
            hide()
            return
        }
        if (!view.isAttachedToWindow) {
            logManager.log(LogSeverity.WARN, "Overlay", "Overlay detached unexpectedly by system")
            rootView = null
            return
        }

        timerText?.text = RecordingFileManager.formatDuration(snapshot.durationMs)
        val dotBg = statusDot?.background as? GradientDrawable

        when (snapshot.state) {
            RecordingState.RECORDING -> {
                val (dotHex, label) = when (snapshot.diagnostics.signalState) {
                    CaptureSignalState.AUDIO_DETECTED -> "#10B981" to "AUDIO"
                    CaptureSignalState.SILENCE -> "#F59E0B" to "SILENCE"
                    CaptureSignalState.CAPTURE_ERROR -> "#F43F5E" to "ERROR"
                    CaptureSignalState.NO_DATA -> "#F43F5E" to "NO DATA"
                }
                dotBg?.setColor(Color.parseColor(dotHex))
                stateText?.text = label
                stateText?.setTextColor(Color.parseColor(dotHex))
                primaryActionBtn?.text = "Pause"
                primaryActionBtn?.visibility = View.VISIBLE
                stopActionBtn?.visibility = View.VISIBLE
            }
            RecordingState.PAUSED -> {
                dotBg?.setColor(Color.parseColor("#F59E0B"))
                stateText?.text = "PAUSED"
                stateText?.setTextColor(Color.parseColor("#F59E0B"))
                primaryActionBtn?.text = "Resume"
                primaryActionBtn?.visibility = View.VISIBLE
                stopActionBtn?.visibility = View.VISIBLE
            }
            RecordingState.STARTING -> {
                dotBg?.setColor(Color.parseColor("#38BDF8"))
                stateText?.text = "START..."
                stateText?.setTextColor(Color.parseColor("#38BDF8"))
                primaryActionBtn?.visibility = View.GONE
                stopActionBtn?.visibility = View.GONE
            }
            RecordingState.STOPPING -> {
                dotBg?.setColor(Color.parseColor("#38BDF8"))
                stateText?.text = "SAVING"
                stateText?.setTextColor(Color.parseColor("#38BDF8"))
                primaryActionBtn?.visibility = View.GONE
                stopActionBtn?.visibility = View.GONE
            }
            RecordingState.IDLE -> {
                dotBg?.setColor(Color.parseColor("#64748B"))
                stateText?.text = "READY"
                stateText?.setTextColor(Color.parseColor("#94A3B8"))
                primaryActionBtn?.text = "Start"
                primaryActionBtn?.visibility = View.VISIBLE
                stopActionBtn?.visibility = View.GONE
            }
        }
    }

    fun hide() {
        val view = rootView ?: return
        runCatching {
            if (view.isAttachedToWindow) {
                windowManager?.removeViewImmediate(view)
            }
        }.onFailure { err ->
            logManager.logException("Overlay", "removeViewImmediate error", err)
        }
        rootView = null
        statusDot = null
        stateText = null
        timerText = null
        primaryActionBtn = null
        stopActionBtn = null
        params = null
        logManager.log(LogSeverity.DEBUG, "Overlay", "Floating overlay removed cleanly")
    }

    private fun createActionChip(label: String, strokeHex: String, onClick: () -> Unit): TextView {
        return TextView(context).apply {
            text = label
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setPadding(dp(10), dp(6), dp(10), dp(6))
            minWidth = dp(44)
            minHeight = dp(34)
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(16).toFloat()
                setColor(Color.parseColor("#33FFFFFF"))
                setStroke(dp(1), Color.parseColor(strokeHex))
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            setOnClickListener { onClick() }
        }
    }

    private fun dp(value: Int): Int {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            context.resources.displayMetrics
        ).toInt()
    }
}
