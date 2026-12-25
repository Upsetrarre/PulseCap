package com.recordingaudio.saz.update

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.content.pm.PackageInfoCompat
import com.recordingaudio.saz.BuildConfig
import com.recordingaudio.saz.R
import com.recordingaudio.saz.model.UpdateCheckResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.Locale

data class ApkReleaseAsset(
    val name: String,
    val downloadUrl: String,
    val sizeBytes: Long,
    val sha256: String? = null
)

data class DownloadedUpdateApk(
    val cacheFile: File,
    val savedDocumentLocation: String,
    val archiveVersionName: String?,
    val archiveVersionCode: Long
)

/**
 * Lightweight, zero-dependency GitHub Releases checker & optional verified APK downloader.
 *
 * Security guarantees:
 * - Strictly HTTPS against GitHub release/asset hosts (every redirect hop is re-validated).
 * - Validates APK ZIP magic bytes, optional SHA-256 digest from GitHub release metadata,
 *   matching packageName, and non-downgrading versionCode before handing off to the installer.
 * - Archives a copy to Documents/release/ and hands a FileProvider URI to the user's preferred
 *   installer / App Manager / File Manager handler via ACTION_VIEW.
 */
object UpdateChecker {

    const val DEFAULT_REPO = "Upsetrarre/PulseCap"
    const val AUTO_CHECK_COOLDOWN_MS = 12L * 60L * 60L * 1000L // 12 hours
    const val RELEASE_SUBFOLDER = "release"
    const val MAX_APK_BYTES = 250L * 1024L * 1024L
    private const val MAX_REDIRECTS = 5
    private const val APK_MIME_TYPE = "application/vnd.android.package-archive"
    private const val CHANNEL_ID = "audio_recording_updates_channel"
    private const val NOTIFICATION_ID = 2002
    private val REPO_REGEX = Regex("^[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+$")
    private val SHA256_REGEX = Regex("^[0-9a-fA-F]{64}$")
    private val ALLOWED_APK_URL_PREFIXES = listOf(
        "https://github.com/",
        "https://objects.githubusercontent.com/",
        "https://release-assets.githubusercontent.com/"
    )

    fun isValidRepoSlug(raw: String): Boolean {
        return REPO_REGEX.matches(raw.trim())
    }

    /**
     * Returns true if [latestTag] represents a strictly newer semantic version than [currentVersion].
     * Safely strips leading 'v'/'V' and any pre-release/build suffix (e.g. "-beta.1").
     */
    fun isNewerVersion(latestTag: String, currentVersion: String): Boolean {
        val latest = parseVersionParts(latestTag) ?: return false
        val current = parseVersionParts(currentVersion) ?: return false
        val maxLen = maxOf(latest.first.size, current.first.size)
        for (i in 0 until maxLen) {
            val l = latest.first.getOrElse(i) { 0 }
            val c = current.first.getOrElse(i) { 0 }
            if (l != c) return l > c
        }
        if (latest.second == null && current.second != null) return true
        if (latest.second != null && current.second == null) return false
        if (latest.second != null && current.second != null) {
            return latest.second!! > current.second!!
        }
        return false
    }

    private fun parseVersionParts(raw: String): Pair<List<Int>, String?>? {
        val withoutPrefix = raw.trim()
            .removePrefix("v")
            .removePrefix("V")
            .substringBefore('+')
            .trim()
        val preRelease = if ('-' in withoutPrefix) {
            withoutPrefix.substringAfter('-').trim().ifEmpty { null }
        } else {
            null
        }
        val cleaned = withoutPrefix.substringBefore('-').trim()
        if (cleaned.isEmpty()) return null
        val parts = cleaned.split('.')
        val parsed = parts.mapNotNull { it.toIntOrNull() }
        return if (parsed.size == parts.size && parsed.isNotEmpty()) parsed to preRelease else null
    }

