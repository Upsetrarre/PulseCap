package com.recordingaudio.saz.model

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

enum class RecordingState {
    IDLE,
    STARTING,
    RECORDING,
    PAUSED,
    STOPPING;

    companion object {
        fun canTransition(from: RecordingState, to: RecordingState): Boolean {
            return when (from) {
                IDLE -> to == STARTING
                STARTING -> to == RECORDING || to == STOPPING || to == IDLE
                RECORDING -> to == PAUSED || to == STOPPING
                PAUSED -> to == RECORDING || to == STOPPING
                STOPPING -> to == IDLE
            }
        }
    }
}

/**
 * Distinct, honest internal capture signal states.
 * SILENCE (valid PCM near zero) is strictly separated from NO_DATA (zero samples received).
 */
enum class CaptureSignalState(val label: String) {
    NO_DATA("NO DATA"),
    SILENCE("SILENCE"),
    AUDIO_DETECTED("AUDIO DETECTED"),
    CAPTURE_ERROR("CAPTURE ERROR")
}

/**
 * Lifecycle state machine for the foreground capture session & 5-minute idle auto-stop.
 * Transitions: IDLE -> WAITING_SIGNAL -> CAPTURING -> IDLE_TIMEOUT (-> IDLE after teardown).
 */
enum class CaptureSessionState(val label: String) {
    IDLE("IDLE"),
    WAITING_SIGNAL("WAITING SIGNAL"),
    CAPTURING("CAPTURING"),
    IDLE_TIMEOUT("IDLE TIMEOUT");

    companion object {
        const val DEFAULT_IDLE_TIMEOUT_MS = 5L * 60L * 1000L // 5 minutes

        fun evaluate(
            isCaptureActive: Boolean,
            recordingState: RecordingState,
            hasRecentAudioSignal: Boolean,
            idleElapsedMs: Long,
            timeoutMs: Long = DEFAULT_IDLE_TIMEOUT_MS
        ): CaptureSessionState {
            if (!isCaptureActive && recordingState == RecordingState.IDLE) {
                return IDLE
            }
            if (recordingState == RecordingState.STARTING ||
                recordingState == RecordingState.RECORDING ||
                recordingState == RecordingState.PAUSED
            ) {
                return CAPTURING
            }
            if (idleElapsedMs >= timeoutMs) {
                return IDLE_TIMEOUT
            }
            return if (hasRecentAudioSignal) CAPTURING else WAITING_SIGNAL
        }

        fun remainingIdleSeconds(
            idleElapsedMs: Long,
            timeoutMs: Long = DEFAULT_IDLE_TIMEOUT_MS
        ): Int {
            val remainingMs = (timeoutMs - idleElapsedMs).coerceAtLeast(0L)
            return ((remainingMs + 999L) / 1000L).toInt()
        }
    }
}

data class StorageInfo(
    val availableBytes: Long = 0L,
    val totalBytes: Long = 0L
) {
    val isLow: Boolean get() = availableBytes in 1L until LOW_STORAGE_THRESHOLD_BYTES
    val isCritical: Boolean get() = totalBytes > 0L && availableBytes < MIN_RECORDING_FREE_BYTES

    companion object {
        const val MIN_RECORDING_FREE_BYTES = 50L * 1024L * 1024L // 50 MB minimum reserve
        const val LOW_STORAGE_THRESHOLD_BYTES = 500L * 1024L * 1024L // 500 MB warning
    }
}

enum class AudioQualityPreset(
    val label: String,
    val codecLabel: String,
    val extension: String,
    val mimeType: String,
    val sampleRate: Int,
    val channels: Int,
    val bitrateKbps: Int,
    val isLossless: Boolean,
    val description: String
) {
    LOSSLESS(
        label = "Lossless",
        codecLabel = "FLAC",
        extension = "flac",
        mimeType = "audio/flac",
        sampleRate = 48000,
        channels = 2,
        bitrateKbps = 1536,
        isLossless = true,
        description = "Bit-exact lossless FLAC encoding (48 kHz stereo PCM)."
    ),
    HIGH(
        label = "High",
        codecLabel = "MP3",
        extension = "mp3",
        mimeType = "audio/mpeg",
        sampleRate = 48000,
        channels = 2,
        bitrateKbps = 320,
        isLossless = false,
        description = "Lossy MPEG-1 Layer III encoding at 320 kbps CBR."
    ),
    SAVE_STORAGE(
        label = "Save Storage",
        codecLabel = "Opus",
        extension = "ogg",
        mimeType = "audio/ogg",
        sampleRate = 48000,
        channels = 2,
        bitrateKbps = 96,
        isLossless = false,
        description = "Efficient lossy Opus encoding in Ogg container at 96 kbps."
    );

    val compressionTag: String
        get() = if (isLossless) "Lossless" else "Lossy"
}

