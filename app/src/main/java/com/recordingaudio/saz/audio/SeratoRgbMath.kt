package com.recordingaudio.saz.audio

import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Pure JVM implementation of the Serato RGB 3-band spectral color pipeline
 * calibrated directly from waveform-dj-serato_b0b1e10e.html:
 * - Palette: Low #FF1C30, Mid #1AE076, High #18A8FF
 * - 2-pole RC time-domain crossover (180 Hz / 2600 Hz) for linear RMS band energy
 *   without Web Audio log-dB bass clipping or FFT bin-count imbalance
 * - Power contrast weighting + lowBoost + purifyColor floor cut (62%)
 * - Vertical 3-stop gradient colors: tip (bass-pulled) -> core (treble-pulled) -> tip
 */
object SeratoRgbMath {
    const val LOW_R = 255
    const val LOW_G = 28
    const val LOW_B = 48

    const val MID_R = 26
    const val MID_G = 224
    const val MID_B = 118

    const val HIGH_R = 24
    const val HIGH_G = 168
    const val HIGH_B = 255

    const val LOW_COLOR_ARGB: Int = (0xFF shl 24) or (LOW_R shl 16) or (LOW_G shl 8) or LOW_B
    const val MID_COLOR_ARGB: Int = (0xFF shl 24) or (MID_R shl 16) or (MID_G shl 8) or MID_B
    const val HIGH_COLOR_ARGB: Int = (0xFF shl 24) or (HIGH_R shl 16) or (HIGH_G shl 8) or HIGH_B

    const val LOW_MAX_HZ = 180.0
    const val MID_MAX_HZ = 2600.0
    const val HIGH_MAX_HZ = 14500.0

    // Web Audio AnalyserNode defaults (-100 dB .. -30 dB, smoothingTimeConstant = 0.25)
    const val DB_MIN = -100f
    const val DB_MAX = -30f
    const val BIN_SMOOTHING = 0.25f

    const val PREFERRED_FFT_SIZE = 2048
    const val FALLBACK_FFT_SIZE = 1024

    const val DEFAULT_CONTRAST = 2.9f
    const val MIN_CONTRAST = 1.0f
    const val MAX_CONTRAST = 5.0f

    const val DEFAULT_LOW_BOOST = 1.15f
    const val MIN_LOW_BOOST = 0.50f
    const val MAX_LOW_BOOST = 2.50f

    const val DEFAULT_SMOOTHING = 0.10f
    const val MIN_SMOOTHING = 0.05f
    const val MAX_SMOOTHING = 0.92f

    const val DEFAULT_SENSITIVITY = 1.10f
    const val NOISE_GATE = 0.01f
    const val PEAK_INIT = 0.55f
    const val PEAK_FLOOR = 0.28f
    const val RC_PEAK_INIT = 0.25f
    const val RC_PEAK_FLOOR = 0.08f
    const val RC_BAND_SCALE = 0.96f
    const val PEAK_ATTACK = 0.22f
    const val PEAK_DECAY = 0.008f
    const val PEAK_IDLE_DECAY = 0.01f

    data class BandLevels(val low: Float, val mid: Float, val high: Float)

    data class BandWeights(
        val wL: Float,
        val wM: Float,
        val wH: Float,
        val adjL: Float,
        val adjH: Float
    )

    data class GradientColors(val tipArgb: Int, val coreArgb: Int)

    fun magnitudeToWebAudioNorm(linearMag: Float): Float {
        if (linearMag <= 1e-6f) return 0f
        val db = 20f * log10(linearMag)
        return ((db - DB_MIN) / (DB_MAX - DB_MIN)).coerceIn(0f, 1f)
    }

    fun softCap(v: Float): Float {
        if (v <= 0f) return 0f
        if (v <= 0.78f) return v
        return min(0.99f, 0.78f + 0.21f * (1f - exp(-(v - 0.78f) * 2.2f)))
    }

    fun extractRawBands(
        normBins: FloatArray,
        fftSize: Int,
        sampleRate: Int
    ): BandLevels {
        val bins = normBins.size
        if (bins <= 1 || fftSize <= 0 || sampleRate <= 0) {
            return BandLevels(0f, 0f, 0f)
        }
        val binHz = (sampleRate * 0.5) / bins.toDouble()
        var lSum = 0.0
        var lPeak = 0.0
        var lCount = 0
        var mSum = 0.0
        var mPeak = 0.0
        var mCount = 0
        var hSum = 0.0
        var hPeak = 0.0
        var hCount = 0

        for (fi in 1 until bins) {
            val hz = fi * binHz
            val fv = normBins[fi].toDouble().coerceIn(0.0, 1.0)
            when {
                hz <= LOW_MAX_HZ -> {
                    lSum += fv * fv
                    if (fv > lPeak) lPeak = fv
                    lCount++
                }
                hz <= MID_MAX_HZ -> {
                    mSum += fv * fv
                    if (fv > mPeak) mPeak = fv
                    mCount++
                }
                hz <= HIGH_MAX_HZ -> {
                    hSum += fv * fv
                    if (fv > hPeak) hPeak = fv
                    hCount++
                }
            }
        }

        val lRms = if (lCount > 0) sqrt(lSum / lCount) else 0.0
        val mRms = if (mCount > 0) sqrt(mSum / mCount) else 0.0
        val hRms = if (hCount > 0) sqrt(hSum / hCount) else 0.0

        val lOut = (lRms * 0.65 + lPeak * 0.35).toFloat().coerceIn(0f, 1f)
        val mOut = (mRms * 0.72 + mPeak * 0.28).toFloat().coerceIn(0f, 1f)
        val hOut = (hRms * 0.74 + hPeak * 0.26).toFloat().coerceIn(0f, 1f)
        return BandLevels(lOut, mOut, hOut)
    }

