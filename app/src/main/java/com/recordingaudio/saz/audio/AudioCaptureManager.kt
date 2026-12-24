package com.recordingaudio.saz.audio

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.os.Build
import androidx.core.content.ContextCompat
import com.recordingaudio.saz.logging.LogManager
import com.recordingaudio.saz.model.AudioQualityPreset
import com.recordingaudio.saz.model.LogSeverity
import kotlin.math.max

/**
 * Repaired internal playback audio capture manager.
 *
 * - Strictly uses MediaProjection + AudioPlaybackCaptureConfiguration (API 29+)
 * - NEVER falls back to microphone input
 * - Uses 800ms ring buffer (max of 6x minBufSize or 800ms PCM) to prevent starvation under heavy apps
 * - Supports READ_BLOCKING on a dedicated THREAD_PRIORITY_URGENT_AUDIO reader thread
 * - Exposes real AudioRecord.state & AudioRecord.recordingState diagnostics
 */
class AudioCaptureManager(
    private val context: Context,
    private val logManager: LogManager
) {
    @Volatile
    private var audioRecord: AudioRecord? = null

    @Volatile
    var configuredBufferBytes: Int = 0
        private set

    @Volatile
    var actualSampleRate: Int = 48000
        private set

    @Volatile
    var actualChannelCount: Int = 2
        private set

    val isInitialized: Boolean
        get() = audioRecord?.state == AudioRecord.STATE_INITIALIZED

    fun initStateLabel(): String {
        val record = audioRecord ?: return "RELEASED"
        return when (record.state) {
            AudioRecord.STATE_INITIALIZED -> "STATE_INITIALIZED"
            AudioRecord.STATE_UNINITIALIZED -> "STATE_UNINITIALIZED"
            else -> "STATE_${record.state}"
        }
    }

    fun recordingStateLabel(): String {
        val record = audioRecord ?: return "STOPPED"
        return when (record.recordingState) {
            AudioRecord.RECORDSTATE_RECORDING -> "RECORDSTATE_RECORDING"
            AudioRecord.RECORDSTATE_STOPPED -> "RECORDSTATE_STOPPED"
            else -> "RECORDSTATE_${record.recordingState}"
        }
    }

    @SuppressLint("MissingPermission")
    fun initialize(
        mediaProjection: MediaProjection,
        preset: AudioQualityPreset
    ): AudioRecord {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            throw UnsupportedOperationException(
                "Internal AudioPlaybackCapture requires Android 10 (API 29) or higher."
            )
        }

        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            throw SecurityException(
                "RECORD_AUDIO permission is required by Android for AudioPlaybackCapture (internal playback only)."
            )
        }

        release()

        val channelMask = if (preset.channels == 1) {
            AudioFormat.CHANNEL_IN_MONO
        } else {
            AudioFormat.CHANNEL_IN_STEREO
        }
        val audioFormat = AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(preset.sampleRate)
            .setChannelMask(channelMask)
            .build()

        val captureConfig = AudioPlaybackCaptureConfiguration.Builder(mediaProjection)
            .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
            .addMatchingUsage(AudioAttributes.USAGE_GAME)
            .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
            .build()

        val minBuf = AudioRecord.getMinBufferSize(
            preset.sampleRate,
            channelMask,
            AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuf <= 0) {
            throw IllegalStateException(
                "AudioRecord.getMinBufferSize failed (code=$minBuf) for ${preset.sampleRate} Hz, ${preset.channels}ch"
            )
        }

        // 800ms ring buffer prevents stalls/overruns even when heavy audio apps (e.g. djay) run concurrently
        val bytesPerSecond = preset.sampleRate * preset.channels * 2
        val targetBufferBytes = max(minBuf * 6, (bytesPerSecond * 4) / 5)
        // Align to frame boundary
        val frameSize = preset.channels * 2
        val alignedBufferBytes = (targetBufferBytes / frameSize) * frameSize
        configuredBufferBytes = alignedBufferBytes

        val record = AudioRecord.Builder()
            .setAudioFormat(audioFormat)
            .setBufferSizeInBytes(alignedBufferBytes)
            .setAudioPlaybackCaptureConfig(captureConfig)
            .build()

        if (record.state != AudioRecord.STATE_INITIALIZED) {
            val badState = record.state
            record.release()
            throw IllegalStateException(
                "AudioRecord failed to initialize (state=$badState). Check MediaProjection token and RECORD_AUDIO permission."
            )
        }

        audioRecord = record
        actualSampleRate = record.sampleRate
        actualChannelCount = record.channelCount

        logManager.log(
            LogSeverity.INFO,
            "Capture",
            "AudioRecord initialized: state=${initStateLabel()}, session=${record.audioSessionId}, " +
                "rate=${actualSampleRate}Hz, ch=$actualChannelCount, buf=${alignedBufferBytes}B " +
                "(min=${minBuf}B), usages=[MEDIA,GAME,UNKNOWN], source=AudioPlaybackCapture"
        )
        return record
    }

    /**
     * Initializes strictly microphone-only PCM capture (never mixes internal playback).
     */
    @SuppressLint("MissingPermission")
    fun initializeMicrophone(preset: AudioQualityPreset): AudioRecord {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            throw SecurityException("RECORD_AUDIO permission is required to record from the microphone.")
        }

        release()

        val channelMask = if (preset.channels == 1) {
            AudioFormat.CHANNEL_IN_MONO
        } else {
            AudioFormat.CHANNEL_IN_STEREO
        }
        val minBufStereo = AudioRecord.getMinBufferSize(
            preset.sampleRate,
            channelMask,
            AudioFormat.ENCODING_PCM_16BIT
        )
        val useMonoFallback = minBufStereo <= 0 && preset.channels > 1
        val finalChannelMask = if (useMonoFallback) AudioFormat.CHANNEL_IN_MONO else channelMask
        val finalChannels = if (useMonoFallback) 1 else preset.channels
        val minBuf = if (useMonoFallback) {
            AudioRecord.getMinBufferSize(preset.sampleRate, finalChannelMask, AudioFormat.ENCODING_PCM_16BIT)
        } else {
            minBufStereo
        }
        if (minBuf <= 0) {
            throw IllegalStateException("Microphone AudioRecord.getMinBufferSize failed (code=$minBuf)")
        }

        val bytesPerSecond = preset.sampleRate * finalChannels * 2
        val targetBufferBytes = max(minBuf * 4, bytesPerSecond / 2)
        val frameSize = finalChannels * 2
        val alignedBufferBytes = (targetBufferBytes / frameSize) * frameSize
        configuredBufferBytes = alignedBufferBytes

        val record = AudioRecord(
            MediaRecorder.AudioSource.MIC,
            preset.sampleRate,
            finalChannelMask,
            AudioFormat.ENCODING_PCM_16BIT,
            alignedBufferBytes
        )
        if (record.state != AudioRecord.STATE_INITIALIZED) {
            val badState = record.state
            record.release()
            throw IllegalStateException("Microphone AudioRecord failed to initialize (state=$badState).")
        }

        audioRecord = record
        actualSampleRate = record.sampleRate
        actualChannelCount = record.channelCount
        logManager.log(
            LogSeverity.INFO,
            "Capture",
            "Microphone AudioRecord initialized: rate=${actualSampleRate}Hz, ch=$actualChannelCount, buf=${alignedBufferBytes}B, source=MIC"
        )
        return record
    }

    fun start() {
        val record = audioRecord ?: throw IllegalStateException("AudioRecord is not initialized")
        if (record.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
            record.startRecording()
            if (record.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                throw IllegalStateException(
                    "AudioRecord.startRecording() did not enter RECORDSTATE_RECORDING (actual=${recordingStateLabel()})"
                )
            }
            logManager.log(
                LogSeverity.INFO,
                "Capture",
                "AudioRecord started: recordingState=${recordingStateLabel()}"
            )
        }
    }

    /**
     * Uses READ_NON_BLOCKING so Pause/Resume/Stop respond immediately and NO_DATA stalls
     * are accurately detected instead of blocking the capture thread indefinitely.
     */
    fun readNonBlocking(buffer: ShortArray): Int {
        val record = audioRecord ?: return AudioRecord.ERROR_INVALID_OPERATION
        return record.read(buffer, 0, buffer.size, AudioRecord.READ_NON_BLOCKING)
    }

    /**
     * Blocking read intended strictly for a dedicated urgent-audio reader thread.
     * Eliminates polling sleep jitter and wake-up gaps that cause audible skips.
     */
    fun readBlocking(buffer: ShortArray): Int {
        val record = audioRecord ?: return AudioRecord.ERROR_INVALID_OPERATION
        return record.read(buffer, 0, buffer.size, AudioRecord.READ_BLOCKING)
    }

    fun stop() {
        val record = audioRecord ?: return
        try {
            if (record.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                record.stop()
                logManager.log(LogSeverity.DEBUG, "Capture", "AudioRecord stopped (state=${recordingStateLabel()})")
            }
        } catch (e: Exception) {
            logManager.logException("Capture", "AudioRecord stop error", e)
        }
    }

    fun release() {
        val record = audioRecord ?: return
        try {
            if (record.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                record.stop()
            }
        } catch (_: Exception) {
        }
        try {
            record.release()
            logManager.log(LogSeverity.DEBUG, "Capture", "AudioRecord released")
        } catch (e: Exception) {
            logManager.logException("Capture", "AudioRecord release error", e)
        } finally {
            audioRecord = null
            configuredBufferBytes = 0
        }
    }
}
