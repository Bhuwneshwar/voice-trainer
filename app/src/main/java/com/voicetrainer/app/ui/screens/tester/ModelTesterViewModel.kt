package com.voicetrainer.app.ui.screens.tester

import android.Manifest
import android.annotation.SuppressLint
import android.app.Application
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.net.Uri
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.voicetrainer.app.VoiceTrainerApp
import com.voicetrainer.app.audio.AudioConfig
import com.voicetrainer.app.audio.AudioInputStatus
import com.voicetrainer.app.audio.BluetoothAudioRouter
import com.voicetrainer.app.data.ModelEntity
import com.voicetrainer.app.data.RecordingEntity
import com.voicetrainer.app.data.TrainingRunEntity
import com.voicetrainer.app.ml.LogMelExtractor
import com.voicetrainer.app.ml.OnnxLiveInferenceEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import kotlin.math.sqrt

data class ModelScoreDisplay(
    val score: Float = 0f,
    val peakScore: Float = 0f,
    val latencyMs: Long = 0L,
    val isMatch: Boolean = false,
    val hitCount: Int = 0,
    val detail: String = ""
)

data class WavTestResult(
    val label: String,
    val durationMs: Long,
    val wakeResult: ModelScoreDisplay?,
    val verifierResult: ModelScoreDisplay?,
    val error: String? = null
)

data class ModelTesterUiState(
    val hasMicPermission: Boolean = false,
    val audioInput: AudioInputStatus = AudioInputStatus(),
    val useBluetoothMic: Boolean = true,
    val wakeModels: List<ModelEntity> = emptyList(),
    val verifierModels: List<ModelEntity> = emptyList(),
    val selectedWakeModel: ModelEntity? = null,
    val selectedVerifierModel: ModelEntity? = null,
    val hasOwwFeatureModels: Boolean = false,
    val isDownloadingFeatures: Boolean = false,
    val wakeThreshold: Float = OnnxLiveInferenceEngine.DEFAULT_WAKE_THRESHOLD,
    val verifierThreshold: Float = OnnxLiveInferenceEngine.DEFAULT_VERIFIER_THRESHOLD,
    val isLiveTesting: Boolean = false,
    val micLevel: Float = 0f,
    val wakeScore: ModelScoreDisplay = ModelScoreDisplay(),
    val verifierScore: ModelScoreDisplay = ModelScoreDisplay(),
    val savedRecordings: List<RecordingEntity> = emptyList(),
    val isTestingWav: Boolean = false,
    val lastWavResult: WavTestResult? = null,
    val statusMessage: String? = null,
    val errorMessage: String? = null
)

class ModelTesterViewModel(application: Application) : AndroidViewModel(application) {
    private val tag = "ModelTesterVM"
    private val app = application as VoiceTrainerApp
    private val btRouter = BluetoothAudioRouter(app.applicationContext)
    private val inferenceEngine = OnnxLiveInferenceEngine()

    private val _uiState = MutableStateFlow(ModelTesterUiState())
    val uiState: StateFlow<ModelTesterUiState> = _uiState.asStateFlow()

    private var captureJob: Job? = null
    private var evalJob: Job? = null
    private var activeRecorder: AudioRecord? = null

    private val ringBuffer = ShortArray(RING_SAMPLES) // 2.0 s @ 16 kHz
    private var ringWritePos = 0
    private var ringFilled = false
    private val ringLock = Any()

    private var lastWakeHitMs = 0L

    init {
        refreshPermissions()
        _uiState.update {
            it.copy(hasOwwFeatureModels = inferenceEngine.hasOwwFeatureModels(app.filesDir))
        }
        viewModelScope.launch {
            btRouter.status.collect { input ->
                _uiState.update { it.copy(audioInput = input) }
            }
        }
        viewModelScope.launch {
            app.datasetRepository.syncDiskWithDatabase()
        }
        viewModelScope.launch {
            combine(
                app.modelRepository.observeModels(),
                app.datasetRepository.observeAllRecordings()
            ) { models, recs ->
                models to recs
            }.collect { (models, recs) ->
                val validModels = models.filter { it.isValidOnnx }
                val wakeList = validModels.filter { it.pipelineType == TrainingRunEntity.PIPELINE_WAKE_WORD }
                val verifierList = validModels.filter { it.pipelineType == TrainingRunEntity.PIPELINE_VOICE_VERIFICATION }

                _uiState.update { prev ->
                    val chosenWake = wakeList.firstOrNull { it.id == prev.selectedWakeModel?.id }
                        ?: wakeList.firstOrNull { it.isActive }
                        ?: wakeList.firstOrNull()
                    val chosenVerifier = verifierList.firstOrNull { it.id == prev.selectedVerifierModel?.id }
                        ?: verifierList.firstOrNull { it.isActive }
                        ?: verifierList.firstOrNull()
                    val nextThreshold = if (chosenVerifier != null && chosenVerifier.id != prev.selectedVerifierModel?.id) {
                        inferenceEngine.loadVerifierThreshold(app.filesDir, chosenVerifier.version)
                    } else {
                        prev.verifierThreshold
                    }
                    prev.copy(
                        wakeModels = wakeList,
                        verifierModels = verifierList,
                        selectedWakeModel = chosenWake,
                        selectedVerifierModel = chosenVerifier,
                        verifierThreshold = nextThreshold,
                        savedRecordings = recs
                    )
                }
            }
        }
    }

