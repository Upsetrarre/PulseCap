package com.recordingaudio.saz.audio

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.Build
import com.recordingaudio.saz.logging.LogManager
import com.recordingaudio.saz.model.AudioQualityPreset
import com.recordingaudio.saz.model.CodecCapability
import com.recordingaudio.saz.model.FormatVerificationResult
import com.recordingaudio.saz.model.LogSeverity
import de.sciss.jump3r.mp3.BitStream
import de.sciss.jump3r.mp3.GainAnalysis
import de.sciss.jump3r.mp3.GetAudio
import de.sciss.jump3r.mp3.ID3Tag
import de.sciss.jump3r.mp3.Lame
import de.sciss.jump3r.mp3.LameGlobalFlags
import de.sciss.jump3r.mp3.MPEGMode
import de.sciss.jump3r.mp3.Parse
import de.sciss.jump3r.mp3.Presets
import de.sciss.jump3r.mp3.PsyModel
import de.sciss.jump3r.mp3.Quantize
import de.sciss.jump3r.mp3.QuantizePVT
import de.sciss.jump3r.mp3.Reservoir
import de.sciss.jump3r.mp3.Takehiro
import de.sciss.jump3r.mp3.VBRTag
import de.sciss.jump3r.mp3.Version
import de.sciss.jump3r.mpg.Common
import de.sciss.jump3r.mpg.Interface
import de.sciss.jump3r.mpg.MPGLib
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.ByteBuffer
import kotlin.math.max

data class EncodedFileStats(
    val fileSizeBytes: Long,
    val totalSamplesPerChannel: Long,
    val inputBytes: Long,
    val outputBytes: Long,
    val backendName: String
)

interface AudioStreamEncoder {
    val backendName: String
    val inputBytes: Long
    val outputBytes: Long
    fun open()
    fun writePcm(samples: ShortArray, sampleCount: Int)
    fun finalize(): EncodedFileStats
    fun abort()
}

class AudioEncoderManager(private val logManager: LogManager) {

    fun probeCapabilities(): List<CodecCapability> {
        val codecInfos = try {
            MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
        } catch (_: Exception) {
            emptyArray<MediaCodecInfo>()
        }

        val hasPlatformOpus = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
            codecInfos.any { info ->
                info.isEncoder && info.supportedTypes.any { it.equals("audio/opus", ignoreCase = true) }
            }

        return listOf(
            CodecCapability(
                preset = AudioQualityPreset.LOSSLESS,
                isSupported = true,
                backendName = "Pure RFC 9639 FLAC",
                note = "Bit-exact lossless FLAC with STREAMINFO MD5 and CRC-8/CRC-16 checksums."
            ),
            CodecCapability(
                preset = AudioQualityPreset.HIGH,
                isSupported = true,
                backendName = "LAME MP3 (jump3r pure-Java)",
                note = "Lossy MPEG-1 Layer III encoder at 320 kbps CBR."
            ),
            CodecCapability(
                preset = AudioQualityPreset.SAVE_STORAGE,
                isSupported = hasPlatformOpus,
                backendName = if (hasPlatformOpus) "MediaCodec Opus + Ogg Muxer" else "Unavailable",
                note = if (hasPlatformOpus) {
                    "Lossy Opus encoding in Ogg container at 96 kbps."
                } else {
                    "Device lacks platform audio/opus encoder or Android 10+ Ogg muxer. Select FLAC or MP3."
                }
            )
        )
    }

    fun createEncoder(preset: AudioQualityPreset, outputFile: File): AudioStreamEncoder {
        return when (preset) {
            AudioQualityPreset.LOSSLESS -> FlacStreamEncoder(
                outputFile = outputFile,
                sampleRate = preset.sampleRate,
                channels = preset.channels,
                logManager = logManager
            )
            AudioQualityPreset.HIGH -> Mp3StreamEncoder(
                outputFile = outputFile,
                sampleRate = preset.sampleRate,
                channels = preset.channels,
                bitrateKbps = preset.bitrateKbps,
                logManager = logManager
            )
            AudioQualityPreset.SAVE_STORAGE -> {
                val opusAvailable = probeCapabilities()
                    .firstOrNull { it.preset == AudioQualityPreset.SAVE_STORAGE }
                    ?.isSupported == true
                if (!opusAvailable) {
                    throw IllegalStateException(
                        "Opus encoder (audio/opus) is unavailable on this device. Please select Lossless (FLAC) or High (MP3)."
                    )
                }
                OpusStreamEncoder(
                    outputFile = outputFile,
                    sampleRate = preset.sampleRate,
                    channels = preset.channels,
                    bitrateKbps = preset.bitrateKbps,
                    logManager = logManager
                )
            }
        }
    }

