package com.recordingaudio.saz.audio

import com.recordingaudio.saz.model.CaptureSignalState
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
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
    val spectrumBars: FloatArray
)

/**
 * Shared real-time PCM analysis processor supplying:
 * - Time-domain amplitude-over-time waveform bars (for main UI & floating compact waveform)
 * - RMS / dBFS / Peak / silence vs NO_DATA classification
 * - Radix-2 Cooley-Tukey FFT dominant frequency metric (for diagnostics & tests)
 *
 * Strictly reflects genuine PCM input:
 * - Zero artificial/synthetic oscillation
 * - Resets cleanly to 0f when stopped or when no data arrives
 * - Separates SILENCE (valid zero/near-zero PCM buffers) from NO_DATA (zero samples received)
 */
class AudioSignalAnalyzer(
    private val sampleRate: Int = 48000,
    private val channels: Int = 2,
    val barCount: Int = 32,
    val fftSize: Int = 1024,
    private val silenceThresholdRms: Float = DEFAULT_SILENCE_THRESHOLD_RMS,
    val waveformBarCount: Int = DEFAULT_WAVEFORM_BAR_COUNT
) {
    private val window = FloatArray(fftSize) { i ->
        // Hann window minimizes spectral leakage
        (0.5 * (1.0 - cos(2.0 * PI * i / (fftSize - 1)))).toFloat()
    }
    private val real = FloatArray(fftSize)
    private val imag = FloatArray(fftSize)
    private val magnitudes = FloatArray(fftSize / 2)
    private val smoothedBars = FloatArray(barCount) { 0f }
    private val smoothedWaveform = FloatArray(waveformBarCount) { 0f }
    private val rawWaveform = FloatArray(waveformBarCount) { 0f }

    fun reset() {
        smoothedBars.fill(0f)
        smoothedWaveform.fill(0f)
        rawWaveform.fill(0f)
    }

    /**
     * Analyzes interleaved signed 16-bit PCM samples, updating both time-domain
     * waveform bars and diagnostic signal/FFT metrics.
     */
    fun analyze(
        interleavedSamples: ShortArray,
        sampleCount: Int,
        interpolate: Boolean = true
    ): PcmFrameAnalysis {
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
                spectrumBars = FloatArray(barCount) { 0f }
            )
        }

        val ch = channels.coerceAtLeast(1)
        val frames = sampleCount / ch
        var sumSq = 0.0
        var maxAbs = 0f
        var allZero = true

        for (i in 0 until sampleCount) {
            val s = interleavedSamples[i]
            if (s.toInt() != 0) allZero = false
            val norm = s / 32768.0f
            val a = abs(norm)
            if (a > maxAbs) maxAbs = a
            sumSq += (norm * norm).toDouble()
        }

        val rms = sqrt(sumSq / sampleCount).toFloat().coerceIn(0f, 1f)
        val rmsDb = if (rms <= 1e-6f) MIN_DB else (20.0 * log10(rms.toDouble())).toFloat().coerceAtLeast(MIN_DB)
        val isSilent = allZero || rms < silenceThresholdRms
        val signalState = if (isSilent) CaptureSignalState.SILENCE else CaptureSignalState.AUDIO_DETECTED

        // --- Time-domain compact waveform envelope (never alters PCM passed to encoder) ---
        rawWaveform.fill(0f)
        if (!allZero && !isSilent && frames > 0) {
            for (b in 0 until waveformBarCount) {
                val startFrame = (b * frames) / waveformBarCount
                val endFrame = max(startFrame + 1, ((b + 1) * frames) / waveformBarCount).coerceAtMost(frames)
                var segPeak = 0f
                var segSumSq = 0.0
                var segCount = 0
                for (f in startFrame until endFrame) {
                    var mono = 0f
                    val baseIdx = f * ch
                    for (c in 0 until ch) {
                        if (baseIdx + c < sampleCount) {
                            mono += interleavedSamples[baseIdx + c] / 32768.0f
                        }
                    }
                    mono /= ch.toFloat()
                    val a = abs(mono)
                    if (a > segPeak) segPeak = a
                    segSumSq += (mono * mono).toDouble()
                    segCount++
                }
                val segRms = if (segCount > 0) sqrt(segSumSq / segCount).toFloat() else 0f
                // Blend RMS and peak so transients stay crisp without harsh clipping
                val env = (segRms * 0.65f + segPeak * 0.35f).coerceIn(0f, 1f)
                // Gentle square-root perceptual curve keeps quiet passages readable
                rawWaveform[b] = sqrt(env).coerceIn(0f, 1f)
            }
        }

        val outWaveform = FloatArray(waveformBarCount)
        for (b in 0 until waveformBarCount) {
            val target = rawWaveform[b]
            val prev = smoothedWaveform[b]
            val next = if (!interpolate) {
                target
            } else if (target >= prev) {
                prev + (target - prev) * WAVEFORM_ATTACK
            } else {
                prev + (target - prev) * WAVEFORM_DECAY
            }
            smoothedWaveform[b] = if (next < 0.004f) 0f else next
            outWaveform[b] = smoothedWaveform[b]
        }

        // --- Diagnostic FFT analysis (never alters PCM passed to encoder) ---
        real.fill(0f)
        imag.fill(0f)
        val fftFrames = min(frames, fftSize)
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

        // In-place radix-2 Cooley-Tukey FFT
        computeFft(real, imag)

        // Compute single-sided magnitude spectrum (compensated for Hann window gain ~0.5)
        var peakBin = 1
        var peakMag = 0f
        val half = fftSize / 2
        val invScale = 4.0f / fftSize.toFloat()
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
            (peakBin.toFloat() * sampleRate.toFloat()) / fftSize.toFloat()
        }

        // Map FFT bins logarithmically across 30 Hz .. min(18 kHz, Nyquist)
        val minFreq = 30.0
        val maxFreq = min(18000.0, sampleRate / 2.0)
        val binWidth = sampleRate.toDouble() / fftSize.toDouble()

        val rawBars = FloatArray(barCount)
        for (b in 0 until barCount) {
            val fLow = minFreq * (maxFreq / minFreq).pow(b.toDouble() / barCount.toDouble())
            val fHigh = minFreq * (maxFreq / minFreq).pow((b + 1).toDouble() / barCount.toDouble())
            var startBin = (fLow / binWidth).toInt().coerceIn(1, half - 1)
            var endBin = (fHigh / binWidth).toInt().coerceIn(startBin, half - 1)
            if (endBin < startBin) endBin = startBin

            var maxBand = 0f
            for (k in startBin..endBin) {
                if (magnitudes[k] > maxBand) maxBand = magnitudes[k]
            }
            val db = if (maxBand <= 1e-6f) MIN_DB else (20.0 * log10(maxBand.toDouble())).toFloat()
            val normalized = ((db - SPECTRUM_FLOOR_DB) / (0f - SPECTRUM_FLOOR_DB)).coerceIn(0f, 1f)
            rawBars[b] = if (allZero) 0f else normalized
        }

        // Smooth attack/decay ONLY between actual PCM frames
        val outBars = FloatArray(barCount)
        for (b in 0 until barCount) {
            val target = rawBars[b]
            val prev = smoothedBars[b]
            val next = if (!interpolate) {
                target
            } else if (target >= prev) {
                prev + (target - prev) * ATTACK_FACTOR
            } else {
                prev + (target - prev) * DECAY_FACTOR
            }
            smoothedBars[b] = if (next < 0.002f) 0f else next
            outBars[b] = smoothedBars[b]
        }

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
            waveformBars = outWaveform,
            spectrumBars = outBars
        )
    }

    companion object {
        const val DEFAULT_WAVEFORM_BAR_COUNT = 28
        const val DEFAULT_SILENCE_THRESHOLD_RMS = 0.0005f // ~ -66 dBFS
        const val MIN_DB = -96f
        const val SPECTRUM_FLOOR_DB = -72f
        private const val ATTACK_FACTOR = 0.65f
        private const val DECAY_FACTOR = 0.25f
        private const val WAVEFORM_ATTACK = 0.72f
        private const val WAVEFORM_DECAY = 0.30f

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

            // Bit-reversal permutation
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

            // Butterfly stages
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
