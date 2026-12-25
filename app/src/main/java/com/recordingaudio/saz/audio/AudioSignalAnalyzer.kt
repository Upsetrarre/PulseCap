package com.recordingaudio.saz.audio

import com.recordingaudio.saz.model.CaptureSignalState
import com.recordingaudio.saz.model.WaveformScrollDirection
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

data class PcmFrameAnalysis(
    val sampleCount: Int,
    val byteCount: Int,
    val rms: Float,
    val rmsDb: Float,
    val peak: Float,
    val isZeroFilled: Boolean,
    val isSilent: Boolean,
    val signalState: CaptureSignalState,
    val dominantFrequencyHz: Float,
    val waveformBars: FloatArray,
    val roundBars: FloatArray = FloatArray(AudioSignalAnalyzer.VN_BAR_COUNT),
    val roundLeftBars: FloatArray = FloatArray(AudioSignalAnalyzer.VN_BAR_COUNT),
    val roundRightBars: FloatArray = FloatArray(AudioSignalAnalyzer.VN_BAR_COUNT),
    val roundBarHues: FloatArray = FloatArray(AudioSignalAnalyzer.VN_BAR_COUNT) { AudioSignalAnalyzer.NEUTRAL_HUE },
    val roundLeftHues: FloatArray = FloatArray(AudioSignalAnalyzer.VN_BAR_COUNT) { AudioSignalAnalyzer.NEUTRAL_HUE },
    val roundRightHues: FloatArray = FloatArray(AudioSignalAnalyzer.VN_BAR_COUNT) { AudioSignalAnalyzer.NEUTRAL_HUE },
    val roundBandLow: FloatArray = FloatArray(AudioSignalAnalyzer.VN_BAR_COUNT),
    val roundBandMid: FloatArray = FloatArray(AudioSignalAnalyzer.VN_BAR_COUNT),
    val roundBandHigh: FloatArray = FloatArray(AudioSignalAnalyzer.VN_BAR_COUNT),
    val roundLeftBandLow: FloatArray = FloatArray(AudioSignalAnalyzer.VN_BAR_COUNT),
    val roundLeftBandMid: FloatArray = FloatArray(AudioSignalAnalyzer.VN_BAR_COUNT),
    val roundLeftBandHigh: FloatArray = FloatArray(AudioSignalAnalyzer.VN_BAR_COUNT),
    val roundRightBandLow: FloatArray = FloatArray(AudioSignalAnalyzer.VN_BAR_COUNT),
    val roundRightBandMid: FloatArray = FloatArray(AudioSignalAnalyzer.VN_BAR_COUNT),
    val roundRightBandHigh: FloatArray = FloatArray(AudioSignalAnalyzer.VN_BAR_COUNT),
    val waveformLeftBars: FloatArray,
    val waveformRightBars: FloatArray,
    val spectrumBars: FloatArray
)

/**
 * Shared real-time PCM analysis processor supplying:
 * - Rolling time-domain mono waveform history (honoring Right-to-Left / Left-to-Right scroll direction)
 * - Genuine separate Left & Right channel time-domain rolling history for Stereo Waveform mode
 *   (never fabricates stereo differences when source is mono)
 * - Dynamically configurable Radix-2 Cooley-Tukey FFT Frequency Spectrum (FFT size, min/max Hz,
 *   sample count, and smoothing)
 * - Honest RMS / dBFS / Peak / SILENCE vs NO_DATA classification
 *
 * Strictly reflects genuine PCM input with zero artificial/synthetic oscillation.
 */
