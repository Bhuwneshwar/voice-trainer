package com.voicetrainer.app.autocollect

import android.content.Context
import android.util.Log
import com.voicetrainer.app.data.AutoClipDao
import com.voicetrainer.app.data.AutoRawRecordingDao
import com.voicetrainer.app.data.AutoRawRecordingEntity
import com.voicetrainer.app.data.ModelDao
import com.voicetrainer.app.data.TrainingRunEntity
import com.voicetrainer.app.ml.OnnxLiveInferenceEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

data class AutoQueueState(
    val isRunning: Boolean = false,
    val isPaused: Boolean = false,
    val activeRawName: String = "",
    val stageLabel: String = "Idle",
    val progressPercent: Int = 0,
    val lastError: String? = null
)

/**
 * Persistent two-pass offline extraction queue backed by Room `auto_raw_recordings`.
 * Survives app restarts cleanly (resets interrupted in-flight rows back to RECORDED).
 */
class AutoCollectQueue(
    private val context: Context,
    private val rawDao: AutoRawRecordingDao,
    private val clipDao: AutoClipDao,
    private val modelDao: ModelDao,
    private val clipsBaseDir: File
) {
    private val tag = "AutoCollectQueue"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val stopFlag = AtomicBoolean(false)
    private var workerJob: Job? = null

    private val _state = MutableStateFlow(AutoQueueState())
    val state: StateFlow<AutoQueueState> = _state.asStateFlow()

    @Volatile
    var highVadSensitivity: Boolean = false

    @Volatile
    var wakeLeakGuardEnabled: Boolean = true

    init {
        scope.launch {
            runCatching { rawDao.resetInFlight() }
        }
    }

    fun startOrResume() {
        if (workerJob?.isActive == true) return
        stopFlag.set(false)
        _state.update { it.copy(isRunning = true, isPaused = false, lastError = null, stageLabel = "Starting offline extraction...") }

        workerJob = scope.launch {
            val silero = SileroVad(context)
            val yamnet = YamnetClassifier(context)
            val wakeEngine = OnnxLiveInferenceEngine()
            try {
                while (!stopFlag.get()) {
                    val raw = rawDao.nextPending() ?: break
                    _state.update {
                        it.copy(
                            activeRawName = raw.fileName,
                            stageLabel = "Pass 1: Silero VAD (${raw.fileName})",
                            progressPercent = 0
                        )
                    }

                    // Clean stale unimported clips if re-running from scratch
                    if (raw.status == AutoRawRecordingEntity.STATUS_RECORDED) {
                        clipDao.deleteUnimportedByRawId(raw.id)
                    }

                    val activeWakeModel = if (wakeLeakGuardEnabled && wakeEngine.hasOwwFeatureModels(context.filesDir)) {
                        runCatching {
                            modelDao.getActiveForPipeline(TrainingRunEntity.PIPELINE_WAKE_WORD)
                        }.getOrNull()
                    } else {
                        null
                    }
                    val wakeScorer: ((ShortArray) -> Float?)? = activeWakeModel?.let { wm ->
                        val wmFile = File(wm.filePath)
                        if (wmFile.exists()) {
                            { pcm: ShortArray -> wakeEngine.runWakeWord(context.filesDir, wmFile, pcm).getOrNull()?.probability }
                        } else {
                            null
                        }
                    }

                    try {
                        val vadHigh = if (highVadSensitivity) 0.25f else 0.35f
                        val vadLow = if (highVadSensitivity) 0.10f else 0.15f
                        val speechExtractor = SpeechExtractor(
                            silero = silero,
                            clipsBaseDir = clipsBaseDir,
                            clipDao = clipDao,
                            vadHigh = vadHigh,
                            vadLow = vadLow
                        )

                        rawDao.updateProgress(raw.id, AutoRawRecordingEntity.STATUS_SPEECH_PROCESSING, 0, 0, null)
                        val speechIntervals = speechExtractor.process(
                            raw = raw,
                            wakeWordScorer = wakeScorer,
                            shouldStop = { stopFlag.get() },
                            onProgress = { pct ->
                                rawDao.updateProgress(raw.id, AutoRawRecordingEntity.STATUS_SPEECH_PROCESSING, pct, 0, null)
                                _state.update { it.copy(progressPercent = pct / 2, stageLabel = "Pass 1 (Speech): $pct%") }
                            }
                        )
                        if (stopFlag.get()) {
                            rawDao.updateProgress(raw.id, AutoRawRecordingEntity.STATUS_RECORDED, 0, 0, null)
                            break
                        }

                        rawDao.updateProgress(raw.id, AutoRawRecordingEntity.STATUS_NOISE_PROCESSING, 100, 0, null)
                        val noiseExtractor = NoiseExtractor(
                            yamnet = yamnet,
                            clipsBaseDir = clipsBaseDir,
                            clipDao = clipDao
                        )
                        noiseExtractor.process(
                            raw = raw,
                            speechIntervals = speechIntervals,
                            shouldStop = { stopFlag.get() },
                            onProgress = { pct ->
                                rawDao.updateProgress(raw.id, AutoRawRecordingEntity.STATUS_NOISE_PROCESSING, 100, pct, null)
                                _state.update { it.copy(progressPercent = 50 + pct / 2, stageLabel = "Pass 2 (Noise): $pct%") }
                            }
                        )
                        if (stopFlag.get()) {
                            rawDao.updateProgress(raw.id, AutoRawRecordingEntity.STATUS_RECORDED, 0, 0, null)
                            break
                        }

                        rawDao.updateProgress(raw.id, AutoRawRecordingEntity.STATUS_DONE, 100, 100, null)
                    } catch (t: Throwable) {
                        Log.e(tag, "Extraction failed for ${raw.fileName}", t)
                        rawDao.updateProgress(
                            raw.id,
                            AutoRawRecordingEntity.STATUS_FAILED,
                            raw.speechProgress,
                            raw.noiseProgress,
                            t.message ?: t.javaClass.simpleName
                        )
                        _state.update { it.copy(lastError = "${raw.fileName}: ${t.message}") }
                    }
                }
            } finally {
                silero.close()
                yamnet.close()
                wakeEngine.release()
                val paused = stopFlag.get()
                _state.update {
                    it.copy(
                        isRunning = false,
                        isPaused = paused,
                        activeRawName = if (paused) it.activeRawName else "",
                        stageLabel = if (paused) "Paused" else "Idle",
                        progressPercent = if (paused) it.progressPercent else 100
                    )
                }
                workerJob = null
            }
        }
    }

    fun pause() {
        stopFlag.set(true)
    }

    fun retryFailed() {
        scope.launch {
            rawDao.retryFailed()
            startOrResume()
        }
    }
}
