package com.recordingaudio.saz.service

import android.app.Activity
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.Process
import com.recordingaudio.saz.PulseCapApplication
import com.recordingaudio.saz.audio.AudioEncoderManager
import com.recordingaudio.saz.audio.AudioSignalAnalyzer
import com.recordingaudio.saz.audio.AudioStreamEncoder
import com.recordingaudio.saz.model.AnimationPreset
import com.recordingaudio.saz.model.AudioQualityPreset
import com.recordingaudio.saz.model.AudioSourceMode
import com.recordingaudio.saz.model.CaptureDiagnostics
import com.recordingaudio.saz.model.CaptureSessionState
import com.recordingaudio.saz.model.CaptureSignalState
import com.recordingaudio.saz.model.LogSeverity
import com.recordingaudio.saz.model.RecordingEntity
import com.recordingaudio.saz.model.RecordingSnapshot
import com.recordingaudio.saz.model.RecordingState
import com.recordingaudio.saz.model.VisualizationSettings
import com.recordingaudio.saz.overlay.FloatingControlManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Foreground audio capture & recording service with decoupled lifecycles:
 *
 *   CAPTURE_ACTIVE  : MediaProjection + single AudioRecord + single PCM loop -> AudioSignalAnalyzer
 *   RECORDING_ACTIVE: Attaches AudioStreamEncoder to the SAME PCM stream (writes file)
 *   RECORDING_PAUSED: Detaches encoder feeding temporarily while keeping live capture & waveform active
 *   WAVEFORM_VISIBLE: Independently toggles the compact draggable floating waveform overlay
 *
 * Stopping or pausing a recording NEVER kills the active capture session, so waveforms stay
 * live and subsequent recordings reuse the existing authorized MediaProjection without re-prompting.
 */
class AudioRecordingService : Service() {

    private val app by lazy { application as PulseCapApplication }
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val transitionMutex = Mutex()
    private val encoderLock = Any()
    private val mainHandler = Handler(Looper.getMainLooper())

    private class PcmChunk(val samples: ShortArray, var count: Int)

    private var mediaProjection: MediaProjection? = null
    private var projectionCallback: MediaProjection.Callback? = null
    private var captureThread: Thread? = null
    private var encoderThread: Thread? = null
    private var analyzerJob: Job? = null
    private var watchdogJob: Job? = null
    private var timerJob: Job? = null
    private var analyzer: AudioSignalAnalyzer? = null

    private val encoderQueue = LinkedBlockingQueue<PcmChunk>(ENCODER_QUEUE_CAPACITY)
    @Volatile
    private var encoderFlushLatch: java.util.concurrent.CountDownLatch? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private val chunkPool = ArrayBlockingQueue<PcmChunk>(ENCODER_QUEUE_CAPACITY + 16)
    @Volatile private var analyzerChannel: Channel<PcmChunk>? = null

    @Volatile private var activeEncoder: AudioStreamEncoder? = null
    private var tempFile: File? = null

    private val captureStopRequested = AtomicBoolean(false)
    private val isRecordingPaused = AtomicBoolean(false)
    private val isRecordingFeedingEncoder = AtomicBoolean(false)

    private var activePreset: AudioQualityPreset = AudioQualityPreset.LOSSLESS
    @Volatile private var activeSourceMode: AudioSourceMode = AudioSourceMode.INTERNAL
    private var accumulatedDurationMs: Long = 0L
    private var segmentStartMs: Long = 0L
    private var silentFrameStreak: Int = 0
    private var waveformIntervalMs: Long = 33L
    private var lowPerfVisualizer: Boolean = false

    // Live cumulative capture telemetry (across the active capture session)
    private val totalPcmSamples = AtomicLong(0L)
    private val totalCapturedBytes = AtomicLong(0L)
    private val zeroFilledBuffers = AtomicLong(0L)
    private val nonSilentBuffers = AtomicLong(0L)
    private val droppedEncoderChunks = AtomicLong(0L)
    @Volatile private var lastDataReceivedMs: Long = 0L
    @Volatile private var lastErrorMessage: String? = null
    @Volatile private var lastErrorTsMs: Long? = null

    // Per-recording counters (reset on each Start Recording)
    private val recordingPcmSamples = AtomicLong(0L)
    private val recordingNonSilentBuffers = AtomicLong(0L)
    @Volatile private var latestEncInputBytes: Long = 0L
    @Volatile private var latestEncOutputBytes: Long = 0L

    // Idle auto-stop tracking (5-minute timeout when preview is active without audio or app activity)
    @Volatile private var lastActivityMs: Long = System.currentTimeMillis()
    @Volatile private var lastAudioSignalMs: Long = 0L
    private val idleTimeoutTriggered = AtomicBoolean(false)

    private var floatingControls: FloatingControlManager? = null
    @Volatile private var isServiceDestroyed: Boolean = false

    private val hasLiveCaptureSession: Boolean
        get() = app.captureManager.isInitialized && captureThread?.isAlive == true &&
            (activeSourceMode == AudioSourceMode.MICROPHONE || mediaProjection != null)

    override fun onCreate() {
        super.onCreate()
        isServiceDestroyed = false
        floatingControls = FloatingControlManager(
            context = this,
            logManager = app.logManager,
            onAction = { action -> handleAction(action, null) },
            onBubblePositionChanged = { x, y ->
                serviceScope.launch { app.settingsRepository.setBubblePosition(x, y) }
            },
            onWaveformPositionChanged = { x, y ->
                serviceScope.launch { app.settingsRepository.setWaveformPosition(x, y) }
            }
        )
        serviceScope.launch {
            val saved = app.settingsRepository.getCurrent()
            waveformIntervalMs = saved.animationPreset.waveformIntervalMs
            lowPerfVisualizer = saved.lowPerformanceVisualizer
            activeVisualization = saved.visualization
            mainHandler.post {
                if (isServiceDestroyed) return@post
                floatingControls?.restoreBubblePosition(saved.bubblePosX, saved.bubblePosY)
                floatingControls?.restoreWaveformPosition(saved.waveformPosX, saved.waveformPosY)
                _snapshot.update {
                    it.copy(
                        isFloatingWaveformVisible = saved.floatingWaveformVisible && it.isCaptureActive,
                        animationPreset = saved.animationPreset,
                        visualization = saved.visualization
                    )
                }
            }
        }
        app.logManager.log(LogSeverity.INFO, "Service", "AudioRecordingService created")
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action ?: return START_NOT_STICKY
        val requestedSource = parseSourceMode(intent.getStringExtra(EXTRA_SOURCE_MODE))
        val hasValidConsent = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED) == Activity.RESULT_OK &&
            extractDataIntent(intent) != null
        val isMicStart = action == ACTION_START_MIC_CAPTURE ||
            (action == ACTION_START && requestedSource == AudioSourceMode.MICROPHONE)
        val needsForegroundNow = ((action == ACTION_START_CAPTURE || action == ACTION_START) &&
            !hasLiveCaptureSession &&
            !_snapshot.value.isCaptureActive &&
            (hasValidConsent || isMicStart)) ||
            (isMicStart && !hasLiveCaptureSession && !_snapshot.value.isCaptureActive)