class AudioSignalAnalyzer(
    private val sampleRate: Int = 48000,
    private val channels: Int = 2,
    barCount: Int = 32,
    fftSize: Int = 1024,
    private val silenceThresholdRms: Float = DEFAULT_SILENCE_THRESHOLD_RMS,
    val waveformBarCount: Int = DEFAULT_WAVEFORM_BAR_COUNT,
    minFreqHz: Int = 30,
    maxFreqHz: Int = 18000,
    smoothing: Float = 0.70f,
    scrollDirection: WaveformScrollDirection = WaveformScrollDirection.RIGHT_TO_LEFT,
    windowDurationMs: Int = DEFAULT_WINDOW_DURATION_MS,
    vnBarCount: Int = VN_BAR_COUNT,
    vnSensitivity: Float = VN_SENSITIVITY,
    vnScrollSpeed: Int = VN_SCROLL_SPEED,
    vnSilenceThreshold: Float = VN_SILENCE_THRESHOLD,
    vnSmoothing: Float = VN_SMOOTHING,
    fullColorEnabled: Boolean = false,
    fullColorSmoothing: Float = SeratoRgbMath.DEFAULT_SMOOTHING
) {
    private var activeBarCount: Int = barCount.coerceIn(8, 128)
    private var activeFftSize: Int = normalizeFftSize(fftSize)
    private var activeMinFreqHz: Int = minFreqHz.coerceIn(10, 8000)
    private var activeMaxFreqHz: Int = maxFreqHz.coerceIn(activeMinFreqHz + 100, (sampleRate / 2).coerceAtLeast(activeMinFreqHz + 100))
    private var activeSmoothing: Float = smoothing.coerceIn(0f, 0.95f)
    private var activeScrollDirection: WaveformScrollDirection = scrollDirection
    private var activeWindowDurationMs: Int = windowDurationMs.coerceIn(MIN_WINDOW_DURATION_MS, MAX_WINDOW_DURATION_MS)
    private var activeVnBarCount: Int = vnBarCount.coerceIn(24, 120)
    private var activeVnSensitivity: Float = vnSensitivity.coerceIn(0.2f, 2.0f)
    private var activeVnScrollSpeed: Int = vnScrollSpeed.coerceIn(1, 8)
    private var activeVnSilenceThreshold: Float = vnSilenceThreshold.coerceIn(0.0f, 0.06f)
    private var activeVnSmoothing: Float = vnSmoothing.coerceIn(0.05f, 0.95f)
    private var activeFullColorEnabled: Boolean = fullColorEnabled
    private var activeFullColorSmoothing: Float = fullColorSmoothing.coerceIn(
        SeratoRgbMath.MIN_SMOOTHING,
        SeratoRgbMath.MAX_SMOOTHING
    )

    val barCount: Int get() = activeBarCount
    val fftSize: Int get() = activeFftSize
    val minFreqHz: Int get() = activeMinFreqHz
    val maxFreqHz: Int get() = activeMaxFreqHz
    val smoothing: Float get() = activeSmoothing
    val scrollDirection: WaveformScrollDirection get() = activeScrollDirection
    val windowDurationMs: Int get() = activeWindowDurationMs

    private var window = buildHannWindow(activeFftSize)
    private var real = FloatArray(activeFftSize)
    private var imag = FloatArray(activeFftSize)
    private var magnitudes = FloatArray(activeFftSize / 2)
    private var smoothedBars = FloatArray(activeBarCount) { 0f }

    // High-capacity rolling chronological histories: index 0 = oldest, index last = newest
    private val monoHistory = FloatArray(MAX_HISTORY_SLOTS) { 0f }
    private val leftHistory = FloatArray(MAX_HISTORY_SLOTS) { 0f }
    private val rightHistory = FloatArray(MAX_HISTORY_SLOTS) { 0f }
    // Dedicated RoundBars VN scrolling histories shared by Time-Domain & Stereo modes
    private var vnHistory = FloatArray(activeVnBarCount) { 0f }
    private var vnLeftHistory = FloatArray(activeVnBarCount) { 0f }
    private var vnRightHistory = FloatArray(activeVnBarCount) { 0f }
    private var vnHueHistory = FloatArray(activeVnBarCount) { NEUTRAL_HUE }
    private var vnLeftHueHistory = FloatArray(activeVnBarCount) { NEUTRAL_HUE }
    private var vnRightHueHistory = FloatArray(activeVnBarCount) { NEUTRAL_HUE }
    private var vnLowHistory = FloatArray(activeVnBarCount) { 0f }
    private var vnMidHistory = FloatArray(activeVnBarCount) { 0f }
    private var vnHighHistory = FloatArray(activeVnBarCount) { 0f }
    private var vnLeftLowHistory = FloatArray(activeVnBarCount) { 0f }
    private var vnLeftMidHistory = FloatArray(activeVnBarCount) { 0f }
    private var vnLeftHighHistory = FloatArray(activeVnBarCount) { 0f }
    private var vnRightLowHistory = FloatArray(activeVnBarCount) { 0f }
    private var vnRightMidHistory = FloatArray(activeVnBarCount) { 0f }
    private var vnRightHighHistory = FloatArray(activeVnBarCount) { 0f }
    private var vnSmoothedLevel = 0f
    private var vnLeftSmoothed = 0f
    private var vnRightSmoothed = 0f

    // Dedicated Serato RGB 2048-pt FFT state (safe fallback to 1024 if memory constrained)
    private var seratoFftSize: Int = allocateSeratoFftSize()
    private var seratoWindow: FloatArray = buildHannWindow(seratoFftSize)
    private var seratoReal: FloatArray = FloatArray(seratoFftSize)
    private var seratoImag: FloatArray = FloatArray(seratoFftSize)
    private var seratoLeftRing: FloatArray = FloatArray(seratoFftSize)
    private var seratoRightRing: FloatArray = FloatArray(seratoFftSize)
    private var seratoLeftBins: FloatArray = FloatArray(seratoFftSize / 2)
    private var seratoRightBins: FloatArray = FloatArray(seratoFftSize / 2)
    private var seratoRingPos: Int = 0
    private var seratoLeftPeak: Float = SeratoRgbMath.PEAK_INIT
    private var seratoRightPeak: Float = SeratoRgbMath.PEAK_INIT
    private var seratoSmoothedMono = FloatArray(3)
    private var seratoSmoothedLeft = FloatArray(3)
    private var seratoSmoothedRight = FloatArray(3)
    val effectiveSeratoFftSize: Int get() = seratoFftSize

    private var avgChunkDurationMs: Float = (1024f * 1000f / sampleRate.coerceAtLeast(8000)).coerceIn(4f, 100f)
    private var hasChunkTiming: Boolean = false

    private var lastMonoEnv = 0f
    private var lastLeftEnv = 0f
    private var lastRightEnv = 0f

    // Pending config updated safely from UI/service threads without restarting capture
    @Volatile private var pendingConfig: SpectrumRuntimeConfig? = null

    private data class SpectrumRuntimeConfig(
        val fftSize: Int,
        val minFreqHz: Int,
        val maxFreqHz: Int,
        val barCount: Int,
        val smoothing: Float,
        val scrollDirection: WaveformScrollDirection,
        val windowDurationMs: Int,
        val vnBarCount: Int,
        val vnSensitivity: Float,
        val vnScrollSpeed: Int,
        val vnSilenceThreshold: Float,
        val vnSmoothing: Float,
        val fullColorEnabled: Boolean,
        val fullColorSmoothing: Float
    )

    fun updateRuntimeConfig(
        fftSize: Int = activeFftSize,
        minFreqHz: Int = activeMinFreqHz,
        maxFreqHz: Int = activeMaxFreqHz,
        barCount: Int = activeBarCount,
        smoothing: Float = activeSmoothing,
        scrollDirection: WaveformScrollDirection = activeScrollDirection,
        windowDurationMs: Int = activeWindowDurationMs,
        vnBarCount: Int = activeVnBarCount,
        vnSensitivity: Float = activeVnSensitivity,
        vnScrollSpeed: Int = activeVnScrollSpeed,
        vnSilenceThreshold: Float = activeVnSilenceThreshold,
        vnSmoothing: Float = activeVnSmoothing,
        fullColorEnabled: Boolean = activeFullColorEnabled,
        fullColorSmoothing: Float = activeFullColorSmoothing
    ) {
        pendingConfig = SpectrumRuntimeConfig(
            fftSize = normalizeFftSize(fftSize),
            minFreqHz = minFreqHz.coerceIn(10, 8000),
            maxFreqHz = maxFreqHz.coerceAtLeast(minFreqHz + 100),
            barCount = barCount.coerceIn(8, 128),
            smoothing = smoothing.coerceIn(0f, 0.95f),
            scrollDirection = scrollDirection,
            windowDurationMs = windowDurationMs.coerceIn(MIN_WINDOW_DURATION_MS, MAX_WINDOW_DURATION_MS),
            vnBarCount = vnBarCount.coerceIn(24, 120),
            vnSensitivity = vnSensitivity.coerceIn(0.2f, 2.0f),
            vnScrollSpeed = vnScrollSpeed.coerceIn(1, 8),
            vnSilenceThreshold = vnSilenceThreshold.coerceIn(0.0f, 0.06f),
            vnSmoothing = vnSmoothing.coerceIn(0.05f, 0.95f),
            fullColorEnabled = fullColorEnabled,
            fullColorSmoothing = fullColorSmoothing.coerceIn(
                SeratoRgbMath.MIN_SMOOTHING,
                SeratoRgbMath.MAX_SMOOTHING
            )
        )
    }

    private fun applyPendingConfigIfNeeded() {
        val cfg = pendingConfig ?: return
        pendingConfig = null

        val nyquist = (sampleRate / 2).coerceAtLeast(200)
        val clampedMin = cfg.minFreqHz.coerceIn(10, (nyquist - 100).coerceAtLeast(10))
        val clampedMax = cfg.maxFreqHz.coerceIn(clampedMin + 100, nyquist.coerceAtLeast(clampedMin + 100))

        activeMinFreqHz = clampedMin
        activeMaxFreqHz = clampedMax
        activeSmoothing = cfg.smoothing
        activeScrollDirection = cfg.scrollDirection
        activeWindowDurationMs = cfg.windowDurationMs
        activeVnSensitivity = cfg.vnSensitivity
        activeVnScrollSpeed = cfg.vnScrollSpeed
        activeVnSilenceThreshold = cfg.vnSilenceThreshold
        activeVnSmoothing = cfg.vnSmoothing
        activeFullColorEnabled = cfg.fullColorEnabled
        activeFullColorSmoothing = cfg.fullColorSmoothing

        if (cfg.vnBarCount != activeVnBarCount) {
            activeVnBarCount = cfg.vnBarCount
            vnHistory = FloatArray(activeVnBarCount) { 0f }
            vnLeftHistory = FloatArray(activeVnBarCount) { 0f }
            vnRightHistory = FloatArray(activeVnBarCount) { 0f }
            vnHueHistory = FloatArray(activeVnBarCount) { NEUTRAL_HUE }
            vnLeftHueHistory = FloatArray(activeVnBarCount) { NEUTRAL_HUE }
            vnRightHueHistory = FloatArray(activeVnBarCount) { NEUTRAL_HUE }
            vnLowHistory = FloatArray(activeVnBarCount) { 0f }
            vnMidHistory = FloatArray(activeVnBarCount) { 0f }
            vnHighHistory = FloatArray(activeVnBarCount) { 0f }
            vnLeftLowHistory = FloatArray(activeVnBarCount) { 0f }
            vnLeftMidHistory = FloatArray(activeVnBarCount) { 0f }
            vnLeftHighHistory = FloatArray(activeVnBarCount) { 0f }
            vnRightLowHistory = FloatArray(activeVnBarCount) { 0f }
            vnRightMidHistory = FloatArray(activeVnBarCount) { 0f }
            vnRightHighHistory = FloatArray(activeVnBarCount) { 0f }
        }

        if (cfg.fftSize != activeFftSize) {
            activeFftSize = cfg.fftSize
            window = buildHannWindow(activeFftSize)
            real = FloatArray(activeFftSize)
            imag = FloatArray(activeFftSize)
            magnitudes = FloatArray(activeFftSize / 2)
        }
        if (cfg.barCount != activeBarCount) {
            activeBarCount = cfg.barCount
            smoothedBars = FloatArray(activeBarCount) { 0f }
        }
    }

    fun reset() {
        smoothedBars.fill(0f)
        monoHistory.fill(0f)
        leftHistory.fill(0f)
        rightHistory.fill(0f)
        vnHistory.fill(0f)
        vnLeftHistory.fill(0f)
        vnRightHistory.fill(0f)
        vnHueHistory.fill(NEUTRAL_HUE)
        vnLeftHueHistory.fill(NEUTRAL_HUE)
        vnRightHueHistory.fill(NEUTRAL_HUE)
        vnLowHistory.fill(0f)
        vnMidHistory.fill(0f)
        vnHighHistory.fill(0f)
        vnLeftLowHistory.fill(0f)
        vnLeftMidHistory.fill(0f)
        vnLeftHighHistory.fill(0f)
        vnRightLowHistory.fill(0f)
        vnRightMidHistory.fill(0f)
        vnRightHighHistory.fill(0f)
        seratoLeftRing.fill(0f)
        seratoRightRing.fill(0f)
        seratoLeftBins.fill(0f)
        seratoRightBins.fill(0f)
        seratoRingPos = 0
        seratoLeftPeak = SeratoRgbMath.PEAK_INIT
        seratoRightPeak = SeratoRgbMath.PEAK_INIT
        seratoSmoothedMono.fill(0f)
        seratoSmoothedLeft.fill(0f)
        seratoSmoothedRight.fill(0f)
        vnSmoothedLevel = 0f
        vnLeftSmoothed = 0f
        vnRightSmoothed = 0f
        hasChunkTiming = false
        avgChunkDurationMs = (1024f * 1000f / sampleRate.coerceAtLeast(8000)).coerceIn(4f, 100f)
        lastMonoEnv = 0f
        lastLeftEnv = 0f
        lastRightEnv = 0f
    }

    /**
     * Analyzes interleaved signed 16-bit PCM samples, updating rolling time-domain mono/stereo
     * waveforms and FFT spectrum metrics using the exact same captured PCM buffer.
     */
    fun analyze(
        interleavedSamples: ShortArray,
        sampleCount: Int,
        interpolate: Boolean = true
    ): PcmFrameAnalysis {
        applyPendingConfigIfNeeded()

        if (sampleCount <= 0) {
            return PcmFrameAnalysis(
                sampleCount = 0,
                byteCount = 0,
                rms = 0f,
                rmsDb = MIN_DB,
                peak = 0f,
                isZeroFilled = false,
                isSilent = false,
                signalState = CaptureSignalState.NO_DATA,
                dominantFrequencyHz = 0f,
                waveformBars = FloatArray(waveformBarCount) { 0f },
                roundBars = FloatArray(activeVnBarCount) { 0f },
                roundLeftBars = FloatArray(activeVnBarCount) { 0f },
                roundRightBars = FloatArray(activeVnBarCount) { 0f },
                roundBarHues = FloatArray(activeVnBarCount) { NEUTRAL_HUE },
                roundLeftHues = FloatArray(activeVnBarCount) { NEUTRAL_HUE },
                roundRightHues = FloatArray(activeVnBarCount) { NEUTRAL_HUE },
                roundBandLow = FloatArray(activeVnBarCount) { 0f },
                roundBandMid = FloatArray(activeVnBarCount) { 0f },
                roundBandHigh = FloatArray(activeVnBarCount) { 0f },
                roundLeftBandLow = FloatArray(activeVnBarCount) { 0f },
                roundLeftBandMid = FloatArray(activeVnBarCount) { 0f },
                roundLeftBandHigh = FloatArray(activeVnBarCount) { 0f },
                roundRightBandLow = FloatArray(activeVnBarCount) { 0f },
                roundRightBandMid = FloatArray(activeVnBarCount) { 0f },
                roundRightBandHigh = FloatArray(activeVnBarCount) { 0f },
                waveformLeftBars = FloatArray(waveformBarCount) { 0f },
                waveformRightBars = FloatArray(waveformBarCount) { 0f },
                spectrumBars = FloatArray(activeBarCount) { 0f }
            )
        }

        val ch = channels.coerceAtLeast(1)
        val frames = sampleCount / ch
        var sumSq = 0.0
        var maxAbs = 0f
        var allZero = true

        var monoSumSq = 0.0
        var monoPeak = 0f
        var leftSumSq = 0.0
        var leftPeak = 0f
        var rightSumSq = 0.0
        var rightPeak = 0f

        for (i in 0 until sampleCount) {
            val s = interleavedSamples[i]
            if (s.toInt() != 0) allZero = false
            val norm = s / 32768.0f
            val a = abs(norm)
            if (a > maxAbs) maxAbs = a
            sumSq += (norm * norm).toDouble()
        }

        for (f in 0 until frames) {
            val base = f * ch
            val l = if (base < sampleCount) interleavedSamples[base] / 32768.0f else 0f
            val r = if (ch >= 2 && base + 1 < sampleCount) interleavedSamples[base + 1] / 32768.0f else l
            val m = if (ch >= 2) (l + r) * 0.5f else l

            val al = abs(l)
            val ar = abs(r)
            val am = abs(m)
            if (al > leftPeak) leftPeak = al
            if (ar > rightPeak) rightPeak = ar
            if (am > monoPeak) monoPeak = am
            leftSumSq += (l * l).toDouble()
            rightSumSq += (r * r).toDouble()
            monoSumSq += (m * m).toDouble()
        }

        val rms = sqrt(sumSq / sampleCount).toFloat().coerceIn(0f, 1f)
        val rmsDb = if (rms <= 1e-6f) MIN_DB else (20.0 * log10(rms.toDouble())).toFloat().coerceAtLeast(MIN_DB)
        val isSilent = allZero || rms < silenceThresholdRms
        val signalState = if (isSilent) CaptureSignalState.SILENCE else CaptureSignalState.AUDIO_DETECTED

        // --- True rolling time-domain envelopes (mono + independent L/R stereo channels) ---
        val targetMono = if (allZero || isSilent || frames <= 0) 0f else computePerceptualEnvelope(monoSumSq, frames, monoPeak)
        val targetLeft = if (allZero || isSilent || frames <= 0) 0f else computePerceptualEnvelope(leftSumSq, frames, leftPeak)
        val targetRight = if (ch < 2 || allZero || isSilent || frames <= 0) targetLeft else computePerceptualEnvelope(rightSumSq, frames, rightPeak)

        lastMonoEnv = smoothValue(lastMonoEnv, targetMono, interpolate, WAVEFORM_ATTACK, WAVEFORM_DECAY)
        lastLeftEnv = smoothValue(lastLeftEnv, targetLeft, interpolate, WAVEFORM_ATTACK, WAVEFORM_DECAY)
        lastRightEnv = if (ch < 2) lastLeftEnv else smoothValue(lastRightEnv, targetRight, interpolate, WAVEFORM_ATTACK, WAVEFORM_DECAY)

        if (frames > 0) {
            val chunkMs = (frames * 1000f / sampleRate.coerceAtLeast(8000)).coerceIn(4f, 100f)
            avgChunkDurationMs = if (hasChunkTiming) {
                avgChunkDurationMs * 0.8f + chunkMs * 0.2f
            } else {
                hasChunkTiming = true
                chunkMs
            }
        }

        if (!interpolate && (allZero || isSilent)) {
            monoHistory.fill(0f)
            leftHistory.fill(0f)
            rightHistory.fill(0f)
        } else {
            pushChronological(monoHistory, lastMonoEnv)
            pushChronological(leftHistory, lastLeftEnv)
            pushChronological(rightHistory, if (ch < 2) lastLeftEnv else lastRightEnv)
        }

        val windowChunks = (activeWindowDurationMs / avgChunkDurationMs)
            .coerceIn(2f, MAX_HISTORY_SLOTS.toFloat())
        val orderedMono = orderHistory(resampleWindow(monoHistory, windowChunks, waveformBarCount), activeScrollDirection)
        val orderedLeft = orderHistory(resampleWindow(leftHistory, windowChunks, waveformBarCount), activeScrollDirection)
        val orderedRight = orderHistory(resampleWindow(rightHistory, windowChunks, waveformBarCount), activeScrollDirection)

        // --- RoundBars VN DSP (shared by Time-Domain & Stereo Waveform modes) ---
        val leftRms = if (frames > 0) sqrt(leftSumSq / frames).toFloat().coerceIn(0f, 1f) else 0f
        val rightRms = if (ch < 2) leftRms else if (frames > 0) sqrt(rightSumSq / frames).toFloat().coerceIn(0f, 1f) else 0f
        val vnAlpha = 1f - activeVnSmoothing.coerceIn(0.05f, 0.95f)
        val vnSpeed = activeVnScrollSpeed.coerceIn(1, vnHistory.size)

        vnSmoothedLevel = stepRoundBarsVn(vnHistory, if (allZero) 0f else rms, vnSmoothedLevel, vnAlpha, vnSpeed)
        vnLeftSmoothed = stepRoundBarsVn(vnLeftHistory, if (allZero) 0f else leftRms, vnLeftSmoothed, vnAlpha, vnSpeed)
        vnRightSmoothed = if (ch < 2) {
            System.arraycopy(vnLeftHistory, 0, vnRightHistory, 0, vnLeftHistory.size)
            vnLeftSmoothed
        } else {
            stepRoundBarsVn(vnRightHistory, if (allZero) 0f else rightRms, vnRightSmoothed, vnAlpha, vnSpeed)
        }
        val orderedVn = orderHistory(vnHistory, activeScrollDirection)
        val orderedVnLeft = orderHistory(vnLeftHistory, activeScrollDirection)
        val orderedVnRight = orderHistory(vnRightHistory, activeScrollDirection)

        // --- Configurable Radix-2 FFT Frequency Spectrum ---
        real.fill(0f)
        imag.fill(0f)
        val fftFrames = min(frames, activeFftSize)
        val offsetFrames = max(0, frames - fftFrames)
        for (i in 0 until fftFrames) {
            var mono = 0f
            val baseIdx = (offsetFrames + i) * ch
            for (c in 0 until ch) {
                if (baseIdx + c < sampleCount) {
                    mono += interleavedSamples[baseIdx + c] / 32768.0f
                }
            }
            mono /= ch.toFloat()
            real[i] = mono * window[i]
        }

        computeFft(real, imag)

        var peakBin = 1
        var peakMag = 0f
        val half = activeFftSize / 2
        val invScale = 4.0f / activeFftSize.toFloat()
        for (k in 1 until half) {
            val re = real[k]
            val im = imag[k]
            val mag = sqrt(re * re + im * im) * invScale
            magnitudes[k] = mag
            if (mag > peakMag) {
                peakMag = mag
                peakBin = k
            }
        }

        val dominantHz = if (isSilent || peakMag < 0.0002f) {
            0f
        } else {
            (peakBin.toFloat() * sampleRate.toFloat()) / activeFftSize.toFloat()
        }

        val minFreq = activeMinFreqHz.toDouble().coerceAtLeast(10.0)
        val maxFreq = min(activeMaxFreqHz.toDouble(), sampleRate / 2.0).coerceAtLeast(minFreq + 10.0)
        val binWidth = sampleRate.toDouble() / activeFftSize.toDouble()

        val rawBars = FloatArray(activeBarCount)
        for (b in 0 until activeBarCount) {
            val fLow = minFreq * (maxFreq / minFreq).pow(b.toDouble() / activeBarCount.toDouble())
            val fHigh = minFreq * (maxFreq / minFreq).pow((b + 1).toDouble() / activeBarCount.toDouble())
            val startBin = (fLow / binWidth).toInt().coerceIn(1, half - 1)
            val endBin = (fHigh / binWidth).toInt().coerceIn(startBin, half - 1)

            var maxBand = 0f
            for (k in startBin..endBin) {
                if (magnitudes[k] > maxBand) maxBand = magnitudes[k]
            }
            val db = if (maxBand <= 1e-6f) MIN_DB else (20.0 * log10(maxBand.toDouble())).toFloat()
            val normalized = ((db - SPECTRUM_FLOOR_DB) / (0f - SPECTRUM_FLOOR_DB)).coerceIn(0f, 1f)
            rawBars[b] = if (allZero) 0f else normalized
        }

        // Convert user smoothing [0.0..0.95] into responsive attack/decay factors
        val smoothFactor = activeSmoothing.coerceIn(0f, 0.95f)
        val attackFactor = (1f - smoothFactor * 0.65f).coerceIn(0.20f, 1f)
        val decayFactor = (1f - smoothFactor).coerceIn(0.05f, 1f)

        val outBars = FloatArray(activeBarCount)
        for (b in 0 until activeBarCount) {
            val target = rawBars[b]
            val prev = smoothedBars[b]
            val next = if (!interpolate) {
                target
            } else if (target >= prev) {
                prev + (target - prev) * attackFactor
            } else {
                prev + (target - prev) * decayFactor
            }
            smoothedBars[b] = if (next < 0.002f) 0f else next
            outBars[b] = smoothedBars[b]
        }

        val spectralHue = computeSpectralHue(
            magnitudes = magnitudes,
            fftSize = activeFftSize,
            sampleRate = sampleRate,
            rms = if (allZero) 0f else rms,
            silenceThreshold = activeVnSilenceThreshold
        )
        val vnSpeedHue = activeVnScrollSpeed.coerceIn(1, vnHueHistory.size)
        pushHistoryValue(vnHueHistory, spectralHue, vnSpeedHue)
        pushHistoryValue(vnLeftHueHistory, spectralHue, vnSpeedHue)
        pushHistoryValue(vnRightHueHistory, spectralHue, vnSpeedHue)
        val orderedVnHues = orderHistory(vnHueHistory, activeScrollDirection)
        val orderedVnLeftHues = orderHistory(vnLeftHueHistory, activeScrollDirection)
        val orderedVnRightHues = orderHistory(vnRightHueHistory, activeScrollDirection)

        // --- Serato RGB 3-band 2048-pt live analysis (mono + independent L/R) ---
        if (activeFullColorEnabled) {
            pushSeratoRingSamples(interleavedSamples, sampleCount, ch)
            val gate = if (activeVnSilenceThreshold > 0f) activeVnSilenceThreshold else SeratoRgbMath.NOISE_GATE
            val (atk, rel) = SeratoRgbMath.attackReleaseCoeffs(activeFullColorSmoothing)

            val leftActive = !allZero && leftRms >= gate
            val leftTarget = if (leftActive) {
                val rawL = runSeratoBandFft(seratoLeftRing, seratoLeftBins)
                val fm = maxOf(rawL.low, rawL.mid, rawL.high)
                seratoLeftPeak = if (fm > seratoLeftPeak) {
                    seratoLeftPeak + (fm - seratoLeftPeak) * SeratoRgbMath.PEAK_ATTACK
                } else {
                    seratoLeftPeak + (max(SeratoRgbMath.PEAK_FLOOR, fm) - seratoLeftPeak) * SeratoRgbMath.PEAK_DECAY
                }
                val norm = max(SeratoRgbMath.PEAK_FLOOR, seratoLeftPeak)
                SeratoRgbMath.BandLevels(
                    low = SeratoRgbMath.softCap((rawL.low / norm) * 0.92f * SeratoRgbMath.DEFAULT_SENSITIVITY),
                    mid = SeratoRgbMath.softCap((rawL.mid / norm) * 0.88f * SeratoRgbMath.DEFAULT_SENSITIVITY),
                    high = SeratoRgbMath.softCap((rawL.high / norm) * 0.88f * SeratoRgbMath.DEFAULT_SENSITIVITY)
                )
            } else {
                seratoLeftPeak += (SeratoRgbMath.PEAK_INIT - seratoLeftPeak) * SeratoRgbMath.PEAK_IDLE_DECAY
                SeratoRgbMath.BandLevels(0f, 0f, 0f)
            }

            val rightTarget = if (ch < 2) {
                leftTarget
            } else {
                val rightActive = !allZero && rightRms >= gate
                if (rightActive) {
                    val rawR = runSeratoBandFft(seratoRightRing, seratoRightBins)
                    val fm = maxOf(rawR.low, rawR.mid, rawR.high)
                    seratoRightPeak = if (fm > seratoRightPeak) {
                        seratoRightPeak + (fm - seratoRightPeak) * SeratoRgbMath.PEAK_ATTACK
                    } else {
                        seratoRightPeak + (max(SeratoRgbMath.PEAK_FLOOR, fm) - seratoRightPeak) * SeratoRgbMath.PEAK_DECAY
                    }
                    val norm = max(SeratoRgbMath.PEAK_FLOOR, seratoRightPeak)
                    SeratoRgbMath.BandLevels(
                        low = SeratoRgbMath.softCap((rawR.low / norm) * 0.92f * SeratoRgbMath.DEFAULT_SENSITIVITY),
                        mid = SeratoRgbMath.softCap((rawR.mid / norm) * 0.88f * SeratoRgbMath.DEFAULT_SENSITIVITY),
                        high = SeratoRgbMath.softCap((rawR.high / norm) * 0.88f * SeratoRgbMath.DEFAULT_SENSITIVITY)
                    )
                } else {
                    seratoRightPeak += (SeratoRgbMath.PEAK_INIT - seratoRightPeak) * SeratoRgbMath.PEAK_IDLE_DECAY
                    SeratoRgbMath.BandLevels(0f, 0f, 0f)
                }
            }

            val monoTarget = if (ch < 2) {
                leftTarget
            } else {
                SeratoRgbMath.BandLevels(
                    low = (leftTarget.low + rightTarget.low) * 0.5f,
                    mid = (leftTarget.mid + rightTarget.mid) * 0.5f,
                    high = (leftTarget.high + rightTarget.high) * 0.5f
                )
            }

            smoothTriple(seratoSmoothedLeft, leftTarget, atk, rel)
            smoothTriple(seratoSmoothedRight, rightTarget, atk, rel)
            smoothTriple(seratoSmoothedMono, monoTarget, atk, rel)

            val sp = activeVnScrollSpeed.coerceIn(1, vnLowHistory.size)
            pushHistoryValue(vnLowHistory, seratoSmoothedMono[0], sp)
            pushHistoryValue(vnMidHistory, seratoSmoothedMono[1], sp)
            pushHistoryValue(vnHighHistory, seratoSmoothedMono[2], sp)
            pushHistoryValue(vnLeftLowHistory, seratoSmoothedLeft[0], sp)
            pushHistoryValue(vnLeftMidHistory, seratoSmoothedLeft[1], sp)
            pushHistoryValue(vnLeftHighHistory, seratoSmoothedLeft[2], sp)
            pushHistoryValue(vnRightLowHistory, seratoSmoothedRight[0], sp)
            pushHistoryValue(vnRightMidHistory, seratoSmoothedRight[1], sp)
            pushHistoryValue(vnRightHighHistory, seratoSmoothedRight[2], sp)
        } else {
            val sp = activeVnScrollSpeed.coerceIn(1, vnLowHistory.size)
            pushHistoryValue(vnLowHistory, 0f, sp)
            pushHistoryValue(vnMidHistory, 0f, sp)
            pushHistoryValue(vnHighHistory, 0f, sp)
            pushHistoryValue(vnLeftLowHistory, 0f, sp)
            pushHistoryValue(vnLeftMidHistory, 0f, sp)
            pushHistoryValue(vnLeftHighHistory, 0f, sp)
            pushHistoryValue(vnRightLowHistory, 0f, sp)
            pushHistoryValue(vnRightMidHistory, 0f, sp)
            pushHistoryValue(vnRightHighHistory, 0f, sp)
        }

        val orderedLow = orderHistory(vnLowHistory, activeScrollDirection)
        val orderedMid = orderHistory(vnMidHistory, activeScrollDirection)
        val orderedHigh = orderHistory(vnHighHistory, activeScrollDirection)
        val orderedLeftLow = orderHistory(vnLeftLowHistory, activeScrollDirection)
        val orderedLeftMid = orderHistory(vnLeftMidHistory, activeScrollDirection)
        val orderedLeftHigh = orderHistory(vnLeftHighHistory, activeScrollDirection)
        val orderedRightLow = orderHistory(vnRightLowHistory, activeScrollDirection)
        val orderedRightMid = orderHistory(vnRightMidHistory, activeScrollDirection)
        val orderedRightHigh = orderHistory(vnRightHighHistory, activeScrollDirection)

        return PcmFrameAnalysis(
            sampleCount = sampleCount,
            byteCount = sampleCount * 2,
            rms = rms,
            rmsDb = rmsDb,
            peak = maxAbs.coerceIn(0f, 1f),
            isZeroFilled = allZero,
            isSilent = isSilent,
            signalState = signalState,
            dominantFrequencyHz = dominantHz,
            waveformBars = orderedMono,
            roundBars = orderedVn,
            roundLeftBars = orderedVnLeft,
            roundRightBars = orderedVnRight,
            roundBarHues = orderedVnHues,
            roundLeftHues = orderedVnLeftHues,
            roundRightHues = orderedVnRightHues,
            roundBandLow = orderedLow,
            roundBandMid = orderedMid,
            roundBandHigh = orderedHigh,
            roundLeftBandLow = orderedLeftLow,
            roundLeftBandMid = orderedLeftMid,
            roundLeftBandHigh = orderedLeftHigh,
            roundRightBandLow = orderedRightLow,
            roundRightBandMid = orderedRightMid,
            roundRightBandHigh = orderedRightHigh,
            waveformLeftBars = orderedLeft,
            waveformRightBars = orderedRight,
            spectrumBars = outBars
        )
    }

    private fun allocateSeratoFftSize(): Int {
        return try {
            // Probe preferred 2048 allocation safely
            FloatArray(SeratoRgbMath.PREFERRED_FFT_SIZE)
            SeratoRgbMath.PREFERRED_FFT_SIZE
        } catch (_: OutOfMemoryError) {
            SeratoRgbMath.FALLBACK_FFT_SIZE
        }
    }

    private fun pushSeratoRingSamples(interleavedSamples: ShortArray, sampleCount: Int, ch: Int) {
        val frames = sampleCount / ch
        val n = seratoFftSize
        var pos = seratoRingPos
        for (f in 0 until frames) {
            val base = f * ch
            val l = if (base < sampleCount) interleavedSamples[base] / 32768.0f else 0f
            val r = if (ch >= 2 && base + 1 < sampleCount) interleavedSamples[base + 1] / 32768.0f else l
            seratoLeftRing[pos] = l
            seratoRightRing[pos] = r
            pos++
            if (pos >= n) pos = 0
        }
        seratoRingPos = pos
    }

    private fun runSeratoBandFft(ring: FloatArray, smoothedBins: FloatArray): SeratoRgbMath.BandLevels {
        val n = seratoFftSize
        val pos = seratoRingPos
        for (i in 0 until n) {
            val srcIdx = (pos + i) % n
            seratoReal[i] = ring[srcIdx] * seratoWindow[i]
            seratoImag[i] = 0f
        }
        computeFft(seratoReal, seratoImag)
        val half = n / 2
        val invScale = 4.0f / n.toFloat()
        val binSmooth = SeratoRgbMath.BIN_SMOOTHING
        val invSmooth = 1f - binSmooth
        for (k in 1 until half) {
            val re = seratoReal[k]
            val im = seratoImag[k]
            val mag = sqrt(re * re + im * im) * invScale
            val norm = SeratoRgbMath.magnitudeToWebAudioNorm(mag)
            smoothedBins[k] = smoothedBins[k] * binSmooth + norm * invSmooth
        }
        return SeratoRgbMath.extractRawBands(smoothedBins, n, sampleRate)
    }

    private fun smoothTriple(state: FloatArray, target: SeratoRgbMath.BandLevels, atk: Float, rel: Float) {
        val c0 = if (target.low > state[0]) atk else rel
        val c1 = if (target.mid > state[1]) atk else rel
        val c2 = if (target.high > state[2]) atk else rel
        state[0] = (state[0] + (target.low - state[0]) * c0).coerceIn(0f, 1f)
        state[1] = (state[1] + (target.mid - state[1]) * c1).coerceIn(0f, 1f)
        state[2] = (state[2] + (target.high - state[2]) * c2).coerceIn(0f, 1f)
    }

    private fun pushHistoryValue(history: FloatArray, value: Float, speed: Int) {
        val s = speed.coerceIn(1, history.size)
        System.arraycopy(history, s, history, 0, history.size - s)
        for (i in (history.size - s) until history.size) {
            history[i] = value
        }
    }

    /** Exact roundbars-vn-preset.js DSP step: noise gate -> sensitivity scale -> lerp smoothing -> shift left. */
    private fun stepRoundBarsVn(
        history: FloatArray,
        rawRms: Float,
        prevSmoothed: Float,
        alpha: Float,
        speed: Int
    ): Float {
        val gated = if (rawRms < activeVnSilenceThreshold) 0f else rawRms
        val target = (gated * 3.8f * activeVnSensitivity).coerceIn(0f, 1f)
        var smoothed = prevSmoothed + (target - prevSmoothed) * alpha
        if (smoothed < 0.002f) smoothed = 0f
        val s = speed.coerceIn(1, history.size)
        System.arraycopy(history, s, history, 0, history.size - s)
        for (i in (history.size - s) until history.size) {
            history[i] = smoothed
        }
        return smoothed
    }

    private fun computePerceptualEnvelope(sumSq: Double, frames: Int, peak: Float): Float {
        val segRms = sqrt(sumSq / frames).toFloat()
        val env = (segRms * 0.65f + peak * 0.35f).coerceIn(0f, 1f)
        return sqrt(env).coerceIn(0f, 1f)
    }

    private fun smoothValue(
        prev: Float,
        target: Float,
        interpolate: Boolean,
        attack: Float,
        decay: Float
    ): Float {
        val next = if (!interpolate) {
            target
        } else if (target >= prev) {
            prev + (target - prev) * attack
        } else {
            prev + (target - prev) * decay
        }
        return if (next < 0.004f) 0f else next
    }

    private fun pushChronological(history: FloatArray, sample: Float) {
        if (history.isEmpty()) return
        System.arraycopy(history, 1, history, 0, history.size - 1)
        history[history.size - 1] = sample
    }

    /** Linearly resamples the trailing [windowChunks] chronological samples into [outCount] bars. */
    private fun resampleWindow(history: FloatArray, windowChunks: Float, outCount: Int): FloatArray {
        val out = FloatArray(outCount)
        if (history.isEmpty() || outCount <= 0) return out
        val newestIdx = (history.size - 1).toFloat()
        val span = (windowChunks - 1f).coerceIn(1f, newestIdx)
        val oldestIdx = newestIdx - span
        val denom = (outCount - 1).coerceAtLeast(1).toFloat()
        for (i in 0 until outCount) {
            val pos = (oldestIdx + (i / denom) * span).coerceIn(0f, newestIdx)
            val lo = pos.toInt()
            val hi = (lo + 1).coerceAtMost(history.size - 1)
            val frac = pos - lo
            out[i] = history[lo] + (history[hi] - history[lo]) * frac
        }
        return out
    }

    private fun buildHannWindow(size: Int): FloatArray = FloatArray(size) { i ->
        (0.5 * (1.0 - cos(2.0 * PI * i / (size - 1).coerceAtLeast(1)))).toFloat()
    }

    companion object {
        const val DEFAULT_WAVEFORM_BAR_COUNT = 28
        const val VN_BAR_COUNT = 72
        const val VN_SENSITIVITY = 0.9f
        const val VN_SILENCE_THRESHOLD = 0.015f
        const val VN_SMOOTHING = 0.6f
        const val VN_SCROLL_SPEED = 2
        const val NEUTRAL_HUE = 195f
        const val BASS_HUE = 12f
        const val MID_HUE = 135f
        const val HIGH_HUE = 205f
        const val DEFAULT_WINDOW_DURATION_MS = 600
        const val MIN_WINDOW_DURATION_MS = 200
        const val MAX_WINDOW_DURATION_MS = 1000
        private const val MAX_HISTORY_SLOTS = 128
        const val DEFAULT_SILENCE_THRESHOLD_RMS = 0.0005f // ~ -66 dBFS
        const val MIN_DB = -96f
        const val SPECTRUM_FLOOR_DB = -72f
        private const val WAVEFORM_ATTACK = 0.72f
        private const val WAVEFORM_DECAY = 0.32f

        /**
         * Computes dominant spectral hue [0..360] using circular cos/sin vector blending:
         * - Bass (20..250 Hz) -> 12 deg (red-orange)
         * - Mid (250..2500 Hz) -> 135 deg (green)
         * - High (2500..16000 Hz) -> 205 deg (cyan-blue)
         * Returns [NEUTRAL_HUE] when silent or empty.
         */
        fun computeSpectralHue(
            magnitudes: FloatArray,
            fftSize: Int,
            sampleRate: Int,
            rms: Float,
            silenceThreshold: Float
        ): Float {
            if (rms < silenceThreshold || magnitudes.isEmpty() || fftSize <= 0 || sampleRate <= 0) {
                return NEUTRAL_HUE
            }
            val binHz = sampleRate.toDouble() / fftSize.toDouble()
            var lowSum = 0.0
            var lowCount = 0
            var midSum = 0.0
            var midCount = 0
            var highSum = 0.0
            var highCount = 0

            for (i in magnitudes.indices) {
                val hz = i * binHz
                val v = magnitudes[i].toDouble().coerceAtLeast(0.0)
                if (hz >= 20.0 && hz < 250.0) {
                    lowSum += v; lowCount++
                } else if (hz >= 250.0 && hz < 2500.0) {
                    midSum += v; midCount++
                } else if (hz >= 2500.0 && hz <= 16000.0) {
                    highSum += v; highCount++
                }
            }

            val low = if (lowCount > 0) lowSum / lowCount else 0.0
            val mid = if (midCount > 0) midSum / midCount else 0.0
            val high = if (highCount > 0) highSum / highCount else 0.0
            val total = low + mid + high + 1e-6

            val wLow = low / total
            val wMid = mid / total
            val wHigh = high / total

            val radL = BASS_HUE * PI / 180.0
            val radM = MID_HUE * PI / 180.0
            val radH = HIGH_HUE * PI / 180.0

            val x = wLow * cos(radL) + wMid * cos(radM) + wHigh * cos(radH)
            val y = wLow * sin(radL) + wMid * sin(radM) + wHigh * sin(radH)
            var hue = (kotlin.math.atan2(y, x) * 180.0 / PI).toFloat()
            if (hue < 0f) hue += 360f
            return hue
        }

        fun normalizeFftSize(raw: Int): Int {
            return when {
                raw <= 256 -> 256
                raw <= 512 -> 512
                raw <= 1024 -> 1024
                raw <= 2048 -> 2048
                else -> 4096
            }
        }

        /**
         * Orders a chronological history ([oldest .. newest]) for rendering:
         * - RIGHT_TO_LEFT: newest enters on RIGHT, moves toward LEFT ([oldest .. newest])
         * - LEFT_TO_RIGHT: newest enters on LEFT, moves toward RIGHT ([newest .. oldest])
         */
        fun orderHistory(chronological: FloatArray, direction: WaveformScrollDirection): FloatArray {
            val n = chronological.size
            val out = FloatArray(n)
            if (direction == WaveformScrollDirection.RIGHT_TO_LEFT) {
                System.arraycopy(chronological, 0, out, 0, n)
            } else {
                for (i in 0 until n) {
                    out[i] = chronological[n - 1 - i]
                }
            }
            return out
        }

        /**
         * Parses little-endian 16-bit signed PCM bytes into ShortArray samples.
         */
        fun parseLittleEndianPcm16(bytes: ByteArray, byteCount: Int): ShortArray {
            val sampleCount = (byteCount.coerceAtLeast(0)) / 2
            val shorts = ShortArray(sampleCount)
            for (i in 0 until sampleCount) {
                val lo = bytes[i * 2].toInt() and 0xFF
                val hi = bytes[i * 2 + 1].toInt()
                shorts[i] = ((hi shl 8) or lo).toShort()
            }
            return shorts
        }

        /**
         * Fast iterative in-place radix-2 Cooley-Tukey FFT.
         * Requires `real.size` to be a power of 2.
         */
        fun computeFft(real: FloatArray, imag: FloatArray) {
            val n = real.size
            require(n > 0 && (n and (n - 1)) == 0) { "FFT size must be a power of 2, got $n" }

            var j = 0
            for (i in 1 until n) {
                var bit = n ushr 1
                while ((j and bit) != 0) {
                    j = j xor bit
                    bit = bit ushr 1
                }
                j = j xor bit
                if (i < j) {
                    val tr = real[i]; real[i] = real[j]; real[j] = tr
                    val ti = imag[i]; imag[i] = imag[j]; imag[j] = ti
                }
            }

            var len = 2
            while (len <= n) {
                val ang = -2.0 * PI / len
                val wLenR = cos(ang).toFloat()
                val wLenI = sin(ang).toFloat()
                var i = 0
                while (i < n) {
                    var wR = 1f
                    var wI = 0f
                    val halfLen = len ushr 1
                    for (k in 0 until halfLen) {
                        val uR = real[i + k]
                        val uI = imag[i + k]
                        val vR = real[i + k + halfLen] * wR - imag[i + k + halfLen] * wI
                        val vI = real[i + k + halfLen] * wI + imag[i + k + halfLen] * wR
                        real[i + k] = uR + vR
                        imag[i + k] = uI + vI
                        real[i + k + halfLen] = uR - vR
                        imag[i + k + halfLen] = uI - vI
                        val nextWr = wR * wLenR - wI * wLenI
                        wI = wR * wLenI + wI * wLenR
                        wR = nextWr
                    }
                    i += len
                }
                len = len shl 1
            }
        }
    }
}
