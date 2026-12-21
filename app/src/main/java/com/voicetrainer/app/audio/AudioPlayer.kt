package com.voicetrainer.app.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream

data class PlaybackState(
    val activeFilePath: String? = null,
    val isPlaying: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L
)

/**
 * Plays back 16 kHz mono 16-bit PCM WAV files via Android AudioTrack.
 */
class AudioPlayer {
    private val tag = "AudioPlayer"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private var playJob: Job? = null
    private var audioTrack: AudioTrack? = null

    private val _state = MutableStateFlow(PlaybackState())
    val state: StateFlow<PlaybackState> = _state.asStateFlow()

    fun playWav(file: File, onError: (String) -> Unit = {}) {
        scope.launch {
            stopInternal()
            val validation = WavFormat.validateWavFile(file)
            if (!validation.isValid) {
                withContext(Dispatchers.Main) {
                    onError(validation.errorMessage ?: "Invalid WAV file")
                }
                return@launch
            }

            val minBuffer = AudioTrack.getMinBufferSize(
                validation.sampleRateHz,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            )
            if (minBuffer <= 0) {
                withContext(Dispatchers.Main) { onError("AudioTrack buffer unsupported") }
                return@launch
            }

            val track = try {
                AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setSampleRate(validation.sampleRateHz)
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build()
                    )
                    .setBufferSizeInBytes(minBuffer * 2)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build()
            } catch (t: Throwable) {
                Log.e(tag, "AudioTrack init failed", t)
                withContext(Dispatchers.Main) { onError(t.message ?: "Playback init failed") }
                return@launch
            }

            audioTrack = track
            _state.value = PlaybackState(
                activeFilePath = file.absolutePath,
                isPlaying = true,
                positionMs = 0L,
                durationMs = validation.durationMs
            )

            playJob = scope.launch {
                val buffer = ByteArray(minBuffer)
                var bytesPlayed = 0L
                val bytesPerSecond = (validation.sampleRateHz * AudioConfig.BYTES_PER_SAMPLE).coerceAtLeast(1)
                try {
                    track.play()
                    BufferedInputStream(FileInputStream(file), 16 * 1024).use { input ->
                        var skipped = 0L
                        while (skipped < AudioConfig.WAV_HEADER_SIZE) {
                            val s = input.skip(AudioConfig.WAV_HEADER_SIZE - skipped)
                            if (s <= 0) break
                            skipped += s
                        }
                        while (isActive) {
                            val read = input.read(buffer)
                            if (read <= 0) break
                            val written = track.write(buffer, 0, read)
                            if (written > 0) {
                                bytesPlayed += written
                                val posMs = (bytesPlayed * 1000L) / bytesPerSecond
                                _state.value = _state.value.copy(positionMs = posMs.coerceAtMost(validation.durationMs))
                            }
                        }
                    }
                    runCatching { track.stop() }
                } catch (t: Throwable) {
                    Log.e(tag, "Playback stream error", t)
                } finally {
                    runCatching { track.release() }
                    if (audioTrack === track) audioTrack = null
                    _state.value = PlaybackState()
                }
            }
        }
    }

    fun stop() {
        scope.launch {
            stopInternal()
        }
    }

    fun release() {
        runCatching {
            playJob?.cancel()
            audioTrack?.let {
                runCatching { it.pause() }
                runCatching { it.flush() }
                runCatching { it.stop() }
                runCatching { it.release() }
            }
            audioTrack = null
        }
        _state.value = PlaybackState()
        scope.cancel()
    }

    private suspend fun stopInternal() {
        val job = playJob
        playJob = null
        val track = audioTrack
        audioTrack = null

        job?.cancel()
        if (track != null) {
            runCatching { track.pause() }
            runCatching { track.flush() }
            runCatching { track.stop() }
            runCatching { track.release() }
        }
        job?.join()
        _state.value = PlaybackState()
    }
}