enum class BackgroundTemplate(val label: String, val colorHex: Long, val isLight: Boolean) {
    CLEAN("Clean", 0xFF262B37, false),
    DARK("Dark", 0xFF181A1F, false),
    DARK_AMOLED("Dark AMOLED", 0xFF000000, false),
    LIGHT("Light", 0xFFFFFFFF, true),
    CUSTOM("Custom Image", 0xFF1D222D, false)
}

enum class AnimationPreset(
    val label: String,
    val targetFpsLabel: String,
    val waveformIntervalMs: Long,
    val transitionDurationMs: Int,
    val reducedMotion: Boolean
) {
    HIGH("High / Maximum", "90–120 FPS target", 11L, 240, false),
    BETTER("Better", "60 FPS target", 33L, 200, false),
    SAVE_POWER("Save Power", "30 FPS target", 66L, 100, true)
}

enum class ScalePreset(
    val label: String,
    val factor: Float
) {
    VERY_LARGE("Very Large", 1.28f),
    LARGE("Large", 1.14f),
    NORMAL("Default", 1.0f),
    SMALL("Small", 0.88f),
    VERY_SMALL("Very Small", 0.78f),
    CUSTOM("Custom", 1.0f)
}

enum class LogSeverity(val label: String) {
    DEBUG("DEBUG"),
    INFO("INFO"),
    WARN("WARN"),
    ERROR("ERROR")
}

enum class VisualizationMode(val label: String, val shortLabel: String) {
    TIME_DOMAIN_WAVEFORM("Time-Domain Waveform", "Waveform"),
    FREQUENCY_SPECTRUM("Frequency Spectrum", "Spectrum"),
    STEREO_WAVEFORM("Stereo Waveform", "Stereo")
}

enum class WaveformScrollDirection(val label: String) {
    RIGHT_TO_LEFT("Right to Left"),
    LEFT_TO_RIGHT("Left to Right")
}

enum class FrequencyUnit(val label: String) {
    HZ("Hz"),
    KHZ("kHz")
}

enum class VisualizationColorPreset(
    val label: String,
    val primaryHex: Long,
    val secondaryHex: Long,
    val primaryArgb: String,
    val secondaryArgb: String
) {
    CYAN_TEAL("Cyan / Teal", 0xFF2DD4BF, 0xFF38BDF8, "#2DD4BF", "#38BDF8"),
    EMERALD("Emerald", 0xFF34D399, 0xFF10B981, "#34D399", "#10B981"),
    AMBER("Amber", 0xFFFBBF24, 0xFFF59E0B, "#FBBF24", "#F59E0B"),
    CORAL("Coral", 0xFFFB7185, 0xFFF43F5E, "#FB7185", "#F43F5E"),
    VIOLET("Violet", 0xFFA78BFA, 0xFF818CF8, "#A78BFA", "#818CF8")
}

enum class AppLanguage(val label: String, val languageTag: String) {
    SYSTEM("System Default", ""),
    ENGLISH("English", "en"),
    INDONESIAN("Bahasa Indonesia", "id")
}

enum class AudioSourceMode(val label: String, val shortLabel: String) {
    INTERNAL("Internal Audio", "Internal"),
    MICROPHONE("Microphone", "Mic")
}

enum class BoxStyleTemplate(val label: String) {
    SMOKED("Smoked"),
    GLASS("Glass"),
    STATIC("Static Color")
}

enum class BoxColorPreset(val label: String, val colorHex: Long, val isLight: Boolean) {
    DEFAULT("Theme Default", 0xFF2F3544, false),
    SLATE("Slate", 0xFF253042, false),
    MIDNIGHT("Midnight Blue", 0xFF132238, false),
    TEAL_NIGHT("Teal Night", 0xFF12323A, false),
    CHARCOAL("Charcoal", 0xFF1E2026, false),
    PLUM("Plum", 0xFF2E1E36, false),
    FOREST("Forest", 0xFF182E26, false),
    FROST_LIGHT("Frost Light", 0xFFE8EEF5, true)
}

data class UpdateCheckResult(
    val isChecking: Boolean = false,
    val currentVersion: String = "",
    val latestVersion: String? = null,
    val releaseUrl: String? = null,
    val releaseNotes: String? = null,
    val apkAssetUrl: String? = null,
    val apkAssetName: String? = null,
    val apkAssetSizeBytes: Long = 0L,
    val apkSha256: String? = null,
    val isUpdateAvailable: Boolean = false,
    val checkedAtMs: Long = 0L,
    val errorMessage: String? = null
)