    fun getBandWeights(
        low: Float,
        mid: Float,
        high: Float,
        contrast: Float = DEFAULT_CONTRAST,
        lowBoost: Float = DEFAULT_LOW_BOOST
    ): BandWeights {
        val adjL = max(0.0001f, low.coerceAtLeast(0f) * lowBoost.coerceAtLeast(0.1f))
        val adjM = max(0.0001f, mid.coerceAtLeast(0f))
        val adjH = max(0.0001f, high.coerceAtLeast(0f))
        val p = max(1.0f, contrast).toDouble()
        val eL = adjL.toDouble().pow(p)
        val eM = adjM.toDouble().pow(p)
        val eH = adjH.toDouble().pow(p)
        val sum = eL + eM + eH + 0.00001
        return BandWeights(
            wL = (eL / sum).toFloat(),
            wM = (eM / sum).toFloat(),
            wH = (eH / sum).toFloat(),
            adjL = adjL.coerceIn(0f, 1f),
            adjH = adjH.coerceIn(0f, 1f)
        )
    }

    fun purifyColorRgb(r: Float, g: Float, b: Float): Triple<Int, Int, Int> {
        val maxC = maxOf(r, g, b, 1f)
        val minC = minOf(r, g, b)
        val floorCut = minC * 0.62f
        val pr = max(0f, r - floorCut)
        val pg = max(0f, g - floorCut)
        val pb = max(0f, b - floorCut)
        val pMax = maxOf(pr, pg, pb, 1f)
        val targetPeak = min(255f, max(210f, maxC * 1.12f))
        val scale = targetPeak / pMax
        return Triple(
            (pr * scale).roundToInt().coerceIn(0, 255),
            (pg * scale).roundToInt().coerceIn(0, 255),
            (pb * scale).roundToInt().coerceIn(0, 255)
        )
    }

    fun packArgb(r: Int, g: Int, b: Int, alpha: Int = 255): Int =
        ((alpha and 0xFF) shl 24) or ((r and 0xFF) shl 16) or ((g and 0xFF) shl 8) or (b and 0xFF)

    fun computeGradientColors(
        low: Float,
        mid: Float,
        high: Float,
        contrast: Float = DEFAULT_CONTRAST,
        lowBoost: Float = DEFAULT_LOW_BOOST,
        alpha: Int = 240
    ): GradientColors {
        val bw = getBandWeights(low, mid, high, contrast, lowBoost)
        val mr = bw.wL * LOW_R + bw.wM * MID_R + bw.wH * HIGH_R
        val mg = bw.wL * LOW_G + bw.wM * MID_G + bw.wH * HIGH_G
        val mb = bw.wL * LOW_B + bw.wM * MID_B + bw.wH * HIGH_B
        val (br, bg, bb) = purifyColorRgb(mr, mg, mb)

        val (tr, tg, tb) = purifyColorRgb(
            br * 0.55f + LOW_R * (0.45f * bw.adjL),
            bg * 0.55f + LOW_G * (0.45f * bw.adjL),
            bb * 0.55f + LOW_B * (0.45f * bw.adjL)
        )
        val (cr, cg, cb) = purifyColorRgb(
            br * 0.50f + HIGH_R * (0.50f * bw.adjH + 0.15f),
            bg * 0.50f + HIGH_G * (0.50f * bw.adjH + 0.15f),
            bb * 0.50f + HIGH_B * (0.50f * bw.adjH + 0.15f)
        )
        return GradientColors(
            tipArgb = packArgb(tr, tg, tb, alpha),
            coreArgb = packArgb(cr, cg, cb, alpha)
        )
    }

    fun spectrumBandArgb(freqHz: Double): Int = when {
        freqHz <= LOW_MAX_HZ -> LOW_COLOR_ARGB
        freqHz <= MID_MAX_HZ -> MID_COLOR_ARGB
        else -> HIGH_COLOR_ARGB
    }

