package com.recordingaudio.saz.ui

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.recordingaudio.saz.BuildConfig
import com.recordingaudio.saz.PulseCapApplication
import com.recordingaudio.saz.data.PresetJsonCodec
import com.recordingaudio.saz.data.PresetValidationResult
import com.recordingaudio.saz.logging.BugReportGenerator
import com.recordingaudio.saz.logging.CrashHandler
import com.recordingaudio.saz.model.AnimationPreset
import com.recordingaudio.saz.model.AppLanguage
import com.recordingaudio.saz.model.AudioQualityPreset
import com.recordingaudio.saz.model.AudioSourceMode
import com.recordingaudio.saz.ui.components.PresetStatusFeedback
import com.recordingaudio.saz.model.BackgroundTemplate
import com.recordingaudio.saz.model.BoxColorPreset
import com.recordingaudio.saz.model.BoxStyleTemplate
import com.recordingaudio.saz.model.CodecCapability
import com.recordingaudio.saz.model.LogEntity
import com.recordingaudio.saz.model.LogSeverity
import com.recordingaudio.saz.model.PermissionItemStatus
import com.recordingaudio.saz.model.PlaybackState
import com.recordingaudio.saz.model.RecordingEntity
import com.recordingaudio.saz.model.RecordingSnapshot
import com.recordingaudio.saz.model.RecordingState
import com.recordingaudio.saz.model.ScalePreset
import com.recordingaudio.saz.model.StorageInfo
import com.recordingaudio.saz.model.UpdateCheckResult
import com.recordingaudio.saz.model.UpdateDownloadState
import com.recordingaudio.saz.model.UserSettings
import com.recordingaudio.saz.model.VisualizationSettings
import com.recordingaudio.saz.service.AudioRecordingService
import com.recordingaudio.saz.update.UpdateChecker
import java.io.File
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

sealed interface AppScreen {
    val stateKey: String

    data object Home : AppScreen {
        override val stateKey: String = "home"
    }

    data object SavedAudio : AppScreen {
        override val stateKey: String = "saved_audio"
    }

    data object Settings : AppScreen {
        override val stateKey: String = "settings"
    }

    data object Permissions : AppScreen {
        override val stateKey: String = "permissions"
    }

    data object Logs : AppScreen {
        override val stateKey: String = "logs"
    }

