package com.recordingaudio.saz.audio

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.MediaPlayer
import android.media.session.MediaSession
import android.media.session.PlaybackState as PlatformPlaybackState
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.recordingaudio.saz.MainActivity
import com.recordingaudio.saz.R
import com.recordingaudio.saz.logging.LogManager
import com.recordingaudio.saz.model.LogSeverity
import com.recordingaudio.saz.model.PlaybackState
import com.recordingaudio.saz.model.RecordingEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class AudioPlaybackManager(
    private val context: Context,
    private val logManager: LogManager
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    private var mediaPlayer: MediaPlayer? = null
    private var mediaSession: MediaSession? = null
    private var isReceiverRegistered = false
    private var isPrepared = false
    private var progressJob: Job? = null
    private var focusRequest: AudioFocusRequest? = null
    private var activeRecording: RecordingEntity? = null

    private val focusChangeListener = AudioManager.OnAudioFocusChangeListener { change ->
        when (change) {
            AudioManager.AUDIOFOCUS_LOSS,
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> pause()
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                runCatching { mediaPlayer?.setVolume(0.25f, 0.25f) }
            }
            AudioManager.AUDIOFOCUS_GAIN -> {
                runCatching { mediaPlayer?.setVolume(1.0f, 1.0f) }
            }
        }
    }

    private val actionReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            when (intent?.action) {
                ACTION_TOGGLE_PLAY_PAUSE -> {
                    if (_state.value.isPlaying) pause() else resume()
                }
                ACTION_STOP -> stop()
            }
        }
    }

    private val _state = MutableStateFlow(PlaybackState())
    val state: StateFlow<PlaybackState> = _state.asStateFlow()

    init {
        ensureNotificationChannel()
    }

    fun togglePlayPause(recording: RecordingEntity) {
        val current = _state.value
        if (current.activeRecordingId == recording.id && mediaPlayer != null) {
            if (current.isPlaying) pause() else resume()
            return
        }
        play(recording)
    }

    fun play(recording: RecordingEntity) {
        stopInternal()
        try {
            ensureMediaSession()
            ensureReceiverRegistered()
            requestAudioFocus()
            activeRecording = recording

            val uri = Uri.parse(recording.uriString)
            val player = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                setDataSource(context, uri)
                setOnPreparedListener { mp ->
                    isPrepared = true
                    val dur = mp.duration.toLong().coerceAtLeast(recording.durationMs)
                    mp.setVolume(1.0f, 1.0f)
                    mp.start()
                    _state.value = PlaybackState(
                        activeRecordingId = recording.id,
                        activeFileName = recording.fileName,
                        activeFormat = recording.format,
                        isPlaying = true,
                        positionMs = 0L,
                        durationMs = dur,
                        error = null
                    )
                    updateSessionMetadata(recording, dur)
                    updateSessionState(isPlaying = true, positionMs = 0L)
                    postMediaNotification(recording, isPlaying = true)
                    startProgressLoop()
                    logManager.log(LogSeverity.INFO, "Playback", "Playing ${recording.fileName} (${recording.format})")
                }
                setOnCompletionListener {
                    progressJob?.cancel()
                    val endPos = _state.value.durationMs
                    _state.update { it.copy(isPlaying = false, positionMs = endPos) }
                    updateSessionState(isPlaying = false, positionMs = endPos)
                    activeRecording?.let { rec -> postMediaNotification(rec, isPlaying = false) }
                    abandonAudioFocus()
                }
                setOnErrorListener { _, what, extra ->
                    val msg = "Playback error (what=$what, extra=$extra) for ${recording.fileName}"
                    logManager.log(LogSeverity.ERROR, "Playback", msg)
                    _state.update { it.copy(isPlaying = false, error = msg) }
                    stopInternal()
                    true
                }
                prepareAsync()
            }
            mediaPlayer = player
            _state.value = PlaybackState(
                activeRecordingId = recording.id,
                activeFileName = recording.fileName,
                activeFormat = recording.format,
                isPlaying = false,
                positionMs = 0L,
                durationMs = recording.durationMs,
                error = null
            )
            updateSessionMetadata(recording, recording.durationMs)
        } catch (e: Exception) {
            val msg = "File missing or unreadable: ${recording.fileName}"
            logManager.logException("Playback", "Unable to play ${recording.fileName}", e)
            _state.value = PlaybackState(
                activeRecordingId = recording.id,
                activeFileName = recording.fileName,
                activeFormat = recording.format,
                isPlaying = false,
                error = msg
            )
            stopInternal()
        }
    }

    fun pause() {
        val player = mediaPlayer ?: return
        if (!isPrepared) return
        try {
            if (player.isPlaying) {
                player.pause()
                progressJob?.cancel()
                val pos = player.currentPosition.toLong().coerceAtLeast(0L)
                _state.update { it.copy(isPlaying = false, positionMs = pos) }
                updateSessionState(isPlaying = false, positionMs = pos)
                activeRecording?.let { rec -> postMediaNotification(rec, isPlaying = false) }
            }
        } catch (_: Exception) {
        }
    }

    fun resume() {
        val player = mediaPlayer ?: return
        if (!isPrepared) return
        try {
            requestAudioFocus()
            player.setVolume(1.0f, 1.0f)
            player.start()
            val pos = player.currentPosition.toLong().coerceAtLeast(0L)
            _state.update { it.copy(isPlaying = true, positionMs = pos, error = null) }
            updateSessionState(isPlaying = true, positionMs = pos)
            activeRecording?.let { rec -> postMediaNotification(rec, isPlaying = true) }
            startProgressLoop()
        } catch (e: Exception) {
            logManager.logException("Playback", "Resume failed", e)
        }
    }

    fun seekTo(positionMs: Long) {
        val player = mediaPlayer ?: return
        if (!isPrepared) return
        try {
            val clamped = positionMs.coerceIn(0L, player.duration.toLong().coerceAtLeast(0L))
            player.seekTo(clamped.toInt())
            _state.update { it.copy(positionMs = clamped) }
            updateSessionState(isPlaying = _state.value.isPlaying, positionMs = clamped)
        } catch (e: Exception) {
            logManager.log(LogSeverity.WARN, "Playback", "Seek failed: ${e.message}")
        }
    }

    fun stop() {
        stopInternal()
        _state.value = PlaybackState()
    }

    fun release() {
        stopInternal()
        unregisterReceiverSafe()
        runCatching {
            mediaSession?.isActive = false
            mediaSession?.release()
        }
        mediaSession = null
        scope.cancel()
    }

    private fun startProgressLoop() {
        progressJob?.cancel()
        progressJob = scope.launch {
            while (isActive) {
                val player = mediaPlayer ?: break
                try {
                    if (player.isPlaying) {
                        val pos = player.currentPosition.toLong().coerceAtLeast(0L)
                        val dur = player.duration.toLong().coerceAtLeast(_state.value.durationMs)
                        _state.update {
                            it.copy(
                                positionMs = pos,
                                durationMs = dur
                            )
                        }
                    }
                } catch (_: Exception) {
                    break
                }
                delay(120L)
            }
        }
    }

    private fun stopInternal() {
        isPrepared = false
        progressJob?.cancel()
        progressJob = null
        try { mediaPlayer?.stop() } catch (_: Exception) {}
        try { mediaPlayer?.release() } catch (_: Exception) {}
        mediaPlayer = null
        activeRecording = null
        abandonAudioFocus()
        runCatching {
            mediaSession?.setPlaybackState(
                PlatformPlaybackState.Builder()
                    .setState(PlatformPlaybackState.STATE_STOPPED, 0L, 0f)
                    .setActions(PlatformPlaybackState.ACTION_PLAY or PlatformPlaybackState.ACTION_STOP)
                    .build()
            )
            mediaSession?.isActive = false
        }
        cancelMediaNotification()
    }

    private fun ensureMediaSession() {
        if (mediaSession != null) return
        val session = MediaSession(context, "PulseCapPlayback").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() {
                    resume()
                }

                override fun onPause() {
                    pause()
                }

                override fun onStop() {
                    stop()
                }

                override fun onSeekTo(pos: Long) {
                    seekTo(pos)
                }
            })
            val openAppIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val pi = PendingIntent.getActivity(
                context,
                REQ_OPEN_APP,
                openAppIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            setSessionActivity(pi)
        }
        mediaSession = session
    }

    private fun updateSessionMetadata(recording: RecordingEntity, durationMs: Long) {
        val session = mediaSession ?: return
        val title = recording.fileName.substringBeforeLast('.').ifBlank { recording.fileName }
        val meta = MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_TITLE, title)
            .putString(MediaMetadata.METADATA_KEY_ARTIST, context.getString(R.string.app_name))
            .putString(MediaMetadata.METADATA_KEY_ALBUM, recording.format.uppercase())
            .putLong(MediaMetadata.METADATA_KEY_DURATION, durationMs.coerceAtLeast(0L))
            .build()
        runCatching {
            session.setMetadata(meta)
            session.isActive = true
        }
    }

    private fun updateSessionState(isPlaying: Boolean, positionMs: Long) {
        val session = mediaSession ?: return
        val stateCode = if (isPlaying) {
            PlatformPlaybackState.STATE_PLAYING
        } else {
            PlatformPlaybackState.STATE_PAUSED
        }
        val actions = PlatformPlaybackState.ACTION_PLAY or
            PlatformPlaybackState.ACTION_PAUSE or
            PlatformPlaybackState.ACTION_PLAY_PAUSE or
            PlatformPlaybackState.ACTION_STOP or
            PlatformPlaybackState.ACTION_SEEK_TO
        val playbackState = PlatformPlaybackState.Builder()
            .setActions(actions)
            .setState(stateCode, positionMs.coerceAtLeast(0L), if (isPlaying) 1.0f else 0.0f)
            .build()
        runCatching {
            session.isActive = true
            session.setPlaybackState(playbackState)
        }
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                PLAYBACK_CHANNEL_ID,
                context.getString(R.string.playback_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = context.getString(R.string.playback_channel_description)
                setShowBadge(false)
                setSound(null, null)
                enableVibration(false)
            }
            runCatching { notificationManager.createNotificationChannel(channel) }
        }
    }

    private fun canPostNotifications(): Boolean {
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        }
        return true
    }

    private fun postMediaNotification(recording: RecordingEntity, isPlaying: Boolean) {
        val session = mediaSession ?: return
        if (!canPostNotifications()) return

        ensureNotificationChannel()
        val openAppIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentPi = PendingIntent.getActivity(
            context,
            REQ_OPEN_APP,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val togglePi = PendingIntent.getBroadcast(
            context,
            REQ_TOGGLE_PLAY_PAUSE,
            Intent(ACTION_TOGGLE_PLAY_PAUSE).setPackage(context.packageName),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopPi = PendingIntent.getBroadcast(
            context,
            REQ_STOP,
            Intent(ACTION_STOP).setPackage(context.packageName),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val title = recording.fileName.substringBeforeLast('.').ifBlank { recording.fileName }
        val playPauseIcon = if (isPlaying) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play
        val playPauseLabel = context.getString(if (isPlaying) R.string.action_pause else R.string.action_resume)
        val stopLabel = context.getString(R.string.action_stop)

        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(context, PLAYBACK_CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(context)
        }

        val smallIcon = if (isPlaying) android.R.drawable.ic_media_play else android.R.drawable.ic_media_pause
        val notification = builder
            .setSmallIcon(smallIcon)
            .setContentTitle(title)
            .setContentText("${context.getString(R.string.app_name)} · ${recording.format.uppercase()}")
            .setContentIntent(contentPi)
            .setOngoing(isPlaying)
            .setOnlyAlertOnce(true)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .addAction(Notification.Action.Builder(playPauseIcon, playPauseLabel, togglePi).build())
            .addAction(Notification.Action.Builder(android.R.drawable.ic_menu_close_clear_cancel, stopLabel, stopPi).build())
            .setStyle(
                Notification.MediaStyle()
                    .setMediaSession(session.sessionToken)
                    .setShowActionsInCompactView(0, 1)
            )
            .build()

        runCatching {
            notificationManager.notify(PLAYBACK_NOTIFICATION_ID, notification)
        }
    }

    private fun cancelMediaNotification() {
        runCatching { notificationManager.cancel(PLAYBACK_NOTIFICATION_ID) }
    }

    private fun ensureReceiverRegistered() {
        if (isReceiverRegistered) return
        val filter = IntentFilter().apply {
            addAction(ACTION_TOGGLE_PLAY_PAUSE)
            addAction(ACTION_STOP)
        }
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.registerReceiver(actionReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                @Suppress("UnspecifiedRegisterReceiverFlag")
                context.registerReceiver(actionReceiver, filter)
            }
            isReceiverRegistered = true
        }
    }

    private fun unregisterReceiverSafe() {
        if (!isReceiverRegistered) return
        runCatching { context.unregisterReceiver(actionReceiver) }
        isReceiverRegistered = false
    }

    private fun requestAudioFocus() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                .setAcceptsDelayedFocusGain(false)
                .setWillPauseWhenDucked(false)
                .setOnAudioFocusChangeListener(focusChangeListener)
                .build()
            focusRequest = req
            audioManager.requestAudioFocus(req)
        } else {
            @Suppress("DEPRECATION")
            audioManager.requestAudioFocus(
                focusChangeListener,
                AudioManager.STREAM_MUSIC,
                AudioManager.AUDIOFOCUS_GAIN
            )
        }
    }

    private fun abandonAudioFocus() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            focusRequest?.let { audioManager.abandonAudioFocusRequest(it) }
            focusRequest = null
        } else {
            @Suppress("DEPRECATION")
            audioManager.abandonAudioFocus(focusChangeListener)
        }
    }

    companion object {
        private const val PLAYBACK_CHANNEL_ID = "pulsecap_playback"
        private const val PLAYBACK_NOTIFICATION_ID = 4102
        private const val ACTION_TOGGLE_PLAY_PAUSE = "com.recordingaudio.saz.action.PLAYBACK_TOGGLE"
        private const val ACTION_STOP = "com.recordingaudio.saz.action.PLAYBACK_STOP"
        private const val REQ_OPEN_APP = 2101
        private const val REQ_TOGGLE_PLAY_PAUSE = 2102
        private const val REQ_STOP = 2103
    }
}