    fun safeReleaseUrl(rawUrl: String?, fallbackRepo: String): String {
        val candidate = rawUrl?.trim().orEmpty()
        if (candidate.startsWith("https://github.com/")) return candidate
        val safeRepo = if (isValidRepoSlug(fallbackRepo)) fallbackRepo.trim() else DEFAULT_REPO
        return "https://github.com/$safeRepo/releases/"
    }

    fun safeApkDownloadUrl(rawUrl: String?): String? {
        val candidate = rawUrl?.trim().orEmpty()
        if (candidate.isEmpty()) return null
        return candidate.takeIf { url ->
            ALLOWED_APK_URL_PREFIXES.any { prefix -> url.startsWith(prefix, ignoreCase = false) }
        }
    }

    fun parseSha256Digest(raw: String?): String? {
        val cleaned = raw?.trim().orEmpty()
            .removePrefix("sha256:")
            .removePrefix("SHA256:")
            .trim()
        return cleaned.takeIf { SHA256_REGEX.matches(it) }?.lowercase(Locale.US)
    }

    fun sanitizeApkFileName(raw: String, fallbackTag: String = "latest"): String {
        val base = raw.trim()
            .substringAfterLast('/')
            .substringAfterLast('\\')
            .replace(Regex("[^A-Za-z0-9._-]"), "_")
            .replace("..", "_")
            .trim('_')
        val candidate = if (base.isNotEmpty()) base else "Audio-Recording-${fallbackTag.replace(Regex("[^A-Za-z0-9._-]"), "_")}.apk"
        return if (candidate.lowercase(Locale.US).endsWith(".apk")) candidate else "$candidate.apk"
    }

    fun selectBestApkAsset(assets: JSONArray?): ApkReleaseAsset? {
        if (assets == null || assets.length() == 0) return null
        val candidates = mutableListOf<ApkReleaseAsset>()
        for (i in 0 until assets.length()) {
            val obj = assets.optJSONObject(i) ?: continue
            val name = optStringOrNull(obj, "name") ?: continue
            if (!name.lowercase(Locale.US).endsWith(".apk")) continue
            val downloadUrl = safeApkDownloadUrl(optStringOrNull(obj, "browser_download_url")) ?: continue
            val size = obj.optLong("size", 0L).coerceAtLeast(0L)
            val digest = parseSha256Digest(optStringOrNull(obj, "digest"))
            candidates.add(
                ApkReleaseAsset(
                    name = sanitizeApkFileName(name),
                    downloadUrl = downloadUrl,
                    sizeBytes = size,
                    sha256 = digest
                )
            )
        }
        if (candidates.isEmpty()) return null
        return candidates.firstOrNull { asset ->
            val lower = asset.name.lowercase(Locale.US)
            lower.contains("arm64-v8a") || lower.contains("arm64") || lower.contains("aarch64")
        } ?: candidates.first()
    }

