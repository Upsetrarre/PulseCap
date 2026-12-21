package com.recordingaudio.saz.logging

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.recordingaudio.saz.data.LogDao
import com.recordingaudio.saz.model.LogEntity
import com.recordingaudio.saz.model.LogSeverity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.io.FileWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 100% local diagnostic logging engine.
 *
 * Privacy guarantee:
 * - Zero Firebase, Crashlytics, Analytics, telemetry, or network calls.
 * - Never logs raw audio samples, personal content, or authentication tokens.
 * - Stores bounded rotating log files under Documents/com.recordingaudio.saz/
 *   (app-scoped Documents on strict Scoped Storage, mirrored to shared Documents via MediaStore on API 29+ when requested/exported).
 */
class LogManager(
    private val context: Context,
    private val logDao: LogDao
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val fileMutex = Mutex()
    private val tsFmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US)

    val logs: Flow<List<LogEntity>> = logDao.observeLatest()

    val logDirectory: File
        get() {
            val base = context.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS) ?: context.filesDir
            return File(base, LOG_FOLDER_NAME).apply { mkdirs() }
        }

    val displayLogLocation: String
        get() = "Documents/$LOG_FOLDER_NAME/"

    fun log(severity: LogSeverity, component: String, message: String) {
        val ts = System.currentTimeMillis()
        val sanitizedComp = component.take(40)
        val sanitizedMsg = message.take(1200)
        scope.launch {
            runCatching {
                logDao.insert(
                    LogEntity(
                        timestampMs = ts,
                        severity = severity.label,
                        component = sanitizedComp,
                        message = sanitizedMsg
                    )
                )
                logDao.trimTo(MAX_LOG_ENTRIES)
                appendToRotatingFile(ts, severity.label, sanitizedComp, sanitizedMsg)
            }
        }
    }

    fun logException(component: String, contextMessage: String, throwable: Throwable) {
        val stack = throwable.stackTraceToString().take(900)
        log(LogSeverity.ERROR, component, "$contextMessage: ${throwable.javaClass.simpleName}: ${throwable.message}\n$stack")
    }

    suspend fun clearAll() {
        runCatching { logDao.clearAll() }
        fileMutex.withLock {
            runCatching {
                logDirectory.listFiles()?.forEach { if (it.isFile) it.delete() }
            }
        }
    }

    suspend fun buildCsv(): String {
        val entries = logDao.getAllOrdered()
        return formatLogsAsCsv(entries)
    }

    suspend fun buildPlainText(): String {
        val entries = logDao.getAllOrdered()
        return formatLogsAsText(entries)
    }

    /**
     * Saves a snapshot CSV into the user-visible shared Documents/com.recordingaudio.saz/ directory
     * via MediaStore on Android 10+ (or legacy directory pre-Q).
     */
    suspend fun writeExportSnapshotToDocuments(): Result<Uri> = runCatching {
        val csv = buildCsv()
        val fileName = "pulsecap_logs_${SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())}.csv"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                put(MediaStore.MediaColumns.MIME_TYPE, "text/csv")
                put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_DOCUMENTS}/$LOG_FOLDER_NAME")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Files.getContentUri("external"), values)
                ?: throw IllegalStateException("MediaStore could not create log file in $displayLogLocation")
            resolver.openOutputStream(uri)?.use { out ->
                out.write(csv.toByteArray(Charsets.UTF_8))
            } ?: throw IllegalStateException("Unable to open log output stream.")
            values.clear()
            values.put(MediaStore.MediaColumns.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            uri
        } else {
            val dest = File(logDirectory, fileName)
            dest.writeText(csv, Charsets.UTF_8)
            Uri.fromFile(dest)
        }
    }

    private suspend fun appendToRotatingFile(
        timestampMs: Long,
        severity: String,
        component: String,
        message: String
    ) {
        fileMutex.withLock {
            runCatching {
                val active = File(logDirectory, ACTIVE_LOG_FILE)
                if (active.exists() && active.length() >= MAX_LOG_FILE_BYTES) {
                    val backup = File(logDirectory, BACKUP_LOG_FILE)
                    if (backup.exists()) backup.delete()
                    active.renameTo(backup)
                }
                val line = "[${tsFmt.format(Date(timestampMs))}] [$severity] [$component] $message\n"
                FileWriter(active, true).use { it.write(line) }
            }
        }
    }

    companion object {
        const val LOG_FOLDER_NAME = "com.recordingaudio.saz"
        const val ACTIVE_LOG_FILE = "pulsecap_current.log"
        const val BACKUP_LOG_FILE = "pulsecap_previous.log"
        const val MAX_LOG_ENTRIES = 500
        const val MAX_LOG_FILE_BYTES = 512L * 1024L // 512 KB bounded rotation

        fun formatLogsAsCsv(entries: List<LogEntity>): String {
            val fmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US)
            val sb = StringBuilder()
            sb.append("timestamp,severity,component,message\n")
            for (e in entries) {
                val ts = csvEscape(fmt.format(Date(e.timestampMs)))
                val sev = csvEscape(e.severity)
                val comp = csvEscape(e.component)
                val msg = csvEscape(e.message)
                sb.append(ts).append(',').append(sev).append(',').append(comp).append(',').append(msg).append('\n')
            }
            return sb.toString()
        }

        fun formatLogsAsText(entries: List<LogEntity>): String {
            val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)
            return entries.joinToString("\n") { e ->
                "[${fmt.format(Date(e.timestampMs))}] [${e.severity}] [${e.component}] ${e.message}"
            }
        }

        fun csvEscape(value: String): String {
            val needsQuotes = value.contains(',') || value.contains('"') || value.contains('\n') || value.contains('\r')
            val escaped = value.replace("\"", "\"\"")
            return if (needsQuotes) "\"$escaped\"" else escaped
        }
    }
}