data class UpdateDownloadState(
    val isDownloading: Boolean = false,
    val progress: Float = 0f,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val statusMessage: String? = null,
    val errorMessage: String? = null,
    val readyApkPath: String? = null,
    val savedDocumentLocation: String? = null,
    val needsInstallPermission: Boolean = false
)

data class VisualizationSettings(
    val mode: VisualizationMode = VisualizationMode.TIME_DOMAIN_WAVEFORM,
    val scrollDirection: WaveformScrollDirection = WaveformScrollDirection.RIGHT_TO_LEFT,
    val waveformWindowMs: Int = DEFAULT_WINDOW_MS,
    val fftSize: Int = 1024,
    val freqMinHz: Int = 30,
    val freqMaxHz: Int = 18000,
    val frequencyUnit: FrequencyUnit = FrequencyUnit.KHZ,
    val spectrumBarCount: Int = 32,
    val spectrumSmoothing: Float = 0.70f,
    val waveformThickness: Float = 1.0f,
    val waveformAmplitudeScale: Float = 1.0f,
    val colorPreset: VisualizationColorPreset = VisualizationColorPreset.CYAN_TEAL,
    val backgroundOpacity: Float = 0.60f,
    val useCustomColor: Boolean = false,
    val fullColorMode: Boolean = false,
    val fullColorContrast: Float = DEFAULT_FULL_COLOR_CONTRAST,
    val fullColorLowBoost: Float = DEFAULT_FULL_COLOR_LOW_BOOST,
    val fullColorSmoothing: Float = DEFAULT_FULL_COLOR_SMOOTHING,
    val customHue: Float = 195f,
    val customSaturation: Float = 0.0f,
    val customValue: Float = 0.98f,
    // Shared RoundBars VN preset settings (used by both Time-Domain & Stereo Waveform modes)
    val vnBarCount: Int = DEFAULT_VN_BAR_COUNT,
    val vnSensitivity: Float = DEFAULT_VN_SENSITIVITY,
    val vnBarWidthPx: Float = DEFAULT_VN_BAR_WIDTH_PX,
    val vnScrollSpeed: Int = DEFAULT_VN_SCROLL_SPEED,
    val vnSilenceThreshold: Float = DEFAULT_VN_SILENCE_THRESHOLD,
    val vnSmoothing: Float = DEFAULT_VN_SMOOTHING
) {
    companion object {
        const val MIN_WINDOW_MS = 200
        const val MAX_WINDOW_MS = 1000
        const val DEFAULT_WINDOW_MS = 600
        const val DEFAULT_VN_BAR_COUNT = 72
        const val MIN_VN_BAR_COUNT = 24
        const val MAX_VN_BAR_COUNT = 120
        const val DEFAULT_VN_SENSITIVITY = 0.9f
        const val MIN_VN_SENSITIVITY = 0.2f
        const val MAX_VN_SENSITIVITY = 2.0f
        const val DEFAULT_VN_BAR_WIDTH_PX = 3.0f
        const val MIN_VN_BAR_WIDTH_PX = 1.0f
        const val MAX_VN_BAR_WIDTH_PX = 8.0f
        const val DEFAULT_VN_SCROLL_SPEED = 2
        const val MIN_VN_SCROLL_SPEED = 1
        const val MAX_VN_SCROLL_SPEED = 8
        const val DEFAULT_VN_SILENCE_THRESHOLD = 0.015f
        const val MIN_VN_SILENCE_THRESHOLD = 0.0f
        const val MAX_VN_SILENCE_THRESHOLD = 0.06f
        const val DEFAULT_VN_SMOOTHING = 0.6f
        const val MIN_VN_SMOOTHING = 0.1f
        const val MAX_VN_SMOOTHING = 0.9f
        const val DEFAULT_FULL_COLOR_CONTRAST = 2.9f
        const val MIN_FULL_COLOR_CONTRAST = 1.0f
        const val MAX_FULL_COLOR_CONTRAST = 5.0f
        const val DEFAULT_FULL_COLOR_LOW_BOOST = 1.15f
        const val MIN_FULL_COLOR_LOW_BOOST = 0.50f
        const val MAX_FULL_COLOR_LOW_BOOST = 2.50f
        const val DEFAULT_FULL_COLOR_SMOOTHING = 0.10f
        const val MIN_FULL_COLOR_SMOOTHING = 0.05f
        const val MAX_FULL_COLOR_SMOOTHING = 0.92f
        val ALLOWED_FFT_SIZES = listOf(256, 512, 1024, 2048, 4096)

        fun formatFrequency(freqHz: Int, unit: FrequencyUnit): String {
            return when (unit) {
                FrequencyUnit.HZ -> "${freqHz}Hz"
                FrequencyUnit.KHZ -> {
                    if (freqHz < 1000) {
                        "${freqHz}Hz"
                    } else {
                        val khz = freqHz / 1000.0
                        if (khz % 1.0 == 0.0) "${khz.toInt()}kHz" else String.format(java.util.Locale.US, "%.1fkHz", khz)
                    }
                }
            }
        }
    }
}

