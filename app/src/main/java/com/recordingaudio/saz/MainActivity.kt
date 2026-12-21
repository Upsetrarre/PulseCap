package com.recordingaudio.saz

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.recordingaudio.saz.model.LogSeverity
import com.recordingaudio.saz.model.RecordingEntity
import com.recordingaudio.saz.permissions.PermissionManager
import com.recordingaudio.saz.ui.AppScreen
import com.recordingaudio.saz.ui.MainViewModel
import com.recordingaudio.saz.ui.components.AudioQualityDialog
import com.recordingaudio.saz.ui.components.StudioBackground
import com.recordingaudio.saz.ui.screens.AboutScreen
import com.recordingaudio.saz.ui.screens.HomeScreen
import com.recordingaudio.saz.ui.screens.LogsScreen
import com.recordingaudio.saz.ui.screens.PermissionsScreen
import com.recordingaudio.saz.ui.screens.SettingsScreen
import com.recordingaudio.saz.ui.theme.PulseCapTheme
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        setContent {
            PulseCapRoot(
                activity = this,
                viewModel = viewModel
            )
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
    }

    companion object {
        const val EXTRA_TRIGGER_START = "extra_trigger_start"
    }
}

@Composable
private fun PulseCapRoot(
    activity: ComponentActivity,
    viewModel: MainViewModel
) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val snapshot by viewModel.recordingSnapshot.collectAsStateWithLifecycle()
    val playbackState by viewModel.playbackState.collectAsStateWithLifecycle()
    val recordings by viewModel.recordings.collectAsStateWithLifecycle()
    val logs by viewModel.logs.collectAsStateWithLifecycle()
    val currentScreen by viewModel.currentScreen.collectAsStateWithLifecycle()
    val capabilities by viewModel.codecCapabilities.collectAsStateWithLifecycle()
    val permissions by viewModel.permissions.collectAsStateWithLifecycle()
    val toastMsg by viewModel.toastMessage.collectAsStateWithLifecycle()

    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var showQualityDialog by remember { mutableStateOf(false) }
    var pendingExportRecording by remember { mutableStateOf<RecordingEntity?>(null) }
    var waitingForRecordAudioThenCapture by remember { mutableStateOf(false) }

    // Refresh permissions, codec caps, and floating overlay whenever returning from Android Settings
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshPermissions()
                viewModel.refreshCodecCapabilities()
                viewModel.syncOverlayIfEnabled()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // Toast/snackbar feedback
    LaunchedEffect(toastMsg) {
        toastMsg?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            viewModel.consumeToast()
        }
    }

    // MediaProjection official consent launcher
    val mediaProjectionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val data = result.data
        if (result.resultCode == Activity.RESULT_OK && data != null) {
            viewModel.logEvent(LogSeverity.INFO, "Projection", "User granted MediaProjection consent")
            viewModel.startRecording(result.resultCode, data, settings.audioQualityPreset)
        } else {
            viewModel.logEvent(LogSeverity.WARN, "Projection", "User declined MediaProjection consent")
            Toast.makeText(activity, "Capture permission declined.", Toast.LENGTH_SHORT).show()
        }
    }

    fun launchMediaProjectionConsent() {
        val mgr = activity.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        mediaProjectionLauncher.launch(mgr.createScreenCaptureIntent())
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
            launchMediaProjectionConsent()
        } else {
            waitingForRecordAudioThenCapture = false
            if (!granted) {
                Toast.makeText(
                    activity,
                    "Android requires RECORD_AUDIO permission for internal AudioPlaybackCapture.",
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
    }

    fun requestStartCapture() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            Toast.makeText(activity, "Internal AudioPlaybackCapture requires Android 10+.", Toast.LENGTH_LONG).show()
            return
        }
        val presetCap = capabilities.firstOrNull { it.preset == settings.audioQualityPreset }
        if (presetCap != null && !presetCap.isSupported) {
            showQualityDialog = true
            Toast.makeText(activity, presetCap.note, Toast.LENGTH_LONG).show()
            return
        }
        // Request notification permission politely if not yet granted on Android 13+
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            permissions.firstOrNull { it.id == PermissionManager.ID_NOTIFICATIONS }?.isGranted == false
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (!viewModel.isRecordAudioGranted()) {
            waitingForRecordAudioThenCapture = true
            recordAudioLauncher.launch(Manifest.permission.RECORD_AUDIO)
            return
        }
        launchMediaProjectionConsent()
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
        val rec = pendingExportRecording
        pendingExportRecording = null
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
                    activity.contentResolver.openOutputStream(destUri)?.use { out ->
                        out.write(csv.toByteArray(Charsets.UTF_8))
                    }
                    viewModel.logEvent(LogSeverity.INFO, "Logs", "Exported diagnostic logs CSV")
                    snackbarHostState.showSnackbar("Logs exported to CSV")
                }.onFailure { err ->
                    snackbarHostState.showSnackbar("CSV export failed: ${err.message}")
                }
            }
        }
    }

    // Trigger capture if launched from floating overlay Start button
    LaunchedEffect(activity.intent?.getBooleanExtra(MainActivity.EXTRA_TRIGGER_START, false)) {
        if (activity.intent?.getBooleanExtra(MainActivity.EXTRA_TRIGGER_START, false) == true) {
            activity.intent.removeExtra(MainActivity.EXTRA_TRIGGER_START)
            requestStartCapture()
        }
    }

    PulseCapTheme(settings = settings) {
        StudioBackground(settings = settings) {
            Scaffold(
                containerColor = Color.Transparent,
                contentWindowInsets = WindowInsets.safeDrawing,
                snackbarHost = { SnackbarHost(snackbarHostState) },
                modifier = Modifier.fillMaxSize()
            ) { innerPadding ->
                AnimatedContent(
                    targetState = currentScreen,
                    transitionSpec = {
                        val ms = settings.animationPreset.transitionDurationMs
                        fadeIn(tween(ms)) togetherWith fadeOut(tween(ms))
                    },
                    label = "screen_transition",
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                ) { screen ->
                    when (screen) {
                        AppScreen.Home -> HomeScreen(
                            snapshot = snapshot,
                            playbackState = playbackState,
                            settings = settings,
                            recordings = recordings,
                            recordingFolder = viewModel.recordingFolderDisplay,
                            isFileAccessible = { viewModel.isFileAccessible(it) },
                            onStartRequested = { requestStartCapture() },
                            onPause = { viewModel.pauseRecording() },
                            onResume = { viewModel.resumeRecording() },
                            onStop = { viewModel.stopRecording() },
                            onDismissBanner = { viewModel.dismissRecordingBanner() },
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
                                pendingExportRecording = rec
                                exportRecordingLauncher.launch(rec.fileName)
                            },
                            onDelete = { viewModel.deleteRecording(it) },
                            onOpenSettings = { viewModel.navigateTo(AppScreen.Settings) },
                            onOpenLogs = { viewModel.navigateTo(AppScreen.Logs) },
                            onOpenQualityDialog = { showQualityDialog = true }
                        )

                        AppScreen.Settings -> SettingsScreen(
                            settings = settings,
                            isOverlayPermissionGranted = viewModel.isOverlayGranted(),
                            onBack = { viewModel.navigateBack() },
                            onSelectTemplate = { viewModel.setBackgroundTemplate(it) },
                            onPickCustomImage = {
                                photoPickerLauncher.launch(
                                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                )
                            },
                            onRemoveCustomImage = { viewModel.removeCustomBackground() },
                            onBlurChange = { viewModel.setBackgroundBlur(it) },
                            onSelectAnimation = { viewModel.setAnimationPreset(it) },
                            onToggleLowPerfVisualizer = { viewModel.setLowPerformanceVisualizer(it) },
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
                            onOpenOverlaySettings = {
                                viewModel.openPermissionSettings(PermissionManager.ID_OVERLAY)
                            },
                            onOpenPermissions = { viewModel.navigateTo(AppScreen.Permissions) },
                            onOpenLogs = { viewModel.navigateTo(AppScreen.Logs) },
                            onOpenAbout = { viewModel.navigateTo(AppScreen.About) }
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
                            onBack = { viewModel.navigateBack() },
                            onCopyLogs = {
                                scope.launch {
                                    val text = viewModel.getLogsPlainText()
                                    val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                    cm.setPrimaryClip(ClipData.newPlainText("PulseCap Logs", text))
                                    snackbarHostState.showSnackbar("Logs copied to clipboard")
                                }
                            },
                            onExportCsv = {
                                exportLogsCsvLauncher.launch("pulsecap_logs_${System.currentTimeMillis()}.csv")
                            },
                            onSaveToDocuments = { viewModel.saveLogSnapshotToDocuments() },
                            onClearLogs = { viewModel.clearLogs() }
                        )

                        AppScreen.About -> AboutScreen(
                            onBack = { viewModel.navigateBack() }
                        )
                    }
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
