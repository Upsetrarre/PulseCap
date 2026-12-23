package com.recordingaudio.saz.storage

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.provider.MediaStore
import androidx.core.content.FileProvider
import com.recordingaudio.saz.logging.LogManager
import com.recordingaudio.saz.model.AudioQualityPreset
import com.recordingaudio.saz.model.LogSeverity
import com.recordingaudio.saz.model.RecordingEntity
import com.recordingaudio.saz.model.StorageInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class SavedRecordingFile(
    val fileName: String,
    val uriString: String,
    val fileSizeBytes: Long
)

class RecordingFileManager(
    private val context: Context,
    private val logManager: LogManager
) {
    private val tempDir: File
        get() = File(context.cacheDir, "recording_tmp").apply { mkdirs() }

    private val legacyDir: File
        get() = File(
            context.getExternalFilesDir(Environment.DIRECTORY_MUSIC) ?: context.filesDir,
            FOLDER_NAME
        ).apply { mkdirs() }

    val displayFolderPath: String
        get() = "Music/$FOLDER_NAME/"

    fun createTempFile(preset: AudioQualityPreset): File {
        val unique = "tmp_${System.currentTimeMillis()}.${preset.extension}"
        return File(tempDir, unique)
    }

    fun generateDisplayName(preset: AudioQualityPreset, timestampMs: Long = System.currentTimeMillis()): String {
        val fmt = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US)
        return "AudioRecording_${fmt.format(Date(timestampMs))}.${preset.extension}"
    }

    fun cleanupStaleTempFiles() {
        runCatching {
            tempDir.listFiles()?.forEach { file ->
                if (file.isFile && System.currentTimeMillis() - file.lastModified() > 60_000L) {
                    file.delete()
                }
            }
        }
    }

    fun getStorageInfo(): StorageInfo {
        return runCatching {
            val target = Environment.getExternalStorageDirectory() ?: context.filesDir
            val stat = StatFs(target.absolutePath)
            StorageInfo(
                availableBytes = stat.availableBytes.coerceAtLeast(0L),
                totalBytes = stat.totalBytes.coerceAtLeast(0L)
            )
        }.getOrDefault(StorageInfo())
    }

    fun hasEnoughStorageForRecording(minBytes: Long = StorageInfo.MIN_RECORDING_FREE_BYTES): Boolean {
        val info = getStorageInfo()
        return info.totalBytes == 0L || info.availableBytes >= minBytes
    }

    fun existsAndAccessible(uriString: String): Boolean {
        return runCatching {
            val uri = Uri.parse(uriString)
            context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { true } ?: false
        }.getOrDefault(false)
    }

    /**
     * Publishes a finalized temp recording into MediaStore under "Music/Audio Recording/"
     * on Android 10+ using IS_PENDING so partially written files are never exposed.
     */
    suspend fun publishRecording(
        tempFile: File,
        preset: AudioQualityPreset,
        durationMs: Long
    ): SavedRecordingFile = withContext(Dispatchers.IO) {
        if (!tempFile.exists() || tempFile.length() == 0L) {
            throw IllegalStateException("Temp recording file is missing or empty.")
        }
        val fileName = generateDisplayName(preset)
        val result = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Audio.Media.DISPLAY_NAME, fileName)
                put(MediaStore.Audio.Media.MIME_TYPE, preset.mimeType)
                put(MediaStore.Audio.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MUSIC}/$FOLDER_NAME")
                put(MediaStore.Audio.Media.DURATION, durationMs)
                put(MediaStore.Audio.Media.IS_MUSIC, 1)
                put(MediaStore.Audio.Media.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException("MediaStore failed to allocate output URI in $displayFolderPath")
            try {
                resolver.openOutputStream(uri)?.use { out ->
                    FileInputStream(tempFile).use { input -> input.copyTo(out) }
                } ?: throw IllegalStateException("Unable to open MediaStore output stream.")

                val completeValues = ContentValues().apply {
                    put(MediaStore.Audio.Media.IS_PENDING, 0)
                }
                resolver.update(uri, completeValues, null, null)
                SavedRecordingFile(
                    fileName = fileName,
                    uriString = uri.toString(),
                    fileSizeBytes = tempFile.length()
                )
            } catch (e: Exception) {
                runCatching { resolver.delete(uri, null, null) }
                throw e
            } finally {
                runCatching { tempFile.delete() }
            }
        } else {
            val dest = File(legacyDir, fileName)
            try {
                FileInputStream(tempFile).use { input ->
                    FileOutputStream(dest).use { out -> input.copyTo(out) }
                }
                val uri = FileProvider.getUriForFile(
                    context,
                    "${context.packageName}.fileprovider",
                    dest
                )
                SavedRecordingFile(
                    fileName = fileName,
                    uriString = uri.toString(),
                    fileSizeBytes = dest.length()
                )
            } finally {
                runCatching { tempFile.delete() }
            }
        }

        logManager.log(
            LogSeverity.INFO,
            "Storage",
            "Saved to $displayFolderPath${result.fileName} (${result.fileSizeBytes} bytes)"
        )
        result
    }

    suspend fun renameRecording(recording: RecordingEntity, requestedBaseName: String): Result<Pair<String, String>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val sanitized = sanitizeFileBaseName(requestedBaseName)
                require(sanitized.isNotBlank()) { "Filename cannot be empty." }
                val ext = recording.fileName.substringAfterLast('.', missingDelimiterValue = "")
                val newFullName = if (ext.isNotBlank()) "$sanitized.$ext" else sanitized
                val uri = Uri.parse(recording.uriString)

                val isMediaStoreUri = uri.scheme == "content" && uri.authority == MediaStore.AUTHORITY
                if (isMediaStoreUri && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val values = ContentValues().apply {
                        put(MediaStore.Audio.Media.DISPLAY_NAME, newFullName)
                    }
                    val updated = context.contentResolver.update(uri, values, null, null)
                    if (updated <= 0) {
                        throw IllegalStateException("MediaStore could not rename file.")
                    }
                    newFullName to uri.toString()
                } else {
                    val oldFile = File(legacyDir, recording.fileName)
                    if (!oldFile.exists()) {
                        throw IllegalStateException("File not found on disk.")
                    }
                    val target = File(legacyDir, newFullName)
                    if (!oldFile.renameTo(target)) {
                        throw IllegalStateException("Rename failed on storage.")
                    }
                    val newUri = FileProvider.getUriForFile(
                        context,
                        "${context.packageName}.fileprovider",
                        target
                    )
                    newFullName to newUri.toString()
                }
            }
        }

    suspend fun deleteRecording(recording: RecordingEntity): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val uri = Uri.parse(recording.uriString)
            if (uri.scheme == "content") {
                if (uri.authority == MediaStore.AUTHORITY) {
                    val deleted = context.contentResolver.delete(uri, null, null)
                    if (deleted <= 0) {
                        logManager.log(LogSeverity.WARN, "Storage", "MediaStore delete affected 0 rows for ${recording.fileName}")
                    }
                } else {
                    val f = File(legacyDir, recording.fileName)
                    if (f.exists()) f.delete()
                }
            } else {
                val f = File(uri.path ?: return@runCatching)
                if (f.exists()) f.delete()
            }
            logManager.log(LogSeverity.INFO, "Storage", "Deleted recording: ${recording.fileName}")
        }
    }

    suspend fun exportRecordingToUri(recording: RecordingEntity, destinationUri: Uri): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                val sourceUri = Uri.parse(recording.uriString)
                val input = context.contentResolver.openInputStream(sourceUri)
                    ?: throw IllegalStateException("Cannot open source recording (file missing or inaccessible).")
                val output = context.contentResolver.openOutputStream(destinationUri)
                    ?: throw IllegalStateException("Cannot open destination URI.")
                input.use { src -> output.use { dst -> src.copyTo(dst) } }
                logManager.log(LogSeverity.INFO, "Storage", "Exported ${recording.fileName}")
            }
        }

    fun createShareIntent(recording: RecordingEntity): Intent {
        val uri = Uri.parse(recording.uriString)
        return Intent(Intent.ACTION_SEND).apply {
            type = recording.mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_TITLE, recording.fileName)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    companion object {
        const val FOLDER_NAME = "Audio Recording"

        fun sanitizeFileBaseName(raw: String): String {
            return raw.trim()
                .replace(Regex("[\\\\/:*?\"<>|]"), "_")
                .replace(Regex("\\s+"), "_")
                .take(80)
                .trim('.')
        }

        fun formatFileSize(bytes: Long): String {
            return when {
                bytes < 1024L -> "$bytes B"
                bytes < 1024L * 1024L -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
                bytes < 1024L * 1024L * 1024L -> String.format(Locale.US, "%.2f MB", bytes / (1024.0 * 1024.0))
                else -> String.format(Locale.US, "%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0))
            }
        }

        fun formatDuration(durationMs: Long): String {
            val totalSec = (durationMs / 1000L).coerceAtLeast(0L)
            val hours = totalSec / 3600L
            val mins = (totalSec % 3600L) / 60L
            val secs = totalSec % 60L
            return if (hours > 0) {
                String.format(Locale.US, "%02d:%02d:%02d", hours, mins, secs)
            } else {
                String.format(Locale.US, "%02d:%02d", mins, secs)
            }
        }
    }
}
