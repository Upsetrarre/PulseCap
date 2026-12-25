package com.recordingaudio.saz

import com.recordingaudio.saz.audio.AudioEncoderManager
import com.recordingaudio.saz.audio.AudioSignalAnalyzer
import com.recordingaudio.saz.audio.FlacStreamEncoder
import com.recordingaudio.saz.audio.SeratoRgbMath
import com.recordingaudio.saz.audio.Mp3StreamEncoder
import com.recordingaudio.saz.audio.PureFlacWriter
import com.recordingaudio.saz.data.PresetJsonCodec
import com.recordingaudio.saz.data.PresetValidationResult
import com.recordingaudio.saz.logging.BugReportGenerator
import com.recordingaudio.saz.logging.CrashHandler
import com.recordingaudio.saz.logging.LogManager
import com.recordingaudio.saz.model.AnimationPreset
import com.recordingaudio.saz.model.AudioQualityPreset
import com.recordingaudio.saz.model.CaptureDiagnostics
import com.recordingaudio.saz.model.CaptureSessionState
import com.recordingaudio.saz.model.CaptureSignalState
import com.recordingaudio.saz.model.FrequencyUnit
import com.recordingaudio.saz.model.LogEntity
import com.recordingaudio.saz.model.RecordingSnapshot
import com.recordingaudio.saz.model.RecordingState
import com.recordingaudio.saz.model.StorageInfo
import com.recordingaudio.saz.model.UserSettings
import com.recordingaudio.saz.model.VisualizationSettings
import com.recordingaudio.saz.model.WaveformScrollDirection
import com.recordingaudio.saz.overlay.FloatingControlManager
import com.recordingaudio.saz.storage.RecordingFileManager
import android.view.Surface
import com.recordingaudio.saz.ui.AppScreen
import com.recordingaudio.saz.ui.components.MainWaveformDefaults
import com.recordingaudio.saz.ui.components.MotionParallaxMath
import com.recordingaudio.saz.ui.components.TILT_DEADZONE
import com.recordingaudio.saz.ui.components.TILT_MAX_OFFSET_PX
import com.recordingaudio.saz.ui.components.TILT_SENSITIVITY
import com.recordingaudio.saz.ui.components.TILT_SMOOTHING
import com.recordingaudio.saz.ui.components.clampParallaxOffset
import com.recordingaudio.saz.ui.components.computeTiltOffset
import com.recordingaudio.saz.ui.components.remapMotionAxes
import com.recordingaudio.saz.ui.theme.MAX_BOX_BRIGHTNESS
import com.recordingaudio.saz.ui.theme.MIN_BOX_BRIGHTNESS
import com.recordingaudio.saz.ui.theme.hsvToColor
import com.recordingaudio.saz.update.UpdateChecker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sin

class PulseCapCoreUnitTest {

    private fun generateStereoSine(freqHz: Double, sampleRate: Int, frames: Int, amplitude: Double): ShortArray {
        val pcm = ShortArray(frames * 2)
        for (i in 0 until frames) {
            val s = (sin(2.0 * PI * freqHz * i / sampleRate) * amplitude * 32767.0).toInt().toShort()
            pcm[i * 2] = s
            pcm[i * 2 + 1] = s
        }
        return pcm
    }

    @Test
    fun qualityPresets_accuratelyDistinguishLosslessAndLossy() {
        assertTrue(AudioQualityPreset.LOSSLESS.isLossless)
        assertEquals("FLAC", AudioQualityPreset.LOSSLESS.codecLabel)

        assertFalse(AudioQualityPreset.HIGH.isLossless)
        assertEquals("MP3", AudioQualityPreset.HIGH.codecLabel)
        assertEquals(320, AudioQualityPreset.HIGH.bitrateKbps)

        assertFalse(AudioQualityPreset.SAVE_STORAGE.isLossless)
        assertEquals("Opus", AudioQualityPreset.SAVE_STORAGE.codecLabel)
        assertEquals(96, AudioQualityPreset.SAVE_STORAGE.bitrateKbps)
    }

    @Test
    fun stateMachine_enforcesValidLifecycleAndBlocksDuplicates() {
        assertTrue(RecordingState.canTransition(RecordingState.IDLE, RecordingState.STARTING))
        assertTrue(RecordingState.canTransition(RecordingState.STARTING, RecordingState.RECORDING))
        assertTrue(RecordingState.canTransition(RecordingState.RECORDING, RecordingState.PAUSED))
        assertTrue(RecordingState.canTransition(RecordingState.PAUSED, RecordingState.RECORDING))
        assertTrue(RecordingState.canTransition(RecordingState.RECORDING, RecordingState.STOPPING))
        assertTrue(RecordingState.canTransition(RecordingState.PAUSED, RecordingState.STOPPING))
        assertTrue(RecordingState.canTransition(RecordingState.STOPPING, RecordingState.IDLE))

        // Invalid / duplicate transitions must be rejected
        assertFalse(RecordingState.canTransition(RecordingState.RECORDING, RecordingState.STARTING))
        assertFalse(RecordingState.canTransition(RecordingState.PAUSED, RecordingState.STARTING))
        assertFalse(RecordingState.canTransition(RecordingState.IDLE, RecordingState.PAUSED))
        assertFalse(RecordingState.canTransition(RecordingState.IDLE, RecordingState.RECORDING))
        assertFalse(RecordingState.canTransition(RecordingState.STOPPING, RecordingState.RECORDING))
    }

    @Test
    fun pcm16Parser_decodesLittleEndianSignedSamples() {
        val bytes = byteArrayOf(
            0x00, 0x00,             // 0
            0x01, 0x00,             // 1
            0xFF.toByte(), 0xFF.toByte(), // -1
            0x00, 0x40,             // 16384
            0x00, 0x80.toByte()     // -32768
        )
        val shorts = AudioSignalAnalyzer.parseLittleEndianPcm16(bytes, bytes.size)
        assertEquals(5, shorts.size)
        assertEquals(0.toShort(), shorts[0])
        assertEquals(1.toShort(), shorts[1])
        assertEquals((-1).toShort(), shorts[2])
        assertEquals(16384.toShort(), shorts[3])
        assertEquals((-32768).toShort(), shorts[4])
    }

    @Test
    fun signalAnalyzer_distinguishesNoDataSilenceAndAudioDetected() {
        val analyzer = AudioSignalAnalyzer(sampleRate = 48000, channels = 2, barCount = 32, fftSize = 1024)

        // 1. Zero samples => NO_DATA (never SILENCE)
        val noData = analyzer.analyze(ShortArray(0), 0, interpolate = false)
        assertEquals(CaptureSignalState.NO_DATA, noData.signalState)
        assertFalse(noData.isZeroFilled)
        assertFalse(noData.isSilent)
        assertEquals(0L, noData.sampleCount.toLong())
        assertTrue(noData.spectrumBars.all { it == 0f })

        // 2. Zero-filled PCM buffer => SILENCE (never NO_DATA)
        val silenceBuf = ShortArray(2048)
        val silence = analyzer.analyze(silenceBuf, silenceBuf.size, interpolate = false)
        assertEquals(CaptureSignalState.SILENCE, silence.signalState)
        assertTrue(silence.isZeroFilled)
        assertTrue(silence.isSilent)
        assertEquals(0f, silence.rms, 0.0001f)
        assertEquals(0f, silence.peak, 0.0001f)
        assertEquals(AudioSignalAnalyzer.MIN_DB, silence.rmsDb, 0.01f)
        assertTrue(silence.spectrumBars.all { it == 0f })

        // 3. 440 Hz tone at 0.5 amplitude => AUDIO_DETECTED
        val tone440 = generateStereoSine(440.0, 48000, 1024, 0.5)
        val detected = analyzer.analyze(tone440, tone440.size, interpolate = false)
        assertEquals(CaptureSignalState.AUDIO_DETECTED, detected.signalState)
        assertFalse(detected.isZeroFilled)
        assertFalse(detected.isSilent)
        // Theoretical RMS of sine wave with amplitude A is A / sqrt(2) ≈ 0.3536 (-9.03 dBFS)
        assertEquals(0.3536f, detected.rms, 0.02f)
        assertEquals(0.5f, detected.peak, 0.01f)
        assertTrue("Expected RMS dBFS near -9 dB, got ${detected.rmsDb}", detected.rmsDb in -10.5f..-7.5f)
        assertTrue("Expected non-zero spectrum energy", detected.spectrumBars.any { it > 0.2f })
    }

