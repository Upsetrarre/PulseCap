package com.recordingaudio.saz.logging

import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.content.FileProvider
import com.recordingaudio.saz.BuildConfig
import com.recordingaudio.saz.model.CaptureDiagnostics
import com.recordingaudio.saz.model.CaptureSessionState
import com.recordingaudio.saz.model.PermissionItemStatus
import com.recordingaudio.saz.model.StorageInfo
import com.recordingaudio.saz.storage.RecordingFileManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Generates technical-only bug reports (.txt or .zip) containing device metadata,
 * last capture diagnostics, permission flags, crash report (if any), and atomic snapshots
 * of rotated log files. Strictly excludes audio recordings, transcripts, and user files.
 */
object BugReportGenerator {

    private const val SHARED_LOGS_SUBDIR = "logs"

    fun buildReportText(
        developerLoggingEnabled: Boolean,
        sessionState: CaptureSessionState,
        diagnostics: CaptureDiagnostics,
        storageInfo: StorageInfo,
        permissions: List<PermissionItemStatus>,
        crashLog: String?,
        rotatingLogs: List<Pair<String, String>>,
        dbLogsPlainText: String,
        logcatBuffer: String = "",
        timestampMs: Long = System.currentTimeMillis(),
        versionName: String = BuildConfig.VERSION_NAME,
        versionCode: Int = BuildConfig.VERSION_CODE,
        androidRelease: String = Build.VERSION.RELEASE ?: "unknown",
        sdkInt: Int = Build.VERSION.SDK_INT,
        buildId: String = Build.DISPLAY ?: Build.ID ?: "unknown",
        deviceModel: String = "${Build.MANUFACTURER} ${Build.MODEL}",
        abis: String = Build.SUPPORTED_ABIS.joinToString()
    ): String {
        val fmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        return buildString {
            appendLine("=== Audio Recording Bug Report (Technical Logs Only) ===")
            appendLine("Privacy Notice: Contains NO audio data, recordings, or transcripts.")
            appendLine("Generated: ${fmt.format(Date(timestampMs))}")
            appendLine("App: Audio Recording v$versionName (Build $versionCode)")
            appendLine("Package: com.recordingaudio.saz")
            appendLine("Developer Logging Enabled: $developerLoggingEnabled")
            appendLine()
            appendLine("--- Device Info ---")
            appendLine("Android: $androidRelease (API $sdkInt)")
            appendLine("Build ID: $buildId")
            appendLine("Device: $deviceModel")
            appendLine("Supported ABIs: $abis")
            appendLine(
                "Storage: Free ${RecordingFileManager.formatFileSize(storageInfo.availableBytes)} / " +
                    "Total ${RecordingFileManager.formatFileSize(storageInfo.totalBytes)}"
            )
            appendLine()
            appendLine("--- Permissions ---")
            if (permissions.isEmpty()) {
                appendLine("(not inspected yet)")
            } else {
                permissions.forEach { p ->
                    appendLine("- ${p.id}: granted=${p.isGranted}")
                }
            }
            appendLine()
            appendLine("--- Last Capture Diagnostics ---")
            appendLine("Session State: ${sessionState.label}")
            appendLine("Signal State: ${diagnostics.signalState.label}")
            appendLine("AudioRecord Init: ${diagnostics.audioRecordInitState}")
            appendLine("AudioRecord State: ${diagnostics.audioRecordRecordingState}")
            appendLine("Sample Rate / Ch: ${diagnostics.sampleRate} Hz / ${diagnostics.channelCount}ch")
            appendLine("PCM Format: ${diagnostics.pcmFormat} (buffer ${diagnostics.bufferSizeBytes} B)")
            appendLine("PCM Samples Rx: ${diagnostics.pcmSamplesReceived}")
            appendLine("Captured Bytes: ${diagnostics.totalCapturedBytes}")
            appendLine("RMS / Peak: ${"%.4f".format(Locale.US, diagnostics.currentRms)} (${"%.1f".format(Locale.US, diagnostics.currentRmsDb)} dBFS) / ${"%.4f".format(Locale.US, diagnostics.currentPeak)}")
            appendLine("Zero Buffers / Non-Silent Buffers: ${diagnostics.zeroFilledBuffers} / ${diagnostics.nonSilentBuffers}")
            appendLine("Encoder In / Out Bytes: ${diagnostics.encoderInputBytes} / ${diagnostics.encoderOutputBytes}")
            if (!diagnostics.lastError.isNullOrBlank()) {
                appendLine("Last Error: ${diagnostics.lastError}")
            }
            appendLine()
            if (!crashLog.isNullOrBlank()) {
                appendLine("--- Last Uncaught Crash Report ---")
                appendLine(crashLog.trimEnd())
                appendLine()
            }
            appendLine("--- Diagnostic Logs (${rotatingLogs.size} file snapshot(s)) ---")
            if (rotatingLogs.isNotEmpty()) {
                rotatingLogs.forEach { (name, content) ->
                    appendLine("[$name]")
                    appendLine(content.trimEnd())
                    appendLine()
                }
            } else if (dbLogsPlainText.isNotBlank()) {
                appendLine(dbLogsPlainText.trimEnd())
            } else {
                appendLine("(no logs recorded; developer logging is ${if (developerLoggingEnabled) "ON" else "OFF"})")
            }
            if (logcatBuffer.isNotBlank()) {
                appendLine()
                appendLine("--- App Logcat Buffer (Full Process Logs) ---")
                appendLine(logcatBuffer.trimEnd())
            }
        }
    }

