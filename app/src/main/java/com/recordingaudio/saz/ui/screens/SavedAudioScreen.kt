package com.recordingaudio.saz.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.DriveFileRenameOutline
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.recordingaudio.saz.R
import com.recordingaudio.saz.model.PlaybackState
import com.recordingaudio.saz.model.RecordingEntity
import com.recordingaudio.saz.storage.RecordingFileManager
import com.recordingaudio.saz.ui.components.GlassCard
import com.recordingaudio.saz.ui.components.GlassDefaults
import com.recordingaudio.saz.ui.theme.LocalAppScaling
import com.recordingaudio.saz.ui.theme.SignalCoral
import com.recordingaudio.saz.ui.theme.StatusEmerald
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun SavedAudioScreen(
    recordings: List<RecordingEntity>,
    playbackState: PlaybackState,
    recordingFolder: String,
    isFileAccessible: (String) -> Boolean,
    onBack: () -> Unit,
    onTogglePlayPause: (RecordingEntity) -> Unit,
    onSeekPlayback: (Long) -> Unit,
    onStopPlayback: () -> Unit,
    onRename: (RecordingEntity, String) -> Unit,
    onShare: (RecordingEntity) -> Unit,
    onExport: (RecordingEntity) -> Unit,
    onDelete: (RecordingEntity) -> Unit,
    modifier: Modifier = Modifier
) {
    BackHandler(onBack = onBack)

    val scaling = LocalAppScaling.current
    val uiScale = scaling.uiElementScale
    val audioIconSize = (24f * scaling.audioIconScale).dp

    var renameTarget by remember { mutableStateOf<RecordingEntity?>(null) }
    var renameText by remember { mutableStateOf("") }
    var deleteTarget by remember { mutableStateOf<RecordingEntity?>(null) }

    val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 680.dp)
                .testTag("saved_audio_list"),
            contentPadding = PaddingValues(
                start = (18f * uiScale).dp,
                end = (18f * uiScale).dp,
                top = 14.dp,
                bottom = 108.dp + navBarBottom
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item(key = "header") {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = stringResource(R.string.saved_audio_title),
                            style = MaterialTheme.typography.headlineMedium,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                        Text(
                            text = stringResource(R.string.saved_audio_count, recordings.size),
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

            if (recordings.isEmpty()) {
                item(key = "empty_history") {
                    GlassCard(
                        shape = RoundedCornerShape(GlassDefaults.CardCornerRadius),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 42.dp, horizontal = 24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.GraphicEq,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size((36f * scaling.audioIconScale).dp)
                            )
                            Text(
                                text = stringResource(R.string.saved_audio_empty_title),
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = stringResource(R.string.saved_audio_empty_desc),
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

    renameTarget?.let { target ->
        val ext = target.fileName.substringAfterLast('.', missingDelimiterValue = "")
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            containerColor = GlassDefaults.DialogFill,
            title = { Text("Rename Recording") },
            text = {
                OutlinedTextField(
                    value = renameText,
                    onValueChange = { renameText = it },
                    label = { Text("File name") },
                    singleLine = true,
                    suffix = if (ext.isNotEmpty()) ({ Text(".$ext") }) else null,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("rename_input")
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onRename(target, renameText.trim())
                        renameTarget = null
                    },
                    enabled = renameText.trim().isNotEmpty(),
                    modifier = Modifier.testTag("rename_confirm_button")
                ) {
                    Text("Save")
                }
            },
            dismissButton = {
                TextButton(onClick = { renameTarget = null }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }

    deleteTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            containerColor = GlassDefaults.DialogFill,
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
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }
}

@Composable
private fun PlaybackDeckCard(
    playbackState: PlaybackState,
    audioIconSize: Dp,
    onTogglePlayPause: () -> Unit,
    onSeek: (Long) -> Unit,
    onClose: () -> Unit
) {
    val maxDur = playbackState.durationMs.coerceAtLeast(1L)
    val sliderPos = (playbackState.positionMs.toFloat() / maxDur.toFloat()).coerceIn(0f, 1f)

    GlassCard(
        shape = RoundedCornerShape(GlassDefaults.CardCornerRadius),
        fillColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
        borderColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.45f),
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
                        contentDescription = stringResource(if (playbackState.isPlaying) R.string.cd_pause else R.string.cd_play),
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

            var isDragging by remember { mutableStateOf(false) }
            var dragFraction by remember { mutableStateOf(0f) }
            Slider(
                value = if (isDragging) dragFraction else sliderPos,
                onValueChange = { fraction ->
                    isDragging = true
                    dragFraction = fraction
                },
                onValueChangeFinished = {
                    isDragging = false
                    onSeek((dragFraction * maxDur).toLong())
                },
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
    audioIconSize: Dp,
    onPlayPause: () -> Unit,
    onRenameClick: () -> Unit,
    onShareClick: () -> Unit,
    onExportClick: () -> Unit,
    onDeleteClick: () -> Unit
) {
    val dateText = remember(recording.createdAtMs) {
        SimpleDateFormat("MMM d, yyyy · HH:mm", Locale.US).format(Date(recording.createdAtMs))
    }

    GlassCard(
        shape = RoundedCornerShape(18.dp),
        borderColor = when {
            !isAccessible -> SignalCoral.copy(alpha = 0.55f)
            isActive -> MaterialTheme.colorScheme.primary
            else -> GlassDefaults.Border
        },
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
