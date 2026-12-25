package com.recordingaudio.saz

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.hardware.display.DisplayManager
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Process
import android.view.Display
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.recordingaudio.saz.data.PresetJsonCodec
import com.recordingaudio.saz.model.AppLanguage
import com.recordingaudio.saz.model.AudioSourceMode
import com.recordingaudio.saz.model.BackgroundTemplate
import com.recordingaudio.saz.model.BoxStyleTemplate
import com.recordingaudio.saz.model.LogSeverity
import com.recordingaudio.saz.model.RecordingEntity
import com.recordingaudio.saz.permissions.PermissionManager
import com.recordingaudio.saz.update.UpdateChecker
import java.util.Locale
import com.recordingaudio.saz.ui.AppScreen
import com.recordingaudio.saz.ui.MainViewModel
import com.recordingaudio.saz.ui.components.AudioQualityDialog
import com.recordingaudio.saz.ui.components.BackdropBlurState
import com.recordingaudio.saz.ui.components.FloatingGlassBottomDock
import com.recordingaudio.saz.ui.components.LocalBackdropBlurState
import com.recordingaudio.saz.ui.components.LocalReducedMotion
import com.recordingaudio.saz.ui.components.StudioBackground
import com.recordingaudio.saz.ui.components.isSystemReducedMotionEnabled
import com.recordingaudio.saz.ui.components.rememberSystemReducedMotion
import com.recordingaudio.saz.ui.screens.AboutScreen
import com.recordingaudio.saz.ui.screens.HomeScreen
import com.recordingaudio.saz.logging.LogManager
import com.recordingaudio.saz.ui.screens.LogsScreen
import com.recordingaudio.saz.ui.screens.PermissionsScreen
import com.recordingaudio.saz.ui.screens.SavedAudioScreen
import com.recordingaudio.saz.ui.screens.SettingsScreen
import com.recordingaudio.saz.ui.theme.PulseCapTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()
    private var startTriggerToken by mutableStateOf(0)
    @Volatile private var isCustomBgReadyForSplash = false
    @Volatile private var splashTimedOut = false

    override fun onCreate(savedInstanceState: Bundle?) {
        val splashScreen = installSplashScreen()
        super.onCreate(savedInstanceState)

        // Hold splash briefly until initial DataStore settings (and custom background if any) are ready
        splashScreen.setKeepOnScreenCondition {
            !splashTimedOut && !(viewModel.isSettingsLoaded.value && isCustomBgReadyForSplash)
        }

        // Smooth fade-out exit animation (respects system reduced motion)
        val reducedMotionAtLaunch = isSystemReducedMotionEnabled(this)
        splashScreen.setOnExitAnimationListener { splashViewProvider ->
            if (reducedMotionAtLaunch) {
                splashViewProvider.remove()
            } else {
                splashViewProvider.view.animate()
                    .alpha(0f)
                    .setDuration(260L)
                    .setInterpolator(DecelerateInterpolator())
                    .withEndAction { splashViewProvider.remove() }
                    .start()
            }
        }

        enableEdgeToEdge()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        consumeStartTriggerIfPresent(intent)

        setContent {
            PulseCapRoot(
                activity = this,
                viewModel = viewModel,
                startTriggerToken = startTriggerToken,
                onCustomBackgroundReady = { ready -> isCustomBgReadyForSplash = ready },
                onSplashTimeoutElapsed = { splashTimedOut = true }
            )
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        consumeStartTriggerIfPresent(intent)
    }

    private fun consumeStartTriggerIfPresent(intent: Intent?) {
        if (intent?.getBooleanExtra(EXTRA_TRIGGER_START, false) == true) {
            intent.removeExtra(EXTRA_TRIGGER_START)
            startTriggerToken += 1
        }
    }

    companion object {
        const val EXTRA_TRIGGER_START = "extra_trigger_start"
    }
}