    @Test
    fun signalAnalyzer_fftDetects440HzAnd2000HzSweepShift() {
        val analyzer = AudioSignalAnalyzer(sampleRate = 48000, channels = 2, barCount = 32, fftSize = 1024)
        val binResolution = 48000f / 1024f // ~46.875 Hz

        val lowTone = generateStereoSine(440.0, 48000, 1024, 0.6)
        val lowRes = analyzer.analyze(lowTone, lowTone.size, interpolate = false)
        assertTrue(
            "Expected 440 Hz dominant frequency within 1 bin (~47 Hz), got ${lowRes.dominantFrequencyHz}",
            abs(lowRes.dominantFrequencyHz - 440f) <= binResolution
        )
        val lowPeakBar = lowRes.spectrumBars.indices.maxByOrNull { lowRes.spectrumBars[it] } ?: -1

        val highTone = generateStereoSine(2000.0, 48000, 1024, 0.6)
        val highRes = analyzer.analyze(highTone, highTone.size, interpolate = false)
        assertTrue(
            "Expected 2000 Hz dominant frequency within 1 bin (~47 Hz), got ${highRes.dominantFrequencyHz}",
            abs(highRes.dominantFrequencyHz - 2000f) <= binResolution
        )
        val highPeakBar = highRes.spectrumBars.indices.maxByOrNull { highRes.spectrumBars[it] } ?: -1

        assertTrue(
            "Spectrum peak bar should move higher from 440 Hz ($lowPeakBar) to 2000 Hz ($highPeakBar)",
            highPeakBar > lowPeakBar
        )
    }

    @Test
    fun signalAnalyzer_resetAndLowPerfNoInterpolationBehaveCleanly() {
        val analyzer = AudioSignalAnalyzer(sampleRate = 48000, channels = 2, barCount = 32, fftSize = 1024)
        val tone = generateStereoSine(1000.0, 48000, 1024, 0.7)

        // With interpolation enabled, first frame scales by ATTACK_FACTOR (0.65)
        val interpFirst = analyzer.analyze(tone, tone.size, interpolate = true)
        val maxInterp = interpFirst.spectrumBars.maxOrNull() ?: 0f

        analyzer.reset()
        // Without interpolation (low-perf / immediate snapshot), peak bar reflects full raw magnitude
        val rawFirst = analyzer.analyze(tone, tone.size, interpolate = false)
        val maxRaw = rawFirst.spectrumBars.maxOrNull() ?: 0f
        assertTrue("Uninterpolated peak ($maxRaw) should exceed attacked first frame ($maxInterp)", maxRaw > maxInterp)

        // After reset + silence, all bars must return strictly to 0f (no ghost animation)
        analyzer.reset()
        val zeroed = analyzer.analyze(ShortArray(2048), 2048, interpolate = true)
        assertTrue(zeroed.spectrumBars.all { it == 0f })
    }

    @Test
    fun flacStreamEncoder_tracksInputAndOutputBytesAndProducesValidHeader() {
        val temp = File.createTempFile("pulsecap_test_", ".flac")
        try {
            val sampleRate = 48000
            val channels = 2
            val frames = 2400
            val pcm = generateStereoSine(440.0, sampleRate, frames, 0.5)

            val encoder = FlacStreamEncoder(temp, sampleRate, channels, logManager = null)
            encoder.open()
            encoder.writePcm(pcm, pcm.size)
            val stats = encoder.finalize()

            val expectedInputBytes = pcm.size * 2L
            assertEquals(expectedInputBytes, encoder.inputBytes)
            assertEquals(expectedInputBytes, stats.inputBytes)
            assertTrue("FLAC output bytes must be positive", stats.outputBytes > 42L)
            assertEquals(stats.fileSizeBytes, stats.outputBytes)

            val verification = AudioEncoderManager.verifyFileFormat(temp, "flac")
            assertTrue("FLAC magic header must verify: ${verification.details}", verification.isValid)

            val bytes = temp.readBytes()
            assertEquals('f'.code.toByte(), bytes[0])
            assertEquals('L'.code.toByte(), bytes[1])
            assertEquals('a'.code.toByte(), bytes[2])
            assertEquals('C'.code.toByte(), bytes[3])
            assertEquals(0x80.toByte(), bytes[4])
            assertEquals(34.toByte(), bytes[7])

            val encodedSamples =
                ((bytes[21].toLong() and 0x0FL) shl 32) or
                    ((bytes[22].toLong() and 0xFFL) shl 24) or
                    ((bytes[23].toLong() and 0xFFL) shl 16) or
                    ((bytes[24].toLong() and 0xFFL) shl 8) or
                    (bytes[25].toLong() and 0xFFL)
            assertEquals(frames.toLong(), encodedSamples)
        } finally {
            temp.delete()
        }
    }

    @Test
    fun pureFlacWriter_liveBytesWrittenIncreasesDuringWrite() {
        val temp = File.createTempFile("pulsecap_writer_", ".flac")
        try {
            val pcm = generateStereoSine(880.0, 48000, 4096, 0.4)
            val writer = PureFlacWriter(temp, sampleRate = 48000, channels = 2)
            writer.open()
            val afterHeader = writer.bytesWritten
            assertTrue(afterHeader >= 42L)
            writer.writeInterleavedPcm(pcm, pcm.size)
            val afterFrame = writer.bytesWritten
            assertTrue("bytesWritten should grow after writing PCM frames", afterFrame > afterHeader)
            val finalSize = writer.finish()
            assertEquals(finalSize, writer.bytesWritten)
        } finally {
            temp.delete()
        }
    }

    @Test
    fun mp3StreamEncoder_tracksInputOutputBytesAndProducesValidMpegFrames() {
        val temp = File.createTempFile("pulsecap_test_", ".mp3")
        try {
            val sampleRate = 48000
            val channels = 2
            val frames = 4800
            val pcm = generateStereoSine(440.0, sampleRate, frames, 0.5)

            val encoder = Mp3StreamEncoder(
                outputFile = temp,
                sampleRate = sampleRate,
                channels = channels,
                bitrateKbps = 320,
                logManager = null
            )
            encoder.open()
            encoder.writePcm(pcm, pcm.size)
            val stats = encoder.finalize()

            val expectedInputBytes = pcm.size * 2L
            assertEquals(expectedInputBytes, encoder.inputBytes)
            assertEquals(expectedInputBytes, stats.inputBytes)
            assertTrue("MP3 file should be non-empty", stats.fileSizeBytes > 100L)
            assertEquals(stats.fileSizeBytes, stats.outputBytes)
            val verification = AudioEncoderManager.verifyFileFormat(temp, "mp3")
            assertTrue("MP3 frame sync header must verify: ${verification.details}", verification.isValid)
        } finally {
            temp.delete()
        }
    }

