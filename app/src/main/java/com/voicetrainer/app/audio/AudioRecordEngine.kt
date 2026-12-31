package com.voicetrainer.app.audio

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import kotlin.math.sqrt

enum class RecorderStatus {
    IDLE,
    RECORDING,
    PAUSED
}

data class RecorderSnapshot(
    val status: RecorderStatus = RecorderStatus.IDLE,
    val durationMs: Long = 0L,
    val currentLevel: Float = 0f,
    val waveformBars: List<Float> = emptyList(),
    val inputLabel: String = "Phone Mic",
    val interruptionReason: String? = null
)

/**
 * Captures 16 kHz mono 16-bit PCM via Android AudioRecord with pause/resume stitching,
 * AudioFocus interruption handling, and atomic WAV output.
 */
class AudioRecordEngine(private val context: Context) {
    private val tag = "AudioRecordEngine"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val btRouter = BluetoothAudioRouter(context)

    @Volatile
    var useBluetoothMic: Boolean = true

    val audioInput: StateFlow<AudioInputStatus> = btRouter.status

    fun refreshAudioDevices() {
        btRouter.refreshDevices()
    }

    private val tempDir = File(context.cacheDir, "studio_temp").apply { mkdirs() }
    private var pcmTempFile: File? = null
    private var audioRecord: AudioRecord? = null
    private var captureJob: Job? = null
    private var totalSamplesWritten = 0L

