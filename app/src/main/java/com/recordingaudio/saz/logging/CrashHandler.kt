package com.recordingaudio.saz.logging

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.recordingaudio.saz.BuildConfig
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Local-only global uncaught exception handler.
 * Persists a bounded technical crash report (no audio data or personal files) to internal storage
 * AND automatically exports a timestamped copy to shared Documents/com.recordingaudio.saz/
 * so the user can retrieve and upload it immediately after a force close.
 */
object CrashHandler {

    private const val CRASH_DIR = "crash_reports"
    private const val CRASH_FILE_NAME = "last_crash.log"
    private const val MAX_CRASH_BYTES = 64 * 1024 // 64 KB cap for internal report
    private const val MAX_EXPORT_BYTES = 128 * 1024 // 128 KB cap for Documents export
    private const val MAX_LOG_TAIL_BYTES = 32 * 1024 // Optional tail from active rotating log

    const val PUBLIC_EXPORT_DISPLAY_PATH = "Documents/${LogManager.LOG_FOLDER_NAME}/"

    @Volatile
    private var installed = false

    fun install(context: Context) {
        if (installed) return
        synchronized(this) {
            if (installed) return
            val appCtx = context.applicationContext
            val previous = Thread.getDefaultUncaughtExceptionHandler()
            Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
                runCatching {
                    saveCrashReport(appCtx, thread.name, throwable)
                }
                previous?.uncaughtException(thread, throwable)
            }
            installed = true
        }
    }

    fun crashFile(context: Context): File {
        val dir = File(context.applicationContext.filesDir, CRASH_DIR)
        if (!dir.exists()) dir.mkdirs()
        return File(dir, CRASH_FILE_NAME)
    }

    fun hasPendingCrash(context: Context): Boolean {
        val f = crashFile(context)
        return f.exists() && f.length() > 0L
    }

    fun readLastCrash(context: Context): String? {
        return runCatching {
            val f = crashFile(context)
            if (f.exists() && f.length() > 0L) f.readText(Charsets.UTF_8) else null
        }.getOrNull()
    }

    fun clearPendingCrash(context: Context) {
        runCatching {
            val f = crashFile(context)
            if (f.exists()) f.delete()
        }
    }

    fun buildCrashExportFileName(timestampMs: Long = System.currentTimeMillis()): String {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }.format(Date(timestampMs))
        return "audio_recording_crash_${stamp}.log"
    }

    /**
     * Truncates UTF-8 byte array cleanly at a code-point boundary so exported logs never split
     * multi-byte characters.
     */
    fun truncateUtf8(bytes: ByteArray, maxBytes: Int): ByteArray {
        val limit = maxBytes.coerceAtLeast(0)
        if (bytes.size <= limit) return bytes
        var end = limit
        while (end > 0 && (bytes[end].toInt() and 0xC0) == 0x80) {
            end--
        }
        return bytes.copyOf(end)
    }

    fun formatCrashReport(
        threadName: String,
        throwable: Throwable,
        timestampMs: Long = System.currentTimeMillis(),
        versionName: String = BuildConfig.VERSION_NAME,
        versionCode: Int = BuildConfig.VERSION_CODE,
        androidRelease: String = Build.VERSION.RELEASE ?: "unknown",
        sdkInt: Int = Build.VERSION.SDK_INT,
        deviceModel: String = "${Build.MANUFACTURER} ${Build.MODEL}",
        abis: String = Build.SUPPORTED_ABIS.joinToString()
    ): String {
        val fmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        val stack = throwable.stackTraceToString().take(MAX_CRASH_BYTES / 2)
        return buildString {
            appendLine("=== Audio Recording Uncaught Crash Report ===")
            appendLine("Timestamp: ${fmt.format(Date(timestampMs))}")
            appendLine("App Version: v$versionName (Build $versionCode)")
            appendLine("Android: $androidRelease (API $sdkInt)")
            appendLine("Device: $deviceModel")
            appendLine("ABIs: $abis")
            appendLine("Thread: $threadName")
            appendLine("Exception: ${throwable.javaClass.name}: ${throwable.message}")
            appendLine("--- Stack Trace ---")
            appendLine(stack)
        }
    }

    @Synchronized
    private fun saveCrashReport(context: Context, threadName: String, throwable: Throwable) {
        val nowMs = System.currentTimeMillis()
        val content = formatCrashReport(threadName, throwable, timestampMs = nowMs)
        val internalBytes = truncateUtf8(content.toByteArray(Charsets.UTF_8), MAX_CRASH_BYTES)
        runCatching {
            crashFile(context).writeBytes(internalBytes)
        }

        // Automatically export crash log + optional recent rotating log tail to public Documents/
        runCatching {
            val exportPayload = buildString {
                append(content)
                val logTail = readActiveLogTail(context)
                if (logTail.isNotBlank()) {
                    appendLine()
                    appendLine("--- Recent Rotating Log Tail ---")
                    appendLine(logTail)
                }
            }
            val exportBytes = truncateUtf8(exportPayload.toByteArray(Charsets.UTF_8), MAX_EXPORT_BYTES)
            exportCrashToDocuments(context, buildCrashExportFileName(nowMs), exportBytes)
        }
    }

    private fun readActiveLogTail(context: Context): String {
        return runCatching {
            val base = context.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS) ?: context.filesDir
            val active = File(File(base, LogManager.LOG_FOLDER_NAME), LogManager.ACTIVE_LOG_FILE)
            if (!active.exists() || !active.isFile || active.length() <= 0L) return@runCatching ""
            val bytes = active.readBytes()
            if (bytes.size <= MAX_LOG_TAIL_BYTES) {
                String(bytes, Charsets.UTF_8)
            } else {
                var start = bytes.size - MAX_LOG_TAIL_BYTES
                while (start < bytes.size && (bytes[start].toInt() and 0xC0) == 0x80) {
                    start++
                }
                String(bytes, start, bytes.size - start, Charsets.UTF_8)
            }
        }.getOrDefault("")
    }

    /**
     * Writes the crash report directly into shared Documents/com.recordingaudio.saz/ using
     * zero-permission MediaStore on Android 10+ (API 29+) and direct Documents directory
     * (with app-external fallback) on Android 7–9.
     */
    private fun exportCrashToDocuments(context: Context, fileName: String, bytes: ByteArray) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                put(MediaStore.MediaColumns.MIME_TYPE, "text/plain")
                put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_DOCUMENTS}/${LogManager.LOG_FOLDER_NAME}")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Files.getContentUri("external"), values) ?: return
            try {
                resolver.openOutputStream(uri)?.use { out ->
                    out.write(bytes)
                    out.flush()
                } ?: throw IllegalStateException("Unable to open crash export output stream")
                values.clear()
                values.put(MediaStore.MediaColumns.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
            } catch (_: Throwable) {
                runCatching { resolver.delete(uri, null, null) }
            }
        } else {
            @Suppress("DEPRECATION")
            val publicDir = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS),
                LogManager.LOG_FOLDER_NAME
            )
            val wrotePublic = runCatching {
                if (!publicDir.exists()) publicDir.mkdirs()
                File(publicDir, fileName).writeBytes(bytes)
            }.isSuccess
            if (!wrotePublic) {
                runCatching {
                    val base = context.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS) ?: context.filesDir
                    val fallbackDir = File(base, LogManager.LOG_FOLDER_NAME)
                    if (!fallbackDir.exists()) fallbackDir.mkdirs()
                    File(fallbackDir, fileName).writeBytes(bytes)
                }
            }
        }
    }
}