    @Test
    fun formatVerifier_rejectsMismatchedExtension() {
        val fakeMp3 = File.createTempFile("fake_", ".mp3")
        try {
            fakeMp3.writeText("NOT_AN_MP3_FILE_JUST_TEXT")
            val result = AudioEncoderManager.verifyFileFormat(fakeMp3, "mp3")
            assertFalse(result.isValid)
        } finally {
            fakeMp3.delete()
        }
    }

    @Test
    fun rmsCalculator_distinguishesSilenceFromSignal() {
        val analyzer = AudioSignalAnalyzer(sampleRate = 48000, channels = 2, barCount = 32, fftSize = 1024)
        val silence = ShortArray(256)
        val silenceResult = analyzer.analyze(silence, silence.size, interpolate = false)
        assertEquals(0f, silenceResult.rms, 0.0001f)
        assertEquals(0f, silenceResult.peak, 0.0001f)

        val tone = ShortArray(256) { 16384 }
        val signalResult = analyzer.analyze(tone, tone.size, interpolate = false)
        assertEquals(0.5f, signalResult.rms, 0.01f)
        assertEquals(0.5f, signalResult.peak, 0.01f)
        assertTrue("Expected AUDIO_DETECTED, got ${signalResult.signalState}", signalResult.signalState == CaptureSignalState.AUDIO_DETECTED)
    }

    @Test
    fun logCsvFormatter_properlyEscapesSpecialCharacters() {
        val entries = listOf(
            LogEntity(
                id = 1,
                timestampMs = 1700000000000L,
                severity = "INFO",
                component = "Encoder",
                message = "Initialized \"FLAC\", 48kHz\nReady"
            )
        )
        val csv = LogManager.formatLogsAsCsv(entries)
        assertTrue(csv.startsWith("timestamp,severity,component,message\n"))
        assertTrue(csv.contains("\"Initialized \"\"FLAC\"\", 48kHz\nReady\""))
    }