    companion object {
        fun verifyFileFormat(file: File, expectedExtension: String): FormatVerificationResult {
            if (!file.exists() || file.length() < 4) {
                return FormatVerificationResult(false, "Empty", "File missing or smaller than 4 bytes")
            }
            val header = ByteArray(12)
            val read = FileInputStream(file).use { it.read(header) }
            if (read < 4) return FormatVerificationResult(false, "Unknown", "Insufficient header bytes")

            val ext = expectedExtension.lowercase()
            return when (ext) {
                "flac" -> {
                    val ok = header[0] == 'f'.code.toByte() &&
                        header[1] == 'L'.code.toByte() &&
                        header[2] == 'a'.code.toByte() &&
                        header[3] == 'C'.code.toByte()
                    FormatVerificationResult(ok, if (ok) "FLAC (fLaC)" else "Mismatch", if (ok) "Valid fLaC header" else "Missing fLaC header")
                }
                "mp3" -> {
                    val isId3 = header[0] == 'I'.code.toByte() &&
                        header[1] == 'D'.code.toByte() &&
                        header[2] == '3'.code.toByte()
                    val isMpegSync = (header[0].toInt() and 0xFF) == 0xFF &&
                        (header[1].toInt() and 0xE0) == 0xE0
                    val ok = isId3 || isMpegSync
                    FormatVerificationResult(ok, if (ok) "MP3 (MPEG Layer III)" else "Mismatch", if (ok) "Valid MPEG sync / ID3 header" else "Missing MPEG sync")
                }
                "ogg", "opus" -> {
                    val ok = header[0] == 'O'.code.toByte() &&
                        header[1] == 'g'.code.toByte() &&
                        header[2] == 'g'.code.toByte() &&
                        header[3] == 'S'.code.toByte()
                    FormatVerificationResult(ok, if (ok) "Ogg Opus (OggS)" else "Mismatch", if (ok) "Valid OggS container" else "Missing OggS header")
                }
                else -> FormatVerificationResult(false, "Unknown", "Unsupported extension $ext")
            }
        }
    }
}

class FlacStreamEncoder(
    private val outputFile: File,
    private val sampleRate: Int,
    private val channels: Int,
    private val logManager: LogManager? = null
) : AudioStreamEncoder {

    override val backendName: String = "RFC 9639 Lossless FLAC"
    private val writer = PureFlacWriter(outputFile, sampleRate, channels)
    private var totalFrames = 0L

    @Volatile
    override var inputBytes: Long = 0L
        private set

    override val outputBytes: Long
        get() = writer.bytesWritten

    override fun open() {
        writer.open()
        totalFrames = 0L
        inputBytes = 0L
        logManager?.log(LogSeverity.INFO, "Encoder", "Initialized $backendName ($sampleRate Hz, ${channels}ch, PCM_16BIT)")
    }

    override fun writePcm(samples: ShortArray, sampleCount: Int) {
        if (sampleCount <= 0) return
        writer.writeInterleavedPcm(samples, sampleCount)
        inputBytes += sampleCount * 2L
        totalFrames += sampleCount / channels
    }

    override fun finalize(): EncodedFileStats {
        val size = writer.finish()
        logManager?.log(LogSeverity.INFO, "Encoder", "Finalized FLAC: in=${inputBytes}B out=${size}B frames=$totalFrames")
        return EncodedFileStats(size, totalFrames, inputBytes, size, backendName)
    }

    override fun abort() {
        writer.abort()
        if (outputFile.exists()) outputFile.delete()
    }
}