    data object About : AppScreen {
        override val stateKey: String = "about"
    }
}

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as PulseCapApplication

    val recordingSnapshot: StateFlow<RecordingSnapshot> = AudioRecordingService.snapshot
    val playbackState: StateFlow<PlaybackState> = app.playbackManager.state

    private data class LiveColorOverride(
        val themeEnabled: Boolean? = null,
        val themeHue: Float? = null,
        val themeSaturation: Float? = null,
        val themeValue: Float? = null,
        val boxTemplate: BoxStyleTemplate? = null,
        val boxPreset: BoxColorPreset? = null,
        val boxCustomEnabled: Boolean? = null,
        val boxHue: Float? = null,
        val boxSaturation: Float? = null,
        val boxValue: Float? = null,
        val visualization: VisualizationSettings? = null
    ) {
        fun applyTo(base: UserSettings): UserSettings = base.copy(
            useCustomThemeColor = themeEnabled ?: base.useCustomThemeColor,
            themeHue = themeHue ?: base.themeHue,
            themeSaturation = themeSaturation ?: base.themeSaturation,
            themeValue = themeValue ?: base.themeValue,
            boxStyleTemplate = boxTemplate ?: base.boxStyleTemplate,
            boxColorPreset = boxPreset ?: base.boxColorPreset,
            useCustomBoxColor = boxCustomEnabled ?: base.useCustomBoxColor,
            boxHue = boxHue ?: base.boxHue,
            boxSaturation = boxSaturation ?: base.boxSaturation,
            boxValue = boxValue ?: base.boxValue,
            visualization = visualization ?: base.visualization
        )
    }

    private val _colorOverride = MutableStateFlow(LiveColorOverride())
    private var themeWriteJob: Job? = null
    private var boxColorWriteJob: Job? = null
    private var visWriteJob: Job? = null

    private val _isSettingsLoaded = MutableStateFlow(false)
    val isSettingsLoaded: StateFlow<Boolean> = _isSettingsLoaded.asStateFlow()

    val settings: StateFlow<UserSettings> = combine(
        app.settingsRepository.settings,
        _colorOverride
    ) { persisted, override ->
        if (!_isSettingsLoaded.value) _isSettingsLoaded.value = true
        override.applyTo(persisted)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = UserSettings()
    )

    val recordings: StateFlow<List<RecordingEntity>> = app.recordingRepository.recordings.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    val logs: StateFlow<List<LogEntity>> = app.logManager.logs.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    val logLocationDisplay: String = app.logManager.displayLogLocation
    val recordingFolderDisplay: String = app.fileManager.displayFolderPath

    private val _currentScreen = MutableStateFlow<AppScreen>(AppScreen.Home)
    val currentScreen: StateFlow<AppScreen> = _currentScreen.asStateFlow()

    private val _codecCapabilities = MutableStateFlow<List<CodecCapability>>(emptyList())
    val codecCapabilities: StateFlow<List<CodecCapability>> = _codecCapabilities.asStateFlow()

    private val _permissions = MutableStateFlow<List<PermissionItemStatus>>(emptyList())
    val permissions: StateFlow<List<PermissionItemStatus>> = _permissions.asStateFlow()

    private val _toastMessage = MutableStateFlow<String?>(null)
    val toastMessage: StateFlow<String?> = _toastMessage.asStateFlow()

    private val _updateState = MutableStateFlow(UpdateCheckResult(currentVersion = BuildConfig.VERSION_NAME))
    val updateState: StateFlow<UpdateCheckResult> = _updateState.asStateFlow()

    private val _updateDownloadState = MutableStateFlow(UpdateDownloadState())
    val updateDownloadState: StateFlow<UpdateDownloadState> = _updateDownloadState.asStateFlow()

    private var updateDownloadJob: Job? = null

    private val _storageInfo = MutableStateFlow(StorageInfo())
    val storageInfo: StateFlow<StorageInfo> = _storageInfo.asStateFlow()

    private val _pendingCrashReport = MutableStateFlow<String?>(null)
    val pendingCrashReport: StateFlow<String?> = _pendingCrashReport.asStateFlow()

    private val _hasPresetBackup = MutableStateFlow(false)
    val hasPresetBackup: StateFlow<Boolean> = _hasPresetBackup.asStateFlow()

    private val _presetFeedback = MutableStateFlow<PresetStatusFeedback?>(null)
    val presetFeedback: StateFlow<PresetStatusFeedback?> = _presetFeedback.asStateFlow()

    var hasAttemptedAutoPreview: Boolean = false
    var userDeclinedProjection: Boolean = false
    var pendingExportRecording: RecordingEntity? = null

    init {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                _codecCapabilities.value = app.encoderManager.probeCapabilities()
                _storageInfo.value = app.fileManager.getStorageInfo()
                _pendingCrashReport.value = CrashHandler.readLastCrash(app)
                _hasPresetBackup.value = app.settingsRepository.hasPresetBackup()
            }
        }
        refreshPermissions()
        maybeAutoCheckUpdates()
    }

    fun checkPendingCrash() {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            _pendingCrashReport.value = CrashHandler.readLastCrash(app)
        }
    }

    fun dismissPendingCrash() {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            CrashHandler.clearPendingCrash(app)
            _pendingCrashReport.value = null
        }
    }

    fun refreshStorageInfo() {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            _storageInfo.value = app.fileManager.getStorageInfo()
        }
    }

    fun hasEnoughStorageForRecording(): Boolean {
        refreshStorageInfo()
        return app.fileManager.hasEnoughStorageForRecording()
    }

    fun notifyUserActivity() {
        if (recordingSnapshot.value.isCaptureActive && recordingSnapshot.value.state == RecordingState.IDLE) {
            sendServiceAction(AudioRecordingService.ACTION_USER_ACTIVITY)
        }
    }

    fun navigateTo(screen: AppScreen) {
        _currentScreen.value = screen
        if (screen == AppScreen.Permissions) {
            refreshPermissions()
        } else if (screen == AppScreen.Settings) {
            refreshCodecCapabilities()
        }
    }

    fun navigateBack() {
        _currentScreen.value = when (_currentScreen.value) {
            AppScreen.Permissions, AppScreen.Logs, AppScreen.About -> AppScreen.Settings
            AppScreen.SavedAudio, AppScreen.Settings -> AppScreen.Home
            AppScreen.Home -> AppScreen.Home
        }
    }

    fun refreshCodecCapabilities() {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            _codecCapabilities.value = app.encoderManager.probeCapabilities()
        }
    }

    fun refreshPermissions() {
        _permissions.value = app.permissionManager.inspectAll()
    }

    fun openPermissionSettings(permissionId: String) {
        app.logManager.log(LogSeverity.INFO, "Permissions", "Opening system settings for $permissionId")
        app.permissionManager.openSettingsFor(permissionId)
    }

    fun isRecordAudioGranted(): Boolean = app.permissionManager.isRecordAudioGranted()
    fun isOverlayGranted(): Boolean = app.permissionManager.isOverlayGranted()
    fun isFileAccessible(uriString: String): Boolean = app.fileManager.existsAndAccessible(uriString)

    fun startCapturePreview(
        resultCode: Int,
        dataIntent: Intent,
        preset: AudioQualityPreset,
        startRecordingImmediately: Boolean = false
    ) {
        val intent = Intent(app, AudioRecordingService::class.java).apply {
            action = AudioRecordingService.ACTION_START_CAPTURE
            putExtra(AudioRecordingService.EXTRA_RESULT_CODE, resultCode)
            putExtra(AudioRecordingService.EXTRA_DATA_INTENT, dataIntent)
            putExtra(AudioRecordingService.EXTRA_PRESET, preset.name)
            putExtra(AudioRecordingService.EXTRA_START_RECORDING_AFTER, startRecordingImmediately)
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                app.startForegroundService(intent)
            } else {
                app.startService(intent)
            }
        } catch (e: Exception) {
            app.logManager.logException("Service", "Failed to start capture preview service", e)
            _toastMessage.value = "Could not start capture preview: ${e.message}"
        }
    }

    fun startRecording(resultCode: Int, dataIntent: Intent, preset: AudioQualityPreset) {
        startCapturePreview(resultCode, dataIntent, preset, startRecordingImmediately = true)
    }

    fun startMicCapturePreview(
        preset: AudioQualityPreset,
        startRecordingImmediately: Boolean = false
    ) {
        val intent = Intent(app, AudioRecordingService::class.java).apply {
            action = AudioRecordingService.ACTION_START_MIC_CAPTURE
            putExtra(AudioRecordingService.EXTRA_PRESET, preset.name)
            putExtra(AudioRecordingService.EXTRA_SOURCE_MODE, AudioSourceMode.MICROPHONE.name)
            putExtra(AudioRecordingService.EXTRA_START_RECORDING_AFTER, startRecordingImmediately)
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                app.startForegroundService(intent)
            } else {
                app.startService(intent)
            }
        } catch (e: Exception) {
            app.logManager.logException("Service", "Failed to start microphone capture service", e)
            _toastMessage.value = "Could not start microphone capture: ${e.message}"
        }
    }

    fun startMicRecording(preset: AudioQualityPreset) {
        startMicCapturePreview(preset, startRecordingImmediately = true)
    }

    fun startRecordingWithExistingSession(preset: AudioQualityPreset) {
        runCatching {
            app.startService(
                Intent(app, AudioRecordingService::class.java).apply {
                    action = AudioRecordingService.ACTION_START
                    putExtra(AudioRecordingService.EXTRA_PRESET, preset.name)
                }
            )
        }.onFailure { err ->
            app.logManager.logException("Service", "Failed starting recording on active capture", err)
        }
    }

    fun stopCapturePreview() = sendServiceAction(AudioRecordingService.ACTION_STOP_CAPTURE)
    fun pauseRecording() = sendServiceAction(AudioRecordingService.ACTION_PAUSE)
    fun resumeRecording() = sendServiceAction(AudioRecordingService.ACTION_RESUME)
    fun stopRecording() = sendServiceAction(AudioRecordingService.ACTION_STOP)

    private fun sendServiceAction(action: String) {
        runCatching {
            app.startService(Intent(app, AudioRecordingService::class.java).apply { this.action = action })
        }.onFailure { err ->
            app.logManager.logException("Service", "Failed sending action $action", err)
        }
    }

    fun dismissRecordingBanner() {
        AudioRecordingService.clearTransientBanner()
    }

    fun togglePlayPause(recording: RecordingEntity) {
        if (!app.fileManager.existsAndAccessible(recording.uriString)) {
            app.logManager.log(LogSeverity.WARN, "Playback", "File missing or inaccessible: ${recording.fileName}")
            _toastMessage.value = "File missing or inaccessible: ${recording.fileName}"
            return
        }
        app.playbackManager.togglePlayPause(recording)
    }

    fun seekPlayback(positionMs: Long) = app.playbackManager.seekTo(positionMs)
    fun stopPlayback() = app.playbackManager.stop()

    fun renameRecording(recording: RecordingEntity, newBaseName: String) {
        viewModelScope.launch {
            app.fileManager.renameRecording(recording, newBaseName)
                .onSuccess { (newName, newUri) ->
                    app.recordingRepository.rename(recording, newName, newUri)
                    app.logManager.log(LogSeverity.INFO, "Storage", "Renamed to $newName")
                    _toastMessage.value = "Renamed to $newName"
                }
                .onFailure { err ->
                    app.logManager.logException("Storage", "Rename failed", err)
                    _toastMessage.value = err.message ?: "Rename failed"
                }
        }
    }

    fun deleteRecording(recording: RecordingEntity) {
        viewModelScope.launch {
            if (playbackState.value.activeRecordingId == recording.id) {
                app.playbackManager.stop()
            }
            app.fileManager.deleteRecording(recording)
                .onSuccess {
                    app.recordingRepository.deleteById(recording.id)
                    _toastMessage.value = "Deleted ${recording.fileName}"
                }
                .onFailure { err ->
                    app.logManager.logException("Storage", "Delete failed", err)
                    _toastMessage.value = err.message ?: "Delete failed"
                }
        }
    }

    fun exportRecording(recording: RecordingEntity, destinationUri: Uri) {
        viewModelScope.launch {
            app.fileManager.exportRecordingToUri(recording, destinationUri)
                .onSuccess { _toastMessage.value = "Exported ${recording.fileName}" }
                .onFailure { err ->
                    app.logManager.logException("Storage", "Export failed", err)
                    _toastMessage.value = err.message ?: "Export failed"
                }
        }
    }

    fun createShareIntent(recording: RecordingEntity): Intent = app.fileManager.createShareIntent(recording)

    // --- Settings mutations ---
    fun setBackgroundTemplate(template: BackgroundTemplate) {
        viewModelScope.launch { app.settingsRepository.setBackgroundTemplate(template) }
    }

    fun importCustomBackground(uri: Uri) {
        viewModelScope.launch {
            app.settingsRepository.importCustomBackground(uri)
                .onSuccess {
                    app.logManager.log(LogSeverity.INFO, "Settings", "Custom background image imported")
                    _toastMessage.value = "Custom background applied"
                }
                .onFailure { err ->
                    app.logManager.logException("Settings", "Background import failed", err)
                    _toastMessage.value = err.message ?: "Could not import image"
                }
        }
    }

    fun removeCustomBackground() {
        viewModelScope.launch {
            app.settingsRepository.removeCustomBackground()
            _toastMessage.value = "Custom background removed"
        }
    }

    fun setBackgroundBlur(percent: Int) {
        viewModelScope.launch { app.settingsRepository.setBackgroundBlur(percent) }
    }

    fun setAnimationPreset(preset: AnimationPreset) {
        viewModelScope.launch {
            app.settingsRepository.setAnimationPreset(preset)
            notifyServicePreferences(preset, settings.value.lowPerformanceVisualizer)
        }
    }

    fun setLowPerformanceVisualizer(enabled: Boolean) {
        viewModelScope.launch {
            app.settingsRepository.setLowPerformanceVisualizer(enabled)
            notifyServicePreferences(settings.value.animationPreset, enabled)
            app.logManager.log(LogSeverity.INFO, "Settings", "Low-performance visualizer set to $enabled")
        }
    }

    fun setAppLanguage(language: AppLanguage) {
        viewModelScope.launch {
            app.settingsRepository.setAppLanguage(language)
        }
    }

    fun setBoxColorPreset(preset: BoxColorPreset) {
        boxColorWriteJob?.cancel()
        val cur = settings.value
        _colorOverride.update {
            it.copy(
                boxPreset = preset,
                boxCustomEnabled = false,
                boxHue = cur.boxHue,
                boxSaturation = cur.boxSaturation,
                boxValue = cur.boxValue
            )
        }
        viewModelScope.launch {
            app.settingsRepository.setBoxColorPreset(preset)
            app.settingsRepository.setBoxCustomColor(false, cur.boxHue, cur.boxSaturation, cur.boxValue)
            _colorOverride.update {
                if (it.boxPreset == preset && it.boxCustomEnabled == false) {
                    it.copy(boxPreset = null, boxCustomEnabled = null, boxHue = null, boxSaturation = null, boxValue = null)
                } else {
                    it
                }
            }
        }
    }

    fun setBoxBlur(blur: Float) {
        viewModelScope.launch {
            app.settingsRepository.setBoxBlur(blur)
        }
    }

    fun setBoxStyleTemplate(template: BoxStyleTemplate) {
        _colorOverride.update { it.copy(boxTemplate = template) }
        viewModelScope.launch {
            app.settingsRepository.setBoxStyleTemplate(template)
            _colorOverride.update { if (it.boxTemplate == template) it.copy(boxTemplate = null) else it }
        }
    }

    fun setThemeColor(enabled: Boolean, hue: Float, saturation: Float, value: Float = 0.96f) {
        val safeHue = hue.coerceIn(0f, 360f)
        val safeSat = saturation.coerceIn(0f, 1f)
        val safeVal = value.coerceIn(0f, 1f)
        _colorOverride.update {
            it.copy(
                themeEnabled = enabled,
                themeHue = safeHue,
                themeSaturation = safeSat,
                themeValue = safeVal
            )
        }
        themeWriteJob?.cancel()
        themeWriteJob = viewModelScope.launch {
            delay(60L)
            app.settingsRepository.setThemeColor(enabled, safeHue, safeSat, safeVal)
            _colorOverride.update {
                if (it.themeEnabled == enabled && it.themeHue == safeHue && it.themeSaturation == safeSat && it.themeValue == safeVal) {
                    it.copy(themeEnabled = null, themeHue = null, themeSaturation = null, themeValue = null)
                } else {
                    it
                }
            }
        }
    }

    fun setBoxCustomColor(enabled: Boolean, hue: Float, saturation: Float, value: Float = 0.28f) {
        val safeHue = hue.coerceIn(0f, 360f)
        val safeSat = saturation.coerceIn(0f, 1f)
        val safeVal = value.coerceIn(0f, 1f)
        _colorOverride.update {
            it.copy(
                boxCustomEnabled = enabled,
                boxHue = safeHue,
                boxSaturation = safeSat,
                boxValue = safeVal
            )
        }
        boxColorWriteJob?.cancel()
        boxColorWriteJob = viewModelScope.launch {
            delay(60L)
            app.settingsRepository.setBoxCustomColor(enabled, safeHue, safeSat, safeVal)
            _colorOverride.update {
                if (it.boxCustomEnabled == enabled && it.boxHue == safeHue && it.boxSaturation == safeSat && it.boxValue == safeVal) {
                    it.copy(boxCustomEnabled = null, boxHue = null, boxSaturation = null, boxValue = null)
                } else {
                    it
                }
            }
        }
    }

    fun setAudioSourceMode(mode: AudioSourceMode) {
        if (recordingSnapshot.value.state != RecordingState.IDLE) return
        val wasActivePreview = recordingSnapshot.value.isCaptureActive &&
            recordingSnapshot.value.audioSourceMode != mode
        viewModelScope.launch {
            app.settingsRepository.setAudioSourceMode(mode)
            if (wasActivePreview) {
                stopCapturePreview()
            }
        }
    }

    fun setAutoCheckUpdates(enabled: Boolean) {
        viewModelScope.launch {
            app.settingsRepository.setAutoCheckUpdates(enabled)
        }
    }

    fun setEnableUpdateDownload(enabled: Boolean) {
        viewModelScope.launch {
            app.settingsRepository.setEnableUpdateDownload(enabled)
        }
        if (!enabled) {
            cancelUpdateDownload()
            _updateDownloadState.value = UpdateDownloadState()
        }
    }

    fun downloadUpdateApk(onReadyToInstall: (File) -> Unit = {}) {
        val current = _updateState.value
        val apkUrl = current.apkAssetUrl
        val apkName = current.apkAssetName
        if (apkUrl.isNullOrBlank() || apkName.isNullOrBlank()) {
            _updateDownloadState.value = UpdateDownloadState(
                errorMessage = "No APK asset found in the latest GitHub release."
            )
            return
        }
        if (_updateDownloadState.value.isDownloading) return

        updateDownloadJob?.cancel()
        _updateDownloadState.value = UpdateDownloadState(
            isDownloading = true,
            progress = 0f,
            totalBytes = current.apkAssetSizeBytes,
            statusMessage = "Downloading $apkName…"
        )
        updateDownloadJob = viewModelScope.launch {
            val result = UpdateChecker.downloadAndVerifyUpdateApk(
                context = app,
                downloadUrl = apkUrl,
                fileName = apkName,
                expectedSizeBytes = current.apkAssetSizeBytes,
                expectedSha256 = current.apkSha256,
                currentVersionCode = BuildConfig.VERSION_CODE.toLong(),
                onProgress = { read, total ->
                    val pct = if (total > 0L) (read.toFloat() / total.toFloat()).coerceIn(0f, 1f) else 0f
                    _updateDownloadState.value = _updateDownloadState.value.copy(
                        isDownloading = true,
                        progress = pct,
                        downloadedBytes = read,
                        totalBytes = total
                    )
                }
            )
            result.onSuccess { downloaded ->
                val canInstall = UpdateChecker.canInstallPackages(app)
                app.logManager.log(
                    LogSeverity.INFO,
                    "Updater",
                    "Downloaded & verified APK ${downloaded.savedDocumentLocation} (v${downloaded.archiveVersionName}, code=${downloaded.archiveVersionCode})"
                )
                _updateDownloadState.value = UpdateDownloadState(
                    isDownloading = false,
                    progress = 1f,
                    downloadedBytes = downloaded.cacheFile.length(),
                    totalBytes = downloaded.cacheFile.length(),
                    statusMessage = "Saved to ${downloaded.savedDocumentLocation}",
                    readyApkPath = downloaded.cacheFile.absolutePath,
                    savedDocumentLocation = downloaded.savedDocumentLocation,
                    needsInstallPermission = !canInstall
                )
                if (canInstall) {
                    onReadyToInstall(downloaded.cacheFile)
                } else {
                    _toastMessage.value = "Allow 'Install unknown apps' to finish updating."
                }
            }.onFailure { err ->
                if (err is kotlinx.coroutines.CancellationException) {
                    _updateDownloadState.value = UpdateDownloadState(statusMessage = "Download cancelled")
                } else {
                    app.logManager.logException("Updater", "APK update download failed", err)
                    _updateDownloadState.value = UpdateDownloadState(
                        isDownloading = false,
                        errorMessage = err.message ?: "APK download failed"
                    )
                }
            }
        }
    }

    fun cancelUpdateDownload() {
        updateDownloadJob?.cancel()
        updateDownloadJob = null
        if (_updateDownloadState.value.isDownloading) {
            _updateDownloadState.value = UpdateDownloadState(statusMessage = "Download cancelled")
        }
    }

    fun refreshInstallPermissionFlag() {
        val state = _updateDownloadState.value
        if (state.readyApkPath != null) {
            val canInstall = UpdateChecker.canInstallPackages(app)
            if (state.needsInstallPermission == canInstall) {
                _updateDownloadState.value = state.copy(needsInstallPermission = !canInstall)
            }
        }
    }

    @Volatile
    private var latestEditedRepo: String? = null

    fun setUpdateRepo(repo: String) {
        latestEditedRepo = repo.trim()
        viewModelScope.launch {
            runCatching { app.settingsRepository.setUpdateRepo(repo) }
        }
    }

    fun setDeveloperLoggingEnabled(enabled: Boolean) {
        app.logManager.setLoggingEnabled(enabled)
        viewModelScope.launch {
            app.settingsRepository.setDeveloperLoggingEnabled(enabled)
        }
        if (enabled) {
            app.logManager.log(LogSeverity.INFO, "Settings", "Developer logging enabled by user")
            _toastMessage.value = "Developer logging ON"
        } else {
            _toastMessage.value = "Developer logging OFF"
        }
    }

    fun maybeAutoCheckUpdates() {
        viewModelScope.launch {
            runCatching {
                val saved = app.settingsRepository.getCurrent()
                if (!saved.autoCheckUpdates) return@launch
                val now = System.currentTimeMillis()
                if (now - saved.lastUpdateCheckMs < UpdateChecker.AUTO_CHECK_COOLDOWN_MS) {
                    val known = saved.latestKnownVersion
                    if (!known.isNullOrBlank() && UpdateChecker.isNewerVersion(known, BuildConfig.VERSION_NAME)) {
                        _updateState.value = UpdateCheckResult(
                            currentVersion = BuildConfig.VERSION_NAME,
                            latestVersion = known,
                            releaseUrl = saved.latestReleaseUrl,
                            isUpdateAvailable = true,
                            checkedAtMs = saved.lastUpdateCheckMs
                        )
                    }
                    return@launch
                }
                checkForUpdates(manual = false)
            }
        }
    }

    fun checkForUpdates(manual: Boolean = true, repoOverride: String? = null) {
        if (_updateState.value.isChecking) return
        _updateState.value = _updateState.value.copy(isChecking = true, errorMessage = null)
        viewModelScope.launch {
            try {
                val repo = repoOverride?.trim()?.takeIf { it.isNotBlank() }
                    ?: latestEditedRepo?.takeIf { it.isNotBlank() }
                    ?: app.settingsRepository.getCurrent().updateRepo
                val result = UpdateChecker.checkLatestRelease(repo, BuildConfig.VERSION_NAME)
                _updateState.value = result
                app.settingsRepository.saveUpdateCheckOutcome(
                    checkedAtMs = result.checkedAtMs,
                    latestVersion = result.latestVersion,
                    releaseUrl = result.releaseUrl
                )
                if (result.isUpdateAvailable) {
                    app.logManager.log(LogSeverity.INFO, "Updater", "New version found on GitHub: ${result.latestVersion}")
                    UpdateChecker.notifyUpdateIfAllowed(app, result, repo)
                    if (manual) {
                        _toastMessage.value = "Update available: ${result.latestVersion}"
                    }
                } else if (manual) {
                    _toastMessage.value = result.errorMessage ?: "Up to date (v${BuildConfig.VERSION_NAME})"
                }
            } catch (e: Exception) {
                _updateState.value = _updateState.value.copy(
                    isChecking = false,
                    errorMessage = e.message ?: "Failed to check updates"
                )
            }
        }
    }

    fun updateVisualizationSettings(vis: VisualizationSettings) {
        _colorOverride.update { it.copy(visualization = vis) }
        AudioRecordingService.applyVisualizationSettingsImmediate(vis)
        visWriteJob?.cancel()
        visWriteJob = viewModelScope.launch {
            delay(100L)
            app.settingsRepository.saveVisualizationSettings(vis)
            _colorOverride.update { if (it.visualization == vis) it.copy(visualization = null) else it }
            if (recordingSnapshot.value.isCaptureActive ||
                recordingSnapshot.value.isOverlayVisible ||
                recordingSnapshot.value.isFloatingWaveformVisible
            ) {
                runCatching {
                    app.startService(
                        Intent(app, AudioRecordingService::class.java).apply {
                            action = AudioRecordingService.ACTION_UPDATE_VISUALIZATION
                        }
                    )
                }
            }
        }
    }

    private fun notifyServicePreferences(preset: AnimationPreset, lowPerf: Boolean) {
        if (recordingSnapshot.value.isCaptureActive ||
            recordingSnapshot.value.isOverlayVisible ||
            recordingSnapshot.value.state != RecordingState.IDLE
        ) {
            runCatching {
                app.startService(
                    Intent(app, AudioRecordingService::class.java).apply {
                        action = AudioRecordingService.ACTION_UPDATE_PREFERENCES
                        putExtra(AudioRecordingService.EXTRA_INTERVAL_MS, preset.waveformIntervalMs)
                        putExtra(AudioRecordingService.EXTRA_LOW_PERF, lowPerf)
                        putExtra(AudioRecordingService.EXTRA_ANIMATION_PRESET, preset.name)
                    }
                )
            }
        }
    }

    fun setAudioQualityPreset(preset: AudioQualityPreset) {
        val cap = _codecCapabilities.value.firstOrNull { it.preset == preset }
        if (cap != null && !cap.isSupported) {
            _toastMessage.value = cap.note
            return
        }
        viewModelScope.launch {
            app.settingsRepository.setAudioQualityPreset(preset)
            app.logManager.log(LogSeverity.INFO, "Settings", "Audio quality set to ${preset.label} (${preset.codecLabel})")
        }
    }

    fun applyScalePreset(preset: ScalePreset) {
        viewModelScope.launch {
            app.settingsRepository.applyScalePreset(preset)
            _toastMessage.value = "DPI applied: ${preset.label}"
        }
    }

    fun setCustomScales(appIcon: Float, audioIcon: Float, font: Float, ui: Float) {
        viewModelScope.launch {
            app.settingsRepository.setCustomScales(appIcon, audioIcon, font, ui)
            _toastMessage.value = "Custom DPI applied"
        }
    }

    fun setFloatingControlsEnabled(enabled: Boolean) {
        viewModelScope.launch {
            if (enabled && !app.permissionManager.isOverlayGranted()) {
                _toastMessage.value = "Grant 'Display over other apps' first."
                app.logManager.log(LogSeverity.WARN, "Overlay", "User attempted enabling overlay without permission")
                return@launch
            }
            app.settingsRepository.setFloatingControlsEnabled(enabled)
            sendServiceAction(
                if (enabled) AudioRecordingService.ACTION_SHOW_OVERLAY else AudioRecordingService.ACTION_HIDE_OVERLAY
            )
        }
    }

    fun setFloatingWaveformVisible(visible: Boolean) {
        viewModelScope.launch {
            if (visible && !app.permissionManager.isOverlayGranted()) {
                _toastMessage.value = "Grant 'Display over other apps' to show the floating waveform."
                app.logManager.log(LogSeverity.WARN, "Overlay", "User attempted showing floating waveform without overlay permission")
                return@launch
            }
            app.settingsRepository.setFloatingWaveformVisible(visible)
            runCatching {
                app.startService(
                    Intent(app, AudioRecordingService::class.java).apply {
                        action = AudioRecordingService.ACTION_SET_FLOATING_WAVEFORM
                        putExtra(AudioRecordingService.EXTRA_WAVEFORM_VISIBLE, visible)
                    }
                )
            }.onFailure { err ->
                app.logManager.logException("Service", "Failed setting floating waveform visibility", err)
            }
        }
    }

    fun toggleFloatingWaveform() {
        setFloatingWaveformVisible(!recordingSnapshot.value.isFloatingWaveformVisible)
    }

    fun syncOverlayIfEnabled() {
        if (!app.permissionManager.isOverlayGranted()) return
        if (settings.value.floatingControlsEnabled) {
            sendServiceAction(AudioRecordingService.ACTION_SHOW_OVERLAY)
        }
        if (settings.value.floatingWaveformVisible && recordingSnapshot.value.isCaptureActive) {
            runCatching {
                app.startService(
                    Intent(app, AudioRecordingService::class.java).apply {
                        action = AudioRecordingService.ACTION_SET_FLOATING_WAVEFORM
                        putExtra(AudioRecordingService.EXTRA_WAVEFORM_VISIBLE, true)
                    }
                )
            }
        }
    }

    // --- Logging & Bug Report actions ---
    suspend fun getLogsPlainText(): String = app.logManager.buildPlainText()
    suspend fun getLogsCsv(): String = app.logManager.buildCsv()

    suspend fun buildBugReportText(): String = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        refreshPermissions()
        _storageInfo.value = app.fileManager.getStorageInfo()
        val snap = recordingSnapshot.value
        val crash = CrashHandler.readLastCrash(app)
        val rotating = app.logManager.snapshotRotatingLogFiles()
        val dbText = app.logManager.buildPlainText()
        val logcat = app.logManager.captureAppLogcatBuffer()
        BugReportGenerator.buildReportText(
            developerLoggingEnabled = app.logManager.isLoggingEnabled,
            sessionState = snap.captureSessionState,
            diagnostics = snap.diagnostics,
            storageInfo = _storageInfo.value,
            permissions = _permissions.value,
            crashLog = crash,
            rotatingLogs = rotating,
            dbLogsPlainText = dbText,
            logcatBuffer = logcat
        )
    }

    suspend fun exportBugReportTxt(): File {
        val report = buildBugReportText()
        return BugReportGenerator.exportTxtToCache(app, report)
    }

    suspend fun exportBugReportZip(): File = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        refreshPermissions()
        _storageInfo.value = app.fileManager.getStorageInfo()
        val snap = recordingSnapshot.value
        val crash = CrashHandler.readLastCrash(app)
        val rotating = app.logManager.snapshotRotatingLogFiles()
        val dbText = app.logManager.buildPlainText()
        val logcat = app.logManager.captureAppLogcatBuffer()
        val report = BugReportGenerator.buildReportText(
            developerLoggingEnabled = app.logManager.isLoggingEnabled,
            sessionState = snap.captureSessionState,
            diagnostics = snap.diagnostics,
            storageInfo = _storageInfo.value,
            permissions = _permissions.value,
            crashLog = crash,
            rotatingLogs = rotating,
            dbLogsPlainText = dbText,
            logcatBuffer = logcat
        )
        BugReportGenerator.exportZipToCache(app, report, crash, rotating, logcat)
    }

    fun createBugReportShareIntent(file: File, mimeType: String): Intent =
        BugReportGenerator.createShareIntent(app, file, mimeType)

    fun saveLogSnapshotToDocuments() {
        viewModelScope.launch {
            app.logManager.writeExportSnapshotToDocuments()
                .onSuccess {
                    app.logManager.log(LogSeverity.INFO, "Logs", "Exported CSV snapshot to $logLocationDisplay")
                    _toastMessage.value = "Saved CSV to $logLocationDisplay"
                }
                .onFailure { err ->
                    app.logManager.logException("Logs", "Failed exporting CSV to Documents", err)
                    _toastMessage.value = err.message ?: "Export failed"
                }
        }
    }

    fun clearLogs() {
        viewModelScope.launch {
            app.logManager.clearAll()
            _toastMessage.value = "Local logs cleared"
        }
    }

    fun exportPresetToUri(destUri: Uri) {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                val current = settings.value
                val json = PresetJsonCodec.exportToJson(
                    settings = current,
                    appVersion = BuildConfig.VERSION_NAME
                )
                app.contentResolver.openOutputStream(destUri)?.use { out ->
                    out.write(json.toByteArray(Charsets.UTF_8))
                } ?: throw java.io.IOException("Tidak dapat membuka lokasi tujuan file.")
                app.logManager.log(LogSeverity.INFO, "Preset", "Exported preset JSON (schema v${PresetJsonCodec.CURRENT_SCHEMA_VERSION})")
                val msg = "Preset disimpan ke JSON (skema v${PresetJsonCodec.CURRENT_SCHEMA_VERSION})."
                _presetFeedback.value = PresetStatusFeedback(
                    isError = false,
                    title = msg
                )
                _toastMessage.value = msg
            }.onFailure { err ->
                app.logManager.logException("Preset", "Failed exporting preset JSON", err)
                val msg = "Ekspor preset gagal: ${err.message ?: "error tidak dikenal"}"
                _presetFeedback.value = PresetStatusFeedback(isError = true, title = msg)
                _toastMessage.value = msg
            }
        }
    }

    fun importPresetFromUri(srcUri: Uri) {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val rawJson = runCatching {
                val input = app.contentResolver.openInputStream(srcUri)
                    ?: throw java.io.IOException("Tidak dapat membaca file yang dipilih.")
                input.use { stream ->
                    val maxBytes = PresetJsonCodec.MAX_IMPORT_BYTES
                    val buffer = ByteArray(4096)
                    val out = java.io.ByteArrayOutputStream()
                    var total = 0
                    while (true) {
                        val read = stream.read(buffer)
                        if (read <= 0) break
                        total += read
                        if (total > maxBytes) {
                            throw IllegalArgumentException("Ukuran file melebihi batas aman (maks 256 KB).")
                        }
                        out.write(buffer, 0, read)
                    }
                    out.toString(Charsets.UTF_8.name())
                }
            }.getOrElse { err ->
                app.logManager.logException("Preset", "Failed reading preset JSON", err)
                val msg = err.message ?: "Gagal membaca file preset."
                _presetFeedback.value = PresetStatusFeedback(
                    isError = true,
                    title = msg,
                    details = listOf("Preset lama tetap aman dan tidak berubah.")
                )
                _toastMessage.value = msg
                return@launch
            }

            val fallback = PresetJsonCodec.fromUserSettings(settings.value)
            when (val validation = PresetJsonCodec.parseAndValidate(rawJson, fallback = fallback)) {
                is PresetValidationResult.Invalid -> {
                    app.logManager.log(LogSeverity.WARN, "Preset", "Rejected invalid preset JSON: ${validation.reason}")
                    _presetFeedback.value = PresetStatusFeedback(
                        isError = true,
                        title = validation.reason,
                        details = validation.details
                    )
                    _toastMessage.value = validation.reason
                }

                is PresetValidationResult.Valid -> {
                    app.settingsRepository.applyPresetWithBackup(
                        payload = validation.payload,
                        sourceSchemaVersion = validation.sourceSchemaVersion,
                        migratedFromVersion = validation.migratedFromVersion,
                        warnings = validation.warnings,
                        appVersion = BuildConfig.VERSION_NAME
                    ).onSuccess { result ->
                        themeWriteJob?.cancel()
                        boxColorWriteJob?.cancel()
                        visWriteJob?.cancel()
                        _colorOverride.value = LiveColorOverride()
                        AudioRecordingService.applyVisualizationSettingsImmediate(result.applied.visualization)
                        notifyServicePreferences(result.applied.animationPreset, result.applied.lowPerformanceVisualizer)
                        if (recordingSnapshot.value.isCaptureActive ||
                            recordingSnapshot.value.isOverlayVisible ||
                            recordingSnapshot.value.isFloatingWaveformVisible
                        ) {
                            runCatching {
                                app.startService(
                                    Intent(app, AudioRecordingService::class.java).apply {
                                        action = AudioRecordingService.ACTION_UPDATE_VISUALIZATION
                                    }
                                )
                            }
                        }
                        _hasPresetBackup.value = app.settingsRepository.hasPresetBackup()
                        val title = if (result.migratedFromVersion != null) {
                            "Preset diimpor & dimigrasikan (v${result.migratedFromVersion} → v${PresetJsonCodec.CURRENT_SCHEMA_VERSION})."
                        } else {
                            "Preset berhasil diimpor (v${result.sourceSchemaVersion})."
                        }
                        val details = buildList {
                            if (result.backupSaved) add("Backup preset sebelumnya disimpan otomatis.")
                            addAll(result.warnings.take(4))
                        }
                        _presetFeedback.value = PresetStatusFeedback(
                            isError = false,
                            title = title,
                            details = details
                        )
                        _toastMessage.value = title
                        app.logManager.log(LogSeverity.INFO, "Preset", title)
                    }.onFailure { err ->
                        app.logManager.logException("Preset", "Failed applying preset JSON; rolled back", err)
                        val msg = "Gagal menerapkan preset; preset lama dipulihkan."
                        _presetFeedback.value = PresetStatusFeedback(
                            isError = true,
                            title = msg,
                            details = listOf(err.message ?: "Write error")
                        )
                        _toastMessage.value = msg
                    }
                }
            }
        }
    }

    fun restoreLastPresetBackup() {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            app.settingsRepository.restoreLastPresetBackup(BuildConfig.VERSION_NAME)
                .onSuccess { result ->
                    themeWriteJob?.cancel()
                    boxColorWriteJob?.cancel()
                    visWriteJob?.cancel()
                    _colorOverride.value = LiveColorOverride()
                    AudioRecordingService.applyVisualizationSettingsImmediate(result.applied.visualization)
                    notifyServicePreferences(result.applied.animationPreset, result.applied.lowPerformanceVisualizer)
                    val msg = "Backup preset sebelumnya dipulihkan."
                    _presetFeedback.value = PresetStatusFeedback(isError = false, title = msg)
                    _toastMessage.value = msg
                    app.logManager.log(LogSeverity.INFO, "Preset", msg)
                }
                .onFailure { err ->
                    val msg = err.message ?: "Gagal memulihkan backup preset."
                    _presetFeedback.value = PresetStatusFeedback(isError = true, title = msg)
                    _toastMessage.value = msg
                }
        }
    }

    fun logEvent(severity: LogSeverity, component: String, message: String) {
        app.logManager.log(severity, component, message)
    }

    fun consumeToast() {
        _toastMessage.value = null
    }
}