    suspend fun checkLatestRelease(
        repoSlug: String,
        currentVersion: String = BuildConfig.VERSION_NAME
    ): UpdateCheckResult = withContext(Dispatchers.IO) {
        val repo = repoSlug.trim()
        if (!isValidRepoSlug(repo)) {
            return@withContext UpdateCheckResult(
                isChecking = false,
                currentVersion = currentVersion,
                errorMessage = "Invalid repository format. Use owner/repo."
            )
        }

        val apiUrl = "https://api.github.com/repos/$repo/releases/latest"
        var conn: HttpURLConnection? = null
        try {
            conn = (URL(apiUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 8000
                readTimeout = 8000
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "AudioRecording/$currentVersion")
            }
            val code = conn.responseCode
            val checkedAt = System.currentTimeMillis()
            if (code == HttpURLConnection.HTTP_NOT_FOUND) {
                return@withContext UpdateCheckResult(
                    isChecking = false,
                    currentVersion = currentVersion,
                    latestVersion = currentVersion,
                    releaseUrl = "https://github.com/$repo/releases/",
                    isUpdateAvailable = false,
                    checkedAtMs = checkedAt,
                    errorMessage = "No published GitHub releases yet."
                )
            }
            if (code == HttpURLConnection.HTTP_FORBIDDEN) {
                return@withContext UpdateCheckResult(
                    isChecking = false,
                    currentVersion = currentVersion,
                    checkedAtMs = checkedAt,
                    errorMessage = "GitHub API rate limit reached. Try again later."
                )
            }
            if (code !in 200..299) {
                return@withContext UpdateCheckResult(
                    isChecking = false,
                    currentVersion = currentVersion,
                    checkedAtMs = checkedAt,
                    errorMessage = "GitHub returned HTTP $code"
                )
            }

            val body = BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { reader ->
                val sb = StringBuilder()
                val buf = CharArray(4096)
                var total = 0
                while (total < 512 * 1024) {
                    val read = reader.read(buf)
                    if (read <= 0) break
                    sb.append(buf, 0, read)
                    total += read
                }
                sb.toString()
            }
            val json = JSONObject(body)
            val tag = optStringOrNull(json, "tag_name")?.trim().orEmpty()
            val htmlUrl = safeReleaseUrl(optStringOrNull(json, "html_url"), repo)
            val notes = optStringOrNull(json, "body")?.trim()?.take(280).orEmpty()
            val apkAsset = selectBestApkAsset(json.optJSONArray("assets"))
            val updateAvailable = tag.isNotEmpty() && isNewerVersion(tag, currentVersion)

            UpdateCheckResult(
                isChecking = false,
                currentVersion = currentVersion,
                latestVersion = tag.ifEmpty { null },
                releaseUrl = htmlUrl,
                releaseNotes = notes.ifEmpty { null },
                apkAssetUrl = apkAsset?.downloadUrl,
                apkAssetName = apkAsset?.name,
                apkAssetSizeBytes = apkAsset?.sizeBytes ?: 0L,
                apkSha256 = apkAsset?.sha256,
                isUpdateAvailable = updateAvailable,
                checkedAtMs = checkedAt
            )
        } catch (e: Exception) {
            UpdateCheckResult(
                isChecking = false,
                currentVersion = currentVersion,
                checkedAtMs = System.currentTimeMillis(),
                errorMessage = e.message ?: "Network error while checking GitHub"
            )
        } finally {
            conn?.disconnect()
        }
    }

