package com.recordingaudio.saz.overlay

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowInsets
import android.view.WindowManager
import android.view.animation.AccelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.dynamicanimation.animation.DynamicAnimation
import androidx.dynamicanimation.animation.SpringAnimation
import androidx.dynamicanimation.animation.SpringForce
import com.recordingaudio.saz.MainActivity
import com.recordingaudio.saz.audio.AudioSignalAnalyzer
import com.recordingaudio.saz.audio.SeratoRgbMath
import com.recordingaudio.saz.logging.LogManager
import com.recordingaudio.saz.model.AnimationPreset
import com.recordingaudio.saz.model.CaptureSignalState
import com.recordingaudio.saz.model.LogSeverity
import com.recordingaudio.saz.model.RecordingSnapshot
import com.recordingaudio.saz.model.RecordingState
import com.recordingaudio.saz.model.VisualizationMode
import com.recordingaudio.saz.model.VisualizationSettings
import com.recordingaudio.saz.service.AudioRecordingService
import com.recordingaudio.saz.storage.RecordingFileManager
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Independently draggable floating control bubble + radial menu + compact draggable
 * floating time-domain PCM waveform overlay.
 *
 * Key guarantees:
 * - Bubble and floating waveform each own separate coordinates, layout params, and snap animators.
 * - Both smoothly dock toward screen edges using a lightweight ValueAnimator inside safe cutout/bar insets.
 * - Radial menu gives every button a full 48 dp touch target, higher elevation/z-order than the collapse
 *   anchor, wider non-overlapping arc radius, and deferred post-click collapse so WindowManager never
 *   detaches a view mid-dispatch.
 * - Both overlays consume AudioRecordingService.snapshot as their single source of truth.
 */
