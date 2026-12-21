package com.recordingaudio.saz.model

import androidx.room.Entity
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
    HIGH("High / Maximum", "90–120 FPS target", 16L, 260, false),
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

@Entity(tableName = "recordings")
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

@Entity(tableName = "diagnostic_logs")
data class LogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val timestampMs: Long,
    val severity: String,
    val component: String,
    val message: String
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
    val lowPerformanceVisualizer: Boolean = false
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
    val bufferSizeBytes: Int = 0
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
    val spectrumBars: List<Float> = List(SPECTRUM_BAR_COUNT) { 0f },
    val isSilentWarning: Boolean = false,
    val lastError: String? = null,
    val lastSavedRecordingName: String? = null,
    val isOverlayVisible: Boolean = false,
    val isFloatingWaveformVisible: Boolean = false,
    val isCaptureActive: Boolean = false,
    val diagnostics: CaptureDiagnostics = CaptureDiagnostics()
) {
    val isRecordingActive: Boolean
        get() = state == RecordingState.RECORDING

    val isRecordingPaused: Boolean
        get() = state == RecordingState.PAUSED

    companion object {
        const val WAVEFORM_BAR_COUNT = 28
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