@Entity(
    tableName = "recordings",
    indices = [
        Index(value = ["uriString"], unique = true),
        Index(value = ["createdAtMs"])
    ]
)
data class RecordingEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val fileName: String,
    val uriString: String,
    val format: String,
    val mimeType: String,
    val isLossless: Boolean,
    val durationMs: Long,
    val sampleRate: Int,
    val channels: Int,
    val bitrateKbps: Int,
    val fileSizeBytes: Long,
    val createdAtMs: Long,
    val encoderBackend: String
)

@Entity(
    tableName = "diagnostic_logs",
    indices = [Index(value = ["timestampMs"])]
)
data class LogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val timestampMs: Long,
    val severity: String,
    val component: String,
    val message: String,
    @ColumnInfo(defaultValue = "0") val uid: Int = 0,
    @ColumnInfo(defaultValue = "0") val pid: Int = 0,
    @ColumnInfo(defaultValue = "0") val tid: Int = 0
)

data class CodecCapability(
    val preset: AudioQualityPreset,
    val isSupported: Boolean,
    val backendName: String,
    val note: String
)

data class PermissionItemStatus(
    val id: String,
    val title: String,
    val description: String,
    val isGranted: Boolean,
    val isRequiredForInternalCapture: Boolean,
    val note: String
)

data class UserSettings(
    val backgroundTemplate: BackgroundTemplate = BackgroundTemplate.CLEAN,
    val customBackgroundPath: String? = null,
    val backgroundBlurPercent: Int = 25,
    val boxStyleTemplate: BoxStyleTemplate = BoxStyleTemplate.SMOKED,
    val boxColorPreset: BoxColorPreset = BoxColorPreset.DEFAULT,
    val boxBlur: Float = 0.50f,
    val useCustomThemeColor: Boolean = false,
    val themeHue: Float = 199f,
    val themeSaturation: Float = 0.77f,
    val themeValue: Float = 0.96f,
    val useCustomBoxColor: Boolean = false,
    val boxHue: Float = 220f,
    val boxSaturation: Float = 0.38f,
    val boxValue: Float = 0.28f,
    val audioSourceMode: AudioSourceMode = AudioSourceMode.INTERNAL,
    val language: AppLanguage = AppLanguage.SYSTEM,
    val animationPreset: AnimationPreset = AnimationPreset.BETTER,
    val audioQualityPreset: AudioQualityPreset = AudioQualityPreset.LOSSLESS,
    val scalePreset: ScalePreset = ScalePreset.NORMAL,
    val appIconScale: Float = 1.0f,
    val audioIconScale: Float = 1.0f,
    val fontScale: Float = 1.0f,
    val uiElementScale: Float = 1.0f,
    val floatingControlsEnabled: Boolean = false,
    val floatingWaveformVisible: Boolean = false,
    val bubblePosX: Int = -1,
    val bubblePosY: Int = -1,
    val waveformPosX: Int = -1,
    val waveformPosY: Int = -1,
    val lowPerformanceVisualizer: Boolean = false,
    val autoCheckUpdates: Boolean = true,
    val enableUpdateDownload: Boolean = false,
    val updateRepo: String = "Upsetrarre/PulseCap",
    val lastUpdateCheckMs: Long = 0L,
    val latestKnownVersion: String? = null,
    val latestReleaseUrl: String? = null,
    val developerLoggingEnabled: Boolean = false,
    val visualization: VisualizationSettings = VisualizationSettings()
)

/**
 * Full live telemetry snapshot from AudioRecord → Shared Processing Pipeline → Encoder.
 */