    @Test
    fun logSingleLineFormatter_matchesExpectedUidPidTidFormat() {
        val ts = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", java.util.Locale.US).apply {
            timeZone = java.util.TimeZone.getTimeZone("UTC")
        }.parse("2026-12-26 05:22:43.419")!!.time
        val entry = LogEntity(
            id = 7,
            timestampMs = ts,
            severity = "WARN",
            component = "BitmapFactory",
            message = "Null Options, creating a new one.",
            uid = 10944,
            pid = 22484,
            tid = 22529
        )
        val formatted = LogManager.formatSingleLogLine(
            entry = entry,
            timeZone = java.util.TimeZone.getTimeZone("UTC")
        )
        assertEquals(
            "[2026-12-26 05:22:43.419 Uid(value=10944):22484:22529 W/BitmapFactory]Null Options, creating a new one.",
            formatted
        )
    }

    @Test
    fun fileManagerHelpers_formatAndSanitizeCorrectly() {
        assertEquals("my_capture_01", RecordingFileManager.sanitizeFileBaseName("my/capture:01"))
        assertEquals("00:05", RecordingFileManager.formatDuration(5_400L))
        assertEquals("01:02:03", RecordingFileManager.formatDuration((3600 + 120 + 3) * 1000L))
        assertEquals("2.00 MB", RecordingFileManager.formatFileSize(2L * 1024L * 1024L))
    }

    @Test
    fun signalAnalyzer_waveformBarsReflectRealAudioSilenceAndReset() {
        val barCount = 28
        val analyzer = AudioSignalAnalyzer(
            sampleRate = 48000,
            channels = 2,
            barCount = 32,
            fftSize = 1024,
            waveformBarCount = barCount
        )

        val noData = analyzer.analyze(ShortArray(0), 0, interpolate = false)
        assertEquals(barCount, noData.waveformBars.size)
        assertTrue(noData.waveformBars.all { it == 0f })

        val silence = analyzer.analyze(ShortArray(2048), 2048, interpolate = false)
        assertEquals(barCount, silence.waveformBars.size)
        assertTrue(silence.waveformBars.all { it == 0f })

        val tone = generateStereoSine(440.0, 48000, 1024, 0.6)
        val raw = analyzer.analyze(tone, tone.size, interpolate = false)
        assertEquals(barCount, raw.waveformBars.size)
        assertTrue("Expected positive waveform bars for real audio", raw.waveformBars.any { it > 0.25f })
        assertTrue("Waveform bars must stay normalized in [0, 1]", raw.waveformBars.all { it in 0f..1f })

        analyzer.reset()
        val attacked = analyzer.analyze(tone, tone.size, interpolate = true)
        val rawMax = raw.waveformBars.maxOrNull() ?: 0f
        val attackedMax = attacked.waveformBars.maxOrNull() ?: 0f
        assertTrue("Smoothed first frame ($attackedMax) should be lower than raw ($rawMax)", attackedMax < rawMax)

        analyzer.reset()
        val afterResetSilence = analyzer.analyze(ShortArray(2048), 2048, interpolate = true)
        assertTrue(afterResetSilence.waveformBars.all { it == 0f })
    }

    @Test
    fun floatingControlHelpers_radialOffsetsFaceInward() {
        val radius = 64f
        val rightOffsets = FloatingControlManager.computeRadialOffsets(isRightSide = true, radiusPx = radius)
        val leftOffsets = FloatingControlManager.computeRadialOffsets(isRightSide = false, radiusPx = radius)

        assertEquals(4, rightOffsets.size)
        assertEquals(4, leftOffsets.size)

        rightOffsets.forEach { (dx, dy) ->
            assertTrue("Right-side button should face inward (dx < 0), got $dx", dx < 0f)
            assertEquals(radius.toDouble(), hypot(dx.toDouble(), dy.toDouble()), 0.5)
        }
        leftOffsets.forEach { (dx, dy) ->
            assertTrue("Left-side button should face inward (dx > 0), got $dx", dx > 0f)
            assertEquals(radius.toDouble(), hypot(dx.toDouble(), dy.toDouble()), 0.5)
        }
    }

    @Test
    fun floatingControlHelpers_clampBubblePositionStaysWithinBounds() {
        val topLeft = FloatingControlManager.clampBubblePosition(
            x = -50,
            y = -20,
            bubbleSizePx = 100,
            screenWidthPx = 1080,
            screenHeightPx = 2400,
            marginPx = 16,
            topInsetPx = 72
        )
        assertEquals(16 to 72, topLeft)

        val bottomRight = FloatingControlManager.clampBubblePosition(
            x = 2000,
            y = 3000,
            bubbleSizePx = 100,
            screenWidthPx = 1080,
            screenHeightPx = 2400,
            marginPx = 16,
            topInsetPx = 72
        )
        assertEquals(964 to 2284, bottomRight)

        val inside = FloatingControlManager.clampBubblePosition(
            x = 400,
            y = 900,
            bubbleSizePx = 100,
            screenWidthPx = 1080,
            screenHeightPx = 2400,
            marginPx = 16,
            topInsetPx = 72
        )
        assertEquals(400 to 900, inside)
    }

    @Test
    fun floatingControlHelpers_dragDetectionRespectsTouchSlop() {
        assertFalse(FloatingControlManager.isDragGesture(dx = 0f, dy = 0f, touchSlop = 16))
        assertFalse(FloatingControlManager.isDragGesture(dx = 9f, dy = 10f, touchSlop = 16)) // ~13.45 <= 16
        assertTrue(FloatingControlManager.isDragGesture(dx = 12f, dy = 12f, touchSlop = 16)) // ~16.97 > 16
        assertTrue(FloatingControlManager.isDragGesture(dx = -20f, dy = 0f, touchSlop = 16))
    }

    @Test
    fun floatingControlHelpers_radialButtonsDoNotOverlap() {
        val radius = FloatingControlManager.RADIAL_RADIUS_DP.toFloat()
        val hitDiameter = FloatingControlManager.ACTION_BTN_HIT_SIZE_DP.toDouble()
        val right = FloatingControlManager.computeRadialOffsets(isRightSide = true, radiusPx = radius)
        val left = FloatingControlManager.computeRadialOffsets(isRightSide = false, radiusPx = radius)

        listOf(right, left).forEach { offsets ->
            for (i in offsets.indices) {
                for (j in i + 1 until offsets.size) {
                    val dist = hypot(
                        (offsets[i].first - offsets[j].first).toDouble(),
                        (offsets[i].second - offsets[j].second).toDouble()
                    )
                    assertTrue(
                        "Adjacent radial buttons ($i, $j) overlap: dist=$dist < hitDiameter=$hitDiameter",
                        dist >= hitDiameter + 4.0
                    )
                }
            }
        }
    }

    @Test
    fun floatingControlHelpers_bubbleAndWaveformDockIndependentlyWithinSafeBounds() {
        val bounds = FloatingControlManager.SafeBounds(left = 24, top = 88, right = 1056, bottom = 2320)
        val margin = 16

        // Bubble always docks to nearest horizontal edge respecting cutout/system-bar insets
        val bubbleLeft = FloatingControlManager.computeBubbleDockTarget(
            x = 260, y = 40, viewWidthPx = 104, viewHeightPx = 104, bounds = bounds, marginPx = margin
        )
        assertEquals(24 + margin, bubbleLeft.first)
        assertEquals(88 + margin, bubbleLeft.second)

        val bubbleRight = FloatingControlManager.computeBubbleDockTarget(
            x = 760, y = 2400, viewWidthPx = 104, viewHeightPx = 104, bounds = bounds, marginPx = margin
        )
        assertEquals(1056 - 104 - margin, bubbleRight.first)
        assertEquals(2320 - 104 - margin, bubbleRight.second)

        // Waveform always docks smoothly to the nearest safe edge even when released in the interior
        val waveNearTopRight = FloatingControlManager.computeWaveformDockTarget(
            x = 630, y = 130, viewWidthPx = 380, viewHeightPx = 120,
            bounds = bounds, marginPx = margin, dockThresholdPx = 96
        )
        assertEquals(1056 - 380 - margin, waveNearTopRight.first)
        assertEquals(88 + margin, waveNearTopRight.second)

        // minX=40, maxX=660, minY=104, maxY=2184 -> distLeft=300 is nearest edge
        val waveInterior = FloatingControlManager.computeWaveformDockTarget(
            x = 340, y = 900, viewWidthPx = 380, viewHeightPx = 120,
            bounds = bounds, marginPx = margin, dockThresholdPx = 96
        )
        assertEquals(24 + margin to 900, waveInterior)
    }

    @Test
    fun recordingSnapshot_decouplesLiveCapturePreviewFromRecordingState() {
        val preview = RecordingSnapshot(
            state = RecordingState.IDLE,
            isCaptureActive = true,
            isFloatingWaveformVisible = true
        )
        assertTrue(preview.isCaptureActive)
        assertFalse(preview.isRecordingActive)
        assertFalse(preview.isRecordingPaused)
        assertTrue(preview.isFloatingWaveformVisible)

        val recording = preview.copy(state = RecordingState.RECORDING)
        assertTrue(recording.isCaptureActive)
        assertTrue(recording.isRecordingActive)
        assertFalse(recording.isRecordingPaused)

        val paused = recording.copy(state = RecordingState.PAUSED)
        assertTrue(paused.isCaptureActive)
        assertFalse(paused.isRecordingActive)
        assertTrue(paused.isRecordingPaused)
    }

    @Test
    fun mainWaveformDefaults_areProminentAndLargerThanFloatingPill() {
        assertTrue(
            "Main waveform default height (${MainWaveformDefaults.DEFAULT_HEIGHT}) should be >= 120 dp",
            MainWaveformDefaults.DEFAULT_HEIGHT.value >= 120f
        )
        assertTrue(
            "Main waveform default height should exceed compact floating waveform (60 dp)",
            MainWaveformDefaults.DEFAULT_HEIGHT.value > 75f
        )
    }

    @Test
    fun signalAnalyzer_scrollDirectionOrdersHistoryOppositely() {
        val barCount = 12
        val analyzer = AudioSignalAnalyzer(
            sampleRate = 48000,
            channels = 2,
            barCount = 32,
            fftSize = 1024,
            waveformBarCount = barCount,
            scrollDirection = WaveformScrollDirection.RIGHT_TO_LEFT
        )
        val tone = generateStereoSine(440.0, 48000, 1024, 0.7)

        // RIGHT_TO_LEFT: newest sample enters on the RIGHT edge (last index)
        val rtlResult = analyzer.analyze(tone, tone.size, interpolate = false)
        assertTrue("Expected newest sample on right edge for RTL", rtlResult.waveformBars.last() > 0.25f)
        assertEquals(0f, rtlResult.waveformBars.first(), 0.0001f)

        // Switch live to LEFT_TO_RIGHT without resetting history: newest sample moves to LEFT edge (index 0)
        analyzer.updateRuntimeConfig(scrollDirection = WaveformScrollDirection.LEFT_TO_RIGHT)
        val ltrResult = analyzer.analyze(tone, tone.size, interpolate = false)
        assertTrue("Expected newest sample on left edge for LTR", ltrResult.waveformBars.first() > 0.25f)
        assertEquals(0f, ltrResult.waveformBars.last(), 0.0001f)
    }

    @Test
    fun signalAnalyzer_stereoWaveformSeparatesChannelsAndHandlesMono() {
        val barCount = 16
        val stereoAnalyzer = AudioSignalAnalyzer(
            sampleRate = 48000,
            channels = 2,
            barCount = 32,
            fftSize = 1024,
            waveformBarCount = barCount
        )
        // Left channel loud sine, right channel strictly silent
        val frames = 1024
        val leftOnlyPcm = ShortArray(frames * 2)
        for (i in 0 until frames) {
            leftOnlyPcm[i * 2] = (sin(2.0 * PI * 440.0 * i / 48000.0) * 0.75 * 32767.0).toInt().toShort()
            leftOnlyPcm[i * 2 + 1] = 0
        }
        val stereoRes = stereoAnalyzer.analyze(leftOnlyPcm, leftOnlyPcm.size, interpolate = false)
        val maxLeft = stereoRes.waveformLeftBars.maxOrNull() ?: 0f
        val maxRight = stereoRes.waveformRightBars.maxOrNull() ?: 0f
        assertTrue("Expected strong left channel bar, got $maxLeft", maxLeft > 0.3f)
        assertEquals("Expected silent right channel bar", 0f, maxRight, 0.0001f)

        // Mono input must keep left and right bars identical (no fabricated stereo)
        val monoAnalyzer = AudioSignalAnalyzer(
            sampleRate = 48000,
            channels = 1,
            barCount = 32,
            fftSize = 1024,
            waveformBarCount = barCount
        )
        val monoPcm = ShortArray(frames) { i ->
            (sin(2.0 * PI * 440.0 * i / 48000.0) * 0.6 * 32767.0).toInt().toShort()
        }
        val monoRes = monoAnalyzer.analyze(monoPcm, monoPcm.size, interpolate = false)
        assertTrue(monoRes.waveformLeftBars.contentEquals(monoRes.waveformRightBars))
        assertTrue("Expected non-zero mono waveform bar", monoRes.waveformLeftBars.any { it > 0.25f })
    }

    @Test
    fun signalAnalyzer_dynamicSpectrumConfigAppliesLive() {
        val analyzer = AudioSignalAnalyzer(sampleRate = 48000, channels = 2, barCount = 32, fftSize = 1024)
        analyzer.updateRuntimeConfig(
            fftSize = 2048,
            minFreqHz = 100,
            maxFreqHz = 8000,
            barCount = 24,
            smoothing = 0.5f
        )
        val tone = generateStereoSine(1000.0, 48000, 2048, 0.6)
        val res = analyzer.analyze(tone, tone.size, interpolate = false)

        assertEquals(2048, analyzer.fftSize)
        assertEquals(100, analyzer.minFreqHz)
        assertEquals(8000, analyzer.maxFreqHz)
        assertEquals(24, analyzer.barCount)
        assertEquals(0.5f, analyzer.smoothing, 0.001f)
        assertEquals(24, res.spectrumBars.size)
        assertTrue("Expected AUDIO_DETECTED after live config change", res.signalState == CaptureSignalState.AUDIO_DETECTED)
        assertTrue("Expected non-zero spectrum energy after live config change", res.spectrumBars.any { it > 0.2f })
    }

    @Test
    fun visualizationSettings_formatFrequencyRespectsHzAndKhzUnits() {
        assertEquals("500Hz", VisualizationSettings.formatFrequency(500, FrequencyUnit.HZ))
        assertEquals("1500Hz", VisualizationSettings.formatFrequency(1500, FrequencyUnit.HZ))
        assertEquals("500Hz", VisualizationSettings.formatFrequency(500, FrequencyUnit.KHZ))
        assertEquals("1kHz", VisualizationSettings.formatFrequency(1000, FrequencyUnit.KHZ))
        assertEquals("2.5kHz", VisualizationSettings.formatFrequency(2500, FrequencyUnit.KHZ))
    }

    @Test
    fun signalAnalyzer_windowDurationControlsResampledTrail() {
        val barCount = 28
        val tone = generateStereoSine(440.0, 48000, 1024, 0.75) // ~21.33 ms/chunk
        val silence = ShortArray(2048)

        val shortWindow = AudioSignalAnalyzer(
            sampleRate = 48000,
            channels = 2,
            barCount = 32,
            fftSize = 1024,
            waveformBarCount = barCount,
            scrollDirection = WaveformScrollDirection.RIGHT_TO_LEFT,
            windowDurationMs = 200
        )
        val longWindow = AudioSignalAnalyzer(
            sampleRate = 48000,
            channels = 2,
            barCount = 32,
            fftSize = 1024,
            waveformBarCount = barCount,
            scrollDirection = WaveformScrollDirection.RIGHT_TO_LEFT,
            windowDurationMs = 1000
        )

        // Push a single loud impulse, then 20 silent chunks (~427 ms elapsed at 21.33 ms/chunk)
        shortWindow.analyze(tone, tone.size, interpolate = true)
        longWindow.analyze(tone, tone.size, interpolate = true)

        var shortLast = shortWindow.analyze(silence, silence.size, interpolate = true)
        var longLast = longWindow.analyze(silence, silence.size, interpolate = true)
        repeat(19) {
            shortLast = shortWindow.analyze(silence, silence.size, interpolate = true)
            longLast = longWindow.analyze(silence, silence.size, interpolate = true)
        }

        assertEquals(200, shortWindow.windowDurationMs)
        assertEquals(1000, longWindow.windowDurationMs)
        val shortEnergy = shortLast.waveformBars.sum()
        val longEnergy = longLast.waveformBars.sum()
        assertTrue(
            "Short 200ms window ($shortEnergy) should retain far less energy than 1000ms window ($longEnergy) after ~427ms",
            shortEnergy < longEnergy * 0.2f
        )
        assertTrue("Long 1000ms window should still retain impulse after ~427ms, got $longEnergy", longEnergy > 0.2f)
    }

    @Test
    fun updateChecker_comparesSemverAndValidatesRepoSlug() {
        assertTrue(UpdateChecker.isNewerVersion("v0.2.2", "0.2.1"))
        assertTrue(UpdateChecker.isNewerVersion("1.0.0", "0.9.9"))
        assertFalse(UpdateChecker.isNewerVersion("0.2.1", "0.2.1"))
        assertFalse(UpdateChecker.isNewerVersion("v0.2.1-beta", "0.2.1"))

        assertTrue(UpdateChecker.isValidRepoSlug("Upsetrarre/PulseCap"))
        assertFalse(UpdateChecker.isValidRepoSlug("https://evil.com/a/b"))
        assertFalse(UpdateChecker.isValidRepoSlug("invalid-slug"))

        assertEquals(
            "https://github.com/Upsetrarre/PulseCap/releases/",
            UpdateChecker.safeReleaseUrl("https://evil.com/fake.apk", "Upsetrarre/PulseCap")
        )
    }

    @Test
    fun floatingControlHelpers_animationTimingScalesWithPreset() {
        val high = FloatingControlManager.animationTimingForPreset(AnimationPreset.HIGH)
        val better = FloatingControlManager.animationTimingForPreset(AnimationPreset.BETTER)
        val save = FloatingControlManager.animationTimingForPreset(AnimationPreset.SAVE_POWER)

        assertTrue(high.openDurationMs > better.openDurationMs)
        assertTrue(better.openDurationMs > save.openDurationMs)
        assertTrue(high.closeDurationMs > better.closeDurationMs)
        assertTrue(better.closeDurationMs > save.closeDurationMs)
        assertFalse(save.overshoot)
        assertEquals(0L, save.staggerMs)
    }

    @Test
    fun captureSessionState_followsIdleWaitingCapturingTimeoutTransitions() {
        val timeout = CaptureSessionState.DEFAULT_IDLE_TIMEOUT_MS
        assertEquals(
            CaptureSessionState.IDLE,
            CaptureSessionState.evaluate(false, RecordingState.IDLE, false, 0L)
        )
        assertEquals(
            CaptureSessionState.WAITING_SIGNAL,
            CaptureSessionState.evaluate(true, RecordingState.IDLE, false, 1000L)
        )
        assertEquals(
            CaptureSessionState.CAPTURING,
            CaptureSessionState.evaluate(true, RecordingState.IDLE, true, 1000L)
        )
        assertEquals(
            CaptureSessionState.CAPTURING,
            CaptureSessionState.evaluate(true, RecordingState.RECORDING, false, timeout + 5000L)
        )
        assertEquals(
            CaptureSessionState.IDLE_TIMEOUT,
            CaptureSessionState.evaluate(true, RecordingState.IDLE, false, timeout)
        )
        assertEquals(300, CaptureSessionState.remainingIdleSeconds(0L, timeout))
        assertEquals(0, CaptureSessionState.remainingIdleSeconds(timeout + 1000L, timeout))
    }

    @Test
    fun logManager_rotatesBoundedMax5FilesAndKeepsTotalSizeUnder2MB() {
        val tempDir = File.createTempFile("log_rot_", "").apply { delete(); mkdirs() }
        try {
            val active = File(tempDir, LogManager.ACTIVE_LOG_FILE)
            repeat(8) {
                active.writeBytes(ByteArray(128))
                LogManager.rotateFilesIfNeeded(tempDir, maxFiles = 5, maxFileBytes = 64L)
            }
            val files = tempDir.listFiles()?.toList().orEmpty()
            assertTrue("Expected at most 4 rotated backups when active rotated, got ${files.size}", files.size <= LogManager.MAX_LOG_FILES)
            assertEquals(5, LogManager.MAX_LOG_FILES)
            assertTrue("Total cap must be <= 2 MB", LogManager.MAX_TOTAL_LOG_BYTES <= 2L * 1024L * 1024L)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun crashAndBugReport_formatTechnicalMetadataWithoutAudioData() {
        val crash = CrashHandler.formatCrashReport(
            threadName = "main",
            throwable = IllegalStateException("boom"),
            versionName = "0.2.4",
            versionCode = 20,
            androidRelease = "15",
            sdkInt = 35,
            deviceModel = "Test Phone",
            abis = "arm64-v8a"
        )
        assertTrue(crash.contains("v0.2.4 (Build 20)"))
        assertTrue(crash.contains("IllegalStateException: boom"))

        val report = BugReportGenerator.buildReportText(
            developerLoggingEnabled = false,
            sessionState = CaptureSessionState.WAITING_SIGNAL,
            diagnostics = CaptureDiagnostics(signalState = CaptureSignalState.NO_DATA),
            storageInfo = StorageInfo(availableBytes = 100L * 1024L * 1024L, totalBytes = 1024L * 1024L * 1024L),
            permissions = emptyList(),
            crashLog = crash,
            rotatingLogs = listOf("audio_recording_current.log" to "[INFO] sample"),
            dbLogsPlainText = "",
            versionName = "0.2.4",
            versionCode = 20,
            androidRelease = "15",
            sdkInt = 35,
            buildId = "TEST.BUILD",
            deviceModel = "Test Phone",
            abis = "arm64-v8a"
        )
        assertTrue(report.contains("Contains NO audio data"))
        assertTrue(report.contains("v0.2.4 (Build 20)"))
        assertTrue(report.contains("WAITING SIGNAL"))
        assertTrue(report.contains("audio_recording_current.log"))
        assertTrue(report.contains("IllegalStateException: boom"))
    }

    @Test
    fun storageInfo_classifiesLowAndCriticalFreeSpace() {
        val ok = StorageInfo(availableBytes = 2L * 1024L * 1024L * 1024L, totalBytes = 64L * 1024L * 1024L * 1024L)
        assertFalse(ok.isLow)
        assertFalse(ok.isCritical)

        val low = StorageInfo(availableBytes = 200L * 1024L * 1024L, totalBytes = 64L * 1024L * 1024L * 1024L)
        assertTrue(low.isLow)
        assertFalse(low.isCritical)

        val full = StorageInfo(availableBytes = 10L * 1024L * 1024L, totalBytes = 64L * 1024L * 1024L * 1024L)
        assertTrue(full.isLow)
        assertTrue(full.isCritical)
    }

    @Test
    fun pureFlacWriter_crcTablesMatchReferenceBitwiseImplementation() {
        val sample = byteArrayOf(
            0xFF.toByte(), 0xF8.toByte(), 0x3A, 0x18, 0x00, 0x12, 0x34, 0x7F, 0x80.toByte(), 0xAB.toByte()
        )
        fun refCrc8(data: ByteArray, offset: Int, len: Int): Int {
            var crc = 0
            for (i in offset until offset + len) {
                crc = crc xor (data[i].toInt() and 0xFF)
                repeat(8) {
                    crc = if ((crc and 0x80) != 0) ((crc shl 1) xor 0x07) and 0xFF else (crc shl 1) and 0xFF
                }
            }
            return crc and 0xFF
        }
        fun refCrc16(data: ByteArray, offset: Int, len: Int): Int {
            var crc = 0
            for (i in offset until offset + len) {
                crc = crc xor ((data[i].toInt() and 0xFF) shl 8)
                repeat(8) {
                    crc = if ((crc and 0x8000) != 0) ((crc shl 1) xor 0x8005) and 0xFFFF else (crc shl 1) and 0xFFFF
                }
            }
            return crc and 0xFFFF
        }
        assertEquals(refCrc8(sample, 0, sample.size), PureFlacWriter.crc8(sample))
        assertEquals(refCrc8(sample, 2, 5), PureFlacWriter.crc8(sample, 2, 5))
        assertEquals(refCrc16(sample, 0, sample.size), PureFlacWriter.crc16(sample))
        assertEquals(refCrc16(sample, 1, 6), PureFlacWriter.crc16(sample, 1, 6))
    }

    @Test
    fun boxBrightnessBounds_supportOnePercentToHundredPercent() {
        assertEquals(0.01f, MIN_BOX_BRIGHTNESS, 0.0001f)
        assertEquals(1.0f, MAX_BOX_BRIGHTNESS, 0.0001f)
    }

    @Test
    fun motionParallax_remapsAllRotationsClampsAndDetectsSensor() {
        assertEquals(2f to 3f, remapMotionAxes(2f, 3f, Surface.ROTATION_0))
        assertEquals(-3f to 2f, remapMotionAxes(2f, 3f, Surface.ROTATION_90))
        assertEquals(-2f to -3f, remapMotionAxes(2f, 3f, Surface.ROTATION_180))
        assertEquals(3f to -2f, remapMotionAxes(2f, 3f, Surface.ROTATION_270))

        assertEquals(18f to -18f, clampParallaxOffset(50f, -99f, 18f))
        assertEquals(4f to -5f, clampParallaxOffset(4f, -5f, 18f))

        assertEquals("GYROSCOPE", MotionParallaxMath.detectPreferredSensorLabel(true, true))
        assertEquals("ACCELEROMETER", MotionParallaxMath.detectPreferredSensorLabel(false, true))
        assertEquals("NONE", MotionParallaxMath.detectPreferredSensorLabel(false, false))
    }

    @Test
    fun captureDiagnostics_tracksDroppedEncoderChunks() {
        val diag = CaptureDiagnostics()
        assertEquals(0L, diag.droppedEncoderChunks)
        assertEquals(3L, diag.copy(droppedEncoderChunks = 3L).droppedEncoderChunks)
    }

    @Test
    fun appScreen_stateKeysAreUniqueAndNonBlankForSaveableStateProvider() {
        val screens = listOf(
            AppScreen.Home,
            AppScreen.SavedAudio,
            AppScreen.Settings,
            AppScreen.Permissions,
            AppScreen.Logs,
            AppScreen.About
        )
        val keys = screens.map { it.stateKey }
        assertTrue(keys.all { it.isNotBlank() })
        assertEquals(screens.size, keys.toSet().size)
    }

    @Test
    fun crashHandler_buildsValidDocumentsExportNameAndTruncatesUtf8Cleanly() {
        val fileName = CrashHandler.buildCrashExportFileName(timestampMs = 0L)
        assertEquals("audio_recording_crash_19700101_000000.log", fileName)
        assertEquals("Documents/${LogManager.LOG_FOLDER_NAME}/", CrashHandler.PUBLIC_EXPORT_DISPLAY_PATH)

        val multiByte = "abcédef".toByteArray(Charsets.UTF_8) // 'é' is 2 bytes at indices 3..4
        val cutInsideChar = CrashHandler.truncateUtf8(multiByte, 4)
        assertEquals("abc", String(cutInsideChar, Charsets.UTF_8))
        val intact = CrashHandler.truncateUtf8(multiByte, 5)
        assertEquals("abcé", String(intact, Charsets.UTF_8))
        assertEquals("abcédef", String(CrashHandler.truncateUtf8(multiByte, 100), Charsets.UTF_8))
    }

    @Test
    fun highPresetTargetsNinetyFpsAndHsvValueSpansBlackToWhite() {
        assertEquals(11L, AnimationPreset.HIGH.waveformIntervalMs)
        val defaults = UserSettings()
        assertTrue(defaults.themeValue in 0f..1f)
        assertTrue(defaults.boxValue in 0f..1f)
        assertTrue(defaults.visualization.customValue in 0f..1f)

        val black = hsvToColor(hue = 198f, saturation = 0.8f, value = 0f)
        assertEquals(0f, black.red, 0.0001f)
        assertEquals(0f, black.green, 0.0001f)
        assertEquals(0f, black.blue, 0.0001f)

        val white = hsvToColor(hue = 198f, saturation = 0f, value = 1f)
        assertEquals(1f, white.red, 0.0001f)
        assertEquals(1f, white.green, 0.0001f)
        assertEquals(1f, white.blue, 0.0001f)
    }

    @Test
    fun spectralHue_mapsSilenceBassMidHighAndPopulatesRoundBarHues() {
        val sampleRate = 48000
        val fftSize = 1024
        val half = fftSize / 2
        val binHz = sampleRate.toDouble() / fftSize.toDouble()

        // Silence returns neutral hue 195 deg
        val emptyMags = FloatArray(half)
        assertEquals(
            AudioSignalAnalyzer.NEUTRAL_HUE,
            AudioSignalAnalyzer.computeSpectralHue(emptyMags, fftSize, sampleRate, rms = 0.001f, silenceThreshold = 0.015f),
            0.01f
        )

        // Pure bass (~100 Hz) -> ~12 deg
        val bassMags = FloatArray(half).apply { this[(100.0 / binHz).toInt()] = 1.0f }
        val bassHue = AudioSignalAnalyzer.computeSpectralHue(bassMags, fftSize, sampleRate, rms = 0.3f, silenceThreshold = 0.015f)
        assertEquals(AudioSignalAnalyzer.BASS_HUE, bassHue, 1.0f)

        // Pure mid (~1000 Hz) -> ~135 deg
        val midMags = FloatArray(half).apply { this[(1000.0 / binHz).toInt()] = 1.0f }
        val midHue = AudioSignalAnalyzer.computeSpectralHue(midMags, fftSize, sampleRate, rms = 0.3f, silenceThreshold = 0.015f)
        assertEquals(AudioSignalAnalyzer.MID_HUE, midHue, 1.0f)

        // Pure high (~6000 Hz) -> ~205 deg
        val highMags = FloatArray(half).apply { this[(6000.0 / binHz).toInt()] = 1.0f }
        val highHue = AudioSignalAnalyzer.computeSpectralHue(highMags, fftSize, sampleRate, rms = 0.3f, silenceThreshold = 0.015f)
        assertEquals(AudioSignalAnalyzer.HIGH_HUE, highHue, 1.0f)

        // Analyzer populates roundBarHues aligned with roundBars
        val analyzer = AudioSignalAnalyzer(sampleRate = sampleRate, channels = 2, barCount = 32, fftSize = fftSize)
        val tone = generateStereoSine(1000.0, sampleRate, fftSize, 0.6)
        val res = analyzer.analyze(tone, tone.size, interpolate = true)
        assertEquals(res.roundBars.size, res.roundBarHues.size)
        assertTrue(res.roundBarHues.all { it in 0f..360f })
    }

    @Test
    fun tiltBackgroundV2_matchesJsConstantsAndOffsetFormula() {
        assertEquals(42f, TILT_MAX_OFFSET_PX, 0.001f)
        assertEquals(0.30f, TILT_SMOOTHING, 0.001f)
        assertEquals(0.08f, TILT_DEADZONE, 0.001f)
        assertEquals(3.5f, TILT_SENSITIVITY, 0.001f)

        val (dx, dy) = computeTiltOffset(linearX = 1.75f, linearY = -1.75f, rotation = Surface.ROTATION_0)
        assertEquals(-21f, dx, 0.01f)
        assertEquals(-21f, dy, 0.01f)

        val (cx, cy) = computeTiltOffset(linearX = -20f, linearY = 20f, rotation = Surface.ROTATION_0)
        assertEquals(42f, cx, 0.01f)
        assertEquals(42f, cy, 0.01f)

        val (rx, ry) = computeTiltOffset(linearX = 3.5f, linearY = 0f, rotation = Surface.ROTATION_90)
        assertEquals(0f, rx, 0.01f)
        assertEquals(42f, ry, 0.01f)
    }

    @Test
    fun seratoRgb_matchesHtmlDefaultsAndSeparatesKickPlusHiHatTipCore() {
        assertEquals(2.9f, VisualizationSettings.DEFAULT_FULL_COLOR_CONTRAST, 0.001f)
        assertEquals(1.15f, VisualizationSettings.DEFAULT_FULL_COLOR_LOW_BOOST, 0.001f)
        assertEquals(0.10f, VisualizationSettings.DEFAULT_FULL_COLOR_SMOOTHING, 0.001f)
        assertEquals(0xFFFF1C30.toInt(), SeratoRgbMath.LOW_COLOR_ARGB)
        assertEquals(0xFF1AE076.toInt(), SeratoRgbMath.MID_COLOR_ARGB)
        assertEquals(0xFF18A8FF.toInt(), SeratoRgbMath.HIGH_COLOR_ARGB)

        // Pure kick + hi-hat must yield red-dominant tip and blue-dominant core (NOT green!)
        val grad = SeratoRgbMath.computeGradientColors(
            low = 0.90f,
            mid = 0.05f,
            high = 0.90f,
            contrast = SeratoRgbMath.DEFAULT_CONTRAST,
            lowBoost = SeratoRgbMath.DEFAULT_LOW_BOOST
        )
        val tipR = (grad.tipArgb ushr 16) and 0xFF
        val tipG = (grad.tipArgb ushr 8) and 0xFF
        val tipB = grad.tipArgb and 0xFF
        val coreR = (grad.coreArgb ushr 16) and 0xFF
        val coreG = (grad.coreArgb ushr 8) and 0xFF
        val coreB = grad.coreArgb and 0xFF

        assertTrue("Expected red-dominant tip for kick+hihat, got R=$tipR G=$tipG B=$tipB", tipR > tipG && tipR > tipB)
        assertTrue("Expected blue-dominant core for kick+hihat, got R=$coreR G=$coreG B=$coreB", coreB > coreG && coreB > coreR)

        // Soft cap stays linear below 0.78 and smoothly caps <= 0.99 above
        assertEquals(0.50f, SeratoRgbMath.softCap(0.50f), 0.0001f)
        assertTrue(SeratoRgbMath.softCap(2.5f) in 0.78f..0.99f)

        // Spectrum band coloring aligns with 180 Hz / 2600 Hz cutoffs
        assertEquals(SeratoRgbMath.LOW_COLOR_ARGB, SeratoRgbMath.spectrumBandArgb(100.0))
        assertEquals(SeratoRgbMath.MID_COLOR_ARGB, SeratoRgbMath.spectrumBandArgb(1000.0))
        assertEquals(SeratoRgbMath.HIGH_COLOR_ARGB, SeratoRgbMath.spectrumBandArgb(8000.0))
    }

    @Test
    fun signalAnalyzer_fullColorRcCrossoverBalancesLowMidHighAndStereo() {
        val sampleRate = 48000
        val frames = 1024

        // 1. Stereo L=100 Hz (bass), R=6000 Hz (high)
        val stereoAnalyzer = AudioSignalAnalyzer(
            sampleRate = sampleRate,
            channels = 2,
            barCount = 32,
            fftSize = 1024,
            fullColorEnabled = true,
            fullColorSmoothing = SeratoRgbMath.DEFAULT_SMOOTHING
        )
        var stereoLast = stereoAnalyzer.analyze(ShortArray(0), 0)
        repeat(6) { chunk ->
            val pcm = ShortArray(frames * 2)
            for (i in 0 until frames) {
                val n = chunk * frames + i
                pcm[i * 2] = (sin(2.0 * PI * 100.0 * n / sampleRate) * 0.55 * 32767.0).toInt().toShort()
                pcm[i * 2 + 1] = (sin(2.0 * PI * 6000.0 * n / sampleRate) * 0.55 * 32767.0).toInt().toShort()
            }
            stereoLast = stereoAnalyzer.analyze(pcm, pcm.size, interpolate = true)
        }
        assertEquals(stereoLast.roundBars.size, stereoLast.roundBandLow.size)
        assertEquals(stereoLast.roundBars.size, stereoLast.roundLeftBandLow.size)
        assertEquals(stereoLast.roundBars.size, stereoLast.roundRightBandHigh.size)
        assertTrue(
            "Expected left (100 Hz) low > mid & high",
            stereoLast.roundLeftBandLow.last() > stereoLast.roundLeftBandMid.last() &&
                stereoLast.roundLeftBandLow.last() > stereoLast.roundLeftBandHigh.last()
        )
        assertTrue(
            "Expected right (6000 Hz) high > mid & low",
            stereoLast.roundRightBandHigh.last() > stereoLast.roundRightBandMid.last() &&
                stereoLast.roundRightBandHigh.last() > stereoLast.roundRightBandLow.last()
        )

        // Helper to feed steady mono/stereo mix and inspect final band levels & gradient colors
        fun runMix(sampleFn: (Int) -> Double): Triple<Float, Float, Float> {
            val a = AudioSignalAnalyzer(
                sampleRate = sampleRate,
                channels = 2,
                barCount = 32,
                fftSize = 1024,
                fullColorEnabled = true,
                fullColorSmoothing = SeratoRgbMath.DEFAULT_SMOOTHING
            )
            var out = a.analyze(ShortArray(0), 0)
            repeat(8) { chunk ->
                val pcm = ShortArray(frames * 2)
                for (i in 0 until frames) {
                    val v = (sampleFn(chunk * frames + i).coerceIn(-1.0, 1.0) * 32767.0).toInt().toShort()
                    pcm[i * 2] = v
                    pcm[i * 2 + 1] = v
                }
                out = a.analyze(pcm, pcm.size, interpolate = true)
            }
            return Triple(out.roundBandLow.last(), out.roundBandMid.last(), out.roundBandHigh.last())
        }

        // 2. Kick only (65 Hz) -> low dominant, red tip
        val (kL, kM, kH) = runMix { n -> 0.55 * sin(2.0 * PI * 65.0 * n / sampleRate) }
        assertTrue("Kick should be low-dominant: L=$kL M=$kM H=$kH", kL > kM && kL > kH)
        val kickGrad = SeratoRgbMath.computeGradientColors(kL, kM, kH)
        val ktR = (kickGrad.tipArgb ushr 16) and 0xFF
        val ktG = (kickGrad.tipArgb ushr 8) and 0xFF
        val ktB = kickGrad.tipArgb and 0xFF
        assertTrue("Kick tip must be red-dominant: R=$ktR G=$ktG B=$ktB", ktR > ktG && ktR > ktB)

        // 3. Vocal / mid (600 + 1200 Hz) -> mid dominant, green core & tip
        val (mL, mM, mH) = runMix { n ->
            0.28 * sin(2.0 * PI * 600.0 * n / sampleRate) +
                0.24 * sin(2.0 * PI * 1200.0 * n / sampleRate)
        }
        assertTrue("Vocal/mid should be mid-dominant: L=$mL M=$mM H=$mH", mM > mL && mM > mH)
        val midGrad = SeratoRgbMath.computeGradientColors(mL, mM, mH)
        val mcR = (midGrad.coreArgb ushr 16) and 0xFF
        val mcG = (midGrad.coreArgb ushr 8) and 0xFF
        val mcB = midGrad.coreArgb and 0xFF
        assertTrue("Vocal/mid core must be green-dominant: R=$mcR G=$mcG B=$mcB", mcG > mcR)

        // 4. Hi-hat / treble (6000 Hz) -> high dominant, blue core
        val (hL, hM, hH) = runMix { n -> 0.45 * sin(2.0 * PI * 6000.0 * n / sampleRate) }
        assertTrue("Hi-hat should be high-dominant: L=$hL M=$hM H=$hH", hH > hM && hH > hL)
        val hiGrad = SeratoRgbMath.computeGradientColors(hL, hM, hH)
        val hcR = (hiGrad.coreArgb ushr 16) and 0xFF
        val hcG = (hiGrad.coreArgb ushr 8) and 0xFF
        val hcB = hiGrad.coreArgb and 0xFF
        assertTrue("Hi-hat core must be blue-dominant: R=$hcR G=$hcG B=$hcB", hcB > hcR && hcB > hcG)

        // 5. Vocal-lead + bass DJ verse -> must retain vibrant green core (G > R) even at HTML lowBoost=1.15
        val (vL, vM, vH) = runMix { n ->
            0.28 * sin(2.0 * PI * 70.0 * n / sampleRate) +
                0.28 * sin(2.0 * PI * 650.0 * n / sampleRate) +
                0.22 * sin(2.0 * PI * 1400.0 * n / sampleRate)
        }
        val verseGrad = SeratoRgbMath.computeGradientColors(vL, vM, vH)
        val vcR = (verseGrad.coreArgb ushr 16) and 0xFF
        val vcG = (verseGrad.coreArgb ushr 8) and 0xFF
        val vcB = verseGrad.coreArgb and 0xFF
        assertTrue(
            "DJ vocal-lead+bass core must retain vibrant green (G > R): L=$vL M=$vM H=$vH core=($vcR,$vcG,$vcB)",
            vcG > vcR
        )

        // 6. Upper bass (140 Hz) must stay strictly low-dominant (no subtractive RC phase leak into mid)
        val (b140L, b140M, b140H) = runMix { n -> 0.55 * sin(2.0 * PI * 140.0 * n / sampleRate) }
        assertTrue("140 Hz upper bass must stay low-dominant: L=$b140L M=$b140M H=$b140H", b140L > b140M && b140L > b140H)
    }
}
