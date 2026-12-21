package com.recordingaudio.saz.service

import android.app.Activity
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioRecord
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import com.recordingaudio.saz.PulseCapApplication
import com.recordingaudio.saz.audio.AudioEncoderManager
import com.recordingaudio.saz.audio.AudioSignalAnalyzer
import com.recordingaudio.saz.audio.AudioStreamEncoder
import com.recordingaudio.saz.model.AudioQualityPreset
import com.recordingaudio.saz.model.CaptureDiagnostics
import com.recordingaudio.saz.model.CaptureSignalState
import com.recordingaudio.saz.model.LogSeverity
import com.recordingaudio.saz.model.RecordingEntity
import com.recordingaudio.saz.model.RecordingSnapshot
import com.recordingaudio.saz.model.RecordingState
import com.recordingaudio.saz.overlay.FloatingControlManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Repaired foreground recording service with shared PCM pipeline:
 * AudioRecord → PCM Buffer → (AudioStreamEncoder + AudioSignalAnalyzer + CaptureDiagnostics)
 *
 * Key engineering fixes:
 * 1. Promotes synchronously to foreground in onStartCommand() for ACTION_START
 *    (fixes Android 12–16 ForegroundServiceDidNotStartInTimeException).
 * 2. Uses READ_NON_BLOCKING with explicit NO_DATA timeout detection.
 * 3. Strictly separates NO_DATA, SILENCE, AUDIO_DETECTED, and CAPTURE_ERROR.
 * 4. Tracks encoder inputBytes and outputBytes separately and refuses empty commits.
 * 5. Synchronizes UI StateFlow, persistent notification, and floating overlay cleanly.
 * 6. Zero silent microphone fallback and full local stack-trace logging.
 */
class AudioRecordingService : Service() {

    private val app by lazy { application as PulseCapApplication }
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val transitionMutex = Mutex()
    private val mainHandler = Handler(Looper.getMainLooper())

    private var mediaProjection: MediaProjection? = null
    private var projectionCallback: MediaProjection.Callback? = null
    private var encoder: AudioStreamEncoder? = null
    private var tempFile: File? = null
    private var captureJob: Job? = null
    private var timerJob: Job? = null
    private var analyzer: AudioSignalAnalyzer? = null

    private val isPaused = AtomicBoolean(false)
    private val stopRequested = AtomicBoolean(false)
    private var activePreset: AudioQualityPreset = AudioQualityPreset.LOSSLESS
    private var accumulatedDurationMs: Long = 0L
    private var segmentStartMs: Long = 0L
    private var silentFrameStreak: Int = 0
    private var waveformIntervalMs: Long = 33L
    private var lowPerfVisualizer: Boolean = false

    // Live cumulative diagnostics
    @Volatile private var totalPcmSamples: Long = 0L
    @Volatile private var totalCapturedBytes: Long = 0L
    @Volatile private var zeroFilledBuffers: Long = 0L
    @Volatile private var nonSilentBuffers: Long = 0L
    @Volatile private var lastErrorMessage: String? = null
    @Volatile private var lastErrorTsMs: Long? = null

    private var floatingControls: FloatingControlManager? = null

    override fun onCreate() {
        super.onCreate()
        floatingControls = FloatingControlManager(
            context = this,
            logManager = app.logManager,
            onAction = { action -> handleAction(action, null) },
            onCloseRequested = {
                serviceScope.launch { app.settingsRepository.setFloatingControlsEnabled(false) }
                handleAction(ACTION_HIDE_OVERLAY, null)
            }
        )
        app.logManager.log(LogSeverity.INFO, "Service", "AudioRecordingService created")
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action ?: return START_NOT_STICKY
        // Critical Android 12–16 fix: promote synchronously inside onStartCommand()
        if (action == ACTION_START && _snapshot.value.state == RecordingState.IDLE) {
            val presetName = intent.getStringExtra(EXTRA_PRESET)
            val preset = runCatching { AudioQualityPreset.valueOf(presetName.orEmpty()) }
                .getOrDefault(AudioQualityPreset.LOSSLESS)
            val startingSnap = RecordingSnapshot(
                state = RecordingState.STARTING,
                activePreset = preset,
                activeFormatLabel = "${preset.codecLabel} · ${preset.compressionTag}",
                isOverlayVisible = floatingControls?.isShowing == true,
                diagnostics = CaptureDiagnostics(
                    sampleRate = preset.sampleRate,
                    channelCount = preset.channels,
                    signalState = CaptureSignalState.NO_DATA
                )
            )
            promoteToForeground(startingSnap)
        }
        handleAction(action, intent)
        return START_NOT_STICKY
    }

