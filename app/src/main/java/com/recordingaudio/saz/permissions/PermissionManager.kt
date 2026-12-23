package com.recordingaudio.saz.permissions

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.recordingaudio.saz.model.PermissionItemStatus

class PermissionManager(context: Context) {
    private val context: Context = context.applicationContext

    fun isRecordAudioGranted(): Boolean {
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun areNotificationsGranted(): Boolean {
        val runtimeOk = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
        return runtimeOk && NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    fun isBatteryUnrestricted(): Boolean {
        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        return pm.isIgnoringBatteryOptimizations(context.packageName)
    }

    fun isOverlayGranted(): Boolean {
        return Settings.canDrawOverlays(context)
    }

    fun inspectAll(): List<PermissionItemStatus> {
        return listOf(
            PermissionItemStatus(
                id = ID_MICROPHONE,
                title = "Microphone (RECORD_AUDIO)",
                description = "Android 10+ requires this runtime permission for AudioPlaybackCapture even though Audio Recording records internal playback only and never accesses the microphone.",
                isGranted = isRecordAudioGranted(),
                isRequiredForInternalCapture = true,
                note = "Required by Android OS to initialize internal AudioPlaybackCapture."
            ),
            PermissionItemStatus(
                id = ID_NOTIFICATIONS,
                title = "Notifications",
                description = "Displays the ongoing foreground recording timer and direct Pause / Resume / Stop controls while Audio Recording runs in the background.",
                isGranted = areNotificationsGranted(),
                isRequiredForInternalCapture = false,
                note = "Recommended so Android keeps recording controls accessible."
            ),
            PermissionItemStatus(
                id = ID_BATTERY,
                title = "Battery Usage",
                description = "Unrestricted battery access helps prevent Android from suspending long internal recording sessions.",
                isGranted = isBatteryUnrestricted(),
                isRequiredForInternalCapture = false,
                note = "Audio Recording never requests unrestricted battery automatically."
            ),
            PermissionItemStatus(
                id = ID_OVERLAY,
                title = "Display Over Other Apps",
                description = "Optional permission used only when you explicitly turn on the compact floating quick-control pill.",
                isGranted = isOverlayGranted(),
                isRequiredForInternalCapture = false,
                note = "Not required when using in-app or notification controls."
            )
        )
    }

    fun openSettingsFor(permissionId: String) {
        val intent = when (permissionId) {
            ID_NOTIFICATIONS -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                        putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                    }
                } else {
                    appDetailsIntent()
                }
            }
            ID_BATTERY -> Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
            ID_OVERLAY -> Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:${context.packageName}")
            )
            else -> appDetailsIntent()
        }.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        runCatching { context.startActivity(intent) }
            .onFailure {
                runCatching { context.startActivity(appDetailsIntent().addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            }
    }

    private fun appDetailsIntent(): Intent {
        return Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.parse("package:${context.packageName}")
        )
    }

    companion object {
        const val ID_MICROPHONE = "microphone"
        const val ID_NOTIFICATIONS = "notifications"
        const val ID_BATTERY = "battery"
        const val ID_OVERLAY = "overlay"
    }
}
