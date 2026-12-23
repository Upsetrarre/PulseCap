package com.recordingaudio.saz.audio

import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.security.MessageDigest
import kotlin.math.min

/**
 * Pure-Kotlin RFC 9639 compliant lossless FLAC encoder (verbatim subframes).
 *
 * Optimized for low-latency real-time capture:
 * - Zero per-frame ByteArrayOutputStream allocations (reusable frame & MD5 staging buffers)
 * - Batched MD5 hashing instead of per-sample 2-byte updates
 * - 256-entry lookup tables for CRC-8 and CRC-16
 * - BufferedOutputStream for sequential frame writes; header patched once in finish()
 */
class PureFlacWriter(
    private val outputFile: File,
    private val sampleRate: Int,
    private val channels: Int,
    private val bitsPerSample: Int = 16,
    private val blockSize: Int = 1152
) {
    private var bos: BufferedOutputStream? = null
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

    // Reusable zero-alloc buffers
    private var md5ChunkBuf = ByteArray(4096)
    private val frameBuf = ByteArray(blockSize * channels * 2 + 64)

    fun open() {
        outputFile.parentFile?.mkdirs()
        val out = BufferedOutputStream(FileOutputStream(outputFile, false), 128 * 1024)
        out.write(FLAC_MAGIC)
        out.write(ZERO_STREAMINFO)
        bos = out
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
        val usableSamples = (sampleCount / channels) * channels
        if (usableSamples <= 0) return

        // Batch little-endian PCM bytes once for MD5 hashing (huge CPU speedup vs per-sample update)
        val neededBytes = usableSamples * 2
        if (md5ChunkBuf.size < neededBytes) {
            md5ChunkBuf = ByteArray(neededBytes)
        }
        val mBuf = md5ChunkBuf
        var bIdx = 0
        for (i in 0 until usableSamples) {
            val s = samples[i].toInt()
            mBuf[bIdx++] = (s and 0xFF).toByte()
            mBuf[bIdx++] = ((s ushr 8) and 0xFF).toByte()
        }
        md5.update(mBuf, 0, neededBytes)

        val frames = usableSamples / channels
        var idx = 0
        if (channels == 2) {
            val left = staging[0]
            val right = staging[1]
            var sc = stagedCount
            for (f in 0 until frames) {
                left[sc] = samples[idx++]
                right[sc] = samples[idx++]
                sc++
                totalSamplesPerChannel++
                if (sc == blockSize) {
                    stagedCount = sc
                    flushFrame(blockSize)
                    sc = 0
                }
            }
            stagedCount = sc
        } else {
            var sc = stagedCount
            for (f in 0 until frames) {
                for (ch in 0 until channels) {
                    staging[ch][sc] = samples[idx++]
                }
                sc++
                totalSamplesPerChannel++
                if (sc == blockSize) {
                    stagedCount = sc
                    flushFrame(blockSize)
                    sc = 0
                }
            }
            stagedCount = sc
        }
    }

    fun finish(): Long {
        val out = bos ?: return 0L
        try {
            if (stagedCount > 0) {
                flushFrame(stagedCount)
                stagedCount = 0
            }
            out.flush()
        } finally {
            runCatching { out.close() }
            bos = null
        }

        val digest = md5.digest()
        val fileLength: Long
        RandomAccessFile(outputFile, "rw").use { raf ->
            fileLength = raf.length()
            raf.seek(4L)
            val headerAndInfo = ByteArray(38)
            headerAndInfo[0] = 0x80.toByte()
            headerAndInfo[1] = 0x00
            headerAndInfo[2] = 0x00
            headerAndInfo[3] = 34

            val minBlock = if (totalSamplesPerChannel in 1 until blockSize) {
                totalSamplesPerChannel.toInt()
            } else {
                blockSize
            }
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
            raf.write(headerAndInfo)
        }
        bytesWritten = fileLength
        return fileLength
    }

    fun abort() {
        try {
            bos?.close()
        } catch (_: Exception) {
        } finally {
            bos = null
        }
    }

    private fun flushFrame(samplesInFrame: Int) {
        val out = bos ?: return
        val buf = frameBuf
        var pos = 0

        buf[pos++] = 0xFF.toByte()
        buf[pos++] = 0xF8.toByte()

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
        buf[pos++] = ((blockCode shl 4) or srCode).toByte()

        val chCode = if (channels == 1) 0x0 else 0x1
        val bpsCode = when (bitsPerSample) {
            16 -> 0x4
            24 -> 0x6
            else -> 0x0
        }
        buf[pos++] = ((chCode shl 4) or (bpsCode shl 1)).toByte()

        pos = writeUtf8Long(buf, pos, frameNumber)
        frameNumber++

        if (blockCode == 0x6) {
            buf[pos++] = ((samplesInFrame - 1) and 0xFF).toByte()
        } else if (blockCode == 0x7) {
            val v = samplesInFrame - 1
            buf[pos++] = ((v ushr 8) and 0xFF).toByte()
            buf[pos++] = (v and 0xFF).toByte()
        }

        buf[pos] = crc8(buf, 0, pos).toByte()
        pos++

        for (ch in 0 until channels) {
            buf[pos++] = 0x02
            val chBuf = staging[ch]
            for (i in 0 until samplesInFrame) {
                val sample = chBuf[i].toInt()
                buf[pos++] = ((sample ushr 8) and 0xFF).toByte()
                buf[pos++] = (sample and 0xFF).toByte()
            }
        }

        val c16 = crc16(buf, 0, pos)
        buf[pos++] = ((c16 ushr 8) and 0xFF).toByte()
        buf[pos++] = (c16 and 0xFF).toByte()

        out.write(buf, 0, pos)
        bytesWritten += pos.toLong()
        minFrameSize = min(minFrameSize, pos)
        if (pos > maxFrameSize) maxFrameSize = pos
    }

    private fun writeUtf8Long(buf: ByteArray, startPos: Int, value: Long): Int {
        var pos = startPos
        when {
            value < 0x80L -> {
                buf[pos++] = value.toByte()
            }
            value < 0x800L -> {
                buf[pos++] = (0xC0L or (value ushr 6)).toByte()
                buf[pos++] = (0x80L or (value and 0x3FL)).toByte()
            }
            value < 0x10000L -> {
                buf[pos++] = (0xE0L or (value ushr 12)).toByte()
                buf[pos++] = (0x80L or ((value ushr 6) and 0x3FL)).toByte()
                buf[pos++] = (0x80L or (value and 0x3FL)).toByte()
            }
            value < 0x200000L -> {
                buf[pos++] = (0xF0L or (value ushr 18)).toByte()
                buf[pos++] = (0x80L or ((value ushr 12) and 0x3FL)).toByte()
                buf[pos++] = (0x80L or ((value ushr 6) and 0x3FL)).toByte()
                buf[pos++] = (0x80L or (value and 0x3FL)).toByte()
            }
            else -> {
                buf[pos++] = (0xF8L or (value ushr 24)).toByte()
                buf[pos++] = (0x80L or ((value ushr 18) and 0x3FL)).toByte()
                buf[pos++] = (0x80L or ((value ushr 12) and 0x3FL)).toByte()
                buf[pos++] = (0x80L or ((value ushr 6) and 0x3FL)).toByte()
                buf[pos++] = (0x80L or (value and 0x3FL)).toByte()
            }
        }
        return pos
    }

    companion object {
        private val FLAC_MAGIC = byteArrayOf('f'.code.toByte(), 'L'.code.toByte(), 'a'.code.toByte(), 'C'.code.toByte())
        private val ZERO_STREAMINFO = ByteArray(38)

        private val CRC8_TABLE = IntArray(256) { i ->
            var crc = i
            repeat(8) {
                crc = if ((crc and 0x80) != 0) ((crc shl 1) xor 0x07) and 0xFF else (crc shl 1) and 0xFF
            }
            crc and 0xFF
        }

        private val CRC16_TABLE = IntArray(256) { i ->
            var crc = i shl 8
            repeat(8) {
                crc = if ((crc and 0x8000) != 0) ((crc shl 1) xor 0x8005) and 0xFFFF else (crc shl 1) and 0xFFFF
            }
            crc and 0xFFFF
        }

        fun crc8(data: ByteArray, offset: Int = 0, length: Int = data.size - offset): Int {
            var crc = 0
            val end = offset + length
            for (i in offset until end) {
                crc = CRC8_TABLE[(crc xor (data[i].toInt() and 0xFF)) and 0xFF]
            }
            return crc and 0xFF
        }

        fun crc16(data: ByteArray, offset: Int = 0, length: Int = data.size - offset): Int {
            var crc = 0
            val end = offset + length
            for (i in offset until end) {
                crc = ((crc shl 8) and 0xFFFF) xor CRC16_TABLE[((crc ushr 8) xor (data[i].toInt() and 0xFF)) and 0xFF]
            }
            return crc and 0xFFFF
        }
    }
}