class FloatingControlManager(
    private val context: Context,
    private val logManager: LogManager,
    private val onAction: (String) -> Unit,
    private val onBubblePositionChanged: (Int, Int) -> Unit,
    private val onWaveformPositionChanged: (Int, Int) -> Unit
) {
    private val windowManager: WindowManager? =
        context.applicationContext.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private val touchSlop: Int = ViewConfiguration.get(context).scaledTouchSlop

    // Master registry of EVERY view currently added to WindowManager so zero ghosts can survive
    private val trackedWindows = LinkedHashSet<View>()
    @Volatile
    private var isDisposed: Boolean = false

    // Bubble overlay state
    private var bubbleView: LinearLayout? = null
    private var bubbleIconView: OverlayIconView? = null
    private var bubbleRingBg: GradientDrawable? = null
    private var bubbleSignalDot: View? = null
    private var bubbleTimerText: TextView? = null
    private var bubbleParams: WindowManager.LayoutParams? = null
    private var bubbleSnapAnimator: ValueAnimator? = null
    private var bubbleHasAttachedOnce: Boolean = false
    private var isRemovingBubble: Boolean = false
    private var savedBubbleX: Int = -1
    private var savedBubbleY: Int = -1

    // Radial menu state
    private var backdropView: View? = null
    private var menuView: FrameLayout? = null
    private var startResumeBtn: CircularActionButton? = null
    private var pauseBtn: CircularActionButton? = null
    private var stopBtn: CircularActionButton? = null
    private var waveformBtn: CircularActionButton? = null
    private var isExpanded: Boolean = false
    private var isCollapsing: Boolean = false

    // Compact floating waveform state (independent of bubble)
    private var waveformWindowView: FrameLayout? = null
    private var waveformCanvasView: FloatingWaveformView? = null
    private var waveformParams: WindowManager.LayoutParams? = null
    private var waveformSnapAnimator: ValueAnimator? = null
    private var waveformHasAttachedOnce: Boolean = false
    private var isRemovingWaveform: Boolean = false
    private var savedWaveformX: Int = -1
    private var savedWaveformY: Int = -1

    private var lastSnapshot: RecordingSnapshot = RecordingSnapshot()

    val isShowing: Boolean
        get() = bubbleView != null && !isDisposed

    val isMenuExpanded: Boolean
        get() = isExpanded && menuView != null && !isDisposed

    val isWaveformWindowShowing: Boolean
        get() = waveformWindowView != null && !isDisposed

    private fun runOnMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            mainHandler.post(block)
        }
    }

    private fun addWindowSafely(wm: WindowManager, view: View, lp: WindowManager.LayoutParams): Boolean {
        return try {
            wm.addView(view, lp)
            trackedWindows.add(view)
            true
        } catch (e: Exception) {
            trackedWindows.remove(view)
            logManager.logException("Overlay", "WindowManager.addView failed", e)
            false
        }
    }

    private fun removeWindowSafely(view: View, label: String) {
        trackedWindows.remove(view)
        val wm = windowManager ?: return
        try {
            wm.removeViewImmediate(view)
        } catch (_: IllegalArgumentException) {
            // Already removed or never completed attach in WindowManager — safe to ignore
        } catch (e: Exception) {
            try {
                wm.removeView(view)
            } catch (_: IllegalArgumentException) {
                // Safe to ignore
            } catch (fallbackErr: Exception) {
                logManager.logException("Overlay", "removeView($label) failed", fallbackErr)
            }
        }
    }

    fun restoreBubblePosition(x: Int, y: Int) {
        savedBubbleX = x
        savedBubbleY = y
    }

    fun restoreWaveformPosition(x: Int, y: Int) {
        savedWaveformX = x
        savedWaveformY = y
    }

    /** Backwards-compatible delegate for callers restoring only bubble position. */
    fun restorePosition(x: Int, y: Int) = restoreBubblePosition(x, y)

    @SuppressLint("ClickableViewAccessibility")
    fun show(snapshot: RecordingSnapshot): Boolean {
        if (isDisposed) return false
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { show(snapshot) }
            return Settings.canDrawOverlays(context)
        }
        lastSnapshot = snapshot
        if (!Settings.canDrawOverlays(context)) {
            logManager.log(
                LogSeverity.WARN,
                "Overlay",
                "Cannot display floating bubble: SYSTEM_ALERT_WINDOW permission not granted"
            )
            hideAll()
            return false
        }

        val wm = windowManager ?: run {
            logManager.log(LogSeverity.ERROR, "Overlay", "WindowManager service unavailable")
            return false
        }

        // Prevent duplicate addView() calls even while the initial IPC attach frame is still pending
        if (bubbleView != null) {
            update(snapshot)
            return true
        }

        val bounds = safeBounds()
        val bubbleSizePx = dp(BUBBLE_SIZE_DP)
        val marginPx = dp(EDGE_MARGIN_DP)
        val rawX = if (savedBubbleX >= 0) savedBubbleX else (bounds.right - bubbleSizePx - marginPx)
        val rawY = if (savedBubbleY >= 0) savedBubbleY else (bounds.top + (bounds.height / 3))
        val (startX, startY) = clampPosition(
            x = rawX,
            y = rawY,
            viewWidthPx = bubbleSizePx,
            viewHeightPx = bubbleSizePx,
            bounds = bounds,
            marginPx = marginPx
        )

        val lp = createOverlayParams(
            width = WindowManager.LayoutParams.WRAP_CONTENT,
            height = WindowManager.LayoutParams.WRAP_CONTENT,
            extraFlags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = startX
            y = startY
        }

        val wrapper = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }

        val bubbleCircle = FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(bubbleSizePx, bubbleSizePx)
            elevation = dp(8).toFloat()
            contentDescription = "Audio Recording controls"
        }

        val ringBg = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(Color.parseColor("#CC282A30"), Color.parseColor("#B816181C"))
        ).apply {
            shape = GradientDrawable.OVAL
            setStroke(dp(1), Color.parseColor("#44FFFFFF"))
        }
        bubbleCircle.background = ringBg

        val iconView = OverlayIconView(context, OverlayIconKind.BRAND_BUBBLE).apply {
            val iconSize = dp(24)
            layoutParams = FrameLayout.LayoutParams(iconSize, iconSize, Gravity.CENTER)
            isClickable = false
            isFocusable = false
        }
        bubbleCircle.addView(iconView)

        val dot = View(context).apply {
            val dotSize = dp(9)
            layoutParams = FrameLayout.LayoutParams(dotSize, dotSize, Gravity.TOP or Gravity.END).apply {
                topMargin = dp(4)
                marginEnd = dp(4)
            }
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#64748B"))
                setStroke(dp(1), Color.parseColor("#E6141B26"))
            }
            visibility = View.GONE
            isClickable = false
            isFocusable = false
        }
        bubbleCircle.addView(dot)

        val timerPill = TextView(context).apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 9f)
            typeface = Typeface.MONOSPACE
            setPadding(dp(5), dp(1), dp(5), dp(1))
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.parseColor("#C223252A"), Color.parseColor("#B214161A"))
            ).apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(8).toFloat()
                setStroke(dp(1), Color.parseColor("#2EFFFFFF"))
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(3)
            }
            text = "00:00"
            visibility = View.GONE
            isClickable = false
            isFocusable = false
        }

        wrapper.addView(bubbleCircle)
        wrapper.addView(timerPill)

        bubbleCircle.isClickable = true
        bubbleCircle.isFocusable = false

        var downRawX = 0f
        var downRawY = 0f
        var initialX = 0
        var initialY = 0
        var isDragging = false

        bubbleCircle.setOnTouchListener { _, event ->
            if (isDisposed || bubbleView !== wrapper) return@setOnTouchListener false
            val currentBounds = safeBounds()
            val curH = wrapper.height.takeIf { it > 0 } ?: bubbleSizePx
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    bubbleSnapAnimator?.cancel()
                    downRawX = event.rawX
                    downRawY = event.rawY
                    initialX = lp.x
                    initialY = lp.y
                    isDragging = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downRawX
                    val dy = event.rawY - downRawY
                    if (!isDragging && isDragGesture(dx, dy, touchSlop)) {
                        isDragging = true
                        if (isExpanded) collapseMenu()
                    }
                    if (isDragging) {
                        val (cx, cy) = clampPosition(
                            x = initialX + dx.roundToInt(),
                            y = initialY + dy.roundToInt(),
                            viewWidthPx = bubbleSizePx,
                            viewHeightPx = curH,
                            bounds = currentBounds,
                            marginPx = marginPx
                        )
                        lp.x = cx
                        lp.y = cy
                        runCatching { wm.updateViewLayout(wrapper, lp) }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (isDragging) {
                        isDragging = false
                        val (targetX, targetY) = computeBubbleDockTarget(
                            x = lp.x,
                            y = lp.y,
                            viewWidthPx = bubbleSizePx,
                            viewHeightPx = curH,
                            bounds = currentBounds,
                            marginPx = marginPx
                        )
                        animateWindowPosition(
                            view = wrapper,
                            lp = lp,
                            targetX = targetX,
                            targetY = targetY,
                            onNewAnimator = { anim ->
                                bubbleSnapAnimator?.cancel()
                                bubbleSnapAnimator = anim
                            },
                            onComplete = { fx, fy ->
                                savedBubbleX = fx
                                savedBubbleY = fy
                                onBubblePositionChanged(fx, fy)
                            }
                        )
                    } else {
                        if (isExpanded) collapseMenu() else expandMenu()
                    }
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    isDragging = false
                    true
                }
                else -> false
            }
        }

        wrapper.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {
                if (bubbleView === v) {
                    bubbleHasAttachedOnce = true
                }
            }

            override fun onViewDetachedFromWindow(v: View) {
                if (bubbleView === v && bubbleHasAttachedOnce && !isRemovingBubble) {
                    logManager.log(LogSeverity.WARN, "Overlay", "Floating bubble detached by system")
                    removeBubbleOnly()
                }
            }
        })

        // Assign fields BEFORE addView so synchronous callbacks never observe null state
        bubbleHasAttachedOnce = false
        isRemovingBubble = false
        bubbleView = wrapper
        bubbleIconView = iconView
        bubbleRingBg = ringBg
        bubbleSignalDot = dot
        bubbleTimerText = timerPill
        bubbleParams = lp

        if (!addWindowSafely(wm, wrapper, lp)) {
            removeBubbleOnly()
            return false
        }

        updateBubbleVisuals(snapshot)
        syncFloatingWaveform(snapshot)
        logManager.log(
            LogSeverity.INFO,
            "Overlay",
            "Floating bubble attached (x=${lp.x}, y=${lp.y}, canDraw=${Settings.canDrawOverlays(context)})"
        )
        return true
    }

    fun update(snapshot: RecordingSnapshot) {
        if (isDisposed) return
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { update(snapshot) }
            return
        }
        lastSnapshot = snapshot
        if (!Settings.canDrawOverlays(context)) {
            if (isShowing || isWaveformWindowShowing || isExpanded) {
                logManager.log(LogSeverity.WARN, "Overlay", "Overlay permission revoked; removing overlays")
                hideAll()
            }
            return
        }

        syncFloatingWaveform(snapshot)

        if (bubbleView == null) return
        updateBubbleVisuals(snapshot)
        if (isExpanded) {
            updateRadialMenuVisuals(snapshot)
        }
    }

    fun syncFloatingWaveform(snapshot: RecordingSnapshot) {
        if (isDisposed) return
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { syncFloatingWaveform(snapshot) }
            return
        }
        lastSnapshot = snapshot
        if (!Settings.canDrawOverlays(context)) {
            removeWaveformOnly()
            return
        }
        if (snapshot.isFloatingWaveformVisible) {
            showWaveformWindowIfNeeded()
            val bgAlpha = (snapshot.visualization.backgroundOpacity.coerceIn(0.10f, 0.95f) * 255f).roundToInt()
            (waveformWindowView?.background as? GradientDrawable)?.apply {
                setColor(Color.argb(bgAlpha, 0x08, 0x0A, 0x0E))
                setStroke(dp(1), Color.argb(38, 255, 255, 255))
            }
            waveformCanvasView?.updateState(
                bars = snapshot.waveformBars,
                leftBars = snapshot.waveformLeftBars,
                rightBars = snapshot.waveformRightBars,
                spectrumBars = snapshot.spectrumBars,
                roundBars = snapshot.roundWaveformBars,
                roundLeftBars = snapshot.roundLeftBars,
                roundRightBars = snapshot.roundRightBars,
                roundHues = snapshot.roundWaveformHues,
                roundLeftHues = snapshot.roundLeftHues,
                roundRightHues = snapshot.roundRightHues,
                roundBandLow = snapshot.roundBandLow,
                roundBandMid = snapshot.roundBandMid,
                roundBandHigh = snapshot.roundBandHigh,
                roundLeftBandLow = snapshot.roundLeftBandLow,
                roundLeftBandMid = snapshot.roundLeftBandMid,
                roundLeftBandHigh = snapshot.roundLeftBandHigh,
                roundRightBandLow = snapshot.roundRightBandLow,
                roundRightBandMid = snapshot.roundRightBandMid,
                roundRightBandHigh = snapshot.roundRightBandHigh,
                visualization = snapshot.visualization,
                channelCount = snapshot.diagnostics.channelCount,
                isCaptureActive = snapshot.isCaptureActive,
                signalState = snapshot.diagnostics.signalState
            )
        } else {
            removeWaveformOnly()
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun showWaveformWindowIfNeeded() {
        if (isDisposed) return
        val wm = windowManager ?: return
        // Strictly single-instance: never remove/re-add while awaiting first WindowManager attach pass
        if (waveformWindowView != null) return

        val bounds = safeBounds()
        val marginPx = dp(EDGE_MARGIN_DP)
        val dockThresholdPx = dp(WAVEFORM_DOCK_THRESHOLD_DP)
        val targetWidth = (bounds.width * 0.38f).roundToInt().coerceIn(dp(124), dp(220))
        val targetHeight = dp(60)

        val defaultX = bounds.left + (bounds.width - targetWidth) / 2
        val defaultY = bounds.top + dp(12)
        val (startX, startY) = clampPosition(
            x = if (savedWaveformX >= 0) savedWaveformX else defaultX,
            y = if (savedWaveformY >= 0) savedWaveformY else defaultY,
            viewWidthPx = targetWidth,
            viewHeightPx = targetHeight,
            bounds = bounds,
            marginPx = marginPx
        )

        val lp = createOverlayParams(
            width = targetWidth,
            height = targetHeight,
            extraFlags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = startX
            y = startY
        }

        val container = FrameLayout(context).apply {
            setPadding(dp(10), dp(6), dp(10), dp(6))
            elevation = dp(6).toFloat()
            contentDescription = "Audio Recording live floating waveform (drag to move)"
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(18).toFloat()
                setColor(Color.parseColor("#B8080A0E"))
                setStroke(dp(1), Color.parseColor("#26FFFFFF"))
            }
        }

        val waveView = FloatingWaveformView(context).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            isClickable = false
            isFocusable = false
        }
        container.addView(waveView)

        var downRawX = 0f
        var downRawY = 0f
        var initialX = 0
        var initialY = 0
        var isDragging = false

        container.isClickable = true
        container.isFocusable = false

        container.setOnTouchListener { _, event ->
            if (isDisposed || waveformWindowView !== container) return@setOnTouchListener false
            val currentBounds = safeBounds()
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    waveformSnapAnimator?.cancel()
                    downRawX = event.rawX
                    downRawY = event.rawY
                    initialX = lp.x
                    initialY = lp.y
                    isDragging = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downRawX
                    val dy = event.rawY - downRawY
                    if (!isDragging && isDragGesture(dx, dy, touchSlop)) {
                        isDragging = true
                    }
                    if (isDragging) {
                        val (cx, cy) = clampPosition(
                            x = initialX + dx.roundToInt(),
                            y = initialY + dy.roundToInt(),
                            viewWidthPx = targetWidth,
                            viewHeightPx = targetHeight,
                            bounds = currentBounds,
                            marginPx = marginPx
                        )
                        lp.x = cx
                        lp.y = cy
                        runCatching { wm.updateViewLayout(container, lp) }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (isDragging) {
                        isDragging = false
                        val (dockX, dockY) = computeWaveformDockTarget(
                            x = lp.x,
                            y = lp.y,
                            viewWidthPx = targetWidth,
                            viewHeightPx = targetHeight,
                            bounds = currentBounds,
                            marginPx = marginPx,
                            dockThresholdPx = dockThresholdPx
                        )
                        animateWindowPosition(
                            view = container,
                            lp = lp,
                            targetX = dockX,
                            targetY = dockY,
                            onNewAnimator = { anim ->
                                waveformSnapAnimator?.cancel()
                                waveformSnapAnimator = anim
                            },
                            onComplete = { fx, fy ->
                                savedWaveformX = fx
                                savedWaveformY = fy
                                onWaveformPositionChanged(fx, fy)
                            }
                        )
                    }
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    isDragging = false
                    true
                }
                else -> false
            }
        }

        container.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {
                if (waveformWindowView === v) {
                    waveformHasAttachedOnce = true
                }
            }

            override fun onViewDetachedFromWindow(v: View) {
                if (waveformWindowView === v && waveformHasAttachedOnce && !isRemovingWaveform) {
                    logManager.log(LogSeverity.WARN, "Overlay", "Floating waveform detached by system")
                    removeWaveformOnly()
                }
            }
        })

        waveformHasAttachedOnce = false
        isRemovingWaveform = false
        waveformWindowView = container
        waveformParams = lp
        waveformCanvasView = waveView

        if (!addWindowSafely(wm, container, lp)) {
            removeWaveformOnly()
            return
        }
        val timing = animationTimingForPreset(lastSnapshot.animationPreset)
        container.alpha = 0f
        container.scaleX = if (timing.overshoot) 0.90f else 0.96f
        container.scaleY = if (timing.overshoot) 0.90f else 0.96f
        container.animate()
            .alpha(1f)
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(timing.openDurationMs)
            .setInterpolator(if (timing.overshoot) OvershootInterpolator(0.85f) else DecelerateInterpolator())
            .start()
        logManager.log(
            LogSeverity.INFO,
            "Overlay",
            "Compact draggable floating waveform attached (${targetWidth}x${targetHeight}px at $startX,$startY)"
        )
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun expandMenu() {
        if (isDisposed || isExpanded) return
        val wm = windowManager ?: return
        val bParams = bubbleParams ?: return
        if (!Settings.canDrawOverlays(context)) {
            hideAll()
            return
        }

        collapseMenu(animated = false)

        val bounds = safeBounds()
        val bubbleSizePx = dp(BUBBLE_SIZE_DP)
        val btnHitSizePx = dp(ACTION_BTN_HIT_SIZE_DP)
        val btnVisualSizePx = dp(ACTION_BTN_VISUAL_SIZE_DP)
        val radiusPx = dp(RADIAL_RADIUS_DP).toFloat()
        val padPx = dp(10)

        val bubbleCenterX = bParams.x + bubbleSizePx / 2f
        val bubbleCenterY = bParams.y + bubbleSizePx / 2f
        val isRightSide = bubbleCenterX >= (bounds.left + bounds.width / 2f)

        val menuW = (radiusPx + btnHitSizePx / 2f + bubbleSizePx / 2f + padPx * 2).roundToInt()
        val menuH = ((radiusPx + btnHitSizePx / 2f + padPx) * 2).roundToInt()

        val anchorLocalX = if (isRightSide) {
            menuW - bubbleSizePx / 2f - padPx
        } else {
            bubbleSizePx / 2f + padPx
        }
        val anchorLocalY = menuH / 2f

        val (menuX, menuY) = clampPosition(
            x = (bubbleCenterX - anchorLocalX).roundToInt(),
            y = (bubbleCenterY - anchorLocalY).roundToInt(),
            viewWidthPx = menuW,
            viewHeightPx = menuH,
            bounds = bounds,
            marginPx = dp(4)
        )

        // Transparent outside-touch dismiss backdrop (never stops/pauses recording or capture)
        val backdrop = View(context).apply {
            setBackgroundColor(Color.TRANSPARENT)
            setOnTouchListener { _, event ->
                if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                    mainHandler.post { collapseMenu() }
                    true
                } else {
                    false
                }
            }
        }
        val backdropLp = createOverlayParams(
            width = WindowManager.LayoutParams.MATCH_PARENT,
            height = WindowManager.LayoutParams.MATCH_PARENT,
            extraFlags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
        )

        val menuContainer = FrameLayout(context).apply {
            clipChildren = false
            clipToPadding = false
        }

        // Collapse anchor (lower elevation than action buttons so it can never steal button touches)
        val anchorView = FrameLayout(context).apply {
            layoutParams = FrameLayout.LayoutParams(bubbleSizePx, bubbleSizePx).apply {
                leftMargin = (anchorLocalX - bubbleSizePx / 2f).roundToInt()
                topMargin = (anchorLocalY - bubbleSizePx / 2f).roundToInt()
            }
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.parseColor("#D42C2E35"), Color.parseColor("#BE17191E"))
            ).apply {
                shape = GradientDrawable.OVAL
                setStroke(dp(1), Color.parseColor("#40FFFFFF"))
            }
            elevation = dp(6).toFloat()
            contentDescription = "Collapse recording controls"
            isClickable = true
            isFocusable = false
            addView(
                OverlayIconView(context, OverlayIconKind.CLOSE).apply {
                    val s = dp(18)
                    layoutParams = FrameLayout.LayoutParams(s, s, Gravity.CENTER)
                    iconColor = Color.parseColor("#E2E8F0")
                    isClickable = false
                    isFocusable = false
                }
            )
            setOnClickListener { mainHandler.post { collapseMenu() } }
        }
        menuContainer.addView(anchorView)

        val offsets = computeRadialOffsets(isRightSide = isRightSide, radiusPx = radiusPx)

        val btnStartResume = CircularActionButton(
            context = context,
            hitSizePx = btnHitSizePx,
            visualSizePx = btnVisualSizePx,
            kind = OverlayIconKind.START_RESUME,
            contentDesc = "Start or resume recording"
        ) {
            val snap = AudioRecordingService.snapshot.value
            when (snap.state) {
                RecordingState.IDLE -> {
                    if (snap.isCaptureActive) {
                        // Reuse live capture session directly without opening Activity or re-prompting!
                        logManager.log(LogSeverity.INFO, "Overlay", "Radial Start tapped (reusing active capture)")
                        onAction(AudioRecordingService.ACTION_START)
                    } else {
                        logManager.log(LogSeverity.INFO, "Overlay", "Radial Start tapped (requesting consent)")
                        val openIntent = Intent(context, MainActivity::class.java).apply {
                            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                            putExtra(MainActivity.EXTRA_TRIGGER_START, true)
                        }
                        runCatching { context.startActivity(openIntent) }
                            .onFailure { err ->
                                logManager.logException("Overlay", "Failed launching MainActivity from overlay", err)
                            }
                    }
                    mainHandler.post { collapseMenu() }
                }
                RecordingState.PAUSED -> {
                    logManager.log(LogSeverity.INFO, "Overlay", "Radial Resume tapped")
                    onAction(AudioRecordingService.ACTION_RESUME)
                    mainHandler.post { collapseMenu() }
                }
                else -> Unit
            }
        }

        val btnPause = CircularActionButton(
            context = context,
            hitSizePx = btnHitSizePx,
            visualSizePx = btnVisualSizePx,
            kind = OverlayIconKind.PAUSE,
            contentDesc = "Pause recording"
        ) {
            if (AudioRecordingService.snapshot.value.state == RecordingState.RECORDING) {
                logManager.log(LogSeverity.INFO, "Overlay", "Radial Pause tapped")
                onAction(AudioRecordingService.ACTION_PAUSE)
                mainHandler.post { collapseMenu() }
            }
        }

        val btnStop = CircularActionButton(
            context = context,
            hitSizePx = btnHitSizePx,
            visualSizePx = btnVisualSizePx,
            kind = OverlayIconKind.STOP,
            contentDesc = "Stop and save recording"
        ) {
            val state = AudioRecordingService.snapshot.value.state
            if (state == RecordingState.RECORDING || state == RecordingState.PAUSED) {
                logManager.log(LogSeverity.INFO, "Overlay", "Radial Stop & Save tapped")
                onAction(AudioRecordingService.ACTION_STOP)
                mainHandler.post { collapseMenu() }
            }
        }

        val btnWaveform = CircularActionButton(
            context = context,
            hitSizePx = btnHitSizePx,
            visualSizePx = btnVisualSizePx,
            kind = OverlayIconKind.WAVEFORM,
            contentDesc = "Toggle floating waveform visibility"
        ) {
            logManager.log(LogSeverity.INFO, "Overlay", "Radial Waveform toggle tapped")
            onAction(AudioRecordingService.ACTION_TOGGLE_FLOATING_WAVEFORM)
        }

        val timing = animationTimingForPreset(lastSnapshot.animationPreset)
        val reducedMotion = lastSnapshot.animationPreset.reducedMotion || isSystemReducedMotion()
        val actionButtons = listOf(btnStartResume, btnPause, btnStop, btnWaveform)
        actionButtons.forEachIndexed { idx, btn ->
            val (ox, oy) = offsets[idx]
            val targetX = (anchorLocalX + ox - btnHitSizePx / 2f).roundToInt()
                .coerceIn(0, (menuW - btnHitSizePx).coerceAtLeast(0))
            val targetY = (anchorLocalY + oy - btnHitSizePx / 2f).roundToInt()
                .coerceIn(0, (menuH - btnHitSizePx).coerceAtLeast(0))
            btn.layoutParams = FrameLayout.LayoutParams(btnHitSizePx, btnHitSizePx).apply {
                leftMargin = targetX
                topMargin = targetY
            }
            btn.elevation = dp(12).toFloat()
            val gatherDx = anchorLocalX - (targetX + btnHitSizePx / 2f)
            val gatherDy = anchorLocalY - (targetY + btnHitSizePx / 2f)
            btn.tag = gatherDx to gatherDy
            btn.pivotX = btnHitSizePx * 0.5f
            btn.pivotY = btnHitSizePx * 0.5f
            btn.reducedMotion = reducedMotion
            if (reducedMotion) {
                btn.translationX = 0f
                btn.translationY = 0f
                btn.scaleX = 1f
                btn.scaleY = 1f
            } else {
                // Start stacked at the anchor bubble center before scattering outward
                btn.translationX = gatherDx
                btn.translationY = gatherDy
                btn.scaleX = 0.35f
                btn.scaleY = 0.35f
            }
            btn.alpha = 0f
            menuContainer.addView(btn)
            btn.bringToFront()
        }

        val menuLp = createOverlayParams(
            width = menuW,
            height = menuH,
            extraFlags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = menuX
            y = menuY
        }

        backdropView = backdrop
        menuView = menuContainer
        startResumeBtn = btnStartResume
        pauseBtn = btnPause
        stopBtn = btnStop
        waveformBtn = btnWaveform
        isExpanded = true
        isCollapsing = false

        val backdropAdded = addWindowSafely(wm, backdrop, backdropLp)
        val menuAdded = backdropAdded && addWindowSafely(wm, menuContainer, menuLp)
        if (!menuAdded) {
            collapseMenu(animated = false)
            return
        }

        // Hide single collapsed bubble while radial menu replaces it visually
        bubbleView?.visibility = View.INVISIBLE
        updateRadialMenuVisuals(lastSnapshot)
        logManager.log(
            LogSeverity.INFO,
            "Overlay",
            "Radial menu opened (rightSide=$isRightSide, anim=${lastSnapshot.animationPreset.name}, spring=0.65f)"
        )

        // Seamless icon handoff: keep anchor fully opaque (zero disappear/reappear blink)
        anchorView.alpha = 1f
        if (!reducedMotion) {
            anchorView.rotation = -45f
            anchorView.scaleX = 0.90f
            anchorView.scaleY = 0.90f
            anchorView.animate()
                .rotation(0f)
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(200L)
                .setInterpolator(OvershootInterpolator(1.1f))
                .start()
        }
        actionButtons.forEachIndexed { idx, btn ->
            val targetAlpha = if (btn.isEnabled) 1f else 0.55f
            val delayMs = if (reducedMotion) 0L else idx * timing.staggerMs
            if (reducedMotion) {
                btn.animate()
                    .alpha(targetAlpha)
                    .setDuration(75L)
                    .setInterpolator(DecelerateInterpolator())
                    .start()
            } else {
                // Stay hidden until stagger begins, then travel fully solid all the way to destination
                btn.animate()
                    .translationX(0f)
                    .translationY(0f)
                    .scaleX(1.0f)
                    .scaleY(1.0f)
                    .setStartDelay(delayMs)
                    .setDuration(240L)
                    .setInterpolator(OvershootInterpolator(1.12f))
                    .withStartAction { btn.alpha = targetAlpha }
                    .start()
            }
        }
    }

    private fun isSystemReducedMotion(): Boolean = runCatching {
        Settings.Global.getFloat(
            context.contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            1f
        ) <= 0.01f
    }.getOrDefault(false)

    fun collapseMenu(animated: Boolean = true) {
        val mv = menuView
        val bv = backdropView
        if (mv == null && bv == null) {
            isExpanded = false
            isCollapsing = false
            if (!isDisposed) bubbleView?.visibility = View.VISIBLE
            return
        }
        val buttons = listOfNotNull(startResumeBtn, pauseBtn, stopBtn, waveformBtn)
        if (!animated || isDisposed || mv == null) {
            buttons.forEach { it.cancelAllAnimations() }
            mv?.animate()?.cancel()
            finalizeCollapseImmediate()
            return
        }
        if (isCollapsing) return
        isCollapsing = true
        val timing = animationTimingForPreset(lastSnapshot.animationPreset)
        val reducedMotion = lastSnapshot.animationPreset.reducedMotion || isSystemReducedMotion()
        val gatherDurationMs = if (reducedMotion) 65L else maxOf(timing.closeDurationMs, 190L)
        val anchorView = mv.getChildAt(0)
        // Buttons are disabled during close, so raise the anchor visually so icons tuck cleanly behind it
        if (anchorView != null) {
            anchorView.elevation = dp(16).toFloat()
            anchorView.bringToFront()
        }
        var maxFinishMs = gatherDurationMs
        buttons.forEachIndexed { idx, btn ->
            btn.isEnabled = false
            btn.isClickable = false
            btn.cancelAllAnimations()
            val delayMs = if (reducedMotion || timing.staggerMs == 0L) 0L else (buttons.size - 1 - idx) * (timing.staggerMs / 2L)
            if (reducedMotion) {
                btn.animate()
                    .alpha(0f)
                    .setStartDelay(delayMs)
                    .setDuration(60L)
                    .setInterpolator(DecelerateInterpolator())
                    .start()
            } else {
                // Keep buttons fully visible all the way until they reach the anchor destination, then hide
                val offset = btn.tag as? Pair<*, *>
                val dx = (offset?.first as? Float) ?: 0f
                val dy = (offset?.second as? Float) ?: 0f
                maxFinishMs = maxOf(maxFinishMs, delayMs + gatherDurationMs)
                btn.animate()
                    .translationX(dx)
                    .translationY(dy)
                    .scaleX(0.42f)
                    .scaleY(0.42f)
                    .setStartDelay(delayMs)
                    .setDuration(gatherDurationMs)
                    .setInterpolator(AccelerateInterpolator(1.15f))
                    .withEndAction { btn.alpha = 0f }
                    .start()
            }
        }
        mv.animate().cancel()
        if (reducedMotion) {
            mv.postDelayed({ finalizeCollapseImmediate() }, 70L)
        } else {
            // Keep menuView & anchor icon fully visible (no blink) until every button arrives, then swap seamlessly
            anchorView?.animate()?.cancel()
            anchorView?.animate()
                ?.rotation(45f)
                ?.scaleX(0.95f)
                ?.scaleY(0.95f)
                ?.setDuration(maxFinishMs)
                ?.setInterpolator(DecelerateInterpolator())
                ?.withEndAction { finalizeCollapseImmediate() }
                ?.start()
                ?: mv.postDelayed({ finalizeCollapseImmediate() }, maxFinishMs)
        }
    }

    private fun finalizeCollapseImmediate() {
        val mv = menuView
        val bv = backdropView
        menuView = null
        backdropView = null
        startResumeBtn = null
        pauseBtn = null
        stopBtn = null
        waveformBtn = null
        isExpanded = false
        isCollapsing = false
        mv?.let { removeWindowSafely(it, "menu") }
        bv?.let { removeWindowSafely(it, "backdrop") }
        if (!isDisposed) {
            bubbleView?.visibility = View.VISIBLE
        }
    }

    private fun updateBubbleVisuals(snapshot: RecordingSnapshot) {
        val dotBg = bubbleSignalDot?.background as? GradientDrawable
        val strokePx = dp(1)
        when (snapshot.state) {
            RecordingState.RECORDING -> {
                val accent = signalAccentHex(snapshot.diagnostics.signalState)
                bubbleRingBg?.setStroke(dp(1).coerceAtLeast(2), Color.parseColor("#B8F43F5E"))
                bubbleIconView?.iconColor = Color.parseColor("#F8FAFC")
                dotBg?.setColor(Color.parseColor(accent))
                bubbleSignalDot?.visibility = View.VISIBLE
                bubbleTimerText?.text = RecordingFileManager.formatDuration(snapshot.durationMs)
                bubbleTimerText?.visibility = View.VISIBLE
            }
            RecordingState.PAUSED -> {
                bubbleRingBg?.setStroke(dp(1).coerceAtLeast(2), Color.parseColor("#AAF59E0B"))
                bubbleIconView?.iconColor = Color.parseColor("#FDE68A")
                dotBg?.setColor(Color.parseColor("#F59E0B"))
                bubbleSignalDot?.visibility = View.VISIBLE
                bubbleTimerText?.text = RecordingFileManager.formatDuration(snapshot.durationMs)
                bubbleTimerText?.visibility = View.VISIBLE
            }
            RecordingState.STARTING, RecordingState.STOPPING -> {
                bubbleRingBg?.setStroke(strokePx, Color.parseColor("#7038BDF8"))
                bubbleIconView?.iconColor = Color.parseColor("#BAE6FD")
                bubbleSignalDot?.visibility = View.GONE
                bubbleTimerText?.visibility = View.GONE
            }
            RecordingState.IDLE -> {
                if (snapshot.isCaptureActive) {
                    val accent = signalAccentHex(snapshot.diagnostics.signalState)
                    bubbleRingBg?.setStroke(strokePx, Color.parseColor("#772DD4BF"))
                    bubbleIconView?.iconColor = Color.parseColor("#CCFBF1")
                    dotBg?.setColor(Color.parseColor(accent))
                    bubbleSignalDot?.visibility = View.VISIBLE
                } else {
                    bubbleRingBg?.setStroke(strokePx, Color.parseColor("#3EFFFFFF"))
                    bubbleIconView?.iconColor = Color.parseColor("#F1F5F9")
                    bubbleSignalDot?.visibility = View.GONE
                }
                bubbleTimerText?.visibility = View.GONE
            }
        }
        bubbleIconView?.invalidate()
    }

    private fun signalAccentHex(state: CaptureSignalState): String = when (state) {
        CaptureSignalState.AUDIO_DETECTED -> "#10B981"
        CaptureSignalState.SILENCE -> "#F59E0B"
        CaptureSignalState.CAPTURE_ERROR -> "#F43F5E"
        CaptureSignalState.NO_DATA -> "#F43F5E"
    }

    private fun updateRadialMenuVisuals(snapshot: RecordingSnapshot) {
        val state = snapshot.state
        val canStartOrResume = state == RecordingState.IDLE || state == RecordingState.PAUSED
        val canPause = state == RecordingState.RECORDING
        val canStop = state == RecordingState.RECORDING || state == RecordingState.PAUSED
        val waveOn = snapshot.isFloatingWaveformVisible

        startResumeBtn?.setVisualState(
            enabled = canStartOrResume,
            topFillHex = if (state == RecordingState.PAUSED) "#C814736D" else "#C82C2E36",
            bottomFillHex = if (state == RecordingState.PAUSED) "#B40B4946" else "#B418191E",
            strokeHex = if (canStartOrResume) "#55FFFFFF" else "#20FFFFFF",
            iconHex = if (canStartOrResume) "#F8FAFC" else "#737A86",
            kindOverride = if (state == RecordingState.IDLE) OverlayIconKind.RECORD_DOT else OverlayIconKind.START_RESUME
        )
        pauseBtn?.setVisualState(
            enabled = canPause,
            topFillHex = if (canPause) "#C86A4A18" else "#B826282E",
            bottomFillHex = if (canPause) "#B43D290D" else "#A817181C",
            strokeHex = if (canPause) "#66FBBF24" else "#20FFFFFF",
            iconHex = if (canPause) "#FDE68A" else "#737A86"
        )
        stopBtn?.setVisualState(
            enabled = canStop,
            topFillHex = if (canStop) "#C86D2430" else "#B826282E",
            bottomFillHex = if (canStop) "#B440121B" else "#A817181C",
            strokeHex = if (canStop) "#66FB7185" else "#20FFFFFF",
            iconHex = if (canStop) "#FFE4E6" else "#737A86"
        )
        waveformBtn?.setVisualState(
            enabled = true,
            topFillHex = if (waveOn) "#C8196472" else "#C22A2C33",
            bottomFillHex = if (waveOn) "#B40C3B44" else "#AE17191E",
            strokeHex = if (waveOn) "#665EEAD4" else "#30FFFFFF",
            iconHex = if (waveOn) "#F0FDFA" else "#B4BCC8",
            kindOverride = if (waveOn) OverlayIconKind.WAVEFORM else OverlayIconKind.WAVEFORM_OFF
        )
    }

    private fun animateWindowPosition(
        view: View,
        lp: WindowManager.LayoutParams,
        targetX: Int,
        targetY: Int,
        onNewAnimator: (ValueAnimator) -> Unit,
        onComplete: (Int, Int) -> Unit
    ) {
        val wm = windowManager ?: return
        val startX = lp.x
        val startY = lp.y
        if (startX == targetX && startY == targetY) {
            onComplete(targetX, targetY)
            return
        }
        val timing = animationTimingForPreset(lastSnapshot.animationPreset)
        val animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = timing.snapDurationMs
            interpolator = if (timing.overshoot) OvershootInterpolator(0.55f) else DecelerateInterpolator()
            addUpdateListener { va ->
                val f = va.animatedFraction
                val rawX = (startX + (targetX - startX) * f).roundToInt()
                val rawY = (startY + (targetY - startY) * f).roundToInt()
                lp.x = rawX
                lp.y = rawY
                if (view.isAttachedToWindow) {
                    runCatching { wm.updateViewLayout(view, lp) }
                }
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                private var wasCancelled = false

                override fun onAnimationCancel(animation: android.animation.Animator) {
                    wasCancelled = true
                }

                override fun onAnimationEnd(animation: android.animation.Animator) {
                    if (wasCancelled) return
                    lp.x = targetX
                    lp.y = targetY
                    if (view.isAttachedToWindow) {
                        runCatching { wm.updateViewLayout(view, lp) }
                    }
                    onComplete(targetX, targetY)
                }
            })
        }
        onNewAnimator(animator)
        animator.start()
    }

    fun hideBubbleAndMenu() {
        runOnMain {
            bubbleSnapAnimator?.cancel()
            bubbleSnapAnimator = null
            collapseMenu(animated = false)
            removeBubbleOnly()
        }
    }

    fun hideWaveformWindow() {
        runOnMain {
            waveformSnapAnimator?.cancel()
            waveformSnapAnimator = null
            removeWaveformOnly()
        }
    }

    fun hideAll() {
        runOnMain {
            bubbleSnapAnimator?.cancel()
            bubbleSnapAnimator = null
            waveformSnapAnimator?.cancel()
            waveformSnapAnimator = null
            collapseMenu(animated = false)
            removeBubbleOnly()
            removeWaveformOnly()
            // Sweep any stray tracked window so zero orphan overlays can ever remain
            val stray = trackedWindows.toList()
            stray.forEach { removeWindowSafely(it, "stray") }
            trackedWindows.clear()
        }
    }

    fun hide() = hideAll()

    /** Permanently tears down all overlays and ignores any late queued callbacks after service destruction. */
    fun dispose() {
        isDisposed = true
        mainHandler.removeCallbacksAndMessages(null)
        hideAll()
    }

    private fun removeBubbleOnly() {
        isRemovingBubble = true
        bubbleSnapAnimator?.cancel()
        bubbleSnapAnimator = null
        val v = bubbleView
        bubbleView = null
        bubbleIconView = null
        bubbleRingBg = null
        bubbleSignalDot = null
        bubbleTimerText = null
        bubbleParams = null
        bubbleHasAttachedOnce = false
        v?.let { removeWindowSafely(it, "bubble") }
        isRemovingBubble = false
    }

    private fun removeWaveformOnly() {
        isRemovingWaveform = true
        waveformSnapAnimator?.cancel()
        waveformSnapAnimator = null
        val v = waveformWindowView
        v?.animate()?.cancel()
        waveformWindowView = null
        waveformParams = null
        waveformCanvasView = null
        waveformHasAttachedOnce = false
        v?.let { removeWindowSafely(it, "waveform") }
        isRemovingWaveform = false
    }

    private fun createOverlayParams(
        width: Int,
        height: Int,
        extraFlags: Int
    ): WindowManager.LayoutParams {
        val layoutType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }
        return WindowManager.LayoutParams(
            width,
            height,
            layoutType,
            extraFlags,
            PixelFormat.TRANSLUCENT
        ).apply {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
    }

    private fun safeBounds(): SafeBounds {
        val wm = windowManager
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && wm != null) {
            val metrics = wm.currentWindowMetrics
            val rect = metrics.bounds
            val insets = metrics.windowInsets.getInsetsIgnoringVisibility(
                WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()
            )
            SafeBounds(
                left = insets.left,
                top = insets.top,
                right = (rect.width() - insets.right).coerceAtLeast(insets.left + 1),
                bottom = (rect.height() - insets.bottom).coerceAtLeast(insets.top + 1)
            )
        } else {
            val dm = context.resources.displayMetrics
            SafeBounds(
                left = 0,
                top = dp(TOP_SAFE_INSET_DP),
                right = dm.widthPixels,
                bottom = (dm.heightPixels - dp(24)).coerceAtLeast(dp(TOP_SAFE_INSET_DP) + 1)
            )
        }
    }

    private fun dp(value: Int): Int {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            context.resources.displayMetrics
        ).roundToInt()
    }

    data class SafeBounds(
        val left: Int,
        val top: Int,
        val right: Int,
        val bottom: Int
    ) {
        val width: Int get() = (right - left).coerceAtLeast(1)
        val height: Int get() = (bottom - top).coerceAtLeast(1)
    }

    data class PopupAnimationTiming(
        val openDurationMs: Long,
        val closeDurationMs: Long,
        val staggerMs: Long,
        val snapDurationMs: Long,
        val overshoot: Boolean,
        val startScale: Float
    )

    companion object {
        const val BUBBLE_SIZE_DP = 52
        const val ACTION_BTN_HIT_SIZE_DP = 48
        const val ACTION_BTN_VISUAL_SIZE_DP = 44
        const val RADIAL_RADIUS_DP = 82
        const val EDGE_MARGIN_DP = 8
        const val TOP_SAFE_INSET_DP = 36
        const val WAVEFORM_DOCK_THRESHOLD_DP = 48

        fun animationTimingForPreset(preset: AnimationPreset): PopupAnimationTiming = when (preset) {
            AnimationPreset.HIGH -> PopupAnimationTiming(
                openDurationMs = 200L,
                closeDurationMs = 150L,
                staggerMs = 18L,
                snapDurationMs = 220L,
                overshoot = true,
                startScale = 0.45f
            )
            AnimationPreset.BETTER -> PopupAnimationTiming(
                openDurationMs = 165L,
                closeDurationMs = 120L,
                staggerMs = 14L,
                snapDurationMs = 180L,
                overshoot = true,
                startScale = 0.58f
            )
            AnimationPreset.SAVE_POWER -> PopupAnimationTiming(
                openDurationMs = 85L,
                closeDurationMs = 60L,
                staggerMs = 0L,
                snapDurationMs = 110L,
                overshoot = false,
                startScale = 0.85f
            )
        }

        /** Returns 4 non-overlapping radial (dx, dy) offsets facing inward from the nearest screen edge. */
        fun computeRadialOffsets(isRightSide: Boolean, radiusPx: Float): List<Pair<Float, Float>> {
            val anglesDeg = if (isRightSide) {
                listOf(-108.0, -152.0, 152.0, 108.0)
            } else {
                listOf(-72.0, -28.0, 28.0, 72.0)
            }
            return anglesDeg.map { deg ->
                val rad = Math.toRadians(deg)
                (cos(rad) * radiusPx).toFloat() to (sin(rad) * radiusPx).toFloat()
            }
        }

        fun clampPosition(
            x: Int,
            y: Int,
            viewWidthPx: Int,
            viewHeightPx: Int,
            bounds: SafeBounds,
            marginPx: Int
        ): Pair<Int, Int> {
            val minX = bounds.left + marginPx
            val minY = bounds.top + marginPx
            val maxX = (bounds.right - viewWidthPx - marginPx).coerceAtLeast(minX)
            val maxY = (bounds.bottom - viewHeightPx - marginPx).coerceAtLeast(minY)
            return x.coerceIn(minX, maxX) to y.coerceIn(minY, maxY)
        }

        fun clampBubblePosition(
            x: Int,
            y: Int,
            bubbleSizePx: Int,
            screenWidthPx: Int,
            screenHeightPx: Int,
            marginPx: Int,
            topInsetPx: Int
        ): Pair<Int, Int> {
            val maxX = (screenWidthPx - bubbleSizePx - marginPx).coerceAtLeast(marginPx)
            val maxY = (screenHeightPx - bubbleSizePx - marginPx).coerceAtLeast(topInsetPx)
            return x.coerceIn(marginPx, maxX) to y.coerceIn(topInsetPx, maxY)
        }

        /** Always docks the bubble smoothly to the nearest left/right edge within safe bounds. */
        fun computeBubbleDockTarget(
            x: Int,
            y: Int,
            viewWidthPx: Int,
            viewHeightPx: Int,
            bounds: SafeBounds,
            marginPx: Int
        ): Pair<Int, Int> {
            val centerX = x + viewWidthPx / 2
            val screenCenterX = bounds.left + bounds.width / 2
            val snappedX = if (centerX < screenCenterX) {
                bounds.left + marginPx
            } else {
                bounds.right - viewWidthPx - marginPx
            }
            return clampPosition(snappedX, y, viewWidthPx, viewHeightPx, bounds, marginPx)
        }

        /**
         * Always docks the floating waveform smoothly to the nearest appropriate safe screen edge
         * (left, right, top, or bottom) so it never remains stranded in the screen interior.
         * If already within dockThresholdPx of an edge, snaps squarely onto that edge.
         */
        fun computeWaveformDockTarget(
            x: Int,
            y: Int,
            viewWidthPx: Int,
            viewHeightPx: Int,
            bounds: SafeBounds,
            marginPx: Int,
            dockThresholdPx: Int
        ): Pair<Int, Int> {
            val (clampedX, clampedY) = clampPosition(x, y, viewWidthPx, viewHeightPx, bounds, marginPx)
            val minX = bounds.left + marginPx
            val maxX = (bounds.right - viewWidthPx - marginPx).coerceAtLeast(minX)
            val minY = bounds.top + marginPx
            val maxY = (bounds.bottom - viewHeightPx - marginPx).coerceAtLeast(minY)

            val distLeft = clampedX - minX
            val distRight = maxX - clampedX
            val distTop = clampedY - minY
            val distBottom = maxY - clampedY

            // Check if already close to a specific corner/edge pair
            if (distLeft <= dockThresholdPx || distRight <= dockThresholdPx ||
                distTop <= dockThresholdPx || distBottom <= dockThresholdPx
            ) {
                val dockedX = when {
                    distLeft <= dockThresholdPx -> minX
                    distRight <= dockThresholdPx -> maxX
                    else -> clampedX
                }
                val dockedY = when {
                    distTop <= dockThresholdPx -> minY
                    distBottom <= dockThresholdPx -> maxY
                    else -> clampedY
                }
                return dockedX to dockedY
            }

            // Released in the screen interior: always dock smoothly to the nearest edge
            val minDist = minOf(distLeft, distRight, distTop, distBottom)
            return when (minDist) {
                distTop -> clampedX to minY
                distBottom -> clampedX to maxY
                distLeft -> minX to clampedY
                else -> maxX to clampedY
            }
        }

        fun isDragGesture(dx: Float, dy: Float, touchSlop: Int): Boolean {
            return hypot(abs(dx).toDouble(), abs(dy).toDouble()) > touchSlop.toDouble()
        }
    }
}

