package com.recordingaudio.saz.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Article
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.DriveFileRenameOutline
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.FiberManualRecord
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.recordingaudio.saz.R
import com.recordingaudio.saz.model.AudioQualityPreset
import com.recordingaudio.saz.model.CaptureSignalState
import com.recordingaudio.saz.model.PlaybackState
import com.recordingaudio.saz.model.RecordingEntity
import com.recordingaudio.saz.model.RecordingSnapshot
import com.recordingaudio.saz.model.RecordingState
import com.recordingaudio.saz.model.StorageInfo
import com.recordingaudio.saz.model.UpdateCheckResult
import com.recordingaudio.saz.model.UserSettings
import com.recordingaudio.saz.storage.RecordingFileManager
import com.recordingaudio.saz.ui.components.DiagnosticsPanel
import com.recordingaudio.saz.ui.components.MainWaveformDefaults
import com.recordingaudio.saz.ui.components.MainWaveformVisualizer
import com.recordingaudio.saz.ui.theme.LocalAppScaling
import com.recordingaudio.saz.ui.theme.SignalAmber
import com.recordingaudio.saz.ui.theme.SignalCoral
import com.recordingaudio.saz.ui.theme.StatusEmerald
import com.recordingaudio.saz.ui.theme.StudioCyan
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun HomeScreen(
    snapshot: RecordingSnapshot,
    playbackState: PlaybackState,
    settings: UserSettings,
    recordings: List<RecordingEntity>,
    recordingFolder: String,
    isFileAccessible: (String) -> Boolean,
    onStartRequested: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onStop: () -> Unit,
    onDismissBanner: () -> Unit,
    onTogglePlayPause: (RecordingEntity) -> Unit,
    onSeekPlayback: (Long) -> Unit,
    onStopPlayback: () -> Unit,
    onRename: (RecordingEntity, String) -> Unit,
    onShare: (RecordingEntity) -> Unit,
    onExport: (RecordingEntity) -> Unit,
    onDelete: (RecordingEntity) -> Unit,
    onOpenSettings: () -> Unit,
    onOpenLogs: () -> Unit,
    onOpenQualityDialog: () -> Unit,
    onToggleFloatingWaveform: () -> Unit,
    onEnableCapturePreview: () -> Unit = {},
    onStopCapturePreview: () -> Unit = {},
    updateResult: UpdateCheckResult = UpdateCheckResult(),
    onOpenUpdateUrl: (String) -> Unit = {},
    storageInfo: StorageInfo = StorageInfo(),
    hasPendingCrash: Boolean = false,
    onOpenBugReport: () -> Unit = {},
    onDismissCrash: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val scaling = LocalAppScaling.current
    val uiScale = scaling.uiElementScale
    val appIconSize = (22f * scaling.appIconScale).dp
    val audioIconSize = (24f * scaling.audioIconScale).dp
    val animMs = settings.animationPreset.transitionDurationMs

    var renameTarget by remember { mutableStateOf<RecordingEntity?>(null) }
    var renameText by remember { mutableStateOf("") }
    var deleteTarget by remember { mutableStateOf<RecordingEntity?>(null) }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 680.dp),
            contentPadding = PaddingValues(
                start = (18f * uiScale).dp,
                end = (18f * uiScale).dp,
                top = 12.dp,
                bottom = 32.dp
            ),
            verticalArrangement = Arrangement.spacedBy((14f * uiScale).dp)
        ) {
            // --- Header ---
            item(key = "header") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size((36f * scaling.appIconScale).dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(MaterialTheme.colorScheme.primaryContainer),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.GraphicEq,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(appIconSize)
                            )
                        }
                        Column {
                            Text(
                                text = stringResource(R.string.app_name),
                                style = MaterialTheme.typography.headlineMedium,
                                color = MaterialTheme.colorScheme.onBackground
                            )
                            Text(
                                text = stringResource(R.string.app_tagline),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            onClick = onOpenLogs,
                            modifier = Modifier.testTag("open_logs_button")
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Article,
                                contentDescription = stringResource(R.string.cd_logs),
                                tint = MaterialTheme.colorScheme.onBackground,
                                modifier = Modifier.size(appIconSize)
                            )
                        }
                        IconButton(
                            onClick = onOpenSettings,
                            modifier = Modifier.testTag("open_settings_button")
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Settings,
                                contentDescription = stringResource(R.string.cd_settings),
                                tint = MaterialTheme.colorScheme.onBackground,
                                modifier = Modifier.size(appIconSize)
                            )
                        }
                    }
                }
            }

            // --- Transient Error / Saved Banner ---
            item(key = "banners") {
                val err = snapshot.lastError
                val saved = snapshot.lastSavedRecordingName
                AnimatedVisibility(
                    visible = err != null || saved != null,
                    enter = fadeIn(tween(animMs)),
                    exit = fadeOut(tween(animMs))
                ) {
                    val isError = err != null
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = if (isError) {
                            SignalCoral.copy(alpha = 0.16f)
                        } else {
                            StatusEmerald.copy(alpha = 0.16f)
                        },
                        border = BorderStroke(
                            1.dp,
                            if (isError) SignalCoral.copy(alpha = 0.55f) else StatusEmerald.copy(alpha = 0.55f)
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = err ?: "Saved $saved",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onBackground,
                                modifier = Modifier.weight(1f)
                            )
                            IconButton(onClick = onDismissBanner) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = "Dismiss message",
                                    tint = MaterialTheme.colorScheme.onBackground,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }
            }

            // --- GitHub Update Banner ---
            item(key = "update_banner") {
                val releaseUrl = updateResult.releaseUrl
                val latestVersion = updateResult.latestVersion
                AnimatedVisibility(
                    visible = updateResult.isUpdateAvailable && !releaseUrl.isNullOrBlank() && !latestVersion.isNullOrBlank(),
                    enter = fadeIn(tween(animMs)),
                    exit = fadeOut(tween(animMs))
                ) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = StatusEmerald.copy(alpha = 0.14f),
                        border = BorderStroke(1.dp, StatusEmerald.copy(alpha = 0.50f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("update_available_banner")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.FileDownload,
                                contentDescription = null,
                                tint = StatusEmerald,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = stringResource(R.string.update_banner_title, latestVersion.orEmpty()),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onBackground,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(
                                onClick = { releaseUrl?.let(onOpenUpdateUrl) },
                                modifier = Modifier.testTag("update_banner_view_button")
                            ) {
                                Text(
                                    text = stringResource(R.string.update_banner_action),
                                    color = StatusEmerald,
                                    style = MaterialTheme.typography.labelLarge
                                )
                            }
                        }
                    }
                }
            }

            // --- Uncaught Crash Report Banner ---
            item(key = "crash_banner") {
                AnimatedVisibility(
                    visible = hasPendingCrash,
                    enter = fadeIn(tween(animMs)),
                    exit = fadeOut(tween(animMs))
                ) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = SignalCoral.copy(alpha = 0.14f),
                        border = BorderStroke(1.dp, SignalCoral.copy(alpha = 0.50f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("crash_report_banner")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.WarningAmber,
                                contentDescription = null,
                                tint = SignalCoral,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = stringResource(R.string.crash_banner_title),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onBackground,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(onClick = onOpenBugReport) {
                                Text(stringResource(R.string.crash_banner_action), color = SignalCoral)
                            }
                            TextButton(onClick = onDismissCrash) {
                                Text(stringResource(R.string.crash_banner_dismiss))
                            }
                        }
                    }
                }
            }

            // --- Hero Capture Console ---
            item(key = "capture_console") {
                CaptureConsoleCard(
                    snapshot = snapshot,
                    selectedPreset = settings.audioQualityPreset,
                    storageInfo = storageInfo,
                    lowPerformanceVisualizer = settings.lowPerformanceVisualizer,
                    audioIconSize = audioIconSize,
                    uiScale = uiScale,
                    onStartRequested = onStartRequested,
                    onPause = onPause,
                    onResume = onResume,
                    onStop = onStop,
                    onOpenQualityDialog = onOpenQualityDialog,
                    onToggleFloatingWaveform = onToggleFloatingWaveform,
                    onEnableCapturePreview = onEnableCapturePreview,
                    onStopCapturePreview = onStopCapturePreview
                )
            }

            // --- Live Capture Diagnostics Panel ---
            item(key = "diagnostics_panel") {
                DiagnosticsPanel(
                    diagnostics = snapshot.diagnostics,
                    initiallyExpanded = snapshot.state != RecordingState.IDLE || snapshot.isCaptureActive || snapshot.diagnostics.lastError != null
                )
            }

            // --- Active Playback Deck ---
            if (playbackState.activeRecordingId != null) {
                item(key = "playback_deck") {
                    val activeRec = recordings.firstOrNull { it.id == playbackState.activeRecordingId }
                    PlaybackDeckCard(
                        playbackState = playbackState,
                        audioIconSize = audioIconSize,
                        onTogglePlayPause = { activeRec?.let(onTogglePlayPause) },
                        onSeek = onSeekPlayback,
                        onClose = onStopPlayback
                    )
                }
            }

            // --- Recording History Header ---
            item(key = "history_header") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Recordings",
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                        Text(
                            text = "${recordings.size} saved",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Text(
                        text = recordingFolder,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            if (recordings.isEmpty()) {
                item(key = "empty_history") {
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 36.dp, horizontal = 24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.GraphicEq,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size((34f * scaling.audioIconScale).dp)
                            )
                            Text(
                                text = "No internal captures yet",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "Tap Start Internal Recording above to capture playback audio from apps that permit AudioPlaybackCapture.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            } else {
                items(items = recordings, key = { it.id }) { rec ->
                    val accessible = remember(rec.id, rec.uriString) { isFileAccessible(rec.uriString) }
                    RecordingHistoryRow(
                        recording = rec,
                        isActive = playbackState.activeRecordingId == rec.id,
                        isPlaying = playbackState.activeRecordingId == rec.id && playbackState.isPlaying,
                        isAccessible = accessible,
                        audioIconSize = audioIconSize,
                        onPlayPause = { onTogglePlayPause(rec) },
                        onRenameClick = {
                            renameTarget = rec
                            renameText = rec.fileName.substringBeforeLast('.')
                        },
                        onShareClick = { onShare(rec) },
                        onExportClick = { onExport(rec) },
                        onDeleteClick = { deleteTarget = rec }
                    )
                }
            }
        }
    }

    // Rename dialog
    renameTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            title = { Text("Rename Recording") },
            text = {
                OutlinedTextField(
                    value = renameText,
                    onValueChange = { renameText = it },
                    label = { Text("File name") },
                    singleLine = true,
                    suffix = { Text(".${target.fileName.substringAfterLast('.')}") },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("rename_input")
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onRename(target, renameText)
                        renameTarget = null
                    },
                    modifier = Modifier.testTag("rename_confirm_button")
                ) {
                    Text("Save")
                }
            },
            dismissButton = {
                TextButton(onClick = { renameTarget = null }) {
                    Text("Cancel")
                }
            }
        )
    }

    // Delete confirmation dialog
    deleteTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("Delete Recording?") },
            text = {
                Text("This permanently removes \"${target.fileName}\" from your device. Other files will not be affected.")
            },
            confirmButton = {
                Button(
                    onClick = {
                        onDelete(target)
                        deleteTarget = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = SignalCoral),
                    modifier = Modifier.testTag("delete_confirm_button")
                ) {
                    Text("Delete")
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun CaptureConsoleCard(
    snapshot: RecordingSnapshot,
    selectedPreset: AudioQualityPreset,
    storageInfo: StorageInfo,
    lowPerformanceVisualizer: Boolean,
    audioIconSize: androidx.compose.ui.unit.Dp,
    uiScale: Float,
    onStartRequested: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onStop: () -> Unit,
    onOpenQualityDialog: () -> Unit,
    onToggleFloatingWaveform: () -> Unit,
    onEnableCapturePreview: () -> Unit,
    onStopCapturePreview: () -> Unit
) {
    val activePreset = if (snapshot.state == RecordingState.IDLE) selectedPreset else snapshot.activePreset
    val statusColor = when (snapshot.state) {
        RecordingState.RECORDING -> SignalCoral
        RecordingState.PAUSED -> SignalAmber
        RecordingState.STARTING, RecordingState.STOPPING -> StudioCyan
        RecordingState.IDLE -> if (snapshot.isCaptureActive) Color(0xFF2DD4BF) else StatusEmerald
    }
    val statusLabel = when (snapshot.state) {
        RecordingState.IDLE -> if (snapshot.isCaptureActive) "LIVE PREVIEW" else "READY"
        RecordingState.STARTING -> "STARTING"
        RecordingState.RECORDING -> "RECORDING"
        RecordingState.PAUSED -> "PAUSED"
        RecordingState.STOPPING -> "FINALIZING"
    }

    Surface(
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding((20f * uiScale).dp),
            verticalArrangement = Arrangement.spacedBy((16f * uiScale).dp)
        ) {
            // Top metadata row: Status Pill + Format Selector
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = statusColor.copy(alpha = 0.16f),
                    border = BorderStroke(1.dp, statusColor.copy(alpha = 0.50f))
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(7.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(statusColor)
                        )
                        Text(
                            text = statusLabel,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }

                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .clickable(enabled = snapshot.state == RecordingState.IDLE) { onOpenQualityDialog() }
                        .testTag("format_selector_chip")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Tune,
                            contentDescription = "Change audio quality",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = "${activePreset.codecLabel} · ${activePreset.compressionTag}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }

            // Tabular duration readout
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = RecordingFileManager.formatDuration(snapshot.durationMs),
                    style = MaterialTheme.typography.displayLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.testTag("recording_timer")
                )
                Text(
                    text = if (snapshot.state == RecordingState.IDLE) {
                        "${activePreset.sampleRate / 1000} kHz · Stereo · ${activePreset.bitrateKbps} kbps"
                    } else {
                        snapshot.activeEncoderBackend.ifBlank { "${activePreset.codecLabel} Internal Playback" }
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            // Full-width Studio Audio Visualizer (Time-Domain / Spectrum / Stereo, shares PCM source with floating overlay)
            MainWaveformVisualizer(
                bars = snapshot.waveformBars,
                leftBars = snapshot.waveformLeftBars,
                rightBars = snapshot.waveformRightBars,
                spectrumBars = snapshot.spectrumBars,
                visualization = snapshot.visualization,
                recordingState = snapshot.state,
                isCaptureActive = snapshot.isCaptureActive,
                diagnostics = snapshot.diagnostics,
                lowPerformanceMode = lowPerformanceVisualizer,
                isFloatingWaveformVisible = snapshot.isFloatingWaveformVisible,
                onToggleFloatingWaveform = onToggleFloatingWaveform,
                height = (MainWaveformDefaults.DEFAULT_HEIGHT.value * uiScale).dp.coerceAtLeast(MainWaveformDefaults.MIN_HEIGHT)
            )

            // Subtle live capture preview session control when IDLE
            if (snapshot.state == RecordingState.IDLE) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (snapshot.isCaptureActive) {
                            val idleHint = snapshot.idleRemainingSec?.let { sec ->
                                " · " + stringResource(R.string.idle_auto_stop_hint, RecordingFileManager.formatDuration(sec * 1000L))
                            }.orEmpty()
                            "Session: ${snapshot.captureSessionState.label}$idleHint"
                        } else {
                            "Enable live preview to monitor internal audio before recording"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(
                        onClick = if (snapshot.isCaptureActive) onStopCapturePreview else onEnableCapturePreview,
                        modifier = Modifier.testTag(
                            if (snapshot.isCaptureActive) "stop_preview_button" else "enable_preview_button"
                        )
                    ) {
                        Text(
                            text = if (snapshot.isCaptureActive) "Stop Preview" else "Enable Preview",
                            style = MaterialTheme.typography.labelMedium,
                            color = if (snapshot.isCaptureActive) SignalAmber else StudioCyan
                        )
                    }
                }
            }

            // Free storage readout before recording
            if (storageInfo.totalBytes > 0L) {
                val freeText = RecordingFileManager.formatFileSize(storageInfo.availableBytes)
                val storageColor = when {
                    storageInfo.isCritical -> SignalCoral
                    storageInfo.isLow -> SignalAmber
                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                }
                Text(
                    text = when {
                        storageInfo.isCritical -> stringResource(R.string.storage_full_error, freeText)
                        storageInfo.isLow -> stringResource(R.string.storage_low_warning, freeText)
                        else -> stringResource(R.string.storage_free_label, freeText)
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = storageColor,
                    modifier = Modifier.testTag("storage_info_label")
                )
            }

            // Honest signal state warning when capture is active and produces NO_DATA, SILENCE, or CAPTURE_ERROR
            if ((snapshot.state == RecordingState.RECORDING || snapshot.isCaptureActive) &&
                snapshot.state != RecordingState.PAUSED &&
                (snapshot.isSilentWarning ||
                    snapshot.diagnostics.signalState == CaptureSignalState.NO_DATA ||
                    snapshot.diagnostics.signalState == CaptureSignalState.CAPTURE_ERROR)
            ) {
                val warnColor = if (snapshot.diagnostics.signalState == CaptureSignalState.SILENCE) SignalAmber else SignalCoral
                val warnMessage = when (snapshot.diagnostics.signalState) {
                    CaptureSignalState.NO_DATA ->
                        stringResource(R.string.no_capturable_audio_detected)
                    CaptureSignalState.CAPTURE_ERROR ->
                        snapshot.diagnostics.lastError ?: "CAPTURE ERROR: AudioRecord or MediaProjection failed."
                    else ->
                        stringResource(R.string.no_capturable_audio_detected)
                }
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = warnColor.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, warnColor.copy(alpha = 0.45f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.WarningAmber,
                            contentDescription = null,
                            tint = warnColor,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = warnMessage,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }

            // Main Transport Controls
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                when (snapshot.state) {
                    RecordingState.IDLE -> {
                        Button(
                            onClick = onStartRequested,
                            shape = RoundedCornerShape(16.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = SignalCoral,
                                contentColor = Color.White
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height((54f * uiScale).dp)
                                .testTag("start_recording_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.FiberManualRecord,
                                contentDescription = null,
                                modifier = Modifier.size(audioIconSize)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = "Start Internal Recording",
                                style = MaterialTheme.typography.labelLarge
                            )
                        }
                    }
                    RecordingState.RECORDING -> {
                        FilledTonalButton(
                            onClick = onPause,
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height((54f * uiScale).dp)
                                .testTag("pause_recording_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Pause,
                                contentDescription = null,
                                modifier = Modifier.size(audioIconSize)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text("Pause", style = MaterialTheme.typography.labelLarge)
                        }
                        Button(
                            onClick = onStop,
                            shape = RoundedCornerShape(16.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = SignalCoral),
                            modifier = Modifier
                                .weight(1f)
                                .height((54f * uiScale).dp)
                                .testTag("stop_recording_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Stop,
                                contentDescription = null,
                                modifier = Modifier.size(audioIconSize)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text("Stop & Save", style = MaterialTheme.typography.labelLarge)
                        }
                    }
                    RecordingState.PAUSED -> {
                        Button(
                            onClick = onResume,
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height((54f * uiScale).dp)
                                .testTag("resume_recording_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.PlayArrow,
                                contentDescription = null,
                                modifier = Modifier.size(audioIconSize)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text("Resume", style = MaterialTheme.typography.labelLarge)
                        }
                        Button(
                            onClick = onStop,
                            shape = RoundedCornerShape(16.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = SignalCoral),
                            modifier = Modifier
                                .weight(1f)
                                .height((54f * uiScale).dp)
                                .testTag("stop_recording_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Stop,
                                contentDescription = null,
                                modifier = Modifier.size(audioIconSize)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text("Stop & Save", style = MaterialTheme.typography.labelLarge)
                        }
                    }
                    RecordingState.STARTING, RecordingState.STOPPING -> {
                        Button(
                            onClick = {},
                            enabled = false,
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height((54f * uiScale).dp)
                        ) {
                            Text(
                                text = if (snapshot.state == RecordingState.STARTING) "Initializing..." else "Finalizing file...",
                                style = MaterialTheme.typography.labelLarge
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PlaybackDeckCard(
    playbackState: PlaybackState,
    audioIconSize: androidx.compose.ui.unit.Dp,
    onTogglePlayPause: () -> Unit,
    onSeek: (Long) -> Unit,
    onClose: () -> Unit
) {
    val maxDur = playbackState.durationMs.coerceAtLeast(1L)
    val sliderPos = (playbackState.positionMs.toFloat() / maxDur.toFloat()).coerceIn(0f, 1f)

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = onTogglePlayPause,
                    modifier = Modifier.testTag("deck_play_pause_button")
                ) {
                    Icon(
                        imageVector = if (playbackState.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = if (playbackState.isPlaying) "Pause" else "Play",
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(audioIconSize)
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = playbackState.activeFileName.orEmpty(),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = playbackState.error
                            ?: "${playbackState.activeFormat.orEmpty()} · ${RecordingFileManager.formatDuration(playbackState.positionMs)} / ${RecordingFileManager.formatDuration(playbackState.durationMs)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (playbackState.error != null) SignalCoral else MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(onClick = onClose) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Close player",
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            Slider(
                value = sliderPos,
                onValueChange = { fraction -> onSeek((fraction * maxDur).toLong()) },
                colors = SliderDefaults.colors(
                    thumbColor = MaterialTheme.colorScheme.primary,
                    activeTrackColor = MaterialTheme.colorScheme.primary
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("playback_seek_slider")
            )
        }
    }
}

@Composable
private fun RecordingHistoryRow(
    recording: RecordingEntity,
    isActive: Boolean,
    isPlaying: Boolean,
    isAccessible: Boolean,
    audioIconSize: androidx.compose.ui.unit.Dp,
    onPlayPause: () -> Unit,
    onRenameClick: () -> Unit,
    onShareClick: () -> Unit,
    onExportClick: () -> Unit,
    onDeleteClick: () -> Unit
) {
    val dateText = remember(recording.createdAtMs) {
        SimpleDateFormat("MMM d, yyyy · HH:mm", Locale.US).format(Date(recording.createdAtMs))
    }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(
            width = 1.dp,
            color = when {
                !isAccessible -> SignalCoral.copy(alpha = 0.55f)
                isActive -> MaterialTheme.colorScheme.primary
                else -> MaterialTheme.colorScheme.outlineVariant
            }
        ),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("recording_item_${recording.id}")
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onPlayPause)
                    .padding(start = 8.dp, end = 14.dp, top = 12.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = onPlayPause,
                    modifier = Modifier.testTag("play_button_${recording.id}")
                ) {
                    Icon(
                        imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = stringResource(if (isPlaying) R.string.cd_pause else R.string.cd_play),
                        tint = when {
                            !isAccessible -> SignalCoral
                            isActive -> MaterialTheme.colorScheme.primary
                            else -> MaterialTheme.colorScheme.onSurface
                        },
                        modifier = Modifier.size(audioIconSize)
                    )
                }

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Text(
                        text = recording.fileName,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${RecordingFileManager.formatDuration(recording.durationMs)}  •  ${RecordingFileManager.formatFileSize(recording.fileSizeBytes)}  •  $dateText",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (!isAccessible) {
                        Text(
                            text = "Missing / inaccessible",
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = SignalCoral
                        )
                    }
                }

                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = if (recording.isLossless) {
                        StatusEmerald.copy(alpha = 0.16f)
                    } else {
                        MaterialTheme.colorScheme.surfaceVariant
                    }
                ) {
                    Text(
                        text = recording.format,
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = if (recording.isLossless) StatusEmerald else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 6.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onRenameClick, modifier = Modifier.testTag("rename_button_${recording.id}")) {
                    Icon(
                        imageVector = Icons.Outlined.DriveFileRenameOutline,
                        contentDescription = stringResource(R.string.cd_rename),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(19.dp)
                    )
                }
                IconButton(onClick = onExportClick, modifier = Modifier.testTag("export_button_${recording.id}")) {
                    Icon(
                        imageVector = Icons.Outlined.FileDownload,
                        contentDescription = stringResource(R.string.cd_export),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(19.dp)
                    )
                }
                IconButton(onClick = onShareClick, modifier = Modifier.testTag("share_button_${recording.id}")) {
                    Icon(
                        imageVector = Icons.Outlined.Share,
                        contentDescription = stringResource(R.string.cd_share),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(19.dp)
                    )
                }
                IconButton(onClick = onDeleteClick, modifier = Modifier.testTag("delete_button_${recording.id}")) {
                    Icon(
                        imageVector = Icons.Outlined.DeleteOutline,
                        contentDescription = stringResource(R.string.cd_delete),
                        tint = SignalCoral,
                        modifier = Modifier.size(19.dp)
                    )
                }
            }
        }
    }
}