        // Critical Android 12–16 fix: promote synchronously inside onStartCommand() with matching FGS type
        if (needsForegroundNow) {
            val presetName = intent.getStringExtra(EXTRA_PRESET)
            val preset = parsePreset(presetName)
            val fgsSource = if (isMicStart) AudioSourceMode.MICROPHONE else AudioSourceMode.INTERNAL
            val previewSnap = _snapshot.value.copy(
                state = if (action == ACTION_START) RecordingState.STARTING else RecordingState.IDLE,
                activePreset = preset,
                audioSourceMode = fgsSource,
                activeFormatLabel = "${preset.codecLabel} · ${preset.compressionTag}",
                isCaptureActive = false,
                isOverlayVisible = floatingControls?.isShowing == true,
                diagnostics = _snapshot.value.diagnostics.copy(
                    sampleRate = preset.sampleRate,
                    channelCount = preset.channels,
                    signalState = CaptureSignalState.NO_DATA
                )
            )
            promoteToForeground(previewSnap, fgsSource)
            acquireWakeLock()
        }
        handleAction(action, intent)
        return START_NOT_STICKY
    }

    private fun handleAction(action: String, intent: Intent?) {
        when (action) {
            ACTION_START_MIC_CAPTURE -> {
                val startRec = intent?.getBooleanExtra(EXTRA_START_RECORDING_AFTER, false) ?: false
                val preset = parsePreset(intent?.getStringExtra(EXTRA_PRESET))
                startMicrophoneCaptureSession(preset, startRecordingImmediately = startRec)
            }
            ACTION_START_CAPTURE -> {
                val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
                    ?: Activity.RESULT_CANCELED
                val dataIntent = extractDataIntent(intent)
                val startRec = intent?.getBooleanExtra(EXTRA_START_RECORDING_AFTER, false) ?: false
                val preset = parsePreset(intent?.getStringExtra(EXTRA_PRESET))
                startCaptureSession(resultCode, dataIntent, preset, startRecordingImmediately = startRec)
            }
            ACTION_START -> {
                val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
                    ?: Activity.RESULT_CANCELED
                val dataIntent = extractDataIntent(intent)
                val presetOverride = parsePresetOrNull(intent?.getStringExtra(EXTRA_PRESET))
                val source = parseSourceMode(intent?.getStringExtra(EXTRA_SOURCE_MODE))
                if (hasLiveCaptureSession && activeSourceMode == source) {
                    startEncoderOnActiveCapture(presetOverride)
                } else if (source == AudioSourceMode.MICROPHONE) {
                    startMicrophoneCaptureSession(
                        presetOverride ?: _snapshot.value.activePreset,
                        startRecordingImmediately = true
                    )
                } else {
                    startCaptureSession(
                        resultCode,
                        dataIntent,
                        presetOverride ?: _snapshot.value.activePreset,
                        startRecordingImmediately = true
                    )
                }
            }
            ACTION_PAUSE -> pauseRecording()
            ACTION_RESUME -> {
                lastActivityMs = System.currentTimeMillis()
                resumeRecording()
            }
            ACTION_STOP -> stopRecordingOnly(reason = "User stopped")
            ACTION_STOP_CAPTURE -> stopCaptureAndRecording(reason = "User stopped preview")
            ACTION_USER_ACTIVITY -> {
                lastActivityMs = System.currentTimeMillis()
                if (_snapshot.value.isCaptureActive && _snapshot.value.state == RecordingState.IDLE) {
                    _snapshot.update {
                        it.copy(idleRemainingSec = (CaptureSessionState.DEFAULT_IDLE_TIMEOUT_MS / 1000L).toInt())
                    }
                }
            }
            ACTION_SHOW_OVERLAY -> {
                serviceScope.launch {
                    val saved = app.settingsRepository.getCurrent()
                    activeVisualization = saved.visualization
                    mainHandler.post {
                        if (isServiceDestroyed) return@post
                        floatingControls?.restoreBubblePosition(saved.bubblePosX, saved.bubblePosY)
                        floatingControls?.restoreWaveformPosition(saved.waveformPosX, saved.waveformPosY)
                        val updated = _snapshot.updateAndGetCompat {
                            it.copy(
                                isFloatingWaveformVisible = saved.floatingWaveformVisible && it.isCaptureActive,
                                animationPreset = saved.animationPreset,
                                visualization = saved.visualization
                            )
                        }
                        val shown = floatingControls?.show(updated) == true
                        _snapshot.update { it.copy(isOverlayVisible = shown) }
                    }
                }
            }
            ACTION_HIDE_OVERLAY -> {
                mainHandler.post {
                    if (isServiceDestroyed) return@post
                    floatingControls?.hideBubbleAndMenu()
                    _snapshot.update { it.copy(isOverlayVisible = false) }
                    stopSelfIfCompletelyIdle()
                }
            }
            ACTION_TOGGLE_FLOATING_WAVEFORM -> {
                setFloatingWaveformVisible(!_snapshot.value.isFloatingWaveformVisible)
            }
            ACTION_SET_FLOATING_WAVEFORM -> {
                val visible = intent?.getBooleanExtra(EXTRA_WAVEFORM_VISIBLE, false) ?: false
                setFloatingWaveformVisible(visible)
            }
            ACTION_UPDATE_PREFERENCES -> {
                waveformIntervalMs = intent?.getLongExtra(EXTRA_INTERVAL_MS, 33L)?.coerceIn(11L, 120L) ?: 33L
                lowPerfVisualizer = intent?.getBooleanExtra(EXTRA_LOW_PERF, false) ?: false
                val presetName = intent?.getStringExtra(EXTRA_ANIMATION_PRESET)
                val parsedPreset = presetName?.let { runCatching { AnimationPreset.valueOf(it) }.getOrNull() }
                if (parsedPreset != null) {
                    _snapshot.update { it.copy(animationPreset = parsedPreset) }
                }
            }
            ACTION_UPDATE_VISUALIZATION -> {
                serviceScope.launch {
                    val saved = app.settingsRepository.getCurrent()
                    val vis = saved.visualization
                    activeVisualization = vis
                    analyzer?.updateRuntimeConfig(
                        fftSize = vis.fftSize,
                        minFreqHz = vis.freqMinHz,
                        maxFreqHz = vis.freqMaxHz,
                        barCount = vis.spectrumBarCount,
                        smoothing = vis.spectrumSmoothing,
                        scrollDirection = vis.scrollDirection,
                        windowDurationMs = vis.waveformWindowMs,
                        vnBarCount = vis.vnBarCount,
                        vnSensitivity = vis.vnSensitivity,
                        vnScrollSpeed = vis.vnScrollSpeed,
                        vnSilenceThreshold = vis.vnSilenceThreshold,
                        vnSmoothing = vis.vnSmoothing,
                        fullColorEnabled = vis.fullColorMode,
                        fullColorSmoothing = vis.fullColorSmoothing
                    )
                    _snapshot.update { it.copy(visualization = vis, animationPreset = saved.animationPreset) }
                    mainHandler.post {
                        if (isServiceDestroyed) return@post
                        floatingControls?.syncFloatingWaveform(_snapshot.value)
                    }
                }
            }
        }
    }

    private fun setFloatingWaveformVisible(visible: Boolean) {
        serviceScope.launch { app.settingsRepository.setFloatingWaveformVisible(visible) }
        _snapshot.update { it.copy(isFloatingWaveformVisible = visible) }
        mainHandler.post {
            if (isServiceDestroyed) return@post
            floatingControls?.update(_snapshot.value)
            app.logManager.log(LogSeverity.INFO, "Overlay", "Floating waveform visibility set to $visible")
            stopSelfIfCompletelyIdle()
        }
    }

    private fun startCaptureSession(
        resultCode: Int,
        dataIntent: Intent?,
        preset: AudioQualityPreset,
        startRecordingImmediately: Boolean
    ) {
        serviceScope.launch {
            transitionMutex.withLock {
                // Reuse existing active capture session without creating a duplicate MediaProjection/AudioRecord
                if (hasLiveCaptureSession) {
                    app.logManager.log(
                        LogSeverity.INFO,
                        "Service",
                        "Reusing active capture session (startRec=$startRecordingImmediately)"
                    )
                    if (startRecordingImmediately && _snapshot.value.state == RecordingState.IDLE) {
                        beginEncoderLocked(preset)
                    }
                    return@withLock
                }

                if (resultCode != Activity.RESULT_OK || dataIntent == null) {
                    val err = "MediaProjection permission denied or missing consent token."
                    recordCaptureError("Projection", err, null)
                    _snapshot.update {
                        it.copy(
                            state = RecordingState.IDLE,
                            isCaptureActive = false,
                            lastError = err,
                            diagnostics = it.diagnostics.copy(
                                signalState = CaptureSignalState.CAPTURE_ERROR,
                                lastError = err,
                                lastErrorTimestampMs = System.currentTimeMillis()
                            )
                        )
                    }
                    stopForegroundSafely()
                    mainHandler.post { floatingControls?.update(_snapshot.value) }
                    stopSelfIfCompletelyIdle()
                    return@withLock
                }

                activePreset = preset
                captureStopRequested.set(false)
                idleTimeoutTriggered.set(false)
                isRecordingPaused.set(false)
                isRecordingFeedingEncoder.set(false)
                silentFrameStreak = 0
                totalPcmSamples.set(0L)
                totalCapturedBytes.set(0L)
                zeroFilledBuffers.set(0L)
                nonSilentBuffers.set(0L)
                droppedEncoderChunks.set(0L)
                latestEncInputBytes = 0L
                latestEncOutputBytes = 0L
                lastDataReceivedMs = System.currentTimeMillis()
                lastActivityMs = System.currentTimeMillis()
                lastAudioSignalMs = 0L
                lastErrorMessage = null
                lastErrorTsMs = null

                val settings = app.settingsRepository.getCurrent()
                waveformIntervalMs = settings.animationPreset.waveformIntervalMs
                lowPerfVisualizer = settings.lowPerformanceVisualizer

                try {
                    val projManager = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                    val projection = projManager.getMediaProjection(resultCode, dataIntent)
                        ?: throw IllegalStateException("System returned null MediaProjection token.")

                    val callback = object : MediaProjection.Callback() {
                        override fun onStop() {
                            app.logManager.log(LogSeverity.WARN, "Projection", "MediaProjection revoked or stopped by OS")
                            stopCaptureAndRecording(reason = "MediaProjection revoked")
                        }
                    }
                    projection.registerCallback(callback, mainHandler)
                    mediaProjection = projection
                    projectionCallback = callback
                    activeSourceMode = AudioSourceMode.INTERNAL
                    app.logManager.log(LogSeverity.INFO, "Projection", "MediaProjection acquired & callback registered")

                    app.captureManager.initialize(projection, preset)
                    app.captureManager.start()

                    val vis = settings.visualization
                    activeVisualization = vis
                    val actualSr = app.captureManager.actualSampleRate
                    val actualCh = app.captureManager.actualChannelCount
                    val pcmAnalyzer = AudioSignalAnalyzer(
                        sampleRate = actualSr,
                        channels = actualCh,
                        barCount = vis.spectrumBarCount,
                        fftSize = vis.fftSize,
                        waveformBarCount = RecordingSnapshot.WAVEFORM_BAR_COUNT,
                        minFreqHz = vis.freqMinHz,
                        maxFreqHz = vis.freqMaxHz,
                        smoothing = vis.spectrumSmoothing,
                        scrollDirection = vis.scrollDirection,
                        windowDurationMs = vis.waveformWindowMs,
                        vnBarCount = vis.vnBarCount,
                        vnSensitivity = vis.vnSensitivity,
                        vnScrollSpeed = vis.vnScrollSpeed,
                        vnSilenceThreshold = vis.vnSilenceThreshold,
                        vnSmoothing = vis.vnSmoothing,
                        fullColorEnabled = vis.fullColorMode,
                        fullColorSmoothing = vis.fullColorSmoothing
                    )
                    analyzer = pcmAnalyzer

                    val previewSnap = _snapshot.updateAndGetCompat { prev ->
                        prev.copy(
                            state = RecordingState.IDLE,
                            durationMs = 0L,
                            activePreset = preset,
                            activeFormatLabel = "${preset.codecLabel} · ${preset.compressionTag}",
                            isCaptureActive = true,
                            captureSessionState = CaptureSessionState.WAITING_SIGNAL,
                            idleRemainingSec = (CaptureSessionState.DEFAULT_IDLE_TIMEOUT_MS / 1000L).toInt(),
                            isFloatingWaveformVisible = settings.floatingWaveformVisible,
                            animationPreset = settings.animationPreset,
                            visualization = vis,
                            lastError = null,
                            diagnostics = CaptureDiagnostics(
                                audioRecordInitState = app.captureManager.initStateLabel(),
                                audioRecordRecordingState = app.captureManager.recordingStateLabel(),
                                sampleRate = actualSr,
                                channelCount = actualCh,
                                pcmFormat = "PCM_16BIT",
                                bufferSizeBytes = app.captureManager.configuredBufferBytes,
                                signalState = CaptureSignalState.NO_DATA
                            )
                        )
                    }
                    app.notificationManager.update(previewSnap)

                    if (settings.floatingControlsEnabled) {
                        mainHandler.post {
                            if (isServiceDestroyed) return@post
                            floatingControls?.restoreBubblePosition(settings.bubblePosX, settings.bubblePosY)
                            floatingControls?.restoreWaveformPosition(settings.waveformPosX, settings.waveformPosY)
                            val shown = floatingControls?.show(_snapshot.value) == true
                            _snapshot.update { it.copy(isOverlayVisible = shown) }
                        }
                    } else if (settings.floatingWaveformVisible) {
                        mainHandler.post {
                            if (isServiceDestroyed) return@post
                            floatingControls?.restoreWaveformPosition(settings.waveformPosX, settings.waveformPosY)
                            floatingControls?.syncFloatingWaveform(_snapshot.value)
                        }
                    }

                    startCaptureLoop(pcmAnalyzer, actualCh)
                    app.logManager.log(
                        LogSeverity.INFO,
                        "Capture",
                        "Live audio capture preview ACTIVE (${actualSr}Hz/${actualCh}ch)"
                    )

                    if (startRecordingImmediately) {
                        beginEncoderLocked(preset)
                    }
                } catch (e: Exception) {
                    recordCaptureError("Service", "Start capture session failed", e)
                    cleanupAllResources(abortEncoder = true)
                    _snapshot.update {
                        it.copy(
                            state = RecordingState.IDLE,
                            durationMs = 0L,
                            isCaptureActive = false,
                            amplitude = 0f,
                            waveformBars = List(RecordingSnapshot.WAVEFORM_BAR_COUNT) { 0f },
                            spectrumBars = List(RecordingSnapshot.SPECTRUM_BAR_COUNT) { 0f },
                            lastError = e.message ?: "Failed to initialize internal audio capture.",
                            diagnostics = it.diagnostics.copy(
                                audioRecordInitState = app.captureManager.initStateLabel(),
                                audioRecordRecordingState = app.captureManager.recordingStateLabel(),
                                signalState = CaptureSignalState.CAPTURE_ERROR,
                                lastError = lastErrorMessage,
                                lastErrorTimestampMs = lastErrorTsMs
                            )
                        )
                    }
                    stopForegroundSafely()
                    mainHandler.post { floatingControls?.update(_snapshot.value) }
                    stopSelfIfCompletelyIdle()
                }
            }
        }
    }

    private fun startMicrophoneCaptureSession(
        preset: AudioQualityPreset,
        startRecordingImmediately: Boolean
    ) {
        serviceScope.launch {
            transitionMutex.withLock {
                if (hasLiveCaptureSession && activeSourceMode == AudioSourceMode.MICROPHONE) {
                    if (startRecordingImmediately && _snapshot.value.state == RecordingState.IDLE) {
                        beginEncoderLocked(preset)
                    }
                    return@withLock
                }
                if (hasLiveCaptureSession && activeSourceMode != AudioSourceMode.MICROPHONE) {
                    if (_snapshot.value.state != RecordingState.IDLE) {
                        finalizeRecordingLocked("Switching source to Microphone", keepCaptureAlive = false)
                    } else {
                        tearDownCaptureSessionLocked("Switching source to Microphone")
                    }
                }

                activePreset = preset
                activeSourceMode = AudioSourceMode.MICROPHONE
                captureStopRequested.set(false)
                idleTimeoutTriggered.set(false)
                isRecordingPaused.set(false)
                isRecordingFeedingEncoder.set(false)
                silentFrameStreak = 0
                totalPcmSamples.set(0L)
                totalCapturedBytes.set(0L)
                zeroFilledBuffers.set(0L)
                nonSilentBuffers.set(0L)
                droppedEncoderChunks.set(0L)
                latestEncInputBytes = 0L
                latestEncOutputBytes = 0L
                lastDataReceivedMs = System.currentTimeMillis()
                lastActivityMs = System.currentTimeMillis()
                lastAudioSignalMs = 0L
                lastErrorMessage = null
                lastErrorTsMs = null

                val settings = app.settingsRepository.getCurrent()
                waveformIntervalMs = settings.animationPreset.waveformIntervalMs
                lowPerfVisualizer = settings.lowPerformanceVisualizer

                try {
                    app.captureManager.initializeMicrophone(preset)
                    app.captureManager.start()

                    val vis = settings.visualization
                    activeVisualization = vis
                    val actualSr = app.captureManager.actualSampleRate
                    val actualCh = app.captureManager.actualChannelCount
                    val pcmAnalyzer = AudioSignalAnalyzer(
                        sampleRate = actualSr,
                        channels = actualCh,
                        barCount = vis.spectrumBarCount,
                        fftSize = vis.fftSize,
                        waveformBarCount = RecordingSnapshot.WAVEFORM_BAR_COUNT,
                        minFreqHz = vis.freqMinHz,
                        maxFreqHz = vis.freqMaxHz,
                        smoothing = vis.spectrumSmoothing,
                        scrollDirection = vis.scrollDirection,
                        windowDurationMs = vis.waveformWindowMs,
                        vnBarCount = vis.vnBarCount,
                        vnSensitivity = vis.vnSensitivity,
                        vnScrollSpeed = vis.vnScrollSpeed,
                        vnSilenceThreshold = vis.vnSilenceThreshold,
                        vnSmoothing = vis.vnSmoothing,
                        fullColorEnabled = vis.fullColorMode,
                        fullColorSmoothing = vis.fullColorSmoothing
                    )
                    analyzer = pcmAnalyzer

                    val previewSnap = _snapshot.updateAndGetCompat { prev ->
                        prev.copy(
                            state = RecordingState.IDLE,
                            durationMs = 0L,
                            activePreset = preset,
                            audioSourceMode = AudioSourceMode.MICROPHONE,
                            activeFormatLabel = "${preset.codecLabel} · Mic",
                            isCaptureActive = true,
                            captureSessionState = CaptureSessionState.WAITING_SIGNAL,
                            idleRemainingSec = (CaptureSessionState.DEFAULT_IDLE_TIMEOUT_MS / 1000L).toInt(),
                            isFloatingWaveformVisible = settings.floatingWaveformVisible,
                            animationPreset = settings.animationPreset,
                            visualization = vis,
                            lastError = null,
                            diagnostics = CaptureDiagnostics(
                                audioRecordInitState = app.captureManager.initStateLabel(),
                                audioRecordRecordingState = app.captureManager.recordingStateLabel(),
                                sampleRate = actualSr,
                                channelCount = actualCh,
                                pcmFormat = "PCM_16BIT",
                                bufferSizeBytes = app.captureManager.configuredBufferBytes,
                                signalState = CaptureSignalState.NO_DATA
                            )
                        )
                    }
                    app.notificationManager.update(previewSnap)
                    startCaptureLoop(pcmAnalyzer, actualCh)
                    app.logManager.log(LogSeverity.INFO, "Capture", "Microphone-only capture ACTIVE (${actualSr}Hz/${actualCh}ch)")
                    if (startRecordingImmediately) {
                        beginEncoderLocked(preset)
                    }
                } catch (e: Exception) {
                    recordCaptureError("Service", "Start microphone capture failed", e)
                    cleanupAllResources(abortEncoder = true)
                    _snapshot.update {
                        it.copy(
                            state = RecordingState.IDLE,
                            durationMs = 0L,
                            isCaptureActive = false,
                            audioSourceMode = AudioSourceMode.MICROPHONE,
                            lastError = e.message ?: "Failed to initialize microphone capture.",
                            diagnostics = it.diagnostics.copy(
                                signalState = CaptureSignalState.CAPTURE_ERROR,
                                lastError = lastErrorMessage,
                                lastErrorTimestampMs = lastErrorTsMs
                            )
                        )
                    }
                    stopForegroundSafely()
                    mainHandler.post { floatingControls?.update(_snapshot.value) }
                    stopSelfIfCompletelyIdle()
                }
            }
        }
    }

    private fun startEncoderOnActiveCapture(presetOverride: AudioQualityPreset?) {
        serviceScope.launch {
            transitionMutex.withLock {
                if (!hasLiveCaptureSession) {
                    app.logManager.log(LogSeverity.WARN, "Service", "Cannot start recording without active capture session")
                    return@withLock
                }
                beginEncoderLocked(presetOverride)
            }
        }
    }

    private suspend fun beginEncoderLocked(presetOverride: AudioQualityPreset?) {
        if (!RecordingState.canTransition(_snapshot.value.state, RecordingState.STARTING)) {
            app.logManager.log(
                LogSeverity.WARN,
                "Service",
                "Duplicate start ignored; active state=${_snapshot.value.state}"
            )
            return
        }

        if (!app.fileManager.hasEnoughStorageForRecording()) {
            val storageMsg = "Insufficient storage space (need at least 50 MB free)."
            app.logManager.log(LogSeverity.WARN, "Storage", storageMsg)
            _snapshot.update { it.copy(lastError = storageMsg) }
            return
        }

        val settings = app.settingsRepository.getCurrent()
        val chosenPreset = presetOverride ?: settings.audioQualityPreset
        activePreset = chosenPreset
        accumulatedDurationMs = 0L
        recordingPcmSamples.set(0L)
        recordingNonSilentBuffers.set(0L)
        droppedEncoderChunks.set(0L)
        latestEncInputBytes = 0L
        latestEncOutputBytes = 0L
        silentFrameStreak = 0
        lastActivityMs = System.currentTimeMillis()
        isRecordingPaused.set(false)
        encoderQueue.clear()

        val startingSnap = _snapshot.updateAndGetCompat { prev ->
            prev.copy(
                state = RecordingState.STARTING,
                durationMs = 0L,
                activePreset = chosenPreset,
                activeFormatLabel = "${chosenPreset.codecLabel} · ${chosenPreset.compressionTag}",
                lastError = null,
                lastSavedRecordingName = null
            )
        }
        app.notificationManager.update(startingSnap)

        try {
            val outTmp = app.fileManager.createTempFile(chosenPreset)
            val streamEncoder = app.encoderManager.createEncoder(chosenPreset, outTmp)
            streamEncoder.open()

            synchronized(encoderLock) {
                tempFile = outTmp
                activeEncoder = streamEncoder
            }
            isRecordingFeedingEncoder.set(true)
            segmentStartMs = System.currentTimeMillis()

            val recSnap = _snapshot.updateAndGetCompat { prev ->
                prev.copy(
                    state = RecordingState.RECORDING,
                    activePreset = chosenPreset,
                    activeFormatLabel = "${chosenPreset.codecLabel} · ${chosenPreset.compressionTag}",
                    activeEncoderBackend = streamEncoder.backendName,
                    currentFileName = outTmp.name,
                    isCaptureActive = true,
                    diagnostics = prev.diagnostics.copy(
                        encoderInputBytes = 0L,
                        encoderOutputBytes = 0L,
                        droppedEncoderChunks = 0L
                    )
                )
            }
            app.notificationManager.update(recSnap)
            mainHandler.post { floatingControls?.update(recSnap) }
            startTimerLoop()

            app.logManager.log(
                LogSeverity.INFO,
                "Service",
                "Recording LIVE reusing active capture (${chosenPreset.codecLabel}, ${streamEncoder.backendName})"
            )
        } catch (e: Exception) {
            recordCaptureError("Service", "Failed opening encoder on active capture", e)
            synchronized(encoderLock) {
                runCatching { activeEncoder?.abort() }
                activeEncoder = null
                runCatching { tempFile?.delete() }
                tempFile = null
            }
            isRecordingFeedingEncoder.set(false)
            val failSnap = _snapshot.updateAndGetCompat { prev ->
                prev.copy(
                    state = RecordingState.IDLE,
                    durationMs = 0L,
                    lastError = e.message ?: "Failed to start encoder."
                )
            }
            app.notificationManager.update(failSnap)
            mainHandler.post { floatingControls?.update(failSnap) }
        }
    }

    private fun startCaptureLoop(
        pcmAnalyzer: AudioSignalAnalyzer,
        channels: Int
    ) {
        stopPipelineWorkers()
        val frameChunkSamples = 1024 * channels.coerceAtLeast(1)
        encoderQueue.clear()
        chunkPool.clear()
        val visChannel = Channel<PcmChunk>(capacity = Channel.CONFLATED)
        analyzerChannel = visChannel
        lastDataReceivedMs = System.currentTimeMillis()

        // --- STAGE 2: Dedicated Encoder Worker Thread (THREAD_PRIORITY_AUDIO) ---
        val encWorker = Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
            try {
                while (!captureStopRequested.get() || encoderQueue.isNotEmpty()) {
                    val chunk = encoderQueue.poll(60L, TimeUnit.MILLISECONDS) ?: continue
                    if (chunk.count == -2) {
                        encoderFlushLatch?.countDown()
                        continue
                    }
                    try {
                        if (chunk.count > 0) {
                            synchronized(encoderLock) {
                                val enc = activeEncoder
                                if (enc != null) {
                                    enc.writePcm(chunk.samples, chunk.count)
                                    recordingPcmSamples.addAndGet(chunk.count.toLong())
                                    latestEncInputBytes = enc.inputBytes
                                    latestEncOutputBytes = enc.outputBytes
                                }
                            }
                        }
                    } catch (e: Exception) {
                        recordCaptureError("Encoder", "Background encoder write failed", e)
                    } finally {
                        chunkPool.offer(chunk)
                    }
                }
            } catch (_: InterruptedException) {
                // Clean exit when stopping
            }
        }, "AudioRec-Encoder").apply { isDaemon = true }
        encoderThread = encWorker
        encWorker.start()

        // --- STAGE 3: Analyzer & UI Emitter Coroutine (Dispatchers.Default) ---
        var lastUiEmitMs = 0L
        var loggedFirstPcm = false
        var loggedFirstAudio = false

        analyzerJob = serviceScope.launch(Dispatchers.Default) {
            for (chunk in visChannel) {
                if (captureStopRequested.get()) break
                val now = System.currentTimeMillis()
                val analysis = pcmAnalyzer.analyze(
                    interleavedSamples = chunk.samples,
                    sampleCount = chunk.count,
                    interpolate = !lowPerfVisualizer
                )

                if (analysis.isZeroFilled) {
                    zeroFilledBuffers.incrementAndGet()
                }
                if (!analysis.isSilent) {
                    nonSilentBuffers.incrementAndGet()
                    lastAudioSignalMs = now
                    lastActivityMs = now
                    if (isRecordingFeedingEncoder.get() && !isRecordingPaused.get()) {
                        recordingNonSilentBuffers.incrementAndGet()
                    }
                    silentFrameStreak = 0
                    if (!loggedFirstAudio) {
                        loggedFirstAudio = true
                        app.logManager.log(
                            LogSeverity.INFO,
                            "Capture",
                            "Non-silent internal audio DETECTED (rms=${"%.4f".format(analysis.rms)}, " +
                                "peak=${"%.4f".format(analysis.peak)})"
                        )
                    }
                } else {
                    silentFrameStreak++
                }

                if (!loggedFirstPcm) {
                    loggedFirstPcm = true
                    app.logManager.log(
                        LogSeverity.INFO,
                        "Capture",
                        "First PCM buffer received: samples=${analysis.sampleCount}, " +
                            "bytes=${analysis.byteCount}, zeroFilled=${analysis.isZeroFilled}, state=${analysis.signalState.label}"
                    )
                }

                val interval = if (lowPerfVisualizer) maxOf(waveformIntervalMs, 100L) else waveformIntervalMs
                if (now - lastUiEmitMs >= interval) {
                    lastUiEmitMs = now
                    val waveBars = if (lowPerfVisualizer) {
                        List(RecordingSnapshot.WAVEFORM_BAR_COUNT) { 0f }
                    } else {
                        analysis.waveformBars.toList()
                    }
                    val leftBars = if (lowPerfVisualizer) {
                        List(RecordingSnapshot.WAVEFORM_BAR_COUNT) { 0f }
                    } else {
                        analysis.waveformLeftBars.toList()
                    }
                    val rightBars = if (lowPerfVisualizer) {
                        List(RecordingSnapshot.WAVEFORM_BAR_COUNT) { 0f }
                    } else {
                        analysis.waveformRightBars.toList()
                    }
                    val bars = if (lowPerfVisualizer) {
                        List(activeVisualization.spectrumBarCount) { 0f }
                    } else {
                        analysis.spectrumBars.toList()
                    }
                    val idleElapsedMs = (now - lastActivityMs).coerceAtLeast(0L)
                    val hasRecentSignal = lastAudioSignalMs > 0L && (now - lastAudioSignalMs) < RECENT_SIGNAL_WINDOW_MS
                    val sessionState = CaptureSessionState.evaluate(
                        isCaptureActive = true,
                        recordingState = _snapshot.value.state,
                        hasRecentAudioSignal = hasRecentSignal,
                        idleElapsedMs = idleElapsedMs
                    )
                    val remainingSec = if (_snapshot.value.state == RecordingState.IDLE) {
                        CaptureSessionState.remainingIdleSeconds(idleElapsedMs)
                    } else {
                        null
                    }
                    val roundList = if (lowPerfVisualizer) {
                        List(activeVisualization.vnBarCount) { 0f }
                    } else {
                        analysis.roundBars.toList()
                    }
                    val roundLeftList = if (lowPerfVisualizer) {
                        List(activeVisualization.vnBarCount) { 0f }
                    } else {
                        analysis.roundLeftBars.toList()
                    }
                    val roundRightList = if (lowPerfVisualizer) {
                        List(activeVisualization.vnBarCount) { 0f }
                    } else {
                        analysis.roundRightBars.toList()
                    }
                    val roundHueList = if (lowPerfVisualizer) {
                        List(activeVisualization.vnBarCount) { AudioSignalAnalyzer.NEUTRAL_HUE }
                    } else {
                        analysis.roundBarHues.toList()
                    }
                    val roundLeftHueList = if (lowPerfVisualizer) {
                        List(activeVisualization.vnBarCount) { AudioSignalAnalyzer.NEUTRAL_HUE }
                    } else {
                        analysis.roundLeftHues.toList()
                    }
                    val roundRightHueList = if (lowPerfVisualizer) {
                        List(activeVisualization.vnBarCount) { AudioSignalAnalyzer.NEUTRAL_HUE }
                    } else {
                        analysis.roundRightHues.toList()
                    }
                    val zeroBandList = if (lowPerfVisualizer) List(activeVisualization.vnBarCount) { 0f } else null
                    val bandLow = zeroBandList ?: analysis.roundBandLow.toList()
                    val bandMid = zeroBandList ?: analysis.roundBandMid.toList()
                    val bandHigh = zeroBandList ?: analysis.roundBandHigh.toList()
                    val leftBandLow = zeroBandList ?: analysis.roundLeftBandLow.toList()
                    val leftBandMid = zeroBandList ?: analysis.roundLeftBandMid.toList()
                    val leftBandHigh = zeroBandList ?: analysis.roundLeftBandHigh.toList()
                    val rightBandLow = zeroBandList ?: analysis.roundRightBandLow.toList()
                    val rightBandMid = zeroBandList ?: analysis.roundRightBandMid.toList()
                    val rightBandHigh = zeroBandList ?: analysis.roundRightBandHigh.toList()
                    _snapshot.update { prev ->
                        prev.copy(
                            amplitude = analysis.rms,
                            waveformBars = waveBars,
                            roundWaveformBars = roundList,
                            roundLeftBars = roundLeftList,
                            roundRightBars = roundRightList,
                            roundWaveformHues = roundHueList,
                            roundLeftHues = roundLeftHueList,
                            roundRightHues = roundRightHueList,
                            roundBandLow = bandLow,
                            roundBandMid = bandMid,
                            roundBandHigh = bandHigh,
                            roundLeftBandLow = leftBandLow,
                            roundLeftBandMid = leftBandMid,
                            roundLeftBandHigh = leftBandHigh,
                            roundRightBandLow = rightBandLow,
                            roundRightBandMid = rightBandMid,
                            roundRightBandHigh = rightBandHigh,
                            waveformLeftBars = leftBars,
                            waveformRightBars = rightBars,
                            spectrumBars = bars,
                            visualization = activeVisualization,
                            audioSourceMode = activeSourceMode,
                            isCaptureActive = true,
                            captureSessionState = sessionState,
                            idleRemainingSec = remainingSec,
                            isSilentWarning = silentFrameStreak > 80,
                            diagnostics = prev.diagnostics.copy(
                                audioRecordInitState = app.captureManager.initStateLabel(),
                                audioRecordRecordingState = app.captureManager.recordingStateLabel(),
                                pcmSamplesReceived = totalPcmSamples.get(),
                                totalCapturedBytes = totalCapturedBytes.get(),
                                currentRms = analysis.rms,
                                currentPeak = analysis.peak,
                                currentRmsDb = analysis.rmsDb,
                                zeroFilledBuffers = zeroFilledBuffers.get(),
                                nonSilentBuffers = nonSilentBuffers.get(),
                                encoderInputBytes = latestEncInputBytes,
                                encoderOutputBytes = latestEncOutputBytes,
                                droppedEncoderChunks = droppedEncoderChunks.get(),
                                dominantFrequencyHz = analysis.dominantFrequencyHz,
                                signalState = analysis.signalState
                            )
                        )
                    }
                    mainHandler.post {
                        if (isServiceDestroyed) return@post
                        val liveSnap = _snapshot.value
                        if (floatingControls?.isWaveformWindowShowing == true ||
                            liveSnap.isFloatingWaveformVisible
                        ) {
                            floatingControls?.syncFloatingWaveform(liveSnap)
                        }
                    }
                }
            }
        }

        // --- Watchdog for NO_DATA UI notification & 5-min idle auto-stop ---
        watchdogJob = serviceScope.launch(Dispatchers.Default) {
            var loggedNoDataWarning = false
            while (isActive && !captureStopRequested.get()) {
                delay(500L)
                val now = System.currentTimeMillis()
                val silentMs = now - lastDataReceivedMs
                if (silentMs >= NO_DATA_TIMEOUT_MS) {
                    if (!loggedNoDataWarning) {
                        loggedNoDataWarning = true
                        app.logManager.log(
                            LogSeverity.WARN,
                            "Capture",
                            "NO_DATA: AudioRecord returned 0 samples for ${silentMs}ms " +
                                "(init=${app.captureManager.initStateLabel()}, rec=${app.captureManager.recordingStateLabel()})"
                        )
                    }
                    pcmAnalyzer.reset()
                    val clearedSnap = _snapshot.updateAndGetCompat { prev ->
                        prev.copy(
                            amplitude = 0f,
                            waveformBars = List(RecordingSnapshot.WAVEFORM_BAR_COUNT) { 0f },
                            waveformLeftBars = List(RecordingSnapshot.WAVEFORM_BAR_COUNT) { 0f },
                            waveformRightBars = List(RecordingSnapshot.WAVEFORM_BAR_COUNT) { 0f },
                            spectrumBars = List(activeVisualization.spectrumBarCount) { 0f },
                            diagnostics = prev.diagnostics.copy(
                                audioRecordInitState = app.captureManager.initStateLabel(),
                                audioRecordRecordingState = app.captureManager.recordingStateLabel(),
                                currentRms = 0f,
                                currentPeak = 0f,
                                currentRmsDb = AudioSignalAnalyzer.MIN_DB,
                                dominantFrequencyHz = 0f,
                                signalState = CaptureSignalState.NO_DATA
                            )
                        )
                    }
                    mainHandler.post { floatingControls?.update(clearedSnap) }
                } else {
                    loggedNoDataWarning = false
                }

                if (_snapshot.value.state == RecordingState.IDLE && !idleTimeoutTriggered.get()) {
                    val idleElapsedMs = (now - lastActivityMs).coerceAtLeast(0L)
                    val sessionState = CaptureSessionState.evaluate(
                        isCaptureActive = true,
                        recordingState = RecordingState.IDLE,
                        hasRecentAudioSignal = lastAudioSignalMs > 0L && (now - lastAudioSignalMs) < RECENT_SIGNAL_WINDOW_MS,
                        idleElapsedMs = idleElapsedMs
                    )
                    if (sessionState == CaptureSessionState.IDLE_TIMEOUT && idleTimeoutTriggered.compareAndSet(false, true)) {
                        _snapshot.update { it.copy(captureSessionState = CaptureSessionState.IDLE_TIMEOUT, idleRemainingSec = 0) }
                        app.logManager.log(LogSeverity.INFO, "Service", "Idle timeout reached (5 min); stopping foreground service & MediaProjection")
                        stopCaptureAndRecording("Idle timeout (5 min)")
                        break
                    }
                }
            }
        }

        // --- STAGE 1: Dedicated Urgent-Audio Capture Reader Thread (READ_BLOCKING) ---
        val capThread = Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
            val readBuffer = ShortArray(frameChunkSamples)
            try {
                while (!captureStopRequested.get()) {
                    val read = app.captureManager.readBlocking(readBuffer)
                    if (captureStopRequested.get()) break
                    when {
                        read > 0 -> {
                            lastDataReceivedMs = System.currentTimeMillis()
                            totalPcmSamples.addAndGet(read.toLong())
                            totalCapturedBytes.addAndGet(read.toLong() * 2L)

                            // Enqueue copy to dedicated encoder thread without EVER blocking AudioRecord reader
                            if (isRecordingFeedingEncoder.get() && !isRecordingPaused.get()) {
                                val pooled = chunkPool.poll() ?: PcmChunk(ShortArray(maxOf(frameChunkSamples, read)), 0)
                                val target = if (pooled.samples.size >= read) pooled else PcmChunk(ShortArray(read), 0)
                                System.arraycopy(readBuffer, 0, target.samples, 0, read)
                                target.count = read
                                if (!encoderQueue.offer(target)) {
                                    droppedEncoderChunks.incrementAndGet()
                                    chunkPool.offer(target)
                                }
                            }

                            // Send conflated copy for analyzer/visualizer (drops stale frames automatically)
                            val visCopy = readBuffer.copyOf(read)
                            visChannel.trySend(PcmChunk(visCopy, read))
                        }
                        read == 0 -> {
                            // Keep reading cleanly if driver returns 0 momentarily
                        }
                        else -> {
                            if (!captureStopRequested.get()) {
                                val err = "AudioRecord.read() error code=$read"
                                recordCaptureError("Capture", err, null)
                                stopCaptureAndRecording("Capture stream interrupted (code=$read)")
                            }
                            break
                        }
                    }
                }
            } catch (e: Exception) {
                if (!captureStopRequested.get()) {
                    recordCaptureError("Capture", "Capture loop exception", e)
                    stopCaptureAndRecording("Unexpected capture error: ${e.message}")
                }
            } finally {
                visChannel.close()
            }
        }, "AudioRec-Capture").apply { isDaemon = true }
        captureThread = capThread
        capThread.start()
    }

    private fun stopPipelineWorkers() {
        watchdogJob?.cancel()
        watchdogJob = null
        analyzerJob?.cancel()
        analyzerJob = null
        analyzerChannel?.close()
        analyzerChannel = null
        val cap = captureThread
        captureThread = null
        cap?.interrupt()
        runCatching { cap?.join(400L) }
        val enc = encoderThread
        encoderThread = null
        enc?.interrupt()
        runCatching { enc?.join(400L) }
    }

    private fun startTimerLoop() {
        timerJob?.cancel()
        timerJob = serviceScope.launch {
            while (isActive && _snapshot.value.state == RecordingState.RECORDING) {
                val elapsed = accumulatedDurationMs + (System.currentTimeMillis() - segmentStartMs)
                val updated = _snapshot.updateAndGetCompat { it.copy(durationMs = elapsed) }
                app.notificationManager.update(updated)
                mainHandler.post { floatingControls?.update(updated) }
                delay(500L)
            }
        }
    }

    private fun pauseRecording() {
        serviceScope.launch {
            transitionMutex.withLock {
                if (!RecordingState.canTransition(_snapshot.value.state, RecordingState.PAUSED)) return@withLock
                // Keep AudioRecord + live waveform running; only stop feeding PCM into the encoder!
                isRecordingPaused.set(true)
                accumulatedDurationMs += (System.currentTimeMillis() - segmentStartMs).coerceAtLeast(0L)
                timerJob?.cancel()
                timerJob = null
                val paused = _snapshot.updateAndGetCompat { prev ->
                    prev.copy(
                        state = RecordingState.PAUSED,
                        durationMs = accumulatedDurationMs
                    )
                }
                app.notificationManager.update(paused)
                mainHandler.post { floatingControls?.update(paused) }
                app.logManager.log(
                    LogSeverity.INFO,
                    "Service",
                    "Recording paused at ${accumulatedDurationMs}ms (live capture preview kept active)"
                )
            }
        }
    }

    private fun resumeRecording() {
        serviceScope.launch {
            transitionMutex.withLock {
                if (!RecordingState.canTransition(_snapshot.value.state, RecordingState.RECORDING)) return@withLock
                if (!hasLiveCaptureSession) {
                    recordCaptureError("Service", "Capture session ended; cannot resume", null)
                    stopRecordingOnly("Capture session lost")
                    return@withLock
                }
                segmentStartMs = System.currentTimeMillis()
                isRecordingPaused.set(false)
                silentFrameStreak = 0
                val resumed = _snapshot.updateAndGetCompat { prev ->
                    prev.copy(state = RecordingState.RECORDING)
                }
                app.notificationManager.update(resumed)
                mainHandler.post { floatingControls?.update(resumed) }
                startTimerLoop()
                app.logManager.log(LogSeverity.INFO, "Service", "Recording resumed on active capture")
            }
        }
    }

    /** Stops and finalizes the current file recording while KEEPING live capture preview active. */
    private fun stopRecordingOnly(reason: String) {
        serviceScope.launch {
            transitionMutex.withLock {
                finalizeRecordingLocked(reason = reason, keepCaptureAlive = hasLiveCaptureSession)
            }
        }
    }

    /** Stops any active recording AND shuts down MediaProjection / AudioRecord cleanly. */
    private fun stopCaptureAndRecording(reason: String) {
        serviceScope.launch {
            transitionMutex.withLock {
                if (_snapshot.value.state != RecordingState.IDLE) {
                    finalizeRecordingLocked(reason = reason, keepCaptureAlive = false)
                } else {
                    tearDownCaptureSessionLocked(reason)
                }
            }
        }
    }

    private suspend fun finalizeRecordingLocked(reason: String, keepCaptureAlive: Boolean) {
        val current = _snapshot.value.state
        if (!RecordingState.canTransition(current, RecordingState.STOPPING)) return

        val finalDurationMs = if (current == RecordingState.RECORDING) {
            accumulatedDurationMs + (System.currentTimeMillis() - segmentStartMs).coerceAtLeast(0L)
        } else {
            accumulatedDurationMs
        }

        // Detach encoder immediately under lock without interrupting the live PCM reader thread
        isRecordingFeedingEncoder.set(false)
        isRecordingPaused.set(false)
        timerJob?.cancel()
        timerJob = null

        val stopping = _snapshot.updateAndGetCompat { prev ->
            prev.copy(state = RecordingState.STOPPING, durationMs = finalDurationMs)
        }
        app.notificationManager.update(stopping)
        mainHandler.post { floatingControls?.update(stopping) }

        // Wait deterministically for encoderThread to drain all queued chunks BEFORE detaching
        val latch = java.util.concurrent.CountDownLatch(1)
        encoderFlushLatch = latch
        val markerQueued = encoderQueue.offer(PcmChunk(ShortArray(0), -2))
        var flushedInOrder = false
        if (markerQueued && encoderThread?.isAlive == true) {
            withContext(Dispatchers.IO) {
                flushedInOrder = runCatching { latch.await(1500L, TimeUnit.MILLISECONDS) }.getOrDefault(false)
            }
        }
        encoderFlushLatch = null

        val detachedEncoder: AudioStreamEncoder?
        val detachedTemp: File?
        synchronized(encoderLock) {
            detachedEncoder = activeEncoder
            detachedTemp = tempFile
            activeEncoder = null
            tempFile = null
        }

        // Only drain leftover chunks if the worker thread was absent or timed out (prevents out-of-order writes)
        if (detachedEncoder != null && !flushedInOrder) {
            withContext(Dispatchers.IO) {
                while (true) {
                    val pending = encoderQueue.poll() ?: break
                    if (pending.count == -2) continue
                    if (pending.count > 0) {
                        runCatching {
                            detachedEncoder.writePcm(pending.samples, pending.count)
                            recordingPcmSamples.addAndGet(pending.count.toLong())
                        }
                    }
                    chunkPool.offer(pending)
                }
            }
        }
        val recSamples = recordingPcmSamples.get()

        app.logManager.log(
            LogSeverity.INFO,
            "Service",
            "Finalizing recording ($reason) | duration=${finalDurationMs}ms | recPcmSamples=$recSamples | dropped=${droppedEncoderChunks.get()} | keepCapture=$keepCaptureAlive"
        )

        var savedName: String? = null
        var errorMessage: String? = null
        var finalEncIn = 0L
        var finalEncOut = 0L

        try {
            if (detachedEncoder != null && detachedTemp != null) {
                val stats = withContext(Dispatchers.IO) { detachedEncoder.finalize() }
                finalEncIn = stats.inputBytes
                finalEncOut = stats.outputBytes

                if (recSamples <= 0L) {
                    runCatching { detachedTemp.delete() }
                    throw IllegalStateException(
                        "NO DATA: Zero PCM samples were captured during this recording. Ensure audio is playing in a capture-permitted app."
                    )
                }
                if (stats.outputBytes <= 0L || stats.fileSizeBytes <= 0L) {
                    runCatching { detachedTemp.delete() }
                    throw IllegalStateException(
                        "Encoder produced 0 output bytes from ${stats.inputBytes} input PCM bytes."
                    )
                }

                val verify = AudioEncoderManager.verifyFileFormat(detachedTemp, activePreset.extension)
                if (!verify.isValid) {
                    runCatching { detachedTemp.delete() }
                    throw IllegalStateException("Encoded output failed format check: ${verify.details}")
                }

                val saved = app.fileManager.publishRecording(detachedTemp, activePreset, finalDurationMs)
                val entity = RecordingEntity(
                    fileName = saved.fileName,
                    uriString = saved.uriString,
                    format = activePreset.codecLabel,
                    mimeType = activePreset.mimeType,
                    isLossless = activePreset.isLossless,
                    durationMs = finalDurationMs,
                    sampleRate = activePreset.sampleRate,
                    channels = activePreset.channels,
                    bitrateKbps = activePreset.bitrateKbps,
                    fileSizeBytes = saved.fileSizeBytes,
                    createdAtMs = System.currentTimeMillis(),
                    encoderBackend = stats.backendName
                )
                app.recordingRepository.insertUnique(entity)
                savedName = saved.fileName
                app.logManager.log(
                    LogSeverity.INFO,
                    "Storage",
                    "Committed ${saved.fileName} (${verify.detectedFormat}, encIn=${finalEncIn}B, encOut=${finalEncOut}B)"
                )
            }
        } catch (e: Exception) {
            errorMessage = e.message ?: "Failed to finalize recording."
            recordCaptureError("Service", "Finalize failed", e)
            runCatching { detachedTemp?.delete() }
        }

        if (keepCaptureAlive && hasLiveCaptureSession) {
            lastActivityMs = System.currentTimeMillis()
            val readySnap = _snapshot.updateAndGetCompat { prev ->
                prev.copy(
                    state = RecordingState.IDLE,
                    durationMs = 0L,
                    activePreset = activePreset,
                    activeFormatLabel = "${activePreset.codecLabel} · ${activePreset.compressionTag}",
                    currentFileName = null,
                    isCaptureActive = true,
                    captureSessionState = CaptureSessionState.WAITING_SIGNAL,
                    idleRemainingSec = (CaptureSessionState.DEFAULT_IDLE_TIMEOUT_MS / 1000L).toInt(),
                    lastError = errorMessage,
                    lastSavedRecordingName = savedName,
                    diagnostics = prev.diagnostics.copy(
                        encoderInputBytes = finalEncIn,
                        encoderOutputBytes = finalEncOut,
                        droppedEncoderChunks = droppedEncoderChunks.get()
                    )
                )
            }
            app.notificationManager.update(readySnap)
            mainHandler.post { floatingControls?.update(readySnap) }
        } else {
            tearDownCaptureSessionLocked(
                reason = reason,
                lastSavedName = savedName,
                overrideError = errorMessage,
                finalEncIn = finalEncIn,
                finalEncOut = finalEncOut
            )
        }
    }

    private suspend fun tearDownCaptureSessionLocked(
        reason: String,
        lastSavedName: String? = null,
        overrideError: String? = null,
        finalEncIn: Long = 0L,
        finalEncOut: Long = 0L
    ) {
        captureStopRequested.set(true)
        isRecordingFeedingEncoder.set(false)
        isRecordingPaused.set(false)
        timerJob?.cancel()
        timerJob = null
        app.captureManager.release()
        stopPipelineWorkers()
        analyzer?.reset()
        analyzer = null
        releaseProjection()

        val pcmRx = totalPcmSamples.get()
        val nonSilent = nonSilentBuffers.get()
        val finalSignalState = when {
            overrideError != null -> CaptureSignalState.CAPTURE_ERROR
            pcmRx == 0L -> CaptureSignalState.NO_DATA
            nonSilent == 0L -> CaptureSignalState.SILENCE
            else -> CaptureSignalState.AUDIO_DETECTED
        }

        val idleSnap = RecordingSnapshot(
            state = RecordingState.IDLE,
            durationMs = 0L,
            activePreset = activePreset,
            activeFormatLabel = "${activePreset.codecLabel} · ${activePreset.compressionTag}",
            waveformBars = List(RecordingSnapshot.WAVEFORM_BAR_COUNT) { 0f },
            waveformLeftBars = List(RecordingSnapshot.WAVEFORM_BAR_COUNT) { 0f },
            waveformRightBars = List(RecordingSnapshot.WAVEFORM_BAR_COUNT) { 0f },
            spectrumBars = List(activeVisualization.spectrumBarCount) { 0f },
            lastError = overrideError ?: when (reason) {
                "MediaProjection revoked" -> "Capture session ended by system."
                "Idle timeout (5 min)" -> "Session stopped automatically after 5 minutes idle."
                else -> null
            },
            lastSavedRecordingName = lastSavedName,
            isOverlayVisible = floatingControls?.isShowing == true,
            // Hide live waveform pill while session is stopped; persisted DataStore flag restores it on next capture
            isFloatingWaveformVisible = false,
            isCaptureActive = false,
            captureSessionState = if (reason == "Idle timeout (5 min)") CaptureSessionState.IDLE_TIMEOUT else CaptureSessionState.IDLE,
            idleRemainingSec = null,
            visualization = activeVisualization,
            diagnostics = CaptureDiagnostics(
                audioRecordInitState = "RELEASED",
                audioRecordRecordingState = "STOPPED",
                pcmSamplesReceived = pcmRx,
                totalCapturedBytes = totalCapturedBytes.get(),
                zeroFilledBuffers = zeroFilledBuffers.get(),
                nonSilentBuffers = nonSilent,
                sampleRate = activePreset.sampleRate,
                channelCount = activePreset.channels,
                pcmFormat = "PCM_16BIT",
                encoderInputBytes = finalEncIn,
                encoderOutputBytes = finalEncOut,
                droppedEncoderChunks = droppedEncoderChunks.get(),
                signalState = finalSignalState,
                lastError = overrideError ?: lastErrorMessage,
                lastErrorTimestampMs = lastErrorTsMs
            )
        )
        _snapshot.value = idleSnap
        mainHandler.post {
            if (isServiceDestroyed) return@post
            floatingControls?.hideWaveformWindow()
            floatingControls?.update(idleSnap)
        }
        stopForegroundSafely()
        releaseWakeLock()
        app.logManager.log(LogSeverity.INFO, "Capture", "Capture session stopped ($reason)")
        stopSelfIfCompletelyIdle()
    }

    private fun stopSelfIfCompletelyIdle() {
        val snap = _snapshot.value
        if (!snap.isCaptureActive &&
            snap.state == RecordingState.IDLE &&
            floatingControls?.isShowing != true &&
            floatingControls?.isWaveformWindowShowing != true
        ) {
            stopSelf()
        }
    }

    private fun recordCaptureError(component: String, message: String, error: Throwable?) {
        lastErrorMessage = if (error != null) "$message: ${error.message}" else message
        lastErrorTsMs = System.currentTimeMillis()
        if (error != null) {
            app.logManager.logException(component, message, error)
        } else {
            app.logManager.log(LogSeverity.ERROR, component, message)
        }
    }

    private fun promoteToForeground(
        snapshot: RecordingSnapshot,
        sourceMode: AudioSourceMode = AudioSourceMode.INTERNAL
    ) {
        val notification = app.notificationManager.buildNotification(snapshot)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val fgsType = if (sourceMode == AudioSourceMode.MICROPHONE && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            } else {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            }
            startForeground(
                RecordingNotificationManager.NOTIFICATION_ID,
                notification,
                fgsType
            )
        } else {
            startForeground(RecordingNotificationManager.NOTIFICATION_ID, notification)
        }
    }

    private fun stopForegroundSafely() {
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                stopForeground(STOP_FOREGROUND_REMOVE)
            } else {
                @Suppress("DEPRECATION")
                stopForeground(true)
            }
        }
        app.notificationManager.cancel()
    }

    private fun releaseProjection() {
        val proj = mediaProjection
        val cb = projectionCallback
        mediaProjection = null
        projectionCallback = null
        if (proj != null) {
            if (cb != null) runCatching { proj.unregisterCallback(cb) }
            runCatching { proj.stop() }
        }
    }

    private fun cleanupAllResources(abortEncoder: Boolean) {
        captureStopRequested.set(true)
        isRecordingFeedingEncoder.set(false)
        timerJob?.cancel()
        timerJob = null
        app.captureManager.release()
        stopPipelineWorkers()
        encoderQueue.clear()
        chunkPool.clear()
        analyzer?.reset()
        analyzer = null
        synchronized(encoderLock) {
            if (abortEncoder) runCatching { activeEncoder?.abort() }
            activeEncoder = null
            tempFile = null
        }
        releaseProjection()
        releaseWakeLock()
    }

    private fun acquireWakeLock() {
        runCatching {
            val wl = wakeLock ?: (getSystemService(POWER_SERVICE) as? PowerManager)
                ?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "PulseCap:AudioCapture")
                ?.apply { setReferenceCounted(false) }
                ?.also { wakeLock = it }
            if (wl != null && !wl.isHeld) {
                wl.acquire(60 * 60 * 1000L) // 1 hour safety timeout
            }
        }
    }

    private fun releaseWakeLock() {
        runCatching {
            if (wakeLock?.isHeld == true) {
                wakeLock?.release()
            }
        }
    }

    private fun parsePresetOrNull(name: String?): AudioQualityPreset? {
        if (name.isNullOrBlank()) return null
        return runCatching { AudioQualityPreset.valueOf(name) }.getOrNull()
    }

    private fun parsePreset(name: String?): AudioQualityPreset {
        return parsePresetOrNull(name) ?: _snapshot.value.activePreset
    }

    private fun parseSourceMode(name: String?): AudioSourceMode {
        if (name.isNullOrBlank()) return AudioSourceMode.INTERNAL
        return runCatching { AudioSourceMode.valueOf(name) }.getOrDefault(AudioSourceMode.INTERNAL)
    }

    private fun extractDataIntent(intent: Intent?): Intent? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent?.getParcelableExtra(EXTRA_DATA_INTENT, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent?.getParcelableExtra(EXTRA_DATA_INTENT)
        }
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        val state = _snapshot.value.state
        if (state == RecordingState.IDLE || state == RecordingState.STOPPING) {
            app.logManager.log(LogSeverity.INFO, "Service", "App task removed while idle; cleaning up overlays & preview")
            isServiceDestroyed = true
            mainHandler.removeCallbacksAndMessages(null)
            floatingControls?.dispose()
            cleanupAllResources(abortEncoder = true)
            _snapshot.update {
                it.copy(
                    state = RecordingState.IDLE,
                    isCaptureActive = false,
                    isOverlayVisible = false,
                    isFloatingWaveformVisible = false,
                    waveformBars = List(RecordingSnapshot.WAVEFORM_BAR_COUNT) { 0f },
                    waveformLeftBars = List(RecordingSnapshot.WAVEFORM_BAR_COUNT) { 0f },
                    waveformRightBars = List(RecordingSnapshot.WAVEFORM_BAR_COUNT) { 0f },
                    spectrumBars = List(activeVisualization.spectrumBarCount) { 0f }
                )
            }
            stopForegroundSafely()
            stopSelf()
        }
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        app.logManager.log(LogSeverity.INFO, "Service", "AudioRecordingService destroyed")
        isServiceDestroyed = true
        mainHandler.removeCallbacksAndMessages(null)
        floatingControls?.dispose()
        floatingControls = null
        cleanupAllResources(abortEncoder = true)
        _snapshot.update {
            it.copy(
                state = RecordingState.IDLE,
                isCaptureActive = false,
                isOverlayVisible = false,
                isFloatingWaveformVisible = false,
                durationMs = 0L,
                waveformBars = List(RecordingSnapshot.WAVEFORM_BAR_COUNT) { 0f },
                waveformLeftBars = List(RecordingSnapshot.WAVEFORM_BAR_COUNT) { 0f },
                waveformRightBars = List(RecordingSnapshot.WAVEFORM_BAR_COUNT) { 0f },
                spectrumBars = List(activeVisualization.spectrumBarCount) { 0f }
            )
        }
        stopForegroundSafely()
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        const val ACTION_START_CAPTURE = "com.recordingaudio.saz.action.START_CAPTURE_PREVIEW"
        const val ACTION_START_MIC_CAPTURE = "com.recordingaudio.saz.action.START_MIC_CAPTURE_PREVIEW"
        const val ACTION_STOP_CAPTURE = "com.recordingaudio.saz.action.STOP_CAPTURE_PREVIEW"
        const val ACTION_START = "com.recordingaudio.saz.action.START_RECORDING"
        const val ACTION_PAUSE = "com.recordingaudio.saz.action.PAUSE_RECORDING"
        const val ACTION_RESUME = "com.recordingaudio.saz.action.RESUME_RECORDING"
        const val ACTION_STOP = "com.recordingaudio.saz.action.STOP_RECORDING"
        const val ACTION_SHOW_OVERLAY = "com.recordingaudio.saz.action.SHOW_OVERLAY"
        const val ACTION_HIDE_OVERLAY = "com.recordingaudio.saz.action.HIDE_OVERLAY"
        const val ACTION_TOGGLE_FLOATING_WAVEFORM = "com.recordingaudio.saz.action.TOGGLE_FLOATING_WAVEFORM"
        const val ACTION_SET_FLOATING_WAVEFORM = "com.recordingaudio.saz.action.SET_FLOATING_WAVEFORM"
        const val ACTION_UPDATE_PREFERENCES = "com.recordingaudio.saz.action.UPDATE_PREFERENCES"
        const val ACTION_UPDATE_VISUALIZATION = "com.recordingaudio.saz.action.UPDATE_VISUALIZATION"
        const val ACTION_USER_ACTIVITY = "com.recordingaudio.saz.action.USER_ACTIVITY"

        const val EXTRA_RESULT_CODE = "extra_result_code"
        const val EXTRA_DATA_INTENT = "extra_data_intent"
        const val EXTRA_PRESET = "extra_preset"
        const val EXTRA_SOURCE_MODE = "extra_source_mode"
        const val EXTRA_START_RECORDING_AFTER = "extra_start_recording_after"
        const val EXTRA_INTERVAL_MS = "extra_interval_ms"
        const val EXTRA_LOW_PERF = "extra_low_perf"
        const val EXTRA_WAVEFORM_VISIBLE = "extra_waveform_visible"
        const val EXTRA_ANIMATION_PRESET = "extra_animation_preset"

        private const val NO_DATA_TIMEOUT_MS = 1500L
        private const val RECENT_SIGNAL_WINDOW_MS = 5000L
        private const val ENCODER_QUEUE_CAPACITY = 96

        @Volatile
        private var activeVisualization: VisualizationSettings = VisualizationSettings()

        private val _snapshot = MutableStateFlow(RecordingSnapshot())
        val snapshot: StateFlow<RecordingSnapshot> = _snapshot.asStateFlow()

        fun applyVisualizationSettingsImmediate(vis: VisualizationSettings) {
            activeVisualization = vis
            _snapshot.update { it.copy(visualization = vis) }
        }

        fun clearTransientBanner() {
            _snapshot.update { it.copy(lastError = null, lastSavedRecordingName = null) }
        }

        private inline fun MutableStateFlow<RecordingSnapshot>.updateAndGetCompat(
            transform: (RecordingSnapshot) -> RecordingSnapshot
        ): RecordingSnapshot {
            while (true) {
                val cur = value
                val next = transform(cur)
                if (compareAndSet(cur, next)) return next
            }
        }
    }
}
