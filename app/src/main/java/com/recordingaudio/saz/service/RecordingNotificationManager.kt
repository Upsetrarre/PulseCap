package com.recordingaudio.saz.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import com.recordingaudio.saz.MainActivity
import com.recordingaudio.saz.R
import com.recordingaudio.saz.model.RecordingSnapshot
import com.recordingaudio.saz.model.RecordingState
import com.recordingaudio.saz.storage.RecordingFileManager

class RecordingNotificationManager(private val context: Context) {

    private val systemManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    init {
        ensureChannel()
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val existing = systemManager.getNotificationChannel(CHANNEL_ID)
            if (existing == null) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    context.getString(R.string.notification_channel_name),
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = context.getString(R.string.notification_channel_description)
                    setShowBadge(false)
                    enableVibration(false)
                    setSound(null, null)
                }
                systemManager.createNotificationChannel(channel)
            }
        }
    }

    fun buildNotification(snapshot: RecordingSnapshot): Notification {
        ensureChannel()

        val openAppIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentPendingIntent = PendingIntent.getActivity(
            context,
            REQ_OPEN_APP,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val statusText = when {
            snapshot.state == RecordingState.STARTING -> "Preparing internal capture..."
            snapshot.state == RecordingState.RECORDING -> {
                "REC ${RecordingFileManager.formatDuration(snapshot.durationMs)} • ${snapshot.diagnostics.signalState.label}"
            }
            snapshot.state == RecordingState.PAUSED -> "Paused • ${RecordingFileManager.formatDuration(snapshot.durationMs)}"
            snapshot.state == RecordingState.STOPPING -> "Finalizing & verifying file..."
            snapshot.isCaptureActive -> "Live Preview • ${snapshot.diagnostics.signalState.label}"
            else -> "Idle"
        }

        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle(context.getString(R.string.app_name))
            .setContentText("$statusText  •  ${snapshot.activeFormatLabel}")
            .setSubText(snapshot.activePreset.codecLabel)
            .setContentIntent(contentPendingIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setPriority(NotificationCompat.PRIORITY_LOW)

        when {
            snapshot.state == RecordingState.RECORDING -> {
                builder.addAction(
                    android.R.drawable.ic_media_pause,
                    context.getString(R.string.action_pause),
                    serviceActionIntent(AudioRecordingService.ACTION_PAUSE, REQ_PAUSE)
                )
                builder.addAction(
                    android.R.drawable.ic_menu_close_clear_cancel,
                    context.getString(R.string.action_stop),
                    serviceActionIntent(AudioRecordingService.ACTION_STOP, REQ_STOP)
                )
            }
            snapshot.state == RecordingState.PAUSED -> {
                builder.addAction(
                    android.R.drawable.ic_media_play,
                    context.getString(R.string.action_resume),
                    serviceActionIntent(AudioRecordingService.ACTION_RESUME, REQ_RESUME)
                )
                builder.addAction(
                    android.R.drawable.ic_menu_close_clear_cancel,
                    context.getString(R.string.action_stop),
                    serviceActionIntent(AudioRecordingService.ACTION_STOP, REQ_STOP)
                )
            }
            snapshot.state == RecordingState.IDLE && snapshot.isCaptureActive -> {
                builder.addAction(
                    android.R.drawable.ic_media_play,
                    "Record",
                    serviceActionIntent(AudioRecordingService.ACTION_START, REQ_RECORD)
                )
                builder.addAction(
                    android.R.drawable.ic_menu_close_clear_cancel,
                    "Stop Preview",
                    serviceActionIntent(AudioRecordingService.ACTION_STOP_CAPTURE, REQ_STOP_PREVIEW)
                )
            }
            else -> Unit
        }

        return builder.build()
    }

    fun update(snapshot: RecordingSnapshot) {
        runCatching {
            systemManager.notify(NOTIFICATION_ID, buildNotification(snapshot))
        }
    }

    fun cancel() {
        runCatching { systemManager.cancel(NOTIFICATION_ID) }
    }

    private fun serviceActionIntent(action: String, requestCode: Int): PendingIntent {
        val intent = Intent(context, AudioRecordingService::class.java).apply {
            this.action = action
        }
        return PendingIntent.getService(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    companion object {
        const val CHANNEL_ID = "pulsecap_recording_channel"
        const val NOTIFICATION_ID = 1001
        private const val REQ_OPEN_APP = 10
        private const val REQ_PAUSE = 11
        private const val REQ_RESUME = 12
        private const val REQ_STOP = 13
        private const val REQ_RECORD = 14
        private const val REQ_STOP_PREVIEW = 15
    }
}