private enum class OverlayIconKind {
    BRAND_BUBBLE,
    RECORD_DOT,
    START_RESUME,
    PAUSE,
    STOP,
    WAVEFORM,
    WAVEFORM_OFF,
    CLOSE
}

private class CircularActionButton(
    context: Context,
    hitSizePx: Int,
    visualSizePx: Int,
    kind: OverlayIconKind,
    contentDesc: String,
    private val onTap: () -> Unit
) : FrameLayout(context) {

    var reducedMotion: Boolean = false

    private val bg = GradientDrawable(
        GradientDrawable.Orientation.TOP_BOTTOM,
        intArrayOf(Color.parseColor("#C82C2E36"), Color.parseColor("#B418191E"))
    ).apply { shape = GradientDrawable.OVAL }
    private val flashBg = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(Color.WHITE)
    }
    private val circleVisual = FrameLayout(context)
    private val sheenView = GlassSphereSheenView(context)
    private val glassFlashView = View(context)
    private val iconView = OverlayIconView(context, kind)
    private val uiHandler = Handler(Looper.getMainLooper())
    private var openScaleX: SpringAnimation? = null
    private var openScaleY: SpringAnimation? = null
    private var pressScaleX: SpringAnimation? = null
    private var pressScaleY: SpringAnimation? = null
    private var pendingTapRunnable: Runnable? = null

    init {
        isClickable = true
        isFocusable = false
        contentDescription = contentDesc

        circleVisual.apply {
            layoutParams = LayoutParams(visualSizePx, visualSizePx, Gravity.CENTER)
            background = bg
            elevation = (visualSizePx * 0.24f)
            isClickable = false
            isFocusable = false
        }

        sheenView.apply {
            layoutParams = LayoutParams(visualSizePx, visualSizePx, Gravity.CENTER)
            isClickable = false
            isFocusable = false
        }
        circleVisual.addView(sheenView)

        val iconSize = (visualSizePx * 0.48f).roundToInt()
        iconView.isClickable = false
        iconView.isFocusable = false
        circleVisual.addView(iconView, LayoutParams(iconSize, iconSize, Gravity.CENTER))

        glassFlashView.apply {
            layoutParams = LayoutParams(visualSizePx, visualSizePx, Gravity.CENTER)
            background = flashBg
            alpha = 0f
            isClickable = false
            isFocusable = false
        }
        circleVisual.addView(glassFlashView)
        addView(circleVisual)

        setOnClickListener {
            if (isEnabled) {
                onTap()
            }
        }
    }

    fun animateScaleSpring(
        targetScale: Float,
        dampingRatio: Float,
        stiffness: Float,
        startDelayMs: Long = 0L
    ) {
        val runSpring = {
            openScaleX?.cancel()
            openScaleY?.cancel()
            openScaleX = SpringAnimation(this, DynamicAnimation.SCALE_X, targetScale).apply {
                spring = SpringForce(targetScale).apply {
                    this.dampingRatio = dampingRatio
                    this.stiffness = stiffness
                }
                start()
            }
            openScaleY = SpringAnimation(this, DynamicAnimation.SCALE_Y, targetScale).apply {
                spring = SpringForce(targetScale).apply {
                    this.dampingRatio = dampingRatio
                    this.stiffness = stiffness
                }
                start()
            }
        }
        if (startDelayMs > 0L) {
            uiHandler.postDelayed(runSpring, startDelayMs)
        } else {
            runSpring()
        }
    }

    private fun springVisualPress(
        targetScale: Float,
        dampingRatio: Float,
        stiffness: Float
    ) {
        pressScaleX?.cancel()
        pressScaleY?.cancel()
        if (reducedMotion) {
            circleVisual.scaleX = targetScale
            circleVisual.scaleY = targetScale
            return
        }
        pressScaleX = SpringAnimation(circleVisual, DynamicAnimation.SCALE_X, targetScale).apply {
            spring = SpringForce(targetScale).apply {
                this.dampingRatio = dampingRatio
                this.stiffness = stiffness
            }
            start()
        }
        pressScaleY = SpringAnimation(circleVisual, DynamicAnimation.SCALE_Y, targetScale).apply {
            spring = SpringForce(targetScale).apply {
                this.dampingRatio = dampingRatio
                this.stiffness = stiffness
            }
            start()
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isEnabled) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                springVisualPress(0.92f, SpringForce.DAMPING_RATIO_NO_BOUNCY, SpringForce.STIFFNESS_MEDIUM)
                glassFlashView.animate().cancel()
                glassFlashView.animate().alpha(0.24f).setDuration(if (reducedMotion) 20L else 60L).start()
                return true
            }
            MotionEvent.ACTION_UP -> {
                val inside = event.x >= -12f && event.x <= width + 12f &&
                    event.y >= -12f && event.y <= height + 12f
                springVisualPress(1.0f, SpringForce.DAMPING_RATIO_LOW_BOUNCY, SpringForce.STIFFNESS_MEDIUM)
                glassFlashView.animate().cancel()
                if (inside) {
                    glassFlashView.alpha = 0.45f
                    glassFlashView.animate().alpha(0f).setDuration(if (reducedMotion) 40L else 160L).start()
                    pendingTapRunnable?.let { uiHandler.removeCallbacks(it) }
                    if (reducedMotion) {
                        performClick()
                    } else {
                        val r = Runnable { performClick() }
                        pendingTapRunnable = r
                        uiHandler.postDelayed(r, 95L)
                    }
                } else {
                    glassFlashView.animate().alpha(0f).setDuration(90L).start()
                }
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                springVisualPress(1.0f, SpringForce.DAMPING_RATIO_LOW_BOUNCY, SpringForce.STIFFNESS_MEDIUM)
                glassFlashView.animate().cancel()
                glassFlashView.animate().alpha(0f).setDuration(90L).start()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    fun cancelAllAnimations() {
        animate().cancel()
        openScaleX?.cancel()
        openScaleY?.cancel()
        pressScaleX?.cancel()
        pressScaleY?.cancel()
        glassFlashView.animate().cancel()
        uiHandler.removeCallbacksAndMessages(null)
        pendingTapRunnable = null
    }

    fun setVisualState(
        enabled: Boolean,
        topFillHex: String,
        bottomFillHex: String,
        strokeHex: String,
        iconHex: String,
        kindOverride: OverlayIconKind? = null
    ) {
        isEnabled = enabled
        isClickable = enabled
        alpha = if (enabled) 1f else 0.62f
        bg.colors = intArrayOf(Color.parseColor(topFillHex), Color.parseColor(bottomFillHex))
        val strokePx = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP, 1f, resources.displayMetrics
        ).roundToInt().coerceAtLeast(1)
        bg.setStroke(strokePx, Color.parseColor(strokeHex))
        kindOverride?.let { iconView.kind = it }
        iconView.iconColor = Color.parseColor(iconHex)
        iconView.invalidate()
        sheenView.invalidate()
    }
}