    fun attackReleaseCoeffs(smoothing: Float): Pair<Float, Float> {
        val smoothF = smoothing.coerceIn(MIN_SMOOTHING, MAX_SMOOTHING)
        val atk = min(0.95f, (1f - smoothF) * 1.5f)
        val rel = max(0.08f, (1f - smoothF) * 0.6f)
        return atk to rel
    }
}

/**
 * Phase-clean Linkwitz-Riley 4th-order (24 dB/oct) 3-band crossover using cascaded
 * Butterworth biquads (Q = 0.7071): Low <= 180 Hz, Mid 180..2600 Hz, High > 2600 Hz.
 * Avoids both Web Audio log-dB bass clipping and the subtractive 2-pole RC phase leak
 * (where 100-140 Hz bass incorrectly bled higher into mid than low).
 */
class Serato3BandCrossover(sampleRate: Int) {
    private val safeSr = sampleRate.coerceAtLeast(8000).toDouble()
    private val lpLow1 = Biquad(isHighPass = false, SeratoRgbMath.LOW_MAX_HZ, safeSr)
    private val lpLow2 = Biquad(isHighPass = false, SeratoRgbMath.LOW_MAX_HZ, safeSr)
    private val hpLow1 = Biquad(isHighPass = true, SeratoRgbMath.LOW_MAX_HZ, safeSr)
    private val hpLow2 = Biquad(isHighPass = true, SeratoRgbMath.LOW_MAX_HZ, safeSr)
    private val lpMid1 = Biquad(isHighPass = false, SeratoRgbMath.MID_MAX_HZ, safeSr)
    private val lpMid2 = Biquad(isHighPass = false, SeratoRgbMath.MID_MAX_HZ, safeSr)
    private val hpHigh1 = Biquad(isHighPass = true, SeratoRgbMath.MID_MAX_HZ, safeSr)
    private val hpHigh2 = Biquad(isHighPass = true, SeratoRgbMath.MID_MAX_HZ, safeSr)

    fun reset() {
        lpLow1.reset(); lpLow2.reset()
        hpLow1.reset(); hpLow2.reset()
        lpMid1.reset(); lpMid2.reset()
        hpHigh1.reset(); hpHigh2.reset()
    }

    fun processInterleaved(
        interleavedSamples: ShortArray,
        sampleCount: Int,
        channels: Int,
        channelIndex: Int
    ): SeratoRgbMath.BandLevels {
        val ch = channels.coerceAtLeast(1)
        val chIdx = channelIndex.coerceIn(0, ch - 1)
        val frames = sampleCount / ch
        if (frames <= 0) return SeratoRgbMath.BandLevels(0f, 0f, 0f)

        var sumLow = 0.0
        var sumMid = 0.0
        var sumHigh = 0.0

        for (f in 0 until frames) {
            val idx = f * ch + chIdx
            val sample = if (idx < sampleCount) interleavedSamples[idx] / 32768.0 else 0.0

            val lowBand = lpLow2.step(lpLow1.step(sample))
            val aboveLow = hpLow2.step(hpLow1.step(sample))
            val midBand = lpMid2.step(lpMid1.step(aboveLow))
            val highBand = hpHigh2.step(hpHigh1.step(aboveLow))

            sumLow += lowBand * lowBand
            sumMid += midBand * midBand
            sumHigh += highBand * highBand
        }

        val count = frames.toDouble()
        return SeratoRgbMath.BandLevels(
            low = sqrt(sumLow / count).toFloat(),
            mid = sqrt(sumMid / count).toFloat(),
            high = sqrt(sumHigh / count).toFloat()
        )
    }

    private class Biquad(isHighPass: Boolean, cutoffHz: Double, sampleRate: Double) {
        private val b0: Double
        private val b1: Double
        private val b2: Double
        private val a1: Double
        private val a2: Double
        private var x1 = 0.0
        private var x2 = 0.0
        private var y1 = 0.0
        private var y2 = 0.0

        init {
            val safeFc = cutoffHz.coerceIn(20.0, sampleRate * 0.45)
            val w0 = 2.0 * PI * safeFc / sampleRate
            val cw = kotlin.math.cos(w0)
            val sw = kotlin.math.sin(w0)
            val alpha = sw / (2.0 * 0.7071067811865476)
            val a0 = 1.0 + alpha
            if (isHighPass) {
                b0 = (1.0 + cw) * 0.5 / a0
                b1 = -(1.0 + cw) / a0
                b2 = (1.0 + cw) * 0.5 / a0
            } else {
                b0 = (1.0 - cw) * 0.5 / a0
                b1 = (1.0 - cw) / a0
                b2 = (1.0 - cw) * 0.5 / a0
            }
            a1 = -2.0 * cw / a0
            a2 = (1.0 - alpha) / a0
        }

        fun reset() {
            x1 = 0.0; x2 = 0.0; y1 = 0.0; y2 = 0.0
        }

        fun step(x: Double): Double {
            val y = b0 * x + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2
            x2 = x1; x1 = x; y2 = y1; y1 = y
            return y
        }
    }
}
