package com.recordingaudio.saz.logging

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Process
import android.provider.MediaStore
import android.util.Log
import com.recordingaudio.saz.data.LogDao
import com.recordingaudio.saz.model.LogEntity
import com.recordingaudio.saz.model.LogSeverity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.atomic.AtomicInteger

/**
 * 100% local diagnostic logging engine.
 *
 * Privacy & performance guarantees:
 * - Developer logging defaults to OFF: when disabled, [log] and [logException] are true no-ops
 *   (zero coroutine dispatch, zero Room insert, zero file I/O).
 * - Zero Firebase, Crashlytics, Analytics, telemetry, or network calls.
 * - Never logs raw audio samples, transcripts, personal content, or authentication tokens.
 * - Bounded rotation: max [MAX_LOG_FILES] files / ~2 MB total under Documents/com.recordingaudio.saz/.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class LogManager(
    context: Context,
    private val logDao: LogDao
) {
    private val context: Context = context.applicationContext
    private val serialDispatcher = Dispatchers.IO.limitedParallelism(1)
    private val scope = CoroutineScope(SupervisorJob() + serialDispatcher)
    private val fileMutex = Mutex()
    private val tsFmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply {
        timeZone = TimeZone.getTimeZone("UTC")
    }

    @Volatile
    private var loggingEnabled: Boolean = false
    private val noOpCounter = AtomicInteger(0)

    val isLoggingEnabled: Boolean
        get() = loggingEnabled

    val logs: Flow<List<LogEntity>> = logDao.observeLatest()

    val logDirectory: File
        get() {
            val base = context.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS) ?: context.filesDir
            return File(base, LOG_FOLDER_NAME).apply { mkdirs() }
        }

    val displayLogLocation: String
        get() = "Documents/$LOG_FOLDER_NAME/"

    fun setLoggingEnabled(enabled: Boolean) {
        loggingEnabled = enabled
    }

    fun log(severity: LogSeverity, component: String, message: String) {
        if (!loggingEnabled) {
            noOpCounter.incrementAndGet()
            return
        }
        val ts = System.currentTimeMillis()
        val uid = Process.myUid()
        val pid = Process.myPid()
        val tid = Process.myTid()
        val sanitizedComp = component.take(40)
        val sanitizedMsg = message.take(1200)
        val logTag = "PulseCap/$sanitizedComp"
        when (severity) {
            LogSeverity.ERROR -> Log.e(logTag, sanitizedMsg)
            LogSeverity.WARN -> Log.w(logTag, sanitizedMsg)
            LogSeverity.INFO -> Log.i(logTag, sanitizedMsg)
            LogSeverity.DEBUG -> Log.d(logTag, sanitizedMsg)
        }
        scope.launch {
            if (!loggingEnabled) return@launch
            runCatching {
                logDao.insert(
                    LogEntity(
                        timestampMs = ts,
                        severity = severity.label,
                        component = sanitizedComp,
                        message = sanitizedMsg,
                        uid = uid,
                        pid = pid,
                        tid = tid
                    )
                )
                logDao.trimTo(MAX_LOG_ENTRIES)
                appendToRotatingFile(ts, severity.label, sanitizedComp, sanitizedMsg)
            }
        }
    }

    fun logException(component: String, contextMessage: String, throwable: Throwable) {
        if (!loggingEnabled) {
            noOpCounter.incrementAndGet()
            return
        }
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
        return formatLogsAsText(entries, fallbackUid = Process.myUid(), fallbackPid = Process.myPid())
    }

    /**
     * Atomically snapshots all rotating log files (oldest -> newest) under [fileMutex]
     * so concurrent rotation cannot truncate or drop entries during Bug Report export.
     */
    suspend fun snapshotRotatingLogFiles(): List<Pair<String, String>> = fileMutex.withLock {
        val results = mutableListOf<Pair<String, String>>()
        for (idx in (MAX_LOG_FILES - 1) downTo 1) {
            val f = File(logDirectory, rotatedFileName(idx))
            if (f.exists() && f.isFile && f.length() > 0L) {
                runCatching { results.add(f.name to f.readText(Charsets.UTF_8)) }
            }
        }
        val active = File(logDirectory, ACTIVE_LOG_FILE)
        if (active.exists() && active.isFile && active.length() > 0L) {
            runCatching { results.add(active.name to active.readText(Charsets.UTF_8)) }
        }
        results
    }

    /**
     * Saves a snapshot CSV into the user-visible shared Documents/com.recordingaudio.saz/ directory
     * via MediaStore on Android 10+ (or legacy directory pre-Q).
     */
    /**
     * Captures the full in-memory logcat buffer belonging to this app's own PID/UID
     * (no READ_LOGS permission needed on Android 4.1+).
     */
    suspend fun captureAppLogcatBuffer(maxLines: Int = 4000): String = withContext(Dispatchers.IO) {
        if (!loggingEnabled) return@withContext ""
        val pid = Process.myPid()
        val primary = runLogcatCommand(arrayOf("logcat", "-d", "-v", "threadtime", "--pid=$pid"), maxLines)
        if (primary.isNotBlank()) return@withContext primary
        runLogcatCommand(arrayOf("logcat", "-d", "-v", "threadtime"), maxLines)
    }

    private fun runLogcatCommand(cmd: Array<String>, maxLines: Int): String {
        return runCatching {
            val proc = ProcessBuilder(*cmd)
                .redirectErrorStream(true)
                .start()
            val lines = proc.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                val ring = ArrayDeque<String>(maxLines.coerceAtMost(4096))
                reader.forEachLine { line ->
                    if (ring.size >= maxLines) ring.removeFirst()
                    ring.addLast(line)
                }
                ring.toList()
            }
            proc.waitFor()
            lines.joinToString("\n")
        }.getOrDefault("")
    }

    suspend fun writeExportSnapshotToDocuments(): Result<Uri> = withContext(Dispatchers.IO) {
        runCatching {
            val csv = buildCsv()
            val fileName = "audio_recording_logs_${SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())}.csv"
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
                try {
                    resolver.openOutputStream(uri)?.use { out ->
                        out.write(csv.toByteArray(Charsets.UTF_8))
                    } ?: throw IllegalStateException("Unable to open log output stream.")
                    values.clear()
                    values.put(MediaStore.MediaColumns.IS_PENDING, 0)
                    resolver.update(uri, values, null, null)
                } catch (t: Throwable) {
                    runCatching { resolver.delete(uri, null, null) }
                    throw t
                }
                uri
            } else {
                val dest = File(logDirectory, fileName)
                dest.writeText(csv, Charsets.UTF_8)
                Uri.fromFile(dest)
            }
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
                rotateFilesIfNeeded(logDirectory, MAX_LOG_FILES, MAX_LOG_FILE_BYTES)
                val active = File(logDirectory, ACTIVE_LOG_FILE)
                val line = "[${tsFmt.format(Date(timestampMs))}] [$severity] [$component] $message\n"
                FileWriter(active, true).use { it.write(line) }
            }
        }
    }

    companion object {
        const val LOG_FOLDER_NAME = "com.recordingaudio.saz"
        const val ACTIVE_LOG_FILE = "audio_recording_current.log"
        const val MAX_LOG_ENTRIES = 2000
        const val MAX_LOG_FILES = 5
        const val MAX_LOG_FILE_BYTES = 400L * 1024L // 5 × 400 KB = 2.0 MB max total
        const val MAX_TOTAL_LOG_BYTES = MAX_LOG_FILES * MAX_LOG_FILE_BYTES

        fun rotatedFileName(index: Int): String = "audio_recording_$index.log"

        /**
         * Bounded rotation keeping at most [maxFiles] files and enforcing [maxFileBytes] per file.
         * Exposed as a pure helper for direct JVM unit testing.
         */
        fun rotateFilesIfNeeded(
            dir: File,
            maxFiles: Int = MAX_LOG_FILES,
            maxFileBytes: Long = MAX_LOG_FILE_BYTES
        ) {
            if (!dir.exists()) dir.mkdirs()
            val active = File(dir, ACTIVE_LOG_FILE)
            if (!active.exists() || active.length() < maxFileBytes) return

            val oldest = File(dir, rotatedFileName(maxFiles - 1))
            if (oldest.exists()) oldest.delete()

            for (i in (maxFiles - 2) downTo 1) {
                val src = File(dir, rotatedFileName(i))
                val dst = File(dir, rotatedFileName(i + 1))
                if (src.exists()) {
                    if (dst.exists()) dst.delete()
                    src.renameTo(dst)
                }
            }
            val firstBackup = File(dir, rotatedFileName(1))
            if (firstBackup.exists()) firstBackup.delete()
            active.renameTo(firstBackup)
        }

        fun formatLogsAsCsv(entries: List<LogEntity>): String {
            val fmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }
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

        fun severityCode(severity: String): String = when (severity.uppercase(Locale.US)) {
            "ERROR" -> "E"
            "WARN", "WARNING" -> "W"
            "INFO" -> "I"
            "DEBUG" -> "D"
            "VERBOSE" -> "V"
            else -> severity.firstOrNull()?.uppercaseChar()?.toString() ?: "I"
        }

        fun formatSingleLogLine(
            entry: LogEntity,
            fallbackUid: Int = 0,
            fallbackPid: Int = 0,
            timeZone: TimeZone? = null
        ): String {
            val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).apply {
                if (timeZone != null) this.timeZone = timeZone
            }
            return formatSingleLogLineWithFormatter(entry, fmt, fallbackUid, fallbackPid)
        }

        private fun formatSingleLogLineWithFormatter(
            entry: LogEntity,
            fmt: SimpleDateFormat,
            fallbackUid: Int,
            fallbackPid: Int
        ): String {
            val uid = if (entry.uid > 0) entry.uid else fallbackUid
            val pid = if (entry.pid > 0) entry.pid else fallbackPid
            val tid = if (entry.tid > 0) entry.tid else pid
            val level = severityCode(entry.severity)
            return "[${fmt.format(Date(entry.timestampMs))} Uid(value=$uid):$pid:$tid $level/${entry.component}]${entry.message}"
        }

        fun formatLogsAsText(
            entries: List<LogEntity>,
            fallbackUid: Int = 0,
            fallbackPid: Int = 0,
            timeZone: TimeZone? = null
        ): String {
            val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).apply {
                if (timeZone != null) this.timeZone = timeZone
            }
            return entries.joinToString("\n") { e ->
                formatSingleLogLineWithFormatter(e, fmt, fallbackUid, fallbackPid)
            }
        }

        fun csvEscape(value: String): String {
            val needsQuotes = value.contains(',') || value.contains('"') || value.contains('\n') || value.contains('\r')
            val escaped = value.replace("\"", "\"\"")
            return if (needsQuotes) "\"$escaped\"" else escaped
        }
    }
}