class Mp3StreamEncoder(
    private val outputFile: File,
    private val sampleRate: Int,
    private val channels: Int,
    private val bitrateKbps: Int,
    private val logManager: LogManager? = null
) : AudioStreamEncoder {

    override val backendName: String = "LAME MP3 ${bitrateKbps}kbps"
    private var lame: Lame? = null
    private var gfp: LameGlobalFlags? = null
    private var outputStream: BufferedOutputStream? = null
    private var totalFrames = 0L
    private var leftBuf = IntArray(0)
    private var rightBuf = IntArray(0)
    private var mp3Buf = ByteArray(8192)

    @Volatile
    override var inputBytes: Long = 0L
        private set

    @Volatile
    override var outputBytes: Long = 0L
        private set

    override fun open() {
        outputFile.parentFile?.mkdirs()

        val engine = Lame()
        val ga = GainAnalysis()
        val bs = BitStream()
        val p = Presets()
        val qupvt = QuantizePVT()
        val qu = Quantize()
        val vbr = VBRTag()
        val ver = Version()
        val id3 = ID3Tag()
        val rv = Reservoir()
        val tak = Takehiro()
        val parse = Parse()
        val psy = PsyModel()
        val gaud = GetAudio()
        val mpg = MPGLib()
        val intf = Interface()
        val common = Common()

        engine.setModules(ga, bs, p, qupvt, qu, vbr, ver, id3, mpg)
        bs.setModules(ga, mpg, ver, vbr)
        id3.setModules(bs, ver)
        p.setModules(engine)
        qu.setModules(bs, rv, qupvt, tak)
        qupvt.setModules(tak, rv, psy)
        rv.setModules(bs)
        tak.setModules(qupvt)
        vbr.setModules(engine, bs, ver)
        gaud.setModules(parse, mpg)
        parse.setModules(ver, id3, p)
        mpg.setModules(intf, common)
        intf.setModules(vbr, common)

        val flags = engine.lame_init() ?: throw IllegalStateException("Failed to initialize LAME MP3 encoder")
        id3.id3tag_init(flags)
        flags.write_id3tag_automatic = false
        flags.in_samplerate = sampleRate
        flags.num_channels = channels
        flags.brate = bitrateKbps
        flags.mode = if (channels == 1) MPEGMode.MONO else MPEGMode.JOINT_STEREO
        flags.quality = 2
        flags.bWriteVbrTag = false
        val initRes = engine.lame_init_params(flags)
        if (initRes < 0) {
            throw IllegalStateException("LAME parameter init failed (code=$initRes)")
        }
        lame = engine
        gfp = flags
        outputStream = BufferedOutputStream(FileOutputStream(outputFile))
        totalFrames = 0L
        inputBytes = 0L
        outputBytes = 0L
        logManager?.log(LogSeverity.INFO, "Encoder", "Initialized $backendName ($sampleRate Hz, ${channels}ch)")
    }

    override fun writePcm(samples: ShortArray, sampleCount: Int) {
        val engine = lame ?: return
        val flags = gfp ?: return
        val out = outputStream ?: return
        val frames = sampleCount / channels
        if (frames <= 0) return

        if (leftBuf.size < frames) {
            leftBuf = IntArray(frames)
            rightBuf = IntArray(frames)
        }
        val neededOut = max(7200, (1.25 * frames).toInt() + 7200)
        if (mp3Buf.size < neededOut) {
            mp3Buf = ByteArray(neededOut)
        }

        // LAME lame_encode_buffer_int expects 32-bit left-aligned signed PCM samples
        if (channels == 2) {
            var j = 0
            for (i in 0 until frames) {
                leftBuf[i] = samples[j++].toInt() shl 16
                rightBuf[i] = samples[j++].toInt() shl 16
            }
        } else {
            for (i in 0 until frames) {
                val v = samples[i].toInt() shl 16
                leftBuf[i] = v
                rightBuf[i] = v
            }
        }

        inputBytes += sampleCount * 2L
        val encoded = engine.lame_encode_buffer_int(flags, leftBuf, rightBuf, frames, mp3Buf, 0, mp3Buf.size)
        if (encoded > 0) {
            out.write(mp3Buf, 0, encoded)
            outputBytes += encoded.toLong()
        } else if (encoded < 0) {
            logManager?.log(LogSeverity.WARN, "Encoder", "MP3 encode buffer returned code=$encoded")
        }
        totalFrames += frames
    }

    override fun finalize(): EncodedFileStats {
        val engine = lame
        val flags = gfp
        val out = outputStream
        try {
            if (engine != null && flags != null && out != null) {
                val flushBuf = ByteArray(max(8192, mp3Buf.size))
                val flushed = engine.lame_encode_flush(flags, flushBuf, 0, flushBuf.size)
                if (flushed > 0) {
                    out.write(flushBuf, 0, flushed)
                    outputBytes += flushed.toLong()
                }
                out.flush()
            }
        } finally {
            try { out?.close() } catch (_: Exception) {}
            if (engine != null && flags != null) {
                try { engine.lame_close(flags) } catch (_: Exception) {}
            }
            lame = null
            gfp = null
            outputStream = null
        }
        val size = if (outputFile.exists()) outputFile.length() else 0L
        logManager?.log(LogSeverity.INFO, "Encoder", "Finalized MP3: in=${inputBytes}B out=${size}B frames=$totalFrames")
        return EncodedFileStats(size, totalFrames, inputBytes, size, backendName)
    }

    override fun abort() {
        try { outputStream?.close() } catch (_: Exception) {}
        val engine = lame
        val flags = gfp
        if (engine != null && flags != null) {
            try { engine.lame_close(flags) } catch (_: Exception) {}
        }
        lame = null
        gfp = null
        outputStream = null
        if (outputFile.exists()) outputFile.delete()
    }
}