    private fun handleAction(action: String, intent: Intent?) {
        when (action) {
            ACTION_START -> {
                val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
                    ?: Activity.RESULT_CANCELED
                val dataIntent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent?.getParcelableExtra(EXTRA_DATA_INTENT, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent?.getParcelableExtra(EXTRA_DATA_INTENT)
                }
                val presetName = intent?.getStringExtra(EXTRA_PRESET)
                val preset = runCatching { AudioQualityPreset.valueOf(presetName.orEmpty()) }
                    .getOrDefault(AudioQualityPreset.LOSSLESS)
                startRecordingSession(resultCode, dataIntent, preset)
            }
            ACTION_PAUSE -> pauseRecording()
            ACTION_RESUME -> resumeRecording()
            ACTION_STOP -> stopRecordingSession(reason = "User stopped")
            ACTION_SHOW_OVERLAY -> {
                mainHandler.post {
                    val shown = floatingControls?.show(_snapshot.value) == true
                    _snapshot.update { it.copy(isOverlayVisible = shown) }
                }
            }
            ACTION_HIDE_OVERLAY -> {
                mainHandler.post {
                    floatingControls?.hide()
                    _snapshot.update { it.copy(isOverlayVisible = false) }
                    if (_snapshot.value.state == RecordingState.IDLE) {
                        stopSelf()
                    }
                }
            }
            ACTION_UPDATE_PREFERENCES -> {
                waveformIntervalMs = intent?.getLongExtra(EXTRA_INTERVAL_MS, 33L)?.coerceIn(16L, 120L) ?: 33L
                lowPerfVisualizer = intent?.getBooleanExtra(EXTRA_LOW_PERF, false) ?: false
            }
        }
    }