/** Draws a delicate liquid-glass inner crescent highlight on circular popup tool icons. */
private class GlassSphereSheenView(context: Context) : View(context) {
    private val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val arcRect = RectF()
    private var lastH = -1

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        if (lastH != height) {
            lastH = height
            sheenPaint.shader = LinearGradient(
                0f, 0f, 0f, h * 0.56f,
                intArrayOf(Color.argb(56, 255, 255, 255), Color.argb(0, 255, 255, 255)),
                null,
                Shader.TileMode.CLAMP
            )
            rimPaint.shader = LinearGradient(
                0f, 0f, 0f, h,
                intArrayOf(Color.argb(82, 255, 255, 255), Color.argb(0, 255, 255, 255), Color.argb(24, 255, 255, 255)),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        val inset = w * 0.14f
        canvas.drawOval(inset, h * 0.08f, w - inset, h * 0.52f, sheenPaint)
        val rimInset = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 1.5f, resources.displayMetrics)
        rimPaint.strokeWidth = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 0.9f, resources.displayMetrics)
        arcRect.set(rimInset, rimInset, w - rimInset, h - rimInset)
        canvas.drawOval(arcRect, rimPaint)
    }
}

private class OverlayIconView(
    context: Context,
    var kind: OverlayIconKind
) : View(context) {

    var iconColor: Int = Color.WHITE
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val path = Path()
    private val rect = RectF()

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val cx = w / 2f
        val cy = h / 2f
        paint.color = iconColor

        when (kind) {
            OverlayIconKind.BRAND_BUBBLE, OverlayIconKind.WAVEFORM, OverlayIconKind.WAVEFORM_OFF -> {
                paint.style = Paint.Style.FILL
                val barHeights = floatArrayOf(0.32f, 0.72f, 0.52f, 0.86f, 0.38f)
                val count = barHeights.size
                val barW = (w * 0.11f).coerceAtLeast(2.2f)
                val gap = (w - barW * count) / (count + 1)
                for (i in 0 until count) {
                    val bh = (h * barHeights[i]).coerceAtLeast(barW)
                    val left = gap + i * (barW + gap)
                    val top = cy - bh / 2f
                    rect.set(left, top, left + barW, top + bh)
                    canvas.drawRoundRect(rect, barW / 2f, barW / 2f, paint)
                }
                if (kind == OverlayIconKind.WAVEFORM_OFF) {
                    val slashW = (w * 0.085f).coerceAtLeast(2f)
                    paint.style = Paint.Style.STROKE
                    paint.strokeWidth = slashW * 1.9f
                    paint.color = Color.argb(190, 22, 24, 28)
                    canvas.drawLine(w * 0.16f, h * 0.84f, w * 0.84f, h * 0.16f, paint)
                    paint.color = iconColor
                    paint.strokeWidth = slashW
                    canvas.drawLine(w * 0.16f, h * 0.84f, w * 0.84f, h * 0.16f, paint)
                }
            }
            OverlayIconKind.RECORD_DOT -> {
                // Soft outer glass ring + crisp coral-ruby inner dot
                val outerR = minOf(w, h) * 0.37f
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = (w * 0.085f).coerceAtLeast(2f)
                paint.color = Color.argb(175, Color.red(iconColor), Color.green(iconColor), Color.blue(iconColor))
                canvas.drawCircle(cx, cy, outerR, paint)
                paint.style = Paint.Style.FILL
                paint.color = Color.argb(65, 244, 63, 94)
                canvas.drawCircle(cx, cy, minOf(w, h) * 0.27f, paint)
                paint.color = Color.parseColor("#FB7185")
                canvas.drawCircle(cx, cy, minOf(w, h) * 0.19f, paint)
            }
            OverlayIconKind.START_RESUME -> {
                // Sleek rounded-corner play triangle
                paint.style = Paint.Style.FILL
                path.reset()
                path.moveTo(w * 0.34f, h * 0.21f)
                path.lineTo(w * 0.78f, cy)
                path.lineTo(w * 0.34f, h * 0.79f)
                path.close()
                paint.pathEffect = android.graphics.CornerPathEffect(minOf(w, h) * 0.09f)
                canvas.drawPath(path, paint)
                paint.pathEffect = null
            }
            OverlayIconKind.PAUSE -> {
                paint.style = Paint.Style.FILL
                val bw = w * 0.19f
                val bh = h * 0.58f
                val top = cy - bh / 2f
                rect.set(w * 0.24f, top, w * 0.24f + bw, top + bh)
                canvas.drawRoundRect(rect, bw / 2f, bw / 2f, paint)
                rect.set(w * 0.57f, top, w * 0.57f + bw, top + bh)
                canvas.drawRoundRect(rect, bw / 2f, bw / 2f, paint)
            }
            OverlayIconKind.STOP -> {
                paint.style = Paint.Style.FILL
                val s = minOf(w, h) * 0.52f
                val r = s * 0.28f
                rect.set(cx - s / 2f, cy - s / 2f, cx + s / 2f, cy + s / 2f)
                canvas.drawRoundRect(rect, r, r, paint)
            }
            OverlayIconKind.CLOSE -> {
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = (w * 0.095f).coerceAtLeast(2f)
                canvas.drawLine(w * 0.26f, h * 0.26f, w * 0.74f, h * 0.74f, paint)
                canvas.drawLine(w * 0.74f, h * 0.26f, w * 0.26f, h * 0.74f, paint)
            }
        }
    }
}