class OpusStreamEncoder(
    private val outputFile: File,
    private val sampleRate: Int,
    private val channels: Int,
    private val bitrateKbps: Int,
    private val logManager: LogManager? = null
) : AudioStreamEncoder {

    override val backendName: String = "MediaCodec Opus ${bitrateKbps}kbps (Ogg)"
    private var codec: MediaCodec? = null
    private var muxer: MediaMuxer? = null
    private var trackIndex = -1
    private var muxerStarted = false
    private var totalFrames = 0L
    private val bufferInfo = MediaCodec.BufferInfo()
    private var pcmBytesBuf = ByteArray(8192)

    @Volatile
    override var inputBytes: Long = 0L
        private set

    @Volatile
    override var outputBytes: Long = 0L
        private set

    override fun open() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            throw IllegalStateException("Ogg Opus muxing requires Android 10 (API 29) or higher.")
        }
        outputFile.parentFile?.mkdirs()

        val format = MediaFormat.createAudioFormat("audio/opus", sampleRate, channels).apply {
            setInteger(MediaFormat.KEY_BIT_RATE, bitrateKbps * 1000)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 32768)
        }
        val encoder = MediaCodec.createEncoderByType("audio/opus")
        var oggMuxer: MediaMuxer? = null
        try {
            encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            encoder.start()
            oggMuxer = MediaMuxer(outputFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_OGG)
        } catch (t: Throwable) {
            runCatching { encoder.stop() }
            runCatching { encoder.release() }
            runCatching { oggMuxer?.release() }
            throw t
        }
        codec = encoder
        muxer = oggMuxer
        trackIndex = -1
        muxerStarted = false
        totalFrames = 0L
        inputBytes = 0L
        outputBytes = 0L
        logManager?.log(LogSeverity.INFO, "Encoder", "Initialized $backendName ($sampleRate Hz, ${channels}ch)")
    }

    override fun writePcm(samples: ShortArray, sampleCount: Int) {
        val encoder = codec ?: return
        if (sampleCount <= 0) return
        val totalBytes = sampleCount * 2
        if (pcmBytesBuf.size < totalBytes) {
            pcmBytesBuf = ByteArray(totalBytes)
        }
        val bytes = pcmBytesBuf
        for (i in 0 until sampleCount) {
            val s = samples[i].toInt()
            bytes[i * 2] = (s and 0xFF).toByte()
            bytes[i * 2 + 1] = ((s ushr 8) and 0xFF).toByte()
        }
        inputBytes += totalBytes.toLong()

        val frameBytes = (channels * 2).coerceAtLeast(2)
        var offset = 0
        var noBufferAttempts = 0
        while (offset < totalBytes) {
            val inputIdx = encoder.dequeueInputBuffer(10_000L)
            if (inputIdx >= 0) {
                noBufferAttempts = 0
                val inputBuf = encoder.getInputBuffer(inputIdx) ?: break
                inputBuf.clear()
                val remaining = totalBytes - offset
                val maxChunk = minOf(inputBuf.remaining(), remaining)
                val chunk = if (maxChunk >= frameBytes) (maxChunk / frameBytes) * frameBytes else maxChunk
                if (chunk <= 0) break
                inputBuf.put(bytes, offset, chunk)
                val framesInChunk = chunk / frameBytes
                val ptsUs = (totalFrames * 1_000_000L) / sampleRate
                encoder.queueInputBuffer(inputIdx, 0, chunk, ptsUs, 0)
                totalFrames += framesInChunk
                offset += chunk
            } else if (++noBufferAttempts > 50) {
                logManager?.log(LogSeverity.WARN, "Encoder", "Opus input buffer starvation; dropping ${totalBytes - offset}B")
                break
            }
            drainOutput(encoder, false)
        }
    }

    override fun finalize(): EncodedFileStats {
        val encoder = codec
        val oggMuxer = muxer
        try {
            if (encoder != null) {
                var eosQueued = false
                for (attempt in 0 until 5) {
                    val eosIdx = encoder.dequeueInputBuffer(15_000L)
                    if (eosIdx >= 0) {
                        val ptsUs = (totalFrames * 1_000_000L) / sampleRate
                        encoder.queueInputBuffer(eosIdx, 0, 0, ptsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        eosQueued = true
                        break
                    }
                    drainOutput(encoder, false)
                }
                if (eosQueued) {
                    drainOutput(encoder, true)
                }
            }
        } finally {
            runCatching { encoder?.stop() }
            runCatching { encoder?.release() }
            runCatching { if (muxerStarted) oggMuxer?.stop() }
            runCatching { oggMuxer?.release() }
            codec = null
            muxer = null
            muxerStarted = false
            trackIndex = -1
        }
        val size = if (outputFile.exists()) outputFile.length() else 0L
        logManager?.log(LogSeverity.INFO, "Encoder", "Finalized Opus: in=${inputBytes}B out=${size}B frames=$totalFrames")
        return EncodedFileStats(size, totalFrames, inputBytes, size, backendName)
    }

    override fun abort() {
        try { codec?.stop() } catch (_: Exception) {}
        try { codec?.release() } catch (_: Exception) {}
        try { if (muxerStarted) muxer?.stop() } catch (_: Exception) {}
        try { muxer?.release() } catch (_: Exception) {}
        codec = null
        muxer = null
        muxerStarted = false
        trackIndex = -1
        if (outputFile.exists()) outputFile.delete()
    }

    private fun drainOutput(encoder: MediaCodec, endOfStream: Boolean) {
        val oggMuxer = muxer ?: return
        var attempts = 0
        while (true) {
            val outIdx = encoder.dequeueOutputBuffer(bufferInfo, if (endOfStream) 10_000L else 0L)
            when {
                outIdx == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                    if (!endOfStream || ++attempts > 25) break
                }
                outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    if (!muxerStarted) {
                        trackIndex = oggMuxer.addTrack(encoder.outputFormat)
                        oggMuxer.start()
                        muxerStarted = true
                    }
                }
                outIdx >= 0 -> {
                    val outBuf: ByteBuffer? = encoder.getOutputBuffer(outIdx)
                    if (outBuf != null && bufferInfo.size > 0 && muxerStarted) {
                        if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                            outBuf.position(bufferInfo.offset)
                            outBuf.limit(bufferInfo.offset + bufferInfo.size)
                            oggMuxer.writeSampleData(trackIndex, outBuf, bufferInfo)
                            outputBytes += bufferInfo.size.toLong()
                        }
                    }
                    encoder.releaseOutputBuffer(outIdx, false)
                    if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break
                }
                else -> break
            }
        }
    }
}
