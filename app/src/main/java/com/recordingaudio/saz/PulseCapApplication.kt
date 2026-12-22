package com.recordingaudio.saz

import android.app.Application
import android.os.Build
import com.recordingaudio.saz.audio.AudioCaptureManager
import com.recordingaudio.saz.audio.AudioEncoderManager
import com.recordingaudio.saz.audio.AudioPlaybackManager
import com.recordingaudio.saz.data.AppDatabase
import com.recordingaudio.saz.data.RecordingRepository
import com.recordingaudio.saz.data.SettingsRepository
import com.recordingaudio.saz.logging.LogManager
import com.recordingaudio.saz.model.LogSeverity
import com.recordingaudio.saz.permissions.PermissionManager
import com.recordingaudio.saz.service.RecordingNotificationManager
import com.recordingaudio.saz.storage.RecordingFileManager

class PulseCapApplication : Application() {

    lateinit var database: AppDatabase
        private set
    lateinit var logManager: LogManager
        private set
    lateinit var settingsRepository: SettingsRepository
        private set
    lateinit var recordingRepository: RecordingRepository
        private set
    lateinit var fileManager: RecordingFileManager
        private set
    lateinit var encoderManager: AudioEncoderManager
        private set
    lateinit var captureManager: AudioCaptureManager
        private set
    lateinit var playbackManager: AudioPlaybackManager
        private set
    lateinit var notificationManager: RecordingNotificationManager
        private set
    lateinit var permissionManager: PermissionManager
        private set

    override fun onCreate() {
        super.onCreate()
        database = AppDatabase.getInstance(this)
        logManager = LogManager(this, database.logDao())
        settingsRepository = SettingsRepository(this)
        recordingRepository = RecordingRepository(database.recordingDao())
        fileManager = RecordingFileManager(this, logManager)
        encoderManager = AudioEncoderManager(logManager)
        captureManager = AudioCaptureManager(this, logManager)
        playbackManager = AudioPlaybackManager(this, logManager)
        notificationManager = RecordingNotificationManager(this)
        permissionManager = PermissionManager(this)

        fileManager.cleanupStaleTempFiles()
        logManager.log(
            LogSeverity.INFO,
            "App",
            "Audio Recording started | pkg=$packageName | SDK=${Build.VERSION.SDK_INT} | " +
                "ABIs=${Build.SUPPORTED_ABIS.joinToString()} | " +
                "recAudio=${permissionManager.isRecordAudioGranted()} | " +
                "notif=${permissionManager.areNotificationsGranted()} | " +
                "overlay=${permissionManager.isOverlayGranted()} | " +
                "batteryUnrestricted=${permissionManager.isBatteryUnrestricted()}"
        )
    }
}