    fun refreshPermissions() {
        val micOk = ContextCompat.checkSelfPermission(
            app.applicationContext,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        btRouter.refreshDevices()
        _uiState.update { it.copy(hasMicPermission = micOk) }
    }

    fun onMicPermissionResult(granted: Boolean) {
        _uiState.update {
            it.copy(
                hasMicPermission = granted,
                errorMessage = if (granted) null else "Microphone permission is required for live testing."
            )
        }
    }

    fun onBluetoothPermissionResult() {
        btRouter.refreshDevices()
        if (_uiState.value.isLiveTesting && _uiState.value.useBluetoothMic) {
            stopLiveTest()
            startLiveTest()
        }
    }

    fun setUseBluetoothMic(enabled: Boolean) {
        _uiState.update { it.copy(useBluetoothMic = enabled) }
        if (_uiState.value.isLiveTesting) {
            stopLiveTest()
            startLiveTest()
        }
    }

    fun selectWakeModel(model: ModelEntity?) {
        _uiState.update {
            it.copy(
                selectedWakeModel = model,
                wakeScore = ModelScoreDisplay()
            )
        }
    }

    fun selectVerifierModel(model: ModelEntity?) {
        val threshold = model?.let {
            inferenceEngine.loadVerifierThreshold(app.filesDir, it.version)
        } ?: OnnxLiveInferenceEngine.DEFAULT_VERIFIER_THRESHOLD
        _uiState.update {
            it.copy(
                selectedVerifierModel = model,
                verifierThreshold = threshold,
                verifierScore = ModelScoreDisplay()
            )
        }
    }

    fun updateWakeThreshold(value: Float) {
        _uiState.update { it.copy(wakeThreshold = value.coerceIn(0.10f, 0.95f)) }
    }

    fun updateVerifierThreshold(value: Float) {
        _uiState.update { it.copy(verifierThreshold = value.coerceIn(0.10f, 0.95f)) }
    }

    fun downloadOwwFeatureModels() {
        if (_uiState.value.isDownloadingFeatures) return
        viewModelScope.launch {
            _uiState.update {
                it.copy(isDownloadingFeatures = true, statusMessage = "Downloading openWakeWord feature models...", errorMessage = null)
            }
            inferenceEngine.downloadOwwFeatureModels(app.filesDir) { status ->
                _uiState.update { it.copy(statusMessage = status) }
            }.onSuccess {
                _uiState.update {
                    it.copy(
                        isDownloadingFeatures = false,
                        hasOwwFeatureModels = true,
                        statusMessage = "openWakeWord feature models ready (~2.4 MB cached)."
                    )
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        isDownloadingFeatures = false,
                        errorMessage = err.message ?: "Failed to download feature models"
                    )
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    fun startLiveTest() {
        refreshPermissions()
        val state = _uiState.value
        if (!state.hasMicPermission) {
            _uiState.update { it.copy(errorMessage = "Grant Microphone permission first.") }
            return
        }
        val wantWake = state.selectedWakeModel != null && state.hasOwwFeatureModels
        val wantVerifier = state.selectedVerifierModel != null
        if (!wantWake && !wantVerifier) {
            val hint = if (state.selectedWakeModel != null && !state.hasOwwFeatureModels) {
                "Download openWakeWord feature models (~2.4 MB) first to test wake-word live."
            } else {
                "Select at least one ONNX model to test."
            }
            _uiState.update { it.copy(errorMessage = hint) }
            return
        }

        stopLiveTest()
        synchronized(ringLock) {
            ringBuffer.fill(0)
            ringWritePos = 0
            ringFilled = false
        }
        lastWakeHitMs = 0L

        val (audioSource, preferredBtDevice) = btRouter.activatePreferredInput(state.useBluetoothMic)
        val minBuf = AudioRecord.getMinBufferSize(
            AudioConfig.SAMPLE_RATE_HZ,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuf <= 0) {
            btRouter.deactivate()
            _uiState.update { it.copy(errorMessage = "Device does not support 16 kHz mono PCM.") }
            return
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
        } catch (t: Throwable) {
            btRouter.deactivate()
            _uiState.update { it.copy(errorMessage = "Could not open AudioRecord: ${t.message}") }
            return
        }

        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            recorder.release()
            btRouter.deactivate()
            _uiState.update { it.copy(errorMessage = "AudioRecord initialization failed.") }
            return
        }

        activeRecorder = recorder
        recorder.startRecording()

        _uiState.update {
            it.copy(
                isLiveTesting = true,
                micLevel = 0f,
                wakeScore = ModelScoreDisplay(),
                verifierScore = ModelScoreDisplay(),
                statusMessage = if (btRouter.status.value.isBluetoothActive) {
                    "Listening on ${btRouter.status.value.activeInputLabel}..."
                } else {
                    "Listening on Phone Mic..."
                },
                errorMessage = null
            )
        }

        captureJob = viewModelScope.launch(Dispatchers.IO) {
            val chunk = ShortArray(1024)
            try {
                while (isActive && _uiState.value.isLiveTesting) {
                    val read = recorder.read(chunk, 0, chunk.size)
                    if (read > 0) {
                        var sumSq = 0.0
                        synchronized(ringLock) {
                            for (i in 0 until read) {
                                val s = chunk[i]
                                ringBuffer[ringWritePos] = s
                                ringWritePos++
                                if (ringWritePos >= RING_SAMPLES) {
                                    ringWritePos = 0
                                    ringFilled = true
                                }
                                sumSq += s.toDouble() * s.toDouble()
                            }
                        }
                        val rms = sqrt(sumSq / read.toDouble())
                        val level = (rms / 10000.0).coerceIn(0.0, 1.0).toFloat()
                        _uiState.update { it.copy(micLevel = level) }
                    } else if (read < 0) {
                        Log.w(tag, "AudioRecord read error: $read")
                        break
                    }
                }
            } catch (t: Throwable) {
                Log.w(tag, "Live capture stopped: ${t.message}")
            }
        }

        evalJob = viewModelScope.launch(Dispatchers.Default) {
            // Brief warmup so the rolling buffer fills with real mic audio
            delay(550L)
            while (isActive && _uiState.value.isLiveTesting) {
                val snap = snapshotRingBuffer()
                val cur = _uiState.value

                val wakeModel = cur.selectedWakeModel
                if (wakeModel != null && cur.hasOwwFeatureModels) {
                    inferenceEngine.runWakeWord(app.filesDir, File(wakeModel.filePath), snap)
                        .onSuccess { res ->
                            val hit = res.probability >= cur.wakeThreshold
                            val now = System.currentTimeMillis()
                            val countAsNewHit = hit && (now - lastWakeHitMs > 1200L)
                            if (countAsNewHit) lastWakeHitMs = now
                            _uiState.update { prev ->
                                val p = prev.wakeScore
                                prev.copy(
                                    wakeScore = p.copy(
                                        score = res.probability,
                                        peakScore = maxOf(p.peakScore, res.probability),
                                        latencyMs = res.latencyMs,
                                        isMatch = hit,
                                        hitCount = if (countAsNewHit) p.hitCount + 1 else p.hitCount,
                                        detail = res.detail
                                    )
                                )
                            }
                        }
                        .onFailure { err ->
                            Log.w(tag, "Wake inference error: ${err.message}")
                            _uiState.update { it.copy(errorMessage = "Wake-word error: ${err.message}") }
                        }
                }

                val verModel = cur.selectedVerifierModel
                if (verModel != null) {
                    // Use the most recent 1.5 s (24,000 samples) for SpeakerVerifierCNN
                    val tail15 = snap.copyOfRange(RING_SAMPLES - LogMelExtractor.TARGET_SAMPLES, RING_SAMPLES)
                    inferenceEngine.runVoiceVerifier(File(verModel.filePath), tail15)
                        .onSuccess { res ->
                            val match = res.probability >= cur.verifierThreshold
                            _uiState.update { prev ->
                                val p = prev.verifierScore
                                prev.copy(
                                    verifierScore = p.copy(
                                        score = res.probability,
                                        peakScore = maxOf(p.peakScore, res.probability),
                                        latencyMs = res.latencyMs,
                                        isMatch = match,
                                        detail = res.detail
                                    )
                                )
                            }
                        }
                        .onFailure { err ->
                            Log.w(tag, "Verifier inference error: ${err.message}")
                            _uiState.update { it.copy(errorMessage = "Verifier error: ${err.message}") }
                        }
                }

                delay(380L)
            }
        }
    }

    fun stopLiveTest() {
        val cJob = captureJob
        val eJob = evalJob
        captureJob = null
        evalJob = null
        cJob?.cancel()
        eJob?.cancel()

        val rec = activeRecorder
        activeRecorder = null
        if (rec != null) {
            runCatching {
                if (rec.recordingState == AudioRecord.RECORDSTATE_RECORDING) rec.stop()
            }
            runCatching { rec.release() }
        }
        btRouter.deactivate()
        _uiState.update {
            it.copy(
                isLiveTesting = false,
                micLevel = 0f
            )
        }
    }

    fun testSavedRecording(recording: RecordingEntity) {
        testWavFile(File(recording.filePath), "${recording.fileName} (${recording.category})")
    }

    fun testExternalWavUri(uri: Uri) {
        viewModelScope.launch {
            _uiState.update { it.copy(isTestingWav = true, errorMessage = null) }
            val tempWav = File(app.cacheDir, "tester_import_${System.currentTimeMillis()}.wav")
            try {
                withContext(Dispatchers.IO) {
                    app.contentResolver.openInputStream(uri)?.use { input ->
                        FileOutputStream(tempWav).use { out -> input.copyTo(out) }
                    } ?: throw IllegalStateException("Could not open selected WAV file")
                }
                testWavFileInternal(tempWav, uri.lastPathSegment?.substringAfterLast('/') ?: "selected.wav")
            } catch (t: Throwable) {
                _uiState.update {
                    it.copy(
                        isTestingWav = false,
                        errorMessage = t.message ?: "Failed to read WAV file"
                    )
                }
            } finally {
                tempWav.delete()
            }
        }
    }

    private fun testWavFile(file: File, label: String) {
        viewModelScope.launch {
            _uiState.update { it.copy(isTestingWav = true, errorMessage = null) }
            testWavFileInternal(file, label)
        }
    }

    private suspend fun testWavFileInternal(file: File, label: String) = withContext(Dispatchers.Default) {
        try {
            val pcm = LogMelExtractor.readWavPcm16Mono(file)
            val durationMs = (pcm.size * 1000L) / AudioConfig.SAMPLE_RATE_HZ
            val cur = _uiState.value

            val wakeRes = cur.selectedWakeModel?.let { wm ->
                if (cur.hasOwwFeatureModels) {
                    inferenceEngine.runWakeWord(app.filesDir, File(wm.filePath), pcm).getOrNull()?.let { r ->
                        ModelScoreDisplay(
                            score = r.probability,
                            peakScore = r.probability,
                            latencyMs = r.latencyMs,
                            isMatch = r.probability >= cur.wakeThreshold,
                            detail = r.detail
                        )
                    }
                } else {
                    null
                }
            }

            val verifierRes = cur.selectedVerifierModel?.let { vm ->
                inferenceEngine.runVoiceVerifier(File(vm.filePath), pcm).getOrNull()?.let { r ->
                    ModelScoreDisplay(
                        score = r.probability,
                        peakScore = r.probability,
                        latencyMs = r.latencyMs,
                        isMatch = r.probability >= cur.verifierThreshold,
                        detail = r.detail
                    )
                }
            }

            if (wakeRes == null && verifierRes == null) {
                val hint = if (cur.selectedWakeModel != null && !cur.hasOwwFeatureModels) {
                    "Download openWakeWord feature models (~2.4 MB) to score wake-word WAVs."
                } else {
                    "Select at least one ONNX model to test."
                }
                _uiState.update { it.copy(isTestingWav = false, errorMessage = hint) }
                return@withContext
            }

            _uiState.update {
                it.copy(
                    isTestingWav = false,
                    lastWavResult = WavTestResult(
                        label = label,
                        durationMs = durationMs,
                        wakeResult = wakeRes,
                        verifierResult = verifierRes
                    ),
                    statusMessage = "Tested $label (${durationMs} ms)."
                )
            }
        } catch (t: Throwable) {
            _uiState.update {
                it.copy(
                    isTestingWav = false,
                    lastWavResult = WavTestResult(
                        label = label,
                        durationMs = 0L,
                        wakeResult = null,
                        verifierResult = null,
                        error = t.message ?: "WAV inference failed"
                    ),
                    errorMessage = t.message ?: "WAV inference failed"
                )
            }
        }
    }

    private fun snapshotRingBuffer(): ShortArray {
        val out = ShortArray(RING_SAMPLES)
        synchronized(ringLock) {
            if (!ringFilled) {
                // Place captured samples at the end so tail is always recent
                val dstStart = RING_SAMPLES - ringWritePos
                System.arraycopy(ringBuffer, 0, out, dstStart, ringWritePos)
            } else {
                val firstLen = RING_SAMPLES - ringWritePos
                System.arraycopy(ringBuffer, ringWritePos, out, 0, firstLen)
                System.arraycopy(ringBuffer, 0, out, firstLen, ringWritePos)
            }
        }
        return out
    }

    override fun onCleared() {
        super.onCleared()
        stopLiveTest()
        btRouter.release()
        inferenceEngine.release()
    }

    companion object {
        private const val RING_SAMPLES = 32_000 // 2.0 s @ 16 kHz
    }
}