/**
 * Compact draggable floating audio visualizer supporting all 3 synchronized modes:
 * - TIME_DOMAIN_WAVEFORM: centered mirrored PCM bars (no frequency labels)
 * - FREQUENCY_SPECTRUM: genuine FFT bars with compact min/max Hz/kHz labels
 * - STEREO_WAVEFORM: independent L/R lanes (single lane when source is mono)
 */
private class FloatingWaveformView(context: Context) : View(context) {
    private var bars: List<Float> = emptyList()
    private var leftBars: List<Float> = emptyList()
    private var rightBars: List<Float> = emptyList()
    private var spectrumBars: List<Float> = emptyList()
    private var roundBars: List<Float> = emptyList()
    private var roundLeftBars: List<Float> = emptyList()
    private var roundRightBars: List<Float> = emptyList()
    private var roundHues: List<Float> = emptyList()
    private var roundLeftHues: List<Float> = emptyList()
    private var roundRightHues: List<Float> = emptyList()
    private var roundBandLow: List<Float> = emptyList()
    private var roundBandMid: List<Float> = emptyList()
    private var roundBandHigh: List<Float> = emptyList()
    private var roundLeftBandLow: List<Float> = emptyList()
    private var roundLeftBandMid: List<Float> = emptyList()
    private var roundLeftBandHigh: List<Float> = emptyList()
    private var roundRightBandLow: List<Float> = emptyList()
    private var roundRightBandMid: List<Float> = emptyList()
    private var roundRightBandHigh: List<Float> = emptyList()
    private var visualization: VisualizationSettings = VisualizationSettings()
    private var channelCount: Int = 2
    private var isCaptureActive: Boolean = false
    private var signalState: CaptureSignalState = CaptureSignalState.NO_DATA

    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val centerLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#B0CBD5E1")
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 7.5f, context.resources.displayMetrics)
        typeface = Typeface.MONOSPACE
    }
    private val rect = RectF()
    private var activeShaderKey: String = ""
    private var activeGradient: LinearGradient? = null

    fun updateState(
        bars: List<Float>,
        leftBars: List<Float>,
        rightBars: List<Float>,
        spectrumBars: List<Float>,
        roundBars: List<Float>,
        roundLeftBars: List<Float>,
        roundRightBars: List<Float>,
        roundHues: List<Float>,
        roundLeftHues: List<Float>,
        roundRightHues: List<Float>,
        roundBandLow: List<Float>,
        roundBandMid: List<Float>,
        roundBandHigh: List<Float>,
        roundLeftBandLow: List<Float>,
        roundLeftBandMid: List<Float>,
        roundLeftBandHigh: List<Float>,
        roundRightBandLow: List<Float>,
        roundRightBandMid: List<Float>,
        roundRightBandHigh: List<Float>,
        visualization: VisualizationSettings,
        channelCount: Int,
        isCaptureActive: Boolean,
        signalState: CaptureSignalState
    ) {
        this.bars = bars
        this.leftBars = leftBars
        this.rightBars = rightBars
        this.spectrumBars = spectrumBars
        this.roundBars = roundBars
        this.roundLeftBars = roundLeftBars
        this.roundRightBars = roundRightBars
        this.roundHues = roundHues
        this.roundLeftHues = roundLeftHues
        this.roundRightHues = roundRightHues
        this.roundBandLow = roundBandLow
        this.roundBandMid = roundBandMid
        this.roundBandHigh = roundBandHigh
        this.roundLeftBandLow = roundLeftBandLow
        this.roundLeftBandMid = roundLeftBandMid
        this.roundLeftBandHigh = roundLeftBandHigh
        this.roundRightBandLow = roundRightBandLow
        this.roundRightBandMid = roundRightBandMid
        this.roundRightBandHigh = roundRightBandHigh
        this.visualization = visualization
        this.channelCount = channelCount
        this.isCaptureActive = isCaptureActive
        this.signalState = signalState
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val isRoundBarsMode = visualization.mode == VisualizationMode.TIME_DOMAIN_WAVEFORM ||
            visualization.mode == VisualizationMode.STEREO_WAVEFORM
        val customV = visualization.customValue.coerceIn(0f, 1f)
        val primaryColor = if (visualization.useCustomColor) {
            Color.HSVToColor(floatArrayOf(visualization.customHue, visualization.customSaturation.coerceIn(0f, 1f), customV))
        } else if (isRoundBarsMode) {
            Color.WHITE
        } else {
            Color.parseColor(visualization.colorPreset.primaryArgb)
        }
        val secondaryColor = if (visualization.useCustomColor) {
            Color.HSVToColor(floatArrayOf((visualization.customHue + 28f) % 360f, (visualization.customSaturation * 0.92f).coerceIn(0f, 1f), (customV * 0.96f).coerceIn(0f, 1f)))
        } else if (visualization.mode == VisualizationMode.STEREO_WAVEFORM) {
            Color.argb(200, 255, 255, 255)
        } else if (isRoundBarsMode) {
            Color.WHITE
        } else {
            Color.parseColor(visualization.colorPreset.secondaryArgb)
        }
        val gain = visualization.waveformAmplitudeScale.coerceIn(0.5f, 2.5f)
        val thickness = visualization.waveformThickness.coerceIn(0.5f, 1.8f)

        val isAudio = isCaptureActive && signalState == CaptureSignalState.AUDIO_DETECTED
        val lineColor = when {
            !isCaptureActive -> Color.parseColor("#5564748B")
            signalState == CaptureSignalState.AUDIO_DETECTED ->
                Color.argb(120, Color.red(primaryColor), Color.green(primaryColor), Color.blue(primaryColor))
            signalState == CaptureSignalState.SILENCE -> Color.parseColor("#88F59E0B")
            else -> Color.parseColor("#88F43F5E")
        }

        val fullColor = visualization.fullColorMode
        val fcContrast = visualization.fullColorContrast
        val fcLowBoost = visualization.fullColorLowBoost
        val shaderKey = "${h.toInt()}_${visualization.colorPreset.name}_${visualization.useCustomColor}_${fullColor}_${(fcContrast * 10).toInt()}_${(fcLowBoost * 100).toInt()}_${visualization.customHue.toInt()}_${(visualization.customSaturation * 100).toInt()}_${(customV * 100).toInt()}"
        if (activeShaderKey != shaderKey || activeGradient == null) {
            activeShaderKey = shaderKey
            activeGradient = LinearGradient(
                0f, 0f, 0f, h,
                intArrayOf(primaryColor, secondaryColor, primaryColor),
                null,
                Shader.TileMode.CLAMP
            )
        }

        when (visualization.mode) {
            VisualizationMode.TIME_DOMAIN_WAVEFORM -> {
                // RoundBars VN preset: clean flat_dots idle state with no center guide line
                val cy = h / 2f
                val source = if (roundBars.isNotEmpty()) roundBars else bars
                val count = (if (source.isNotEmpty()) source.size else visualization.vnBarCount).coerceAtLeast(1)
                val slotW = w / count.toFloat()
                val baseW = TypedValue.applyDimension(
                    TypedValue.COMPLEX_UNIT_DIP,
                    (visualization.vnBarWidthPx * 0.72f).coerceIn(1.2f, 5.5f),
                    context.resources.displayMetrics
                )
                val barW = baseW.coerceIn(1.5f, (slotW * 0.82f).coerceAtLeast(1.5f))
                val maxBarH = h * 0.88f
                val idleDotColor = if (fullColor) {
                    if (isCaptureActive) Color.argb(140, 255, 255, 255) else Color.argb(72, 255, 255, 255)
                } else {
                    primaryColor
                }
                for (i in 0 until count) {
                    // Drain already-entered bars smoothly to flat dots when silence arrives
                    val amp = if (isCaptureActive && i < source.size) source[i].coerceIn(0f, 1f) else 0f
                    val bh = if (amp <= 0.002f) barW else (amp * maxBarH).coerceAtLeast(barW)
                    val topY = cy - bh / 2f
                    val botY = cy + bh / 2f
                    if (amp <= 0.002f) {
                        barPaint.shader = null
                        barPaint.color = idleDotColor
                    } else if (fullColor) {
                        val bLow = if (i < roundBandLow.size) roundBandLow[i] else 0f
                        val bMid = if (i < roundBandMid.size) roundBandMid[i] else 0f
                        val bHigh = if (i < roundBandHigh.size) roundBandHigh[i] else 0f
                        val grad = SeratoRgbMath.computeGradientColors(
                            low = bLow,
                            mid = bMid,
                            high = bHigh,
                            contrast = fcContrast,
                            lowBoost = fcLowBoost,
                            alpha = 255
                        )
                        barPaint.color = Color.WHITE
                        barPaint.alpha = 255
                        barPaint.shader = LinearGradient(
                            0f, topY, 0f, botY.coerceAtLeast(topY + 1f),
                            intArrayOf(grad.tipArgb, grad.coreArgb, grad.tipArgb),
                            floatArrayOf(0f, 0.5f, 1f),
                            Shader.TileMode.CLAMP
                        )
                    } else {
                        barPaint.shader = null
                        barPaint.color = primaryColor
                        barPaint.alpha = 255
                    }
                    val left = i * slotW + (slotW - barW) / 2f
                    rect.set(left, topY, left + barW, botY)
                    canvas.drawRoundRect(rect, barW / 2f, barW / 2f, barPaint)
                }
                barPaint.shader = null
                barPaint.alpha = 255
            }

            VisualizationMode.STEREO_WAVEFORM -> {
                // Unified with RoundBars VN preset: mirrored L/R lanes with flat_dots idle state & no guide lines
                val isMono = channelCount < 2
                val topCy = if (isMono) h / 2f else h * 0.27f
                val botCy = h * 0.73f
                val laneMaxH = if (isMono) h * 0.86f else h * 0.40f
                val srcL = if (roundLeftBars.isNotEmpty()) roundLeftBars else leftBars
                val srcR = if (roundRightBars.isNotEmpty()) roundRightBars else rightBars
                val count = (if (srcL.isNotEmpty()) srcL.size else visualization.vnBarCount).coerceAtLeast(1)
                val slotW = w / count.toFloat()
                val baseW = TypedValue.applyDimension(
                    TypedValue.COMPLEX_UNIT_DIP,
                    (visualization.vnBarWidthPx * 0.72f).coerceIn(1.2f, 5.5f),
                    context.resources.displayMetrics
                )
                val barW = baseW.coerceIn(1.5f, (slotW * 0.82f).coerceAtLeast(1.5f))
                val idleDotL = if (fullColor) {
                    if (isCaptureActive) Color.argb(140, 255, 255, 255) else Color.argb(72, 255, 255, 255)
                } else {
                    primaryColor
                }
                val idleDotR = if (fullColor) {
                    if (isCaptureActive) Color.argb(128, 255, 255, 255) else Color.argb(62, 255, 255, 255)
                } else {
                    secondaryColor
                }
                for (i in 0 until count) {
                    val left = i * slotW + (slotW - barW) / 2f
                    val lAmp = if (isCaptureActive && i < srcL.size) srcL[i].coerceIn(0f, 1f) else 0f
                    val lh = if (lAmp <= 0.002f) barW else (lAmp * laneMaxH).coerceAtLeast(barW)
                    val lTop = topCy - lh / 2f
                    val lBot = topCy + lh / 2f
                    if (lAmp <= 0.002f) {
                        barPaint.shader = null
                        barPaint.color = idleDotL
                    } else if (fullColor) {
                        val bLow = if (i < roundLeftBandLow.size) roundLeftBandLow[i] else 0f
                        val bMid = if (i < roundLeftBandMid.size) roundLeftBandMid[i] else 0f
                        val bHigh = if (i < roundLeftBandHigh.size) roundLeftBandHigh[i] else 0f
                        val grad = SeratoRgbMath.computeGradientColors(
                            low = bLow,
                            mid = bMid,
                            high = bHigh,
                            contrast = fcContrast,
                            lowBoost = fcLowBoost,
                            alpha = 255
                        )
                        barPaint.color = Color.WHITE
                        barPaint.alpha = 255
                        barPaint.shader = LinearGradient(
                            0f, lTop, 0f, lBot.coerceAtLeast(lTop + 1f),
                            intArrayOf(grad.tipArgb, grad.coreArgb, grad.tipArgb),
                            floatArrayOf(0f, 0.5f, 1f),
                            Shader.TileMode.CLAMP
                        )
                    } else {
                        barPaint.shader = null
                        barPaint.color = primaryColor
                        barPaint.alpha = 255
                    }
                    rect.set(left, lTop, left + barW, lBot)
                    canvas.drawRoundRect(rect, barW / 2f, barW / 2f, barPaint)
                    if (!isMono) {
                        val rAmp = if (isCaptureActive && i < srcR.size) srcR[i].coerceIn(0f, 1f) else 0f
                        val rh = if (rAmp <= 0.002f) barW else (rAmp * laneMaxH).coerceAtLeast(barW)
                        val rTop = botCy - rh / 2f
                        val rBot = botCy + rh / 2f
                        if (rAmp <= 0.002f) {
                            barPaint.shader = null
                            barPaint.color = idleDotR
                        } else if (fullColor) {
                            val bLow = if (i < roundRightBandLow.size) roundRightBandLow[i] else 0f
                            val bMid = if (i < roundRightBandMid.size) roundRightBandMid[i] else 0f
                            val bHigh = if (i < roundRightBandHigh.size) roundRightBandHigh[i] else 0f
                            val grad = SeratoRgbMath.computeGradientColors(
                                low = bLow,
                                mid = bMid,
                                high = bHigh,
                                contrast = fcContrast,
                                lowBoost = fcLowBoost,
                                alpha = 255
                            )
                            barPaint.color = Color.WHITE
                            barPaint.alpha = 255
                            barPaint.shader = LinearGradient(
                                0f, rTop, 0f, rBot.coerceAtLeast(rTop + 1f),
                                intArrayOf(grad.tipArgb, grad.coreArgb, grad.tipArgb),
                                floatArrayOf(0f, 0.5f, 1f),
                                Shader.TileMode.CLAMP
                            )
                        } else {
                            barPaint.shader = null
                            barPaint.color = secondaryColor
                            barPaint.alpha = 255
                        }
                        rect.set(left, rTop, left + barW, rBot)
                        canvas.drawRoundRect(rect, barW / 2f, barW / 2f, barPaint)
                    }
                }
                barPaint.shader = null
                barPaint.alpha = 255
            }

            VisualizationMode.FREQUENCY_SPECTRUM -> {
                val labelSpace = 18f
                val plotBottom = (h - labelSpace).coerceAtLeast(h * 0.65f)
                centerLinePaint.color = lineColor
                centerLinePaint.strokeWidth = 1.6f
                canvas.drawLine(0f, plotBottom, w, plotBottom, centerLinePaint)

                // Compact frequency range labels shown ONLY in Frequency Spectrum mode
                val minLabel = VisualizationSettings.formatFrequency(visualization.freqMinHz, visualization.frequencyUnit)
                val maxLabel = VisualizationSettings.formatFrequency(visualization.freqMaxHz, visualization.frequencyUnit)
                labelPaint.textAlign = Paint.Align.LEFT
                canvas.drawText(minLabel, 0f, h - 2f, labelPaint)
                labelPaint.textAlign = Paint.Align.RIGHT
                canvas.drawText(maxLabel, w, h - 2f, labelPaint)

                if (!isAudio || spectrumBars.isEmpty()) return

                barPaint.color = Color.WHITE
                barPaint.alpha = 255
                barPaint.shader = if (fullColor) null else activeGradient
                val count = spectrumBars.size
                val slotW = w / count.toFloat()
                val barW = (slotW * 0.68f * thickness).coerceIn(1.8f, (slotW * 0.94f).coerceAtLeast(1.8f))
                val maxH = (plotBottom - 2f).coerceAtLeast(8f)
                val minF = visualization.freqMinHz.coerceAtLeast(10).toDouble()
                val maxF = visualization.freqMaxHz.coerceAtLeast(visualization.freqMinHz + 100).toDouble()
                for (i in 0 until count) {
                    val amp = (spectrumBars[i] * gain).coerceIn(0f, 1f)
                    if (amp <= 0.006f) continue
                    if (fullColor) {
                        val freqHz = minF * (maxF / minF).pow((i + 0.5) / count.toDouble())
                        barPaint.color = SeratoRgbMath.spectrumBandArgb(freqHz)
                    }
                    val bh = (amp * maxH).coerceAtLeast(2.5f)
                    val left = i * slotW + (slotW - barW) / 2f
                    rect.set(left, plotBottom - bh, left + barW, plotBottom)
                    canvas.drawRoundRect(rect, barW / 2f, barW / 2f, barPaint)
                }
            }
        }
    }
}