data class CaptureDiagnostics(
    val audioRecordInitState: String = "UNINITIALIZED",
    val audioRecordRecordingState: String = "STOPPED",
    val pcmSamplesReceived: Long = 0L,
    val totalCapturedBytes: Long = 0L,
    val currentRms: Float = 0f,
    val currentPeak: Float = 0f,
    val currentRmsDb: Float = -96f,
    val zeroFilledBuffers: Long = 0L,
    val nonSilentBuffers: Long = 0L,
    val sampleRate: Int = 48000,
    val channelCount: Int = 2,
    val pcmFormat: String = "PCM_16BIT",
    val encoderInputBytes: Long = 0L,
    val encoderOutputBytes: Long = 0L,
    val dominantFrequencyHz: Float = 0f,
    val signalState: CaptureSignalState = CaptureSignalState.NO_DATA,
    val lastError: String? = null,
    val lastErrorTimestampMs: Long? = null,
    val bufferSizeBytes: Int = 0,
    val droppedEncoderChunks: Long = 0L
)

data class RecordingSnapshot(
    val state: RecordingState = RecordingState.IDLE,
    val durationMs: Long = 0L,
    val activePreset: AudioQualityPreset = AudioQualityPreset.LOSSLESS,
    val activeFormatLabel: String = "FLAC · Lossless",
    val activeEncoderBackend: String = "",
    val currentFileName: String? = null,
    val amplitude: Float = 0f,
    val waveformBars: List<Float> = List(WAVEFORM_BAR_COUNT) { 0f },
    val roundWaveformBars: List<Float> = List(VN_WAVEFORM_BAR_COUNT) { 0f },
    val roundLeftBars: List<Float> = List(VN_WAVEFORM_BAR_COUNT) { 0f },
    val roundRightBars: List<Float> = List(VN_WAVEFORM_BAR_COUNT) { 0f },
    val roundWaveformHues: List<Float> = List(VN_WAVEFORM_BAR_COUNT) { 195f },
    val roundLeftHues: List<Float> = List(VN_WAVEFORM_BAR_COUNT) { 195f },
    val roundRightHues: List<Float> = List(VN_WAVEFORM_BAR_COUNT) { 195f },
    val roundBandLow: List<Float> = List(VN_WAVEFORM_BAR_COUNT) { 0f },
    val roundBandMid: List<Float> = List(VN_WAVEFORM_BAR_COUNT) { 0f },
    val roundBandHigh: List<Float> = List(VN_WAVEFORM_BAR_COUNT) { 0f },
    val roundLeftBandLow: List<Float> = List(VN_WAVEFORM_BAR_COUNT) { 0f },
    val roundLeftBandMid: List<Float> = List(VN_WAVEFORM_BAR_COUNT) { 0f },
    val roundLeftBandHigh: List<Float> = List(VN_WAVEFORM_BAR_COUNT) { 0f },
    val roundRightBandLow: List<Float> = List(VN_WAVEFORM_BAR_COUNT) { 0f },
    val roundRightBandMid: List<Float> = List(VN_WAVEFORM_BAR_COUNT) { 0f },
    val roundRightBandHigh: List<Float> = List(VN_WAVEFORM_BAR_COUNT) { 0f },
    val waveformLeftBars: List<Float> = List(WAVEFORM_BAR_COUNT) { 0f },
    val waveformRightBars: List<Float> = List(WAVEFORM_BAR_COUNT) { 0f },
    val spectrumBars: List<Float> = List(SPECTRUM_BAR_COUNT) { 0f },
    val audioSourceMode: AudioSourceMode = AudioSourceMode.INTERNAL,
    val isSilentWarning: Boolean = false,
    val lastError: String? = null,
    val lastSavedRecordingName: String? = null,
    val isOverlayVisible: Boolean = false,
    val isFloatingWaveformVisible: Boolean = false,
    val isCaptureActive: Boolean = false,
    val captureSessionState: CaptureSessionState = CaptureSessionState.IDLE,
    val idleRemainingSec: Int? = null,
    val animationPreset: AnimationPreset = AnimationPreset.BETTER,
    val visualization: VisualizationSettings = VisualizationSettings(),
    val diagnostics: CaptureDiagnostics = CaptureDiagnostics()
) {
    val isRecordingActive: Boolean
        get() = state == RecordingState.RECORDING

    val isRecordingPaused: Boolean
        get() = state == RecordingState.PAUSED

    companion object {
        const val WAVEFORM_BAR_COUNT = 28
        const val VN_WAVEFORM_BAR_COUNT = 72
        const val SPECTRUM_BAR_COUNT = 32
    }
}

data class PlaybackState(
    val activeRecordingId: Long? = null,
    val activeFileName: String? = null,
    val activeFormat: String? = null,
    val isPlaying: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val error: String? = null
)

data class FormatVerificationResult(
    val isValid: Boolean,
    val detectedFormat: String,
    val details: String
)
