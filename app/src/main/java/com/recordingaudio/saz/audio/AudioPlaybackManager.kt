package com.recordingaudio.saz.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import com.recordingaudio.saz.logging.LogManager
import com.recordingaudio.saz.model.LogSeverity
import com.recordingaudio.saz.model.PlaybackState
import com.recordingaudio.saz.model.RecordingEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.cancel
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
    private var mediaPlayer: MediaPlayer? = null
    private var isPrepared = false
    private var progressJob: Job? = null
    private var focusRequest: AudioFocusRequest? = null
    private val focusChangeListener = AudioManager.OnAudioFocusChangeListener { change ->
        when (change) {
            AudioManager.AUDIOFOCUS_LOSS,
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> pause()
        }
    }

    private val _state = MutableStateFlow(PlaybackState())
    val state: StateFlow<PlaybackState> = _state.asStateFlow()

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
            requestAudioFocus()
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
                    startProgressLoop()
                    logManager.log(LogSeverity.INFO, "Playback", "Playing ${recording.fileName} (${recording.format})")
                }
                setOnCompletionListener {
                    progressJob?.cancel()
                    _state.update { it.copy(isPlaying = false, positionMs = it.durationMs) }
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
                _state.update { it.copy(isPlaying = false, positionMs = player.currentPosition.toLong()) }
            }
        } catch (_: Exception) {
        }
    }

    fun resume() {
        val player = mediaPlayer ?: return
        if (!isPrepared) return
        try {
            requestAudioFocus()
            player.start()
            _state.update { it.copy(isPlaying = true, error = null) }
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
        scope.cancel()
    }

    private fun startProgressLoop() {
        progressJob?.cancel()
        progressJob = scope.launch {
            while (isActive) {
                val player = mediaPlayer ?: break
                try {
                    if (player.isPlaying) {
                        _state.update {
                            it.copy(
                                positionMs = player.currentPosition.toLong().coerceAtLeast(0L),
                                durationMs = player.duration.toLong().coerceAtLeast(it.durationMs)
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
        abandonAudioFocus()
    }

    private fun requestAudioFocus() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                .setOnAudioFocusChangeListener(focusChangeListener)
                .build()
            focusRequest = req
            audioManager.requestAudioFocus(req)
        } else {
            @Suppress("DEPRECATION")
            audioManager.requestAudioFocus(
                focusChangeListener,
                AudioManager.STREAM_MUSIC,
                AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK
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
}