    private fun startRecordingSession(
        resultCode: Int,
        dataIntent: Intent?,
        preset: AudioQualityPreset
    ) {
        serviceScope.launch {
            transitionMutex.withLock {
                if (!RecordingState.canTransition(_snapshot.value.state, RecordingState.STARTING)) {
                    app.logManager.log(
                        LogSeverity.WARN,
                        "Service",
                        "Duplicate start ignored; active state=${_snapshot.value.state}"
                    )
                    return@withLock
                }

                if (resultCode != Activity.RESULT_OK || dataIntent == null) {
                    val err = "MediaProjection permission denied or missing consent token."
                    recordCaptureError("Projection", err, null)
                    _snapshot.update {
                        it.copy(
                            state = RecordingState.IDLE,
                            lastError = err,
                            diagnostics = it.diagnostics.copy(
                                signalState = CaptureSignalState.CAPTURE_ERROR,
                                lastError = err,
                                lastErrorTimestampMs = System.currentTimeMillis()
                            )
                        )
                    }
                    stopForegroundSafely()
                    return@withLock
                }

                activePreset = preset
                stopRequested.set(false)
                isPaused.set(false)
                accumulatedDurationMs = 0L
                silentFrameStreak = 0
                totalPcmSamples = 0L
                totalCapturedBytes = 0L
                zeroFilledBuffers = 0L
                nonSilentBuffers = 0L
                lastErrorMessage = null
                lastErrorTsMs = null

                val settings = app.settingsRepository.getCurrent()
                waveformIntervalMs = settings.animationPreset.waveformIntervalMs
                lowPerfVisualizer = settings.lowPerformanceVisualizer

                val startingSnapshot = RecordingSnapshot(
                    state = RecordingState.STARTING,
                    durationMs = 0L,
                    activePreset = preset,
                    activeFormatLabel = "${preset.codecLabel} · ${preset.compressionTag}",
                    lastError = null,
                    isOverlayVisible = floatingControls?.isShowing == true,
                    diagnostics = CaptureDiagnostics(
                        sampleRate = preset.sampleRate,
                        channelCount = preset.channels,
                        pcmFormat = "PCM_16BIT",
                        signalState = CaptureSignalState.NO_DATA
                    )
                )
                _snapshot.value = startingSnapshot

                try {
                    val projManager = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                    val projection = projManager.getMediaProjection(resultCode, dataIntent)
                        ?: throw IllegalStateException("System returned null MediaProjection token.")

                    val callback = object : MediaProjection.Callback() {
                        override fun onStop() {
                            app.logManager.log(LogSeverity.WARN, "Projection", "MediaProjection revoked or stopped by OS")
                            if (_snapshot.value.state == RecordingState.RECORDING ||
                                _snapshot.value.state == RecordingState.PAUSED
                            ) {
                                stopRecordingSession(reason = "MediaProjection revoked")
                            }
                        }
                    }
                    projection.registerCallback(callback, mainHandler)
                    mediaProjection = projection
                    projectionCallback = callback
                    app.logManager.log(LogSeverity.INFO, "Projection", "MediaProjection acquired & callback registered")

                    val outTmp = app.fileManager.createTempFile(preset)
                    tempFile = outTmp
                    val streamEncoder = app.encoderManager.createEncoder(preset, outTmp)
                    streamEncoder.open()
                    encoder = streamEncoder

                    app.captureManager.initialize(projection, preset)
                    app.captureManager.start()

                    val actualSr = app.captureManager.actualSampleRate
                    val actualCh = app.captureManager.actualChannelCount
                    val pcmAnalyzer = AudioSignalAnalyzer(
                        sampleRate = actualSr,
                        channels = actualCh,
                        barCount = RecordingSnapshot.SPECTRUM_BAR_COUNT
                    )
                    analyzer = pcmAnalyzer

                    if (settings.floatingControlsEnabled) {
                        mainHandler.post {
                            val shown = floatingControls?.show(_snapshot.value) == true
                            _snapshot.update { it.copy(isOverlayVisible = shown) }
                        }
                    }

                    segmentStartMs = System.currentTimeMillis()
                    val recSnapshot = startingSnapshot.copy(
                        state = RecordingState.RECORDING,
                        activeEncoderBackend = streamEncoder.backendName,
                        currentFileName = outTmp.name,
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
                    _snapshot.value = recSnapshot
                    app.notificationManager.update(recSnapshot)
                    mainHandler.post { floatingControls?.update(recSnapshot) }

                    app.logManager.log(
                        LogSeverity.INFO,
                        "Service",
                        "Recording LIVE (${preset.codecLabel}, ${streamEncoder.backendName}, ${actualSr}Hz/${actualCh}ch)"
                    )

                    startTimerLoop()
                    startCaptureLoop(preset, streamEncoder, pcmAnalyzer)
                } catch (e: Exception) {
                    recordCaptureError("Service", "Start recording failed", e)
                    cleanupResources(abortEncoder = true)
                    _snapshot.update {
                        it.copy(
                            state = RecordingState.IDLE,
                            durationMs = 0L,
                            amplitude = 0f,
                            spectrumBars = List(RecordingSnapshot.SPECTRUM_BAR_COUNT) { 0f },
                            lastError = e.message ?: "Failed to start internal audio recording.",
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
                }
            }
        }
    }

    private fun startCaptureLoop(
        preset: AudioQualityPreset,
        streamEncoder: AudioStreamEncoder,
        pcmAnalyzer: AudioSignalAnalyzer
    ) {
        val frameChunkSamples = 1024 * preset.channels
        val buffer = ShortArray(frameChunkSamples)
        var lastUiEmitMs = 0L
        var lastDataReceivedMs = System.currentTimeMillis()
        var loggedFirstPcm = false
        var loggedNoDataWarning = false
        var loggedFirstAudio = false

        captureJob = serviceScope.launch(Dispatchers.IO) {
            try {
                while (isActive && !stopRequested.get()) {
                    if (isPaused.get()) {
                        delay(30L)
                        continue
                    }

                    val read = app.captureManager.readNonBlocking(buffer)
                    val now = System.currentTimeMillis()

                    when {
                        read > 0 -> {
                            lastDataReceivedMs = now
                            loggedNoDataWarning = false

                            // 1. Shared PCM feed -> Encoder
                            streamEncoder.writePcm(buffer, read)

                            // 2. Shared PCM feed -> Signal & FFT Analyzer
                            val analysis = pcmAnalyzer.analyze(
                                interleavedSamples = buffer,
                                sampleCount = read,
                                interpolate = !lowPerfVisualizer
                            )

                            totalPcmSamples += analysis.sampleCount.toLong()
                            totalCapturedBytes += analysis.byteCount.toLong()
                            if (analysis.isZeroFilled) {
                                zeroFilledBuffers++
                            }
                            if (!analysis.isSilent) {
                                nonSilentBuffers++
                                silentFrameStreak = 0
                                if (!loggedFirstAudio) {
                                    loggedFirstAudio = true
                                    app.logManager.log(
                                        LogSeverity.INFO,
                                        "Capture",
                                        "Non-silent internal audio DETECTED (rms=${"%.4f".format(analysis.rms)}, " +
                                            "peak=${"%.4f".format(analysis.peak)}, domHz=${"%.1f".format(analysis.dominantFrequencyHz)})"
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

                            // 3. Throttled Flow emission for smooth Compose rendering
                            val interval = if (lowPerfVisualizer) maxOf(waveformIntervalMs, 100L) else waveformIntervalMs
                            if (now - lastUiEmitMs >= interval) {
                                lastUiEmitMs = now
                                val bars = if (lowPerfVisualizer) {
                                    List(RecordingSnapshot.SPECTRUM_BAR_COUNT) { 0f }
                                } else {
                                    analysis.spectrumBars.toList()
                                }
                                _snapshot.update { prev ->
                                    prev.copy(
                                        amplitude = analysis.rms,
                                        spectrumBars = bars,
                                        isSilentWarning = silentFrameStreak > 80,
                                        diagnostics = prev.diagnostics.copy(
                                            audioRecordInitState = app.captureManager.initStateLabel(),
                                            audioRecordRecordingState = app.captureManager.recordingStateLabel(),
                                            pcmSamplesReceived = totalPcmSamples,
                                            totalCapturedBytes = totalCapturedBytes,
                                            currentRms = analysis.rms,
                                            currentPeak = analysis.peak,
                                            currentRmsDb = analysis.rmsDb,
                                            zeroFilledBuffers = zeroFilledBuffers,
                                            nonSilentBuffers = nonSilentBuffers,
                                            encoderInputBytes = streamEncoder.inputBytes,
                                            encoderOutputBytes = streamEncoder.outputBytes,
                                            dominantFrequencyHz = analysis.dominantFrequencyHz,
                                            signalState = analysis.signalState
                                        )
                                    )
                                }
                            }
                        }

                        read == 0 -> {
                            // No samples available yet on non-blocking read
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
                                if (now - lastUiEmitMs >= 200L) {
                                    lastUiEmitMs = now
                                    pcmAnalyzer.reset()
                                    _snapshot.update { prev ->
                                        prev.copy(
                                            amplitude = 0f,
                                            spectrumBars = List(RecordingSnapshot.SPECTRUM_BAR_COUNT) { 0f },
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
                                }
                            }
                            delay(8L)
                        }

                        else -> {
                            val err = "AudioRecord.read() error code=$read"
                            recordCaptureError("Capture", err, null)
                            stopRecordingSession("Capture stream interrupted (code=$read)")
                            break
                        }
                    }
                }
            } catch (e: Exception) {
                recordCaptureError("Capture", "Capture loop exception", e)
                if (!stopRequested.get()) {
                    stopRecordingSession("Unexpected capture error: ${e.message}")
                }
            }
        }
    }

    private fun startTimerLoop() {
        timerJob?.cancel()
        timerJob = serviceScope.launch {
            while (isActive && !stopRequested.get()) {
                val snap = _snapshot.value
                if (snap.state == RecordingState.RECORDING) {
                    val elapsed = accumulatedDurationMs + (System.currentTimeMillis() - segmentStartMs)
                    val updated = snap.copy(durationMs = elapsed)
                    _snapshot.value = updated
                    app.notificationManager.update(updated)
                    mainHandler.post { floatingControls?.update(updated) }
                }
                delay(500L)
            }
        }
    }

    private fun pauseRecording() {
        serviceScope.launch {
            transitionMutex.withLock {
                if (!RecordingState.canTransition(_snapshot.value.state, RecordingState.PAUSED)) return@withLock
                isPaused.set(true)
                accumulatedDurationMs += (System.currentTimeMillis() - segmentStartMs).coerceAtLeast(0L)
                app.captureManager.stop()
                analyzer?.reset()
                val paused = _snapshot.value.copy(
                    state = RecordingState.PAUSED,
                    durationMs = accumulatedDurationMs,
                    amplitude = 0f,
                    spectrumBars = List(RecordingSnapshot.SPECTRUM_BAR_COUNT) { 0f },
                    diagnostics = _snapshot.value.diagnostics.copy(
                        audioRecordRecordingState = app.captureManager.recordingStateLabel(),
                        currentRms = 0f,
                        currentPeak = 0f,
                        currentRmsDb = AudioSignalAnalyzer.MIN_DB,
                        dominantFrequencyHz = 0f
                    )
                )
                _snapshot.value = paused
                app.notificationManager.update(paused)
                mainHandler.post { floatingControls?.update(paused) }
                app.logManager.log(LogSeverity.INFO, "Service", "Recording paused at ${accumulatedDurationMs}ms")
            }
        }
    }

    private fun resumeRecording() {
        serviceScope.launch {
            transitionMutex.withLock {
                if (!RecordingState.canTransition(_snapshot.value.state, RecordingState.RECORDING)) return@withLock
                try {
                    app.captureManager.start()
                    segmentStartMs = System.currentTimeMillis()
                    isPaused.set(false)
                    silentFrameStreak = 0
                    val resumed = _snapshot.value.copy(
                        state = RecordingState.RECORDING,
                        diagnostics = _snapshot.value.diagnostics.copy(
                            audioRecordRecordingState = app.captureManager.recordingStateLabel()
                        )
                    )
                    _snapshot.value = resumed
                    app.notificationManager.update(resumed)
                    mainHandler.post { floatingControls?.update(resumed) }
                    app.logManager.log(LogSeverity.INFO, "Service", "Recording resumed")
                } catch (e: Exception) {
                    recordCaptureError("Service", "Resume failed", e)
                    stopRecordingSession("Resume failed: ${e.message}")
                }
            }
        }
    }

    private fun stopRecordingSession(reason: String) {
        serviceScope.launch {
            transitionMutex.withLock {
                val current = _snapshot.value.state
                if (!RecordingState.canTransition(current, RecordingState.STOPPING)) return@withLock

                stopRequested.set(true)
                isPaused.set(false)
                val finalDurationMs = if (current == RecordingState.RECORDING) {
                    accumulatedDurationMs + (System.currentTimeMillis() - segmentStartMs).coerceAtLeast(0L)
                } else {
                    accumulatedDurationMs
                }

                val stopping = _snapshot.value.copy(
                    state = RecordingState.STOPPING,
                    durationMs = finalDurationMs,
                    amplitude = 0f,
                    spectrumBars = List(RecordingSnapshot.SPECTRUM_BAR_COUNT) { 0f }
                )
                _snapshot.value = stopping
                app.notificationManager.update(stopping)
                app.logManager.log(
                    LogSeverity.INFO,
                    "Service",
                    "Stopping ($reason) | duration=${finalDurationMs}ms | pcmSamples=$totalPcmSamples | " +
                        "pcmBytes=$totalCapturedBytes | zeroBuffers=$zeroFilledBuffers | nonSilentBuffers=$nonSilentBuffers"
                )

                captureJob?.join()
                captureJob = null
                timerJob?.cancel()
                timerJob = null
                analyzer?.reset()
                analyzer = null

                app.captureManager.release()

                var savedName: String? = null
                var errorMessage: String? = null
                val activeEncoder = encoder
                val activeTemp = tempFile
                encoder = null
                tempFile = null
                var finalEncIn = 0L
                var finalEncOut = 0L

                try {
                    if (activeEncoder != null && activeTemp != null) {
                        val stats = activeEncoder.finalize()
                        finalEncIn = stats.inputBytes
                        finalEncOut = stats.outputBytes

                        // Strictly refuse to report success on empty/NO_DATA sessions
                        if (totalPcmSamples == 0L) {
                            runCatching { activeTemp.delete() }
                            throw IllegalStateException(
                                "NO DATA: AudioRecord delivered 0 PCM samples. Ensure media is playing in a capture-permitted app."
                            )
                        }
                        if (stats.outputBytes <= 0L || stats.fileSizeBytes <= 0L) {
                            runCatching { activeTemp.delete() }
                            throw IllegalStateException(
                                "Encoder produced 0 output bytes from ${stats.inputBytes} input PCM bytes."
                            )
                        }

                        val verify = AudioEncoderManager.verifyFileFormat(activeTemp, activePreset.extension)
                        if (!verify.isValid) {
                            runCatching { activeTemp.delete() }
                            throw IllegalStateException("Encoded output failed format check: ${verify.details}")
                        }

                        val saved = app.fileManager.publishRecording(activeTemp, activePreset, finalDurationMs)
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
                    runCatching { activeTemp?.delete() }
                } finally {
                    releaseProjection()
                    val finalSignalState = when {
                        errorMessage != null -> CaptureSignalState.CAPTURE_ERROR
                        totalPcmSamples == 0L -> CaptureSignalState.NO_DATA
                        nonSilentBuffers == 0L -> CaptureSignalState.SILENCE
                        else -> CaptureSignalState.AUDIO_DETECTED
                    }
                    _snapshot.value = RecordingSnapshot(
                        state = RecordingState.IDLE,
                        durationMs = 0L,
                        activePreset = activePreset,
                        activeFormatLabel = "${activePreset.codecLabel} · ${activePreset.compressionTag}",
                        spectrumBars = List(RecordingSnapshot.SPECTRUM_BAR_COUNT) { 0f },
                        lastError = errorMessage,
                        lastSavedRecordingName = savedName,
                        isOverlayVisible = floatingControls?.isShowing == true,
                        diagnostics = CaptureDiagnostics(
                            audioRecordInitState = "RELEASED",
                            audioRecordRecordingState = "STOPPED",
                            pcmSamplesReceived = totalPcmSamples,
                            totalCapturedBytes = totalCapturedBytes,
                            zeroFilledBuffers = zeroFilledBuffers,
                            nonSilentBuffers = nonSilentBuffers,
                            sampleRate = activePreset.sampleRate,
                            channelCount = activePreset.channels,
                            pcmFormat = "PCM_16BIT",
                            encoderInputBytes = finalEncIn,
                            encoderOutputBytes = finalEncOut,
                            signalState = finalSignalState,
                            lastError = errorMessage ?: lastErrorMessage,
                            lastErrorTimestampMs = lastErrorTsMs
                        )
                    )
                    mainHandler.post { floatingControls?.update(_snapshot.value) }
                    stopForegroundSafely()
                    if (floatingControls?.isShowing != true) {
                        stopSelf()
                    }
                }
            }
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

    private fun promoteToForeground(snapshot: RecordingSnapshot) {
        val notification = app.notificationManager.buildNotification(snapshot)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                RecordingNotificationManager.NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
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

    private fun cleanupResources(abortEncoder: Boolean) {
        timerJob?.cancel()
        captureJob?.cancel()
        timerJob = null
        captureJob = null
        analyzer?.reset()
        analyzer = null
        app.captureManager.release()
        if (abortEncoder) runCatching { encoder?.abort() }
        encoder = null
        tempFile = null
        releaseProjection()
    }

    override fun onDestroy() {
        app.logManager.log(LogSeverity.INFO, "Service", "AudioRecordingService destroyed")
        if (_snapshot.value.state != RecordingState.IDLE) {
            cleanupResources(abortEncoder = true)
            _snapshot.update { it.copy(state = RecordingState.IDLE, durationMs = 0L) }
        }
        floatingControls?.hide()
        stopForegroundSafely()
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        const val ACTION_START = "com.recordingaudio.saz.action.START_RECORDING"
        const val ACTION_PAUSE = "com.recordingaudio.saz.action.PAUSE_RECORDING"
        const val ACTION_RESUME = "com.recordingaudio.saz.action.RESUME_RECORDING"
        const val ACTION_STOP = "com.recordingaudio.saz.action.STOP_RECORDING"
        const val ACTION_SHOW_OVERLAY = "com.recordingaudio.saz.action.SHOW_OVERLAY"
        const val ACTION_HIDE_OVERLAY = "com.recordingaudio.saz.action.HIDE_OVERLAY"
        const val ACTION_UPDATE_PREFERENCES = "com.recordingaudio.saz.action.UPDATE_PREFERENCES"

        const val EXTRA_RESULT_CODE = "extra_result_code"
        const val EXTRA_DATA_INTENT = "extra_data_intent"
        const val EXTRA_PRESET = "extra_preset"
        const val EXTRA_INTERVAL_MS = "extra_interval_ms"
        const val EXTRA_LOW_PERF = "extra_low_perf"

        private const val NO_DATA_TIMEOUT_MS = 1500L

        private val _snapshot = MutableStateFlow(RecordingSnapshot())
        val snapshot: StateFlow<RecordingSnapshot> = _snapshot.asStateFlow()

        fun clearTransientBanner() {
            _snapshot.update { it.copy(lastError = null, lastSavedRecordingName = null) }
        }
    }
}
