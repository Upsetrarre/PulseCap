package com.recordingaudio.saz.audio

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.security.MessageDigest
import kotlin.math.min

/**
 * Pure-Kotlin RFC 9639 compliant lossless FLAC encoder (verbatim subframes).
 * Tracks exact encoded output bytes live for capture pipeline diagnostics.
 */
class PureFlacWriter(
    private val outputFile: File,
    private val sampleRate: Int,
    private val channels: Int,
    private val bitsPerSample: Int = 16,
    private val blockSize: Int = 1152
) {
    private var raf: RandomAccessFile? = null
    private val md5 = MessageDigest.getInstance("MD5")
    private var totalSamplesPerChannel: Long = 0L
    private var frameNumber: Long = 0L
    private var minFrameSize: Int = Int.MAX_VALUE
    private var maxFrameSize: Int = 0

    @Volatile
    var bytesWritten: Long = 0L
        private set

    private val staging = Array(channels) { ShortArray(blockSize) }
    private var stagedCount = 0

    fun open() {
        outputFile.parentFile?.mkdirs()
        val file = RandomAccessFile(outputFile, "rw")
        file.setLength(0L)
        file.write(byteArrayOf('f'.code.toByte(), 'L'.code.toByte(), 'a'.code.toByte(), 'C'.code.toByte()))
        file.write(ByteArray(38))
        raf = file
        md5.reset()
        totalSamplesPerChannel = 0L
        frameNumber = 0L
        minFrameSize = Int.MAX_VALUE
        maxFrameSize = 0
        stagedCount = 0
        bytesWritten = 42L
    }

    fun writeInterleavedPcm(samples: ShortArray, sampleCount: Int) {
        if (channels <= 0 || sampleCount <= 0) return
        val frames = sampleCount / channels
        var idx = 0
        for (f in 0 until frames) {
            for (ch in 0 until channels) {
                val s = samples[idx++]
                staging[ch][stagedCount] = s
                md5.update((s.toInt() and 0xFF).toByte())
                md5.update(((s.toInt() ushr 8) and 0xFF).toByte())
            }
            stagedCount++
            totalSamplesPerChannel++
            if (stagedCount == blockSize) {
                flushFrame(blockSize)
                stagedCount = 0
            }
        }
    }

    fun finish(): Long {
        val file = raf ?: return 0L
        if (stagedCount > 0) {
            flushFrame(stagedCount)
            stagedCount = 0
        }
        val fileLength = file.length()
        val digest = md5.digest()

        file.seek(4L)
        val headerAndInfo = ByteArray(38)
        headerAndInfo[0] = 0x80.toByte()
        headerAndInfo[1] = 0x00
        headerAndInfo[2] = 0x00
        headerAndInfo[3] = 34

        val minBlock = if (totalSamplesPerChannel in 1 until blockSize) totalSamplesPerChannel.toInt() else blockSize
        val maxBlock = blockSize
        val minF = if (minFrameSize == Int.MAX_VALUE) 0 else minFrameSize
        val maxF = maxFrameSize

        headerAndInfo[4] = ((minBlock ushr 8) and 0xFF).toByte()
        headerAndInfo[5] = (minBlock and 0xFF).toByte()
        headerAndInfo[6] = ((maxBlock ushr 8) and 0xFF).toByte()
        headerAndInfo[7] = (maxBlock and 0xFF).toByte()

        headerAndInfo[8] = ((minF ushr 16) and 0xFF).toByte()
        headerAndInfo[9] = ((minF ushr 8) and 0xFF).toByte()
        headerAndInfo[10] = (minF and 0xFF).toByte()
        headerAndInfo[11] = ((maxF ushr 16) and 0xFF).toByte()
        headerAndInfo[12] = ((maxF ushr 8) and 0xFF).toByte()
        headerAndInfo[13] = (maxF and 0xFF).toByte()

        val sr = sampleRate and 0xFFFFF
        val chBits = (channels - 1) and 0x7
        val bpsBits = (bitsPerSample - 1) and 0x1F
        val total = totalSamplesPerChannel and 0xFFFFFFFFFL

        headerAndInfo[14] = ((sr ushr 12) and 0xFF).toByte()
        headerAndInfo[15] = ((sr ushr 4) and 0xFF).toByte()
        headerAndInfo[16] = (((sr and 0xF) shl 4) or (chBits shl 1) or ((bpsBits ushr 4) and 0x1)).toByte()
        headerAndInfo[17] = (((bpsBits and 0xF) shl 4) or ((total ushr 32).toInt() and 0xF)).toByte()
        headerAndInfo[18] = ((total ushr 24) and 0xFFL).toByte()
        headerAndInfo[19] = ((total ushr 16) and 0xFFL).toByte()
        headerAndInfo[20] = ((total ushr 8) and 0xFFL).toByte()
        headerAndInfo[21] = (total and 0xFFL).toByte()

        System.arraycopy(digest, 0, headerAndInfo, 22, 16)
        file.write(headerAndInfo)
        file.close()
        raf = null
        bytesWritten = fileLength
        return fileLength
    }

    fun abort() {
        try {
            raf?.close()
        } catch (_: Exception) {
        } finally {
            raf = null
        }
    }

    private fun flushFrame(samplesInFrame: Int) {
        val file = raf ?: return
        val out = ByteArrayOutputStream(samplesInFrame * channels * 2 + 24)

        out.write(0xFF)
        out.write(0xF8)

        val blockCode = when (samplesInFrame) {
            192 -> 0x1
            576 -> 0x2
            1152 -> 0x3
            2304 -> 0x4
            4608 -> 0x5
            else -> if (samplesInFrame <= 256) 0x6 else 0x7
        }
        val srCode = when (sampleRate) {
            8000 -> 0x4
            16000 -> 0x5
            22050 -> 0x6
            24000 -> 0x7
            32000 -> 0x8
            44100 -> 0x9
            48000 -> 0xA
            96000 -> 0xB
            else -> 0x0
        }
        out.write((blockCode shl 4) or srCode)

        val chCode = if (channels == 1) 0x0 else 0x1
        val bpsCode = when (bitsPerSample) {
            16 -> 0x4
            24 -> 0x6
            else -> 0x0
        }
        out.write((chCode shl 4) or (bpsCode shl 1))

        writeUtf8Long(out, frameNumber)
        frameNumber++

        if (blockCode == 0x6) {
            out.write((samplesInFrame - 1) and 0xFF)
        } else if (blockCode == 0x7) {
            val v = samplesInFrame - 1
            out.write((v ushr 8) and 0xFF)
            out.write(v and 0xFF)
        }

        val headerBytes = out.toByteArray()
        out.write(crc8(headerBytes))

        for (ch in 0 until channels) {
            out.write(0x02)
            val chBuf = staging[ch]
            for (i in 0 until samplesInFrame) {
                val sample = chBuf[i].toInt()
                out.write((sample ushr 8) and 0xFF)
                out.write(sample and 0xFF)
            }
        }

        val frameBody = out.toByteArray()
        val c16 = crc16(frameBody)
        out.write((c16 ushr 8) and 0xFF)
        out.write(c16 and 0xFF)

        val fullFrame = out.toByteArray()
        file.write(fullFrame)
        bytesWritten += fullFrame.size.toLong()
        minFrameSize = min(minFrameSize, fullFrame.size)
        if (fullFrame.size > maxFrameSize) maxFrameSize = fullFrame.size
    }

    private fun writeUtf8Long(out: ByteArrayOutputStream, value: Long) {
        when {
            value < 0x80L -> out.write(value.toInt())
            value < 0x800L -> {
                out.write((0xC0L or (value ushr 6)).toInt())
                out.write((0x80L or (value and 0x3FL)).toInt())
            }
            value < 0x10000L -> {
                out.write((0xE0L or (value ushr 12)).toInt())
                out.write((0x80L or ((value ushr 6) and 0x3FL)).toInt())
                out.write((0x80L or (value and 0x3FL)).toInt())
            }
            value < 0x200000L -> {
                out.write((0xF0L or (value ushr 18)).toInt())
                out.write((0x80L or ((value ushr 12) and 0x3FL)).toInt())
                out.write((0x80L or ((value ushr 6) and 0x3FL)).toInt())
                out.write((0x80L or (value and 0x3FL)).toInt())
            }
            else -> {
                out.write((0xF8L or (value ushr 24)).toInt())
                out.write((0x80L or ((value ushr 18) and 0x3FL)).toInt())
                out.write((0x80L or ((value ushr 12) and 0x3FL)).toInt())
                out.write((0x80L or ((value ushr 6) and 0x3FL)).toInt())
                out.write((0x80L or (value and 0x3FL)).toInt())
            }
        }
    }

    companion object {
        fun crc8(data: ByteArray): Int {
            var crc = 0
            for (b in data) {
                crc = crc xor (b.toInt() and 0xFF)
                repeat(8) {
                    crc = if ((crc and 0x80) != 0) ((crc shl 1) xor 0x07) and 0xFF else (crc shl 1) and 0xFF
                }
            }
            return crc and 0xFF
        }

        fun crc16(data: ByteArray): Int {
            var crc = 0
            for (b in data) {
                crc = crc xor ((b.toInt() and 0xFF) shl 8)
                repeat(8) {
                    crc = if ((crc and 0x8000) != 0) ((crc shl 1) xor 0x8005) and 0xFFFF else (crc shl 1) and 0xFFFF
                }
            }
            return crc and 0xFFFF
        }
    }
}
