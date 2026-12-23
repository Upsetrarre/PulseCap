package com.recordingaudio.saz.logging

import android.content.Context
import android.os.Build
import com.recordingaudio.saz.BuildConfig
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Local-only global uncaught exception handler.
 * Persists a bounded technical crash report (no audio data or personal files) so the app
 * can offer it via the Bug Report screen on next launch.
 */
object CrashHandler {

    private const val CRASH_DIR = "crash_reports"
    private const val CRASH_FILE_NAME = "last_crash.log"
    private const val MAX_CRASH_BYTES = 64 * 1024 // 64 KB cap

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
        val content = formatCrashReport(threadName, throwable)
        val target = crashFile(context)
        val bytes = content.toByteArray(Charsets.UTF_8)
        if (bytes.size > MAX_CRASH_BYTES) {
            var end = MAX_CRASH_BYTES
            while (end > 0 && (bytes[end].toInt() and 0xC0) == 0x80) {
                end--
            }
            target.writeBytes(bytes.copyOf(end))
        } else {
            target.writeBytes(bytes)
        }
    }
}