@Composable
private fun PulseCapRoot(
    activity: ComponentActivity,
    viewModel: MainViewModel,
    startTriggerToken: Int,
    onCustomBackgroundReady: (Boolean) -> Unit,
    onSplashTimeoutElapsed: () -> Unit
) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val isSettingsLoaded by viewModel.isSettingsLoaded.collectAsStateWithLifecycle()
    val lastSnapshotError by remember(viewModel) {
        viewModel.recordingSnapshot.map { it.lastError }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = null)
    val playbackState by viewModel.playbackState.collectAsStateWithLifecycle()
    val recordings by viewModel.recordings.collectAsStateWithLifecycle()
    val logs by viewModel.logs.collectAsStateWithLifecycle()
    val currentScreen by viewModel.currentScreen.collectAsStateWithLifecycle()
    val capabilities by viewModel.codecCapabilities.collectAsStateWithLifecycle()
    val permissions by viewModel.permissions.collectAsStateWithLifecycle()
    val toastMsg by viewModel.toastMessage.collectAsStateWithLifecycle()
    val updateState by viewModel.updateState.collectAsStateWithLifecycle()
    val updateDownloadState by viewModel.updateDownloadState.collectAsStateWithLifecycle()
    val storageInfo by viewModel.storageInfo.collectAsStateWithLifecycle()
    val pendingCrash by viewModel.pendingCrashReport.collectAsStateWithLifecycle()
    val hasPresetBackup by viewModel.hasPresetBackup.collectAsStateWithLifecycle()
    val presetFeedback by viewModel.presetFeedback.collectAsStateWithLifecycle()

    // Guarantee splash never stalls longer than 900ms even on slow storage
    LaunchedEffect(Unit) {
        delay(900L)
        onSplashTimeoutElapsed()
    }

    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var showQualityDialog by rememberSaveable { mutableStateOf(false) }
    var waitingForRecordAudioThenCapture by rememberSaveable { mutableStateOf(false) }
    var pendingStartRecordingAfterConsent by rememberSaveable { mutableStateOf(false) }
    var waitingForNotifThenCapture by rememberSaveable { mutableStateOf(false) }
    var isLaunchingProjectionConsent by remember { mutableStateOf(false) }

    // MediaProjection official consent launcher
    val mediaProjectionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        isLaunchingProjectionConsent = false
        val data = result.data
        val startRec = pendingStartRecordingAfterConsent
        pendingStartRecordingAfterConsent = false
        if (result.resultCode == Activity.RESULT_OK && data != null) {
            viewModel.userDeclinedProjection = false
            viewModel.logEvent(LogSeverity.INFO, "Projection", "User granted MediaProjection consent (startRec=$startRec)")
            viewModel.startCapturePreview(
                resultCode = result.resultCode,
                dataIntent = data,
                preset = settings.audioQualityPreset,
                startRecordingImmediately = startRec
            )
        } else {
            viewModel.userDeclinedProjection = true
            viewModel.logEvent(LogSeverity.WARN, "Projection", "User declined MediaProjection consent")
            Toast.makeText(activity, "Capture permission declined.", Toast.LENGTH_SHORT).show()
        }
    }

    fun launchMediaProjectionConsent(startRecordingAfter: Boolean) {
        if (isLaunchingProjectionConsent) return
        isLaunchingProjectionConsent = true
        viewModel.hasAttemptedAutoPreview = true
        pendingStartRecordingAfterConsent = startRecordingAfter
        val mgr = activity.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val consentIntent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            mgr.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
        } else {
            mgr.createScreenCaptureIntent()
        }
        runCatching {
            mediaProjectionLauncher.launch(consentIntent)
        }.onFailure {
            isLaunchingProjectionConsent = false
        }
    }

    // Refresh permissions, codec caps, storage, and overlay on resume (no auto permission prompts on launch)
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshPermissions()
                viewModel.refreshCodecCapabilities()
                viewModel.refreshStorageInfo()
                viewModel.checkPendingCrash()
                viewModel.notifyUserActivity()
                viewModel.syncOverlayIfEnabled()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // Reset decline latch if the system revoked an active session so the user can reconnect cleanly
    LaunchedEffect(lastSnapshotError) {
        if (lastSnapshotError?.contains("Capture session ended") == true) {
            viewModel.userDeclinedProjection = false
        }
    }

    // Toast/snackbar feedback
    LaunchedEffect(toastMsg) {
        toastMsg?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            viewModel.consumeToast()
        }
    }

    // Runtime permission launchers
    val recordAudioLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        viewModel.refreshPermissions()
        viewModel.logEvent(
            if (granted) LogSeverity.INFO else LogSeverity.WARN,
            "Permissions",
            "RECORD_AUDIO permission result: $granted"
        )
        if (granted && waitingForRecordAudioThenCapture) {
            waitingForRecordAudioThenCapture = false
            val startRec = pendingStartRecordingAfterConsent
            if (settings.audioSourceMode == AudioSourceMode.MICROPHONE) {
                pendingStartRecordingAfterConsent = false
                viewModel.startMicCapturePreview(
                    preset = settings.audioQualityPreset,
                    startRecordingImmediately = startRec
                )
            } else {
                launchMediaProjectionConsent(startRecordingAfter = startRec)
            }
        } else {
            waitingForRecordAudioThenCapture = false
            pendingStartRecordingAfterConsent = false
            if (!granted) {
                Toast.makeText(
                    activity,
                    if (settings.audioSourceMode == AudioSourceMode.MICROPHONE) {
                        "RECORD_AUDIO permission is required to record from the microphone."
                    } else {
                        "Android requires RECORD_AUDIO permission for internal AudioPlaybackCapture."
                    },
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        viewModel.refreshPermissions()
        viewModel.logEvent(
            if (granted) LogSeverity.INFO else LogSeverity.WARN,
            "Permissions",
            "POST_NOTIFICATIONS permission result: $granted"
        )
        if (waitingForNotifThenCapture) {
            waitingForNotifThenCapture = false
            if (!viewModel.isRecordAudioGranted()) {
                waitingForRecordAudioThenCapture = true
                recordAudioLauncher.launch(Manifest.permission.RECORD_AUDIO)
            } else if (settings.audioSourceMode == AudioSourceMode.MICROPHONE) {
                val startRec = pendingStartRecordingAfterConsent
                pendingStartRecordingAfterConsent = false
                viewModel.startMicCapturePreview(
                    preset = settings.audioQualityPreset,
                    startRecordingImmediately = startRec
                )
            } else {
                launchMediaProjectionConsent(startRecordingAfter = pendingStartRecordingAfterConsent)
            }
        }
    }

    fun requestEnablePreview() {
        val isMic = settings.audioSourceMode == AudioSourceMode.MICROPHONE
        if (!isMic && Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            Toast.makeText(activity, "Internal AudioPlaybackCapture requires Android 10+.", Toast.LENGTH_LONG).show()
            return
        }
        if (viewModel.recordingSnapshot.value.isCaptureActive &&
            viewModel.recordingSnapshot.value.audioSourceMode == settings.audioSourceMode
        ) return
        viewModel.userDeclinedProjection = false
        pendingStartRecordingAfterConsent = false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            permissions.firstOrNull { it.id == PermissionManager.ID_NOTIFICATIONS }?.isGranted == false
        ) {
            waitingForNotifThenCapture = true
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            return
        }
        if (!viewModel.isRecordAudioGranted()) {
            waitingForRecordAudioThenCapture = true
            recordAudioLauncher.launch(Manifest.permission.RECORD_AUDIO)
            return
        }
        if (isMic) {
            viewModel.startMicCapturePreview(
                preset = settings.audioQualityPreset,
                startRecordingImmediately = false
            )
        } else {
            launchMediaProjectionConsent(startRecordingAfter = false)
        }
    }

    fun requestStartCapture() {
        val isMic = settings.audioSourceMode == AudioSourceMode.MICROPHONE
        if (!isMic && Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            Toast.makeText(activity, "Internal AudioPlaybackCapture requires Android 10+.", Toast.LENGTH_LONG).show()
            return
        }
        if (!viewModel.hasEnoughStorageForRecording()) {
            val free = com.recordingaudio.saz.storage.RecordingFileManager.formatFileSize(storageInfo.availableBytes)
            Toast.makeText(activity, "Insufficient storage space ($free free, need at least 50 MB).", Toast.LENGTH_LONG).show()
            return
        }
        val presetCap = capabilities.firstOrNull { it.preset == settings.audioQualityPreset }
        if (presetCap != null && !presetCap.isSupported) {
            showQualityDialog = true
            Toast.makeText(activity, presetCap.note, Toast.LENGTH_LONG).show()
            return
        }
        // Reuse existing active capture session ONLY if it matches the selected source mode
        val currentSnap = viewModel.recordingSnapshot.value
        if (currentSnap.isCaptureActive && currentSnap.audioSourceMode == settings.audioSourceMode) {
            viewModel.startRecordingWithExistingSession(settings.audioQualityPreset)
            return
        }
        viewModel.userDeclinedProjection = false
        pendingStartRecordingAfterConsent = true
        // Request notification permission politely if not yet granted on Android 13+
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            permissions.firstOrNull { it.id == PermissionManager.ID_NOTIFICATIONS }?.isGranted == false
        ) {
            waitingForNotifThenCapture = true
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            return
        }
        if (!viewModel.isRecordAudioGranted()) {
            waitingForRecordAudioThenCapture = true
            recordAudioLauncher.launch(Manifest.permission.RECORD_AUDIO)
            return
        }
        if (isMic) {
            pendingStartRecordingAfterConsent = false
            viewModel.startMicRecording(settings.audioQualityPreset)
        } else {
            launchMediaProjectionConsent(startRecordingAfter = true)
        }
    }

    // Zero-permission Android Photo Picker for custom JPG/PNG backdrop
    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        uri?.let { viewModel.importCustomBackground(it) }
    }

    // SAF export launcher for recordings
    val exportRecordingLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("audio/*")
    ) { destUri ->
        val rec = viewModel.pendingExportRecording
        viewModel.pendingExportRecording = null
        if (destUri != null && rec != null) {
            viewModel.exportRecording(rec, destUri)
        }
    }

    // SAF export launcher for CSV logs
    val exportLogsCsvLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/csv")
    ) { destUri ->
        if (destUri != null) {
            scope.launch {
                runCatching {
                    val csv = viewModel.getLogsCsv()
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        activity.contentResolver.openOutputStream(destUri)?.use { out ->
                            out.write(csv.toByteArray(Charsets.UTF_8))
                        } ?: throw java.io.IOException("Unable to open destination file.")
                    }
                    viewModel.logEvent(LogSeverity.INFO, "Logs", "Exported diagnostic logs CSV")
                    snackbarHostState.showSnackbar("Logs exported to CSV")
                }.onFailure { err ->
                    snackbarHostState.showSnackbar("CSV export failed: ${err.message}")
                }
            }
        }
    }

    // SAF launchers for JSON preset export & import (zero storage permissions)
    val exportPresetLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { destUri ->
        destUri?.let { viewModel.exportPresetToUri(it) }
    }

    val importPresetLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { srcUri ->
        srcUri?.let { viewModel.importPresetFromUri(it) }
    }

    // Trigger capture if launched from floating bubble Start button (supports singleTop & cold launch)
    var handledTriggerToken by rememberSaveable { mutableStateOf(0) }
    LaunchedEffect(startTriggerToken) {
        if (startTriggerToken > handledTriggerToken) {
            handledTriggerToken = startTriggerToken
            requestStartCapture()
        }
    }

    fun openReleaseUrl(rawUrl: String) {
        val safeUrl = UpdateChecker.safeReleaseUrl(rawUrl, settings.updateRepo)
        runCatching {
            val viewIntent = Intent(Intent.ACTION_VIEW, Uri.parse(safeUrl)).apply {
                addCategory(Intent.CATEGORY_BROWSABLE)
            }
            activity.startActivity(viewIntent)
        }.onFailure { err ->
            scope.launch { snackbarHostState.showSnackbar("Unable to open link: ${err.message}") }
        }
    }

    fun openInstallPermissionSettings() {
        runCatching {
            activity.startActivity(UpdateChecker.createInstallUnknownAppsIntent(activity))
        }.onFailure { err ->
            scope.launch { snackbarHostState.showSnackbar("Unable to open install settings: ${err.message}") }
        }
    }

    fun launchApkInstaller(apkFile: java.io.File) {
        if (!UpdateChecker.canInstallPackages(activity)) {
            viewModel.refreshInstallPermissionFlag()
            openInstallPermissionSettings()
            scope.launch {
                snackbarHostState.showSnackbar("Enable 'Install unknown apps', then tap Install Now.")
            }
            return
        }
        viewModel.refreshInstallPermissionFlag()
        runCatching {
            activity.startActivity(UpdateChecker.createInstallerIntent(activity, apkFile))
        }.onFailure { err ->
            scope.launch { snackbarHostState.showSnackbar("No installer app found: ${err.message}") }
        }
    }

    val localizedContext = remember(activity, settings.language) {
        if (settings.language == AppLanguage.SYSTEM) {
            activity
        } else {
            val locale = Locale.forLanguageTag(settings.language.languageTag)
            val config = Configuration(activity.resources.configuration).apply {
                setLocale(locale)
                setLayoutDirection(locale)
            }
            activity.createConfigurationContext(config)
        }
    }
    val localizedConfiguration = remember(localizedContext) {
        localizedContext.resources.configuration
    }

    val systemReducedMotion = rememberSystemReducedMotion()
    val reducedMotion = systemReducedMotion || settings.animationPreset.reducedMotion

    // Request 90-120 Hz display mode on HIGH preset so supported screens don't lock the window to 60 Hz
    LaunchedEffect(activity, settings.animationPreset) {
        runCatching {
            val window = activity.window ?: return@runCatching
            val attrs = window.attributes
            val dm = activity.getSystemService(DisplayManager::class.java)
            val display = dm?.getDisplay(Display.DEFAULT_DISPLAY)
            when (settings.animationPreset) {
                com.recordingaudio.saz.model.AnimationPreset.HIGH -> {
                    if (display != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                        val active = display.mode
                        val best = display.supportedModes
                            .filter { it.physicalWidth == active.physicalWidth && it.physicalHeight == active.physicalHeight }
                            .filter { it.refreshRate >= 89.5f }
                            .minByOrNull { kotlin.math.abs(it.refreshRate - 90f) }
                            ?: display.supportedModes
                                .filter { it.physicalWidth == active.physicalWidth && it.physicalHeight == active.physicalHeight }
                                .maxByOrNull { it.refreshRate }
                        if (best != null) {
                            attrs.preferredDisplayModeId = best.modeId
                            attrs.preferredRefreshRate = best.refreshRate
                        } else {
                            attrs.preferredRefreshRate = 90f
                        }
                    } else {
                        attrs.preferredRefreshRate = 90f
                    }
                }
                com.recordingaudio.saz.model.AnimationPreset.BETTER -> {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) attrs.preferredDisplayModeId = 0
                    attrs.preferredRefreshRate = 60f
                }
                com.recordingaudio.saz.model.AnimationPreset.SAVE_POWER -> {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) attrs.preferredDisplayModeId = 0
                    attrs.preferredRefreshRate = 0f
                }
            }
            window.attributes = attrs
        }
    }

    // Coordinated entrance transition after initial state loads (fade + subtle scale 0.96f -> 1.0f)
    val launchProgress = remember { Animatable(if (reducedMotion) 1f else 0f) }
    var bgReady by remember { mutableStateOf(false) }
    LaunchedEffect(isSettingsLoaded, bgReady, reducedMotion) {
        if (reducedMotion) {
            launchProgress.snapTo(1f)
        } else if (isSettingsLoaded && bgReady && launchProgress.value < 1f) {
            launchProgress.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 400, easing = FastOutSlowInEasing)
            )
        }
    }
    LaunchedEffect(Unit) {
        delay(950L)
        if (launchProgress.value < 1f) {
            launchProgress.animateTo(1f, tween(320, easing = FastOutSlowInEasing))
        }
    }

    val backgroundLayer = rememberGraphicsLayer()
    val contentLayer = rememberGraphicsLayer()
    val backdropState = remember(
        backgroundLayer,
        contentLayer,
        settings.lowPerformanceVisualizer,
        reducedMotion,
        settings.boxBlur
    ) {
        BackdropBlurState(
            backgroundLayer = backgroundLayer,
            contentLayer = contentLayer,
            useRealTimeBlur = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !settings.lowPerformanceVisualizer,
            lowPerfMode = settings.lowPerformanceVisualizer,
            reducedMotion = reducedMotion,
            boxBlur = settings.boxBlur
        )
    }

    CompositionLocalProvider(
        LocalContext provides localizedContext,
        LocalConfiguration provides localizedConfiguration,
        LocalReducedMotion provides reducedMotion,
        LocalBackdropBlurState provides backdropState
    ) {
    PulseCapTheme(settings = settings) {
        StudioBackground(
            settings = settings,
            backgroundLayer = backgroundLayer,
            reducedMotion = reducedMotion,
            onCustomBackgroundReady = { ready ->
                bgReady = ready
                onCustomBackgroundReady(ready)
            },
            modifier = Modifier.onGloballyPositioned { coords ->
                backdropState.rootOrigin = coords.positionInRoot()
            }
        ) {
            val showBottomNav = currentScreen == AppScreen.Home ||
                currentScreen == AppScreen.SavedAudio ||
                currentScreen == AppScreen.Settings

            val shouldRecordContent = showBottomNav &&
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                !settings.lowPerformanceVisualizer &&
                settings.boxStyleTemplate != BoxStyleTemplate.STATIC

            val saveableStateHolder = rememberSaveableStateHolder()

            Box(modifier = Modifier.fillMaxSize()) {
                // Scrollable content recorded into contentLayer so the floating liquid-glass dock blurs it in real time
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .then(
                            if (shouldRecordContent) {
                                Modifier.drawWithContent {
                                    if (size.width > 0f && size.height > 0f && !contentLayer.isReleased) {
                                        val recorded = runCatching {
                                            contentLayer.record {
                                                this@drawWithContent.drawContent()
                                            }
                                            drawLayer(contentLayer)
                                        }.isSuccess
                                        if (!recorded) {
                                            this@drawWithContent.drawContent()
                                        }
                                    } else {
                                        this@drawWithContent.drawContent()
                                    }
                                }
                            } else {
                                Modifier
                            }
                        )
                        .graphicsLayer {
                            val p = launchProgress.value
                            alpha = p
                            val s = 0.96f + 0.04f * p
                            scaleX = s
                            scaleY = s
                            translationY = (1f - p) * 12.dp.toPx()
                        }
                ) {
                    AnimatedContent(
                        targetState = currentScreen,
                        transitionSpec = {
                            if (reducedMotion) {
                                EnterTransition.None togetherWith ExitTransition.None
                            } else {
                                val fromOrder = screenOrder(initialState)
                                val toOrder = screenOrder(targetState)
                                val forward = toOrder >= fromOrder
                                val duration = settings.animationPreset.transitionDurationMs.coerceIn(160, 260)
                                val slideSpec = tween<androidx.compose.ui.unit.IntOffset>(
                                    durationMillis = duration,
                                    easing = FastOutSlowInEasing
                                )
                                val enterFadeSpec = tween<Float>(
                                    durationMillis = duration,
                                    easing = FastOutSlowInEasing
                                )
                                val exitFadeSpec = tween<Float>(
                                    durationMillis = (duration * 0.72f).toInt().coerceAtLeast(110),
                                    easing = FastOutSlowInEasing
                                )
                                val enter = slideInHorizontally(animationSpec = slideSpec) { width ->
                                    val shift = (width * 0.12f).toInt()
                                    if (forward) shift else -shift
                                } + fadeIn(animationSpec = enterFadeSpec)
                                val exit = slideOutHorizontally(animationSpec = slideSpec) { width ->
                                    val shift = (width * 0.08f).toInt()
                                    if (forward) -shift else shift
                                } + fadeOut(animationSpec = exitFadeSpec)
                                (enter togetherWith exit).using(SizeTransform(clip = false))
                            }
                        },
                        label = "screen_transition",
                        modifier = Modifier
                            .fillMaxSize()
                            .windowInsetsPadding(
                                WindowInsets.safeDrawing.only(
                                    WindowInsetsSides.Top + WindowInsetsSides.Horizontal
                                )
                            )
                    ) { screen ->
                        saveableStateHolder.SaveableStateProvider(key = screen.stateKey) {
                        when (screen) {
                        AppScreen.Home -> {
                            val homeSnapshot by viewModel.recordingSnapshot.collectAsStateWithLifecycle()
                            HomeScreen(
                                snapshot = homeSnapshot,
                                settings = settings,
                                onStartRequested = { requestStartCapture() },
                                onPause = { viewModel.pauseRecording() },
                                onResume = { viewModel.resumeRecording() },
                                onStop = { viewModel.stopRecording() },
                                onDismissBanner = { viewModel.dismissRecordingBanner() },
                                onOpenLogs = { viewModel.navigateTo(AppScreen.Logs) },
                                onOpenQualityDialog = { showQualityDialog = true },
                                onToggleFloatingWaveform = {
                                    if (!viewModel.recordingSnapshot.value.isFloatingWaveformVisible && !viewModel.isOverlayGranted()) {
                                        viewModel.openPermissionSettings(PermissionManager.ID_OVERLAY)
                                        scope.launch {
                                            snackbarHostState.showSnackbar("Enable 'Display over other apps' to show the floating waveform.")
                                        }
                                    } else {
                                        viewModel.toggleFloatingWaveform()
                                    }
                                },
                                onEnableCapturePreview = { requestEnablePreview() },
                                onStopCapturePreview = { viewModel.stopCapturePreview() },
                                onSelectAudioSourceMode = { viewModel.setAudioSourceMode(it) },
                                updateResult = updateState,
                                onOpenUpdateUrl = { openReleaseUrl(it) },
                                storageInfo = storageInfo,
                                hasPendingCrash = !pendingCrash.isNullOrBlank(),
                                onOpenBugReport = { viewModel.navigateTo(AppScreen.Logs) },
                                onDismissCrash = { viewModel.dismissPendingCrash() }
                            )
                        }

                        AppScreen.SavedAudio -> SavedAudioScreen(
                            recordings = recordings,
                            playbackState = playbackState,
                            recordingFolder = viewModel.recordingFolderDisplay,
                            isFileAccessible = { viewModel.isFileAccessible(it) },
                            onBack = { viewModel.navigateTo(AppScreen.Home) },
                            onTogglePlayPause = { viewModel.togglePlayPause(it) },
                            onSeekPlayback = { viewModel.seekPlayback(it) },
                            onStopPlayback = { viewModel.stopPlayback() },
                            onRename = { rec, newName -> viewModel.renameRecording(rec, newName) },
                            onShare = { rec ->
                                runCatching {
                                    activity.startActivity(
                                        Intent.createChooser(viewModel.createShareIntent(rec), "Share ${rec.fileName}")
                                    )
                                }.onFailure { err ->
                                    scope.launch { snackbarHostState.showSnackbar("Share failed: ${err.message}") }
                                }
                            },
                            onExport = { rec ->
                                viewModel.pendingExportRecording = rec
                                exportRecordingLauncher.launch(rec.fileName)
                            },
                            onDelete = { viewModel.deleteRecording(it) }
                        )

                        AppScreen.Settings -> SettingsScreen(
                            settings = settings,
                            isOverlayPermissionGranted = viewModel.isOverlayGranted(),
                            updateResult = updateState,
                            onBack = { viewModel.navigateBack() },
                            onSelectLanguage = { viewModel.setAppLanguage(it) },
                            onSelectTemplate = { viewModel.setBackgroundTemplate(it) },
                            onPickCustomImage = {
                                photoPickerLauncher.launch(
                                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                )
                            },
                            onRemoveCustomImage = { viewModel.removeCustomBackground() },
                            onUseCustomImage = { viewModel.setBackgroundTemplate(BackgroundTemplate.CUSTOM) },
                            onBlurChange = { viewModel.setBackgroundBlur(it) },
                            onThemeColorChange = { enabled, hue, sat, value -> viewModel.setThemeColor(enabled, hue, sat, value) },
                            onSelectBoxColorPreset = { viewModel.setBoxColorPreset(it) },
                            onSelectBoxStyleTemplate = { viewModel.setBoxStyleTemplate(it) },
                            onBoxCustomColorChange = { enabled, hue, sat, value -> viewModel.setBoxCustomColor(enabled, hue, sat, value) },
                            onBoxBlurChange = { viewModel.setBoxBlur(it) },
                            onSelectAnimation = { viewModel.setAnimationPreset(it) },
                            onToggleLowPerfVisualizer = { viewModel.setLowPerformanceVisualizer(it) },
                            onUpdateVisualization = { viewModel.updateVisualizationSettings(it) },
                            onOpenQualityDialog = { showQualityDialog = true },
                            onSelectScalePreset = { viewModel.applyScalePreset(it) },
                            onCustomScaleChange = { appIc, audioIc, font, ui ->
                                viewModel.setCustomScales(appIc, audioIc, font, ui)
                            },
                            onToggleFloatingControls = { enabled ->
                                if (enabled && !viewModel.isOverlayGranted()) {
                                    viewModel.openPermissionSettings(PermissionManager.ID_OVERLAY)
                                    scope.launch {
                                        snackbarHostState.showSnackbar("Enable 'Display over other apps', then toggle on.")
                                    }
                                } else {
                                    viewModel.setFloatingControlsEnabled(enabled)
                                }
                            },
                            onToggleFloatingWaveform = { visible ->
                                if (visible && !viewModel.isOverlayGranted()) {
                                    viewModel.openPermissionSettings(PermissionManager.ID_OVERLAY)
                                    scope.launch {
                                        snackbarHostState.showSnackbar("Enable 'Display over other apps', then toggle on.")
                                    }
                                } else {
                                    viewModel.setFloatingWaveformVisible(visible)
                                }
                            },
                            onOpenOverlaySettings = {
                                viewModel.openPermissionSettings(PermissionManager.ID_OVERLAY)
                            },
                            onToggleAutoCheckUpdates = { viewModel.setAutoCheckUpdates(it) },
                            onToggleEnableUpdateDownload = { viewModel.setEnableUpdateDownload(it) },
                            onSaveUpdateRepo = { viewModel.setUpdateRepo(it) },
                            onCheckForUpdates = { viewModel.checkForUpdates(manual = true) },
                            updateDownloadState = updateDownloadState,
                            onDownloadUpdateApk = {
                                viewModel.downloadUpdateApk(onReadyToInstall = { apkFile ->
                                    launchApkInstaller(apkFile)
                                })
                            },
                            onCancelUpdateDownload = { viewModel.cancelUpdateDownload() },
                            onInstallReadyApk = {
                                updateDownloadState.readyApkPath?.let { path ->
                                    launchApkInstaller(java.io.File(path))
                                }
                            },
                            onOpenInstallPermission = { openInstallPermissionSettings() },
                            onOpenReleaseUrl = { openReleaseUrl(it) },
                            onToggleDeveloperLogging = { viewModel.setDeveloperLoggingEnabled(it) },
                            onOpenPermissions = { viewModel.navigateTo(AppScreen.Permissions) },
                            onOpenLogs = { viewModel.navigateTo(AppScreen.Logs) },
                            onOpenAbout = { viewModel.navigateTo(AppScreen.About) },
                            hasPresetBackup = hasPresetBackup,
                            presetFeedback = presetFeedback,
                            onExportPresetJson = {
                                exportPresetLauncher.launch(PresetJsonCodec.buildExportFileName())
                            },
                            onImportPresetJson = {
                                importPresetLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
                            },
                            onRestorePresetBackup = {
                                viewModel.restoreLastPresetBackup()
                            }
                        )

                        AppScreen.Permissions -> PermissionsScreen(
                            permissions = permissions,
                            onBack = { viewModel.navigateBack() },
                            onPermissionTap = { item ->
                                when {
                                    item.id == PermissionManager.ID_MICROPHONE && !item.isGranted -> {
                                        recordAudioLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                    }
                                    item.id == PermissionManager.ID_NOTIFICATIONS &&
                                        !item.isGranted &&
                                        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> {
                                        notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                    }
                                    else -> viewModel.openPermissionSettings(item.id)
                                }
                            }
                        )

                        AppScreen.Logs -> LogsScreen(
                            logs = logs,
                            logLocation = viewModel.logLocationDisplay,
                            developerLoggingEnabled = settings.developerLoggingEnabled,
                            hasPendingCrash = !pendingCrash.isNullOrBlank(),
                            onBack = { viewModel.navigateBack() },
                            onCopyLogs = {
                                scope.launch {
                                    val text = viewModel.getLogsPlainText()
                                    val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                    cm.setPrimaryClip(ClipData.newPlainText("Audio Recording Logs", text))
                                    snackbarHostState.showSnackbar("Logs copied to clipboard")
                                }
                            },
                            onCopySingleLog = { entry ->
                                scope.launch {
                                    val line = LogManager.formatSingleLogLine(
                                        entry = entry,
                                        fallbackUid = Process.myUid(),
                                        fallbackPid = Process.myPid()
                                    )
                                    val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                    cm.setPrimaryClip(ClipData.newPlainText("Audio Recording Log Entry", line))
                                    snackbarHostState.showSnackbar("Log copied to clipboard")
                                }
                            },
                            onExportCsv = {
                                exportLogsCsvLauncher.launch("audio_recording_logs_${System.currentTimeMillis()}.csv")
                            },
                            onSaveToDocuments = { viewModel.saveLogSnapshotToDocuments() },
                            onShareBugReportZip = {
                                scope.launch {
                                    runCatching {
                                        val zip = viewModel.exportBugReportZip()
                                        activity.startActivity(
                                            Intent.createChooser(
                                                viewModel.createBugReportShareIntent(zip, "application/zip"),
                                                "Share Bug Report (.zip)"
                                            )
                                        )
                                    }.onFailure { err ->
                                        snackbarHostState.showSnackbar("Bug report export failed: ${err.message}")
                                    }
                                }
                            },
                            onShareBugReportTxt = {
                                scope.launch {
                                    runCatching {
                                        val txt = viewModel.exportBugReportTxt()
                                        activity.startActivity(
                                            Intent.createChooser(
                                                viewModel.createBugReportShareIntent(txt, "text/plain"),
                                                "Share Bug Report (.txt)"
                                            )
                                        )
                                    }.onFailure { err ->
                                        snackbarHostState.showSnackbar("Bug report export failed: ${err.message}")
                                    }
                                }
                            },
                            onCopyBugReport = {
                                scope.launch {
                                    val report = viewModel.buildBugReportText()
                                    val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                    cm.setPrimaryClip(ClipData.newPlainText("Audio Recording Bug Report", report))
                                    snackbarHostState.showSnackbar("Bug report copied to clipboard")
                                }
                            },
                            onDismissCrash = { viewModel.dismissPendingCrash() },
                            onClearLogs = { viewModel.clearLogs() }
                        )

                        AppScreen.About -> AboutScreen(
                            onBack = { viewModel.navigateBack() },
                            onOpenUrl = { openReleaseUrl(it) }
                        )
                        }
                        }
                    }
                }

                // Snackbar positioned cleanly above the floating bottom dock
                SnackbarHost(
                    hostState = snackbarHostState,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                        .padding(bottom = if (showBottomNav) 96.dp else 16.dp, start = 16.dp, end = 16.dp)
                )

                // Floating compact liquid-glass pill dock (overlay sibling of contentLayer so blur never recurses)
                if (showBottomNav) {
                    FloatingGlassBottomDock(
                        currentScreen = currentScreen,
                        onNavigate = { target -> viewModel.navigateTo(target) },
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .graphicsLayer {
                                val p = launchProgress.value
                                alpha = p
                                val s = 0.94f + 0.06f * p
                                scaleX = s
                                scaleY = s
                                translationY = (1f - p) * 20.dp.toPx()
                            }
                    )
                }
            }

            if (showQualityDialog) {
                AudioQualityDialog(
                    selectedPreset = settings.audioQualityPreset,
                    capabilities = capabilities,
                    onSelect = { preset -> viewModel.setAudioQualityPreset(preset) },
                    onDismiss = { showQualityDialog = false }
                )
            }
        }
    }
    }
}

private fun screenOrder(screen: AppScreen): Int = when (screen) {
    AppScreen.Home -> 0
    AppScreen.SavedAudio -> 1
    AppScreen.Settings -> 2
    AppScreen.Permissions,
    AppScreen.Logs,
    AppScreen.About -> 3
}