    private var focusRequest: AudioFocusRequest? = null
    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        if (change == AudioManager.AUDIOFOCUS_LOSS ||
            change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT ||
            change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK
        ) {
            if (_snapshot.value.status == RecorderStatus.RECORDING) {
                scope.launch {
                    pauseInternal("Paused due to audio interruption")
                }
            }
        }
    }

    private val _snapshot = MutableStateFlow(RecorderSnapshot())
    val snapshot: StateFlow<RecorderSnapshot> = _snapshot.asStateFlow()

    @SuppressLint("MissingPermission")
    suspend fun startNewRecording(): Result<Unit> = withContext(Dispatchers.IO) {
        stopCaptureOnly()
        cleanupTempPcm()
        totalSamplesWritten = 0L

        val newPcm = File(tempDir, "capture_${System.currentTimeMillis()}.pcm")
        pcmTempFile = newPcm
        _snapshot.value = RecorderSnapshot(
            status = RecorderStatus.RECORDING,
            inputLabel = btRouter.status.value.activeInputLabel
        )

        beginCapture(newPcm, append = false)
    }

    @SuppressLint("MissingPermission")
    suspend fun resumeRecording(): Result<Unit> = withContext(Dispatchers.IO) {
        val current = _snapshot.value
        val pcm = pcmTempFile
        if (current.status != RecorderStatus.PAUSED || pcm == null || !pcm.exists()) {
            return@withContext Result.failure(IllegalStateException("No paused recording to resume"))
        }
        _snapshot.update { it.copy(status = RecorderStatus.RECORDING, interruptionReason = null) }
        beginCapture(pcm, append = true)
    }

    suspend fun pauseRecording(reason: String? = null) = withContext(Dispatchers.IO) {
        pauseInternal(reason)
    }

    suspend fun stopAndSaveToWav(targetWavFile: File): Result<AudioQualityReport> =
        withContext(Dispatchers.IO) {
            runCatching {
                stopCaptureOnly()
                abandonAudioFocus()

                val pcm = pcmTempFile
                    ?: throw IllegalStateException("No active recording buffer found")
                if (!pcm.exists() || pcm.length() == 0L) {
                    throw IllegalStateException("Recorded audio is empty")
                }

                val validation = WavFormat.writePcmFileToWav(pcm, targetWavFile)
                if (!validation.isValid) {
                    throw IllegalStateException(validation.errorMessage ?: "Invalid WAV output")
                }

                cleanupTempPcm()
                totalSamplesWritten = 0L
                _snapshot.value = RecorderSnapshot(status = RecorderStatus.IDLE)

                AudioQualityValidator.analyzeWavFile(targetWavFile)
            }.onFailure { err ->
                Log.e(tag, "Failed to finalize WAV", err)
                cleanupTempPcm()
                totalSamplesWritten = 0L
                _snapshot.value = RecorderSnapshot(status = RecorderStatus.IDLE)
            }
        }

    suspend fun discardRecording() = withContext(Dispatchers.IO) {
        stopCaptureOnly()
        abandonAudioFocus()
        cleanupTempPcm()
        totalSamplesWritten = 0L
        _snapshot.value = RecorderSnapshot(status = RecorderStatus.IDLE)
    }

    fun release() {
        runCatching {
            captureJob?.cancel()
            audioRecord?.let { rec ->
                if (rec.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                    rec.stop()
                }
                rec.release()
            }
            audioRecord = null
            btRouter.release()
            abandonAudioFocus()
            cleanupTempPcm()
        }
        scope.cancel()
    }

    private suspend fun pauseInternal(reason: String?) {
        if (_snapshot.value.status != RecorderStatus.RECORDING) return
        stopCaptureOnly()
        abandonAudioFocus()
        _snapshot.update {
            it.copy(
                status = RecorderStatus.PAUSED,
                currentLevel = 0f,
                interruptionReason = reason
            )
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun beginCapture(pcmFile: File, append: Boolean): Result<Unit> {
        val (audioSource, preferredBtDevice) = btRouter.activatePreferredInput(useBluetoothMic)
        val minBuf = AudioRecord.getMinBufferSize(
            AudioConfig.SAMPLE_RATE_HZ,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuf == AudioRecord.ERROR || minBuf == AudioRecord.ERROR_BAD_VALUE) {
            btRouter.deactivate()
            _snapshot.value = RecorderSnapshot(status = RecorderStatus.IDLE, inputLabel = btRouter.status.value.activeInputLabel)
            return Result.failure(IllegalStateException("Device does not support 16 kHz mono PCM"))
        }

        val bufferBytes = (minBuf * 2).coerceAtLeast(4096)
        val recorder = try {
            AudioRecord(
                audioSource,
                AudioConfig.SAMPLE_RATE_HZ,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                bufferBytes
            ).also { rec ->
                if (preferredBtDevice != null) {
                    runCatching { rec.setPreferredDevice(preferredBtDevice) }
                }
            }
        } catch (se: SecurityException) {
            btRouter.deactivate()
            _snapshot.value = RecorderSnapshot(status = RecorderStatus.IDLE, inputLabel = btRouter.status.value.activeInputLabel)
            return Result.failure(se)
        } catch (t: Throwable) {
            btRouter.deactivate()
            _snapshot.value = RecorderSnapshot(status = RecorderStatus.IDLE, inputLabel = btRouter.status.value.activeInputLabel)
            return Result.failure(t)
        }

        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            recorder.release()
            btRouter.deactivate()
            _snapshot.value = RecorderSnapshot(status = RecorderStatus.IDLE, inputLabel = btRouter.status.value.activeInputLabel)
            return Result.failure(IllegalStateException("AudioRecord failed to initialize"))
        }

        _snapshot.update { it.copy(inputLabel = btRouter.status.value.activeInputLabel) }
        requestAudioFocus()
        audioRecord = recorder
        recorder.startRecording()

        captureJob = scope.launch {
            val shortBuf = ShortArray(bufferBytes / 2)
            val byteBuf = ByteArray(shortBuf.size * 2)
            try {
                BufferedOutputStream(FileOutputStream(pcmFile, append), 16 * 1024).use { out ->
                    while (isActive && _snapshot.value.status == RecorderStatus.RECORDING) {
                        val readShorts = recorder.read(shortBuf, 0, shortBuf.size)
                        if (readShorts > 0) {
                            var sumSq = 0.0
                            for (i in 0 until readShorts) {
                                val s = shortBuf[i].toInt()
                                byteBuf[i * 2] = (s and 0xFF).toByte()
                                byteBuf[i * 2 + 1] = ((s shr 8) and 0xFF).toByte()
                                sumSq += s.toDouble() * s.toDouble()
                            }
                            out.write(byteBuf, 0, readShorts * 2)
                            totalSamplesWritten += readShorts

                            val rms = sqrt(sumSq / readShorts.toDouble())
                            // Map perceptual RMS onto 0f..1f for crisp waveform animation
                            val normalized = ((rms / 12000.0).coerceIn(0.0, 1.0)).toFloat()
                            val durationMs = (totalSamplesWritten * 1000L) / AudioConfig.SAMPLE_RATE_HZ

                            _snapshot.update { prev ->
                                val updatedBars = (prev.waveformBars + normalized).takeLast(64)
                                prev.copy(
                                    durationMs = durationMs,
                                    currentLevel = normalized,
                                    waveformBars = updatedBars
                                )
                            }
                        } else if (readShorts < 0) {
                            Log.w(tag, "AudioRecord read error code: $readShorts")
                            break
                        }
                    }
                    out.flush()
                }
            } catch (t: Throwable) {
                Log.e(tag, "Capture loop error", t)
                _snapshot.update {
                    it.copy(
                        status = RecorderStatus.PAUSED,
                        currentLevel = 0f,
                        interruptionReason = "Recording paused: ${t.message ?: "I/O error"}"
                    )
                }
            }
        }
        return Result.success(Unit)
    }

    private suspend fun stopCaptureOnly() {
        val job = captureJob
        captureJob = null
        val rec = audioRecord
        audioRecord = null

        if (rec != null) {
            runCatching {
                if (rec.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                    rec.stop()
                }
            }
        }
        job?.join()
        rec?.let { runCatching { it.release() } }
        btRouter.deactivate()
        _snapshot.update { it.copy(inputLabel = btRouter.status.value.activeInputLabel) }
    }

    private fun requestAudioFocus() {
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
        val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
            .setAudioAttributes(attrs)
            .setOnAudioFocusChangeListener(focusListener)
            .build()
        focusRequest = req
        audioManager.requestAudioFocus(req)
    }

    private fun abandonAudioFocus() {
        focusRequest?.let { req ->
            runCatching { audioManager.abandonAudioFocusRequest(req) }
        }
        focusRequest = null
    }

    private fun cleanupTempPcm() {
        pcmTempFile?.let { file ->
            if (file.exists()) {
                file.delete()
            }
        }
        pcmTempFile = null
    }
}