    suspend fun exportTxtToCache(
        context: Context,
        reportText: String
    ): File = withContext(Dispatchers.IO) {
        val dir = prepareShareDir(context)
        val ts = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val out = File(dir, "audio_recording_bug_report_$ts.txt")
        out.writeText(reportText, Charsets.UTF_8)
        out
    }

    suspend fun exportZipToCache(
        context: Context,
        reportText: String,
        crashLog: String?,
        rotatingLogs: List<Pair<String, String>>,
        logcatBuffer: String = ""
    ): File = withContext(Dispatchers.IO) {
        val dir = prepareShareDir(context)
        val ts = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val out = File(dir, "audio_recording_bug_report_$ts.zip")
        ZipOutputStream(FileOutputStream(out)).use { zos ->
            writeZipEntry(zos, "report.txt", reportText)
            if (!crashLog.isNullOrBlank()) {
                writeZipEntry(zos, "last_crash.log", crashLog)
            }
            if (logcatBuffer.isNotBlank()) {
                writeZipEntry(zos, "logcat_buffer.txt", logcatBuffer)
            }
            rotatingLogs.forEach { (name, content) ->
                val safeName = name.replace(Regex("[^A-Za-z0-9._-]"), "_")
                writeZipEntry(zos, "logs/$safeName", content)
            }
        }
        out
    }

    fun createShareIntent(context: Context, file: File, mimeType: String): Intent {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            file
        )
        return Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, "Audio Recording Bug Report (v${BuildConfig.VERSION_NAME} Build ${BuildConfig.VERSION_CODE})")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    private fun prepareShareDir(context: Context): File {
        val dir = File(context.cacheDir, SHARED_LOGS_SUBDIR).apply { mkdirs() }
        // Cleanup older generated bug reports (> 1 hour)
        dir.listFiles()?.forEach { f ->
            if (f.isFile && System.currentTimeMillis() - f.lastModified() > 3_600_000L) {
                runCatching { f.delete() }
            }
        }
        return dir
    }

    private fun writeZipEntry(zos: ZipOutputStream, entryName: String, content: String) {
        zos.putNextEntry(ZipEntry(entryName))
        zos.write(content.toByteArray(Charsets.UTF_8))
        zos.closeEntry()
    }
}