    suspend fun downloadAndVerifyUpdateApk(
        context: Context,
        downloadUrl: String,
        fileName: String,
        expectedSizeBytes: Long = 0L,
        expectedSha256: String? = null,
        currentVersionCode: Long = BuildConfig.VERSION_CODE.toLong(),
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit = { _, _ -> }
    ): Result<DownloadedUpdateApk> = withContext(Dispatchers.IO) {
        runCatching {
            val safeUrl = safeApkDownloadUrl(downloadUrl)
                ?: throw SecurityException("Blocked non-GitHub APK download URL.")
            val safeName = sanitizeApkFileName(fileName)
            val releaseCacheDir = File(context.cacheDir, RELEASE_SUBFOLDER).apply { mkdirs() }
            // Keep cache tidy by removing older temporary/previous cached APKs
            releaseCacheDir.listFiles()?.forEach { old ->
                if (old.isFile && (old.name.endsWith(".part") || old.name != safeName)) {
                    runCatching { old.delete() }
                }
            }
            val partFile = File(releaseCacheDir, "$safeName.part")
            val finalCacheFile = File(releaseCacheDir, safeName)
            if (partFile.exists()) partFile.delete()

            val conn = openSafeGithubConnection(safeUrl)
            try {
                val contentLength = conn.contentLengthLong.let { len ->
                    if (len > 0L) len else expectedSizeBytes.coerceAtLeast(0L)
                }
                if (contentLength > MAX_APK_BYTES) {
                    throw IllegalStateException("APK size exceeds 250 MB safety limit.")
                }

                val digest = MessageDigest.getInstance("SHA-256")
                var totalRead = 0L
                var lastReportMs = 0L
                val buffer = ByteArray(32 * 1024)
                var headerChecked = false

                conn.inputStream.use { input ->
                    FileOutputStream(partFile).use { output ->
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val read = input.read(buffer)
                            if (read <= 0) break
                            if (!headerChecked) {
                                if (read < 4 ||
                                    buffer[0] != 0x50.toByte() ||
                                    buffer[1] != 0x4B.toByte() ||
                                    buffer[2] != 0x03.toByte() ||
                                    buffer[3] != 0x04.toByte()
                                ) {
                                    throw IllegalStateException("Downloaded file is not a valid APK archive.")
                                }
                                headerChecked = true
                            }
                            totalRead += read
                            if (totalRead > MAX_APK_BYTES) {
                                throw IllegalStateException("APK download exceeded 250 MB safety limit.")
                            }
                            digest.update(buffer, 0, read)
                            output.write(buffer, 0, read)
                            val now = System.currentTimeMillis()
                            if (now - lastReportMs >= 80L) {
                                lastReportMs = now
                                onProgress(totalRead, contentLength)
                            }
                        }
                        output.flush()
                    }
                }
                onProgress(totalRead, if (contentLength > 0L) contentLength else totalRead)

                if (totalRead < 1024L) {
                    throw IllegalStateException("Downloaded APK file is unexpectedly small or empty.")
                }

                val expectedDigest = parseSha256Digest(expectedSha256)
                if (expectedDigest != null) {
                    val actualDigest = digest.digest().joinToString("") { "%02x".format(it) }
                    if (!actualDigest.equals(expectedDigest, ignoreCase = true)) {
                        throw SecurityException("APK SHA-256 checksum mismatch. Download aborted.")
                    }
                }
            } catch (t: Throwable) {
                runCatching { partFile.delete() }
                throw t
            } finally {
                conn.disconnect()
            }

            // Verify APK metadata via Android PackageManager before saving or launching installer
            val pm = context.packageManager
            val archiveInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageArchiveInfo(partFile.absolutePath, PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageArchiveInfo(partFile.absolutePath, 0)
            } ?: run {
                runCatching { partFile.delete() }
                throw IllegalStateException("Android could not parse the downloaded APK.")
            }

            if (archiveInfo.packageName != context.packageName) {
                runCatching { partFile.delete() }
                throw SecurityException(
                    "APK package mismatch (${archiveInfo.packageName} != ${context.packageName})."
                )
            }
            val archiveVersionCode = PackageInfoCompat.getLongVersionCode(archiveInfo)
            if (archiveVersionCode < currentVersionCode) {
                runCatching { partFile.delete() }
                throw IllegalStateException(
                    "Downloaded APK versionCode ($archiveVersionCode) is older than installed ($currentVersionCode)."
                )
            }

            if (finalCacheFile.exists()) finalCacheFile.delete()
            if (!partFile.renameTo(finalCacheFile)) {
                partFile.copyTo(finalCacheFile, overwrite = true)
                partFile.delete()
            }

            // Archive verified copy into /Documents/release/
            val savedLocation = saveCopyToDocumentsRelease(context, finalCacheFile, safeName)

            DownloadedUpdateApk(
                cacheFile = finalCacheFile,
                savedDocumentLocation = savedLocation,
                archiveVersionName = archiveInfo.versionName,
                archiveVersionCode = archiveVersionCode
            )
        }
    }

    private fun openSafeGithubConnection(initialUrl: String): HttpURLConnection {
        var currentUrl = initialUrl
        repeat(MAX_REDIRECTS) {
            val safe = safeApkDownloadUrl(currentUrl)
                ?: throw SecurityException("Blocked redirect to untrusted host.")
            val conn = (URL(safe).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                instanceFollowRedirects = false
                connectTimeout = 15000
                readTimeout = 30000
                setRequestProperty("Accept", "application/octet-stream")
                setRequestProperty("User-Agent", "AudioRecording/${BuildConfig.VERSION_NAME}")
            }
            val code = conn.responseCode
            if (code in listOf(
                    HttpURLConnection.HTTP_MOVED_PERM,
                    HttpURLConnection.HTTP_MOVED_TEMP,
                    HttpURLConnection.HTTP_SEE_OTHER,
                    307,
                    308
                )
            ) {
                val next = conn.getHeaderField("Location")
                conn.disconnect()
                if (next.isNullOrBlank()) {
                    throw IllegalStateException("Empty redirect URL while downloading APK.")
                }
                currentUrl = URL(URL(safe), next).toString()
                return@repeat
            }
            if (code !in 200..299) {
                conn.disconnect()
                throw IllegalStateException("APK download failed with HTTP $code.")
            }
            return conn
        }
        throw IllegalStateException("Too many redirects while downloading APK.")
    }

    private fun saveCopyToDocumentsRelease(
        context: Context,
        sourceApk: File,
        safeName: String
    ): String {
        val relativeDir = "${Environment.DIRECTORY_DOCUMENTS}/$RELEASE_SUBFOLDER"
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, safeName)
                put(MediaStore.MediaColumns.MIME_TYPE, APK_MIME_TYPE)
                put(MediaStore.MediaColumns.RELATIVE_PATH, relativeDir)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val collection = MediaStore.Files.getContentUri("external")
            val uri = resolver.insert(collection, values)
                ?: throw IllegalStateException("Could not create APK entry in Documents/$RELEASE_SUBFOLDER/.")
            try {
                resolver.openOutputStream(uri)?.use { out ->
                    FileInputStream(sourceApk).use { input ->
                        input.copyTo(out, bufferSize = 32 * 1024)
                    }
                    out.flush()
                } ?: throw IllegalStateException("Could not open output stream for Documents/$RELEASE_SUBFOLDER/.")
                values.clear()
                values.put(MediaStore.MediaColumns.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
                "Documents/$RELEASE_SUBFOLDER/$safeName"
            } catch (t: Throwable) {
                runCatching { resolver.delete(uri, null, null) }
                throw t
            }
        } else {
            val base = context.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS) ?: context.filesDir
            val destDir = File(base, RELEASE_SUBFOLDER).apply { mkdirs() }
            val destFile = File(destDir, safeName)
            sourceApk.copyTo(destFile, overwrite = true)
            "Documents/$RELEASE_SUBFOLDER/$safeName"
        }
    }

    fun canInstallPackages(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.packageManager.canRequestPackageInstalls()
        } else {
            true
        }
    }

    fun createInstallUnknownAppsIntent(context: Context): Intent {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            ).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        } else {
            Intent(Settings.ACTION_SECURITY_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
    }

    fun createInstallerIntent(context: Context, apkFile: File): Intent {
        val apkUri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile
        )
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(apkUri, APK_MIME_TYPE)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    private fun optStringOrNull(json: JSONObject, key: String): String? {
        if (!json.has(key) || json.isNull(key)) return null
        return json.optString(key, "").takeIf { it.isNotEmpty() && it != "null" }
    }

    fun notifyUpdateIfAllowed(context: Context, result: UpdateCheckResult, repoSlug: String = DEFAULT_REPO) {
        if (!result.isUpdateAvailable) return
        val version = result.latestVersion ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return
        }

        val mgr = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && mgr.getNotificationChannel(CHANNEL_ID) == null) {
            val ch = NotificationChannel(
                CHANNEL_ID,
                context.getString(R.string.update_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = context.getString(R.string.update_channel_description)
            }
            mgr.createNotificationChannel(ch)
        }

        val releaseUrl = safeReleaseUrl(result.releaseUrl, repoSlug)
        val openIntent = Intent(Intent.ACTION_VIEW, Uri.parse(releaseUrl)).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        val pi = PendingIntent.getActivity(
            context,
            NOTIFICATION_ID,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notif = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle(context.getString(R.string.app_name))
            .setContentText(context.getString(R.string.settings_updates_available, version))
            .setAutoCancel(true)
            .setContentIntent(pi)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()

        runCatching { mgr.notify(NOTIFICATION_ID, notif) }
    }
}
