package com.recordingaudio.saz.update

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.recordingaudio.saz.BuildConfig
import com.recordingaudio.saz.R
import com.recordingaudio.saz.model.UpdateCheckResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL

/**
 * Lightweight, zero-dependency GitHub Releases checker.
 * Strictly read-only HTTPS lookup against https://api.github.com/repos/{owner}/{repo}/releases/latest.
 * Opens the verified GitHub release page in the user's browser rather than sideloading APKs directly.
 */
object UpdateChecker {

    const val DEFAULT_REPO = "Upsetrarre/Unknown"
    const val AUTO_CHECK_COOLDOWN_MS = 12L * 60L * 60L * 1000L // 12 hours
    private const val CHANNEL_ID = "audio_recording_updates_channel"
    private const val NOTIFICATION_ID = 2002
    private val REPO_REGEX = Regex("^[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+$")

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
        val maxLen = maxOf(latest.size, current.size)
        for (i in 0 until maxLen) {
            val l = latest.getOrElse(i) { 0 }
            val c = current.getOrElse(i) { 0 }
            if (l != c) return l > c
        }
        return false
    }

    private fun parseVersionParts(raw: String): List<Int>? {
        val cleaned = raw.trim()
            .removePrefix("v")
            .removePrefix("V")
            .substringBefore('-')
            .substringBefore('+')
            .trim()
        if (cleaned.isEmpty()) return null
        val parts = cleaned.split('.')
        val parsed = parts.mapNotNull { it.toIntOrNull() }
        return if (parsed.size == parts.size && parsed.isNotEmpty()) parsed else null
    }

    fun safeReleaseUrl(rawUrl: String?, fallbackRepo: String): String {
        val candidate = rawUrl?.trim().orEmpty()
        if (candidate.startsWith("https://github.com/")) return candidate
        val safeRepo = if (isValidRepoSlug(fallbackRepo)) fallbackRepo.trim() else DEFAULT_REPO
        return "https://github.com/$safeRepo/releases"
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
                    releaseUrl = "https://github.com/$repo/releases",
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

            val body = BufferedReader(InputStreamReader(conn.inputStream)).use { it.readText() }
            val json = JSONObject(body)
            val tag = json.optString("tag_name").trim()
            val htmlUrl = safeReleaseUrl(json.optString("html_url"), repo)
            val notes = json.optString("body").trim().take(280)
            val updateAvailable = tag.isNotEmpty() && isNewerVersion(tag, currentVersion)

            UpdateCheckResult(
                isChecking = false,
                currentVersion = currentVersion,
                latestVersion = tag.ifEmpty { null },
                releaseUrl = htmlUrl,
                releaseNotes = notes.ifEmpty { null },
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

    fun notifyUpdateIfAllowed(context: Context, result: UpdateCheckResult) {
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

        val releaseUrl = safeReleaseUrl(result.releaseUrl, DEFAULT_REPO)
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
