package com.voicetrainer.app.ui.screens.autocollect

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.voicetrainer.app.VoiceTrainerApp
import com.voicetrainer.app.audio.AudioInputStatus
import com.voicetrainer.app.audio.AudioPlayer
import com.voicetrainer.app.audio.BluetoothAudioRouter
import com.voicetrainer.app.audio.PlaybackState
import com.voicetrainer.app.autocollect.AutoCollectRepository
import com.voicetrainer.app.autocollect.AutoCollectService
import com.voicetrainer.app.autocollect.AutoQueueState
import com.voicetrainer.app.autocollect.AutoRecordLiveState
import com.voicetrainer.app.data.AutoClipEntity
import com.voicetrainer.app.data.AutoRawRecordingEntity
import com.voicetrainer.app.data.TrainingRunEntity
import com.voicetrainer.app.ml.OnnxLiveInferenceEngine
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

enum class AutoClipTab(val label: String, val bucket: String) {
    SPEECH("Speech", AutoClipEntity.BUCKET_SPEECH),
    NOISE("Noise", AutoClipEntity.BUCKET_NOISE),
    REVIEW("Review", AutoClipEntity.BUCKET_REVIEW)
}

enum class ClipConfidenceFilter(
    val label: String,
    val minConfidence: Float,
    val strictGreaterThan: Boolean = false
) {
    ALL("All", 0f, false),
    GE_50("≥50%", 0.50f, false),
    GE_70("≥70%", 0.70f, false),
    GE_75("≥75%", 0.75f, false),
    GT_90(">90%", 0.90f, true)
}

data class AutoCollectorUiState(
    val liveRecord: AutoRecordLiveState = AutoRecordLiveState(),
    val queueState: AutoQueueState = AutoQueueState(),
    val rawRecordings: List<AutoRawRecordingEntity> = emptyList(),
    val rawTotalBytes: Long = 0L,
    val allClips: List<AutoClipEntity> = emptyList(),
    val visibleClips: List<AutoClipEntity> = emptyList(),
    val speechCount: Int = 0,
    val noiseCount: Int = 0,
    val reviewCount: Int = 0,
    val unimportedSpeechCount: Int = 0,
    val unimportedNoiseCount: Int = 0,
    val unimportedReviewCount: Int = 0,
    val unimportedCleanCount: Int = 0,
    val unimportedCleanMatchingCount: Int = 0,
    val selectedTab: AutoClipTab = AutoClipTab.SPEECH,
    val confidenceFilter: ClipConfidenceFilter = ClipConfidenceFilter.ALL,
    val audioInput: AudioInputStatus = AudioInputStatus(),
    val useBluetoothMic: Boolean = true,
    val highVadSensitivity: Boolean = false,
    val wakeLeakGuardEnabled: Boolean = true,
    val activeWakeModelName: String? = null,
    val hasOwwFeatureModels: Boolean = false,
    val hasMicPermission: Boolean = false,
    val hasNotificationPermission: Boolean = true,
    val isBatteryUnrestricted: Boolean = false,
    val playback: PlaybackState = PlaybackState(),
    val isImporting: Boolean = false,
    val isDeleting: Boolean = false,
    val statusMessage: String? = null,
    val errorMessage: String? = null
) {
    val activeTabUnimportedCount: Int
        get() = when (selectedTab) {
            AutoClipTab.SPEECH -> unimportedSpeechCount
            AutoClipTab.NOISE -> unimportedNoiseCount
            AutoClipTab.REVIEW -> unimportedReviewCount
        }
}

private data class LocalControls(
    val selectedTab: AutoClipTab = AutoClipTab.SPEECH,
    val confidenceFilter: ClipConfidenceFilter = ClipConfidenceFilter.ALL,
    val useBluetoothMic: Boolean = true,
    val highVadSensitivity: Boolean = false,
    val wakeLeakGuardEnabled: Boolean = true,
    val hasMicPermission: Boolean = false,
    val hasNotificationPermission: Boolean = true,
    val isBatteryUnrestricted: Boolean = false,
    val isImporting: Boolean = false,
    val isDeleting: Boolean = false,
    val statusMessage: String? = null,
    val errorMessage: String? = null
)

private data class DataSnapshot(
    val rawList: List<AutoRawRecordingEntity>,
    val clipList: List<AutoClipEntity>,
    val activeWakeModelName: String?,
    val hasOwwFeatures: Boolean
)

class AutoCollectorViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as VoiceTrainerApp
    private val repo = app.autoCollectRepository
    private val queue = app.autoCollectQueue
    private val modelDao = app.database.modelDao()
    private val audioPlayer = AudioPlayer()
    private val btRouter = BluetoothAudioRouter(application)
    private val wakeEngineHelper = OnnxLiveInferenceEngine()

    private val localControls = MutableStateFlow(
        LocalControls(
            highVadSensitivity = queue.highVadSensitivity,
            wakeLeakGuardEnabled = queue.wakeLeakGuardEnabled,
            hasMicPermission = checkMicPermission(),
            hasNotificationPermission = checkNotificationPermission(),
            isBatteryUnrestricted = checkBatteryUnrestricted()
        )
    )

    private val _uiState = MutableStateFlow(AutoCollectorUiState())
    val uiState: StateFlow<AutoCollectorUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            val dataFlow = combine(
                repo.observeRawRecordings(),
                repo.observeClips(),
                modelDao.observeAll()
            ) { rawList, clipList, models ->
                val activeWake = models.firstOrNull {
                    it.isActive && it.pipelineType == TrainingRunEntity.PIPELINE_WAKE_WORD
                }
                val hasOww = wakeEngineHelper.hasOwwFeatureModels(app.filesDir)
                DataSnapshot(
                    rawList = rawList,
                    clipList = clipList,
                    activeWakeModelName = activeWake?.fileName,
                    hasOwwFeatures = hasOww
                )
            }

            combine(
                AutoCollectService.liveState,
                queue.state,
                dataFlow,
                combine(audioPlayer.state, btRouter.status) { pb, bt -> pb to bt },
                localControls
            ) { live, qState, data, (pb, bt), ctrl ->
                val speechCount = data.clipList.count { it.bucket == AutoClipEntity.BUCKET_SPEECH }
                val noiseCount = data.clipList.count { it.bucket == AutoClipEntity.BUCKET_NOISE }
                val reviewCount = data.clipList.count { it.bucket == AutoClipEntity.BUCKET_REVIEW }

                val unimportedSpeech = data.clipList.count {
                    it.importedRecordingId == null && it.bucket == AutoClipEntity.BUCKET_SPEECH
                }
                val unimportedNoise = data.clipList.count {
                    it.importedRecordingId == null && it.bucket == AutoClipEntity.BUCKET_NOISE
                }
                val unimportedReview = data.clipList.count {
                    it.importedRecordingId == null && it.bucket == AutoClipEntity.BUCKET_REVIEW
                }
                val unimportedClean = unimportedSpeech + unimportedNoise
                val unimportedCleanMatching = AutoCollectRepository.selectCleanImportCandidates(
                    clips = data.clipList,
                    minConfidence = ctrl.confidenceFilter.minConfidence,
                    strictGreaterThan = ctrl.confidenceFilter.strictGreaterThan
                ).size

                val rawBytes = data.rawList.sumOf { raw ->
                    val f = File(raw.filePath)
                    if (f.exists()) f.length() else raw.sampleCount * 2L
                }
                val visible = data.clipList.filter { clip ->
                    if (clip.bucket != ctrl.selectedTab.bucket) return@filter false
                    if (ctrl.selectedTab == AutoClipTab.SPEECH || ctrl.selectedTab == AutoClipTab.NOISE) {
                        AutoCollectRepository.matchesConfidence(
                            confidence = clip.confidence,
                            minConfidence = ctrl.confidenceFilter.minConfidence,
                            strictGreaterThan = ctrl.confidenceFilter.strictGreaterThan
                        )
                    } else {
                        true
                    }
                }
                AutoCollectorUiState(
                    liveRecord = live,
                    queueState = qState,
                    rawRecordings = data.rawList,
                    rawTotalBytes = rawBytes,
                    allClips = data.clipList,
                    visibleClips = visible,
                    speechCount = speechCount,
                    noiseCount = noiseCount,
                    reviewCount = reviewCount,
                    unimportedSpeechCount = unimportedSpeech,
                    unimportedNoiseCount = unimportedNoise,
                    unimportedReviewCount = unimportedReview,
                    unimportedCleanCount = unimportedClean,
                    unimportedCleanMatchingCount = unimportedCleanMatching,
                    selectedTab = ctrl.selectedTab,
                    confidenceFilter = ctrl.confidenceFilter,
                    audioInput = bt,
                    useBluetoothMic = ctrl.useBluetoothMic,
                    highVadSensitivity = ctrl.highVadSensitivity,
                    wakeLeakGuardEnabled = ctrl.wakeLeakGuardEnabled,
                    activeWakeModelName = data.activeWakeModelName,
                    hasOwwFeatureModels = data.hasOwwFeatures,
                    hasMicPermission = ctrl.hasMicPermission,
                    hasNotificationPermission = ctrl.hasNotificationPermission,
                    isBatteryUnrestricted = ctrl.isBatteryUnrestricted,
                    playback = pb,
                    isImporting = ctrl.isImporting,
                    isDeleting = ctrl.isDeleting,
                    statusMessage = ctrl.statusMessage,
                    errorMessage = ctrl.errorMessage ?: live.errorMessage ?: qState.lastError
                )
            }.collect { combined ->
                _uiState.value = combined
            }
        }
    }

    fun refreshPermissions() {
        btRouter.refreshDevices()
        localControls.update {
            it.copy(
                hasMicPermission = checkMicPermission(),
                hasNotificationPermission = checkNotificationPermission(),
                isBatteryUnrestricted = checkBatteryUnrestricted()
            )
        }
    }

    fun onMicPermissionResult(granted: Boolean) {
        localControls.update {
            it.copy(
                hasMicPermission = granted,
                errorMessage = if (granted) null else "Microphone permission is required for ambient recording."
            )
        }
    }

    fun onBluetoothPermissionResult() {
        btRouter.refreshDevices()
    }

    fun onNotificationPermissionResult(granted: Boolean) {
        localControls.update { it.copy(hasNotificationPermission = granted) }
    }

    fun setUseBluetoothMic(enabled: Boolean) {
        localControls.update { it.copy(useBluetoothMic = enabled) }
    }

    fun setHighVadSensitivity(enabled: Boolean) {
        queue.highVadSensitivity = enabled
        localControls.update {
            it.copy(
                highVadSensitivity = enabled,
                statusMessage = if (enabled) {
                    "High VAD sensitivity (0.25/0.10) applies to next processed raw WAV."
                } else {
                    "Normal VAD sensitivity (0.35/0.15) applies to next processed raw WAV."
                }
            )
        }
    }

    fun setWakeLeakGuard(enabled: Boolean) {
        queue.wakeLeakGuardEnabled = enabled
        localControls.update {
            it.copy(
                wakeLeakGuardEnabled = enabled,
                statusMessage = if (enabled) {
                    "Wake-word leakage guard enabled (routes matches >= 35% to Review)."
                } else {
                    "Wake-word leakage guard disabled."
                }
            )
        }
    }

    fun selectTab(tab: AutoClipTab) {
        localControls.update { it.copy(selectedTab = tab) }
    }

    fun setConfidenceFilter(filter: ClipConfidenceFilter) {
        localControls.update { it.copy(confidenceFilter = filter) }
    }

    fun startRecording() {
        if (!checkMicPermission()) {
            localControls.update {
                it.copy(
                    hasMicPermission = false,
                    errorMessage = "Grant microphone permission first."
                )
            }
            return
        }
        val intent = Intent(app, AutoCollectService::class.java).apply {
            action = AutoCollectService.ACTION_START
            putExtra(AutoCollectService.EXTRA_USE_BT, localControls.value.useBluetoothMic)
        }
        runCatching {
            ContextCompat.startForegroundService(app, intent)
            localControls.update {
                it.copy(errorMessage = null, statusMessage = "Background ambient recording started.")
            }
        }.onFailure { err ->
            localControls.update {
                it.copy(errorMessage = err.message ?: "Failed to start AutoCollectService.")
            }
        }
    }

    fun stopRecording() {
        val intent = Intent(app, AutoCollectService::class.java).apply {
            action = AutoCollectService.ACTION_STOP
        }
        runCatching {
            app.startService(intent)
            localControls.update {
                it.copy(statusMessage = "Stopping recording & finalizing raw WAV...")
            }
        }.onFailure { err ->
            localControls.update { it.copy(errorMessage = err.message ?: "Failed to stop service.") }
        }
    }

    fun startProcessing() {
        localControls.update { it.copy(errorMessage = null, statusMessage = "Starting two-pass extraction queue...") }
        queue.startOrResume()
    }

    fun pauseProcessing() {
        queue.pause()
        localControls.update { it.copy(statusMessage = "Pausing extraction after current step...") }
    }

    fun retryFailed() {
        localControls.update { it.copy(errorMessage = null, statusMessage = "Retrying failed raw recordings...") }
        queue.retryFailed()
    }

    fun togglePlay(clip: AutoClipEntity) {
        val current = audioPlayer.state.value
        if (current.isPlaying && current.activeFilePath == clip.filePath) {
            audioPlayer.stop()
        } else {
            audioPlayer.playWav(File(clip.filePath)) { msg ->
                localControls.update { it.copy(errorMessage = msg) }
            }
        }
    }

    fun stopPlayback() {
        audioPlayer.stop()
    }

    fun moveClipBucket(clipId: String, newBucket: String) {
        viewModelScope.launch {
            runCatching {
                repo.moveClipBucket(clipId, newBucket)
            }.onSuccess {
                val label = newBucket.lowercase().replaceFirstChar { it.uppercase() }
                localControls.update { it.copy(statusMessage = "Moved clip to $label.", errorMessage = null) }
            }.onFailure { err ->
                localControls.update { it.copy(errorMessage = err.message) }
            }
        }
    }

    fun deleteClip(clip: AutoClipEntity) {
        if (audioPlayer.state.value.activeFilePath == clip.filePath) {
            audioPlayer.stop()
        }
        viewModelScope.launch {
            runCatching { repo.deleteClip(clip.id) }
                .onSuccess {
                    localControls.update { it.copy(statusMessage = "Deleted staged clip ${clip.fileName}.") }
                }
                .onFailure { err ->
                    localControls.update { it.copy(errorMessage = err.message) }
                }
        }
    }

    fun importClipToNegative(clip: AutoClipEntity) {
        if (localControls.value.isImporting || localControls.value.isDeleting) return
        viewModelScope.launch {
            localControls.update { it.copy(isImporting = true, errorMessage = null) }
            val result = repo.importClipToNegative(clip)
            result.onSuccess {
                localControls.update {
                    it.copy(
                        isImporting = false,
                        statusMessage = "Imported ${clip.fileName} to Negative dataset."
                    )
                }
            }.onFailure { err ->
                localControls.update {
                    it.copy(
                        isImporting = false,
                        errorMessage = "Import failed: ${err.message}"
                    )
                }
            }
        }
    }

    fun importFilteredCleanToNegative() {
        if (localControls.value.isImporting || localControls.value.isDeleting) return
        val filter = localControls.value.confidenceFilter
        viewModelScope.launch {
            localControls.update { it.copy(isImporting = true, errorMessage = null) }
            val count = runCatching {
                repo.importAllCleanToNegative(
                    buckets = listOf(AutoClipEntity.BUCKET_SPEECH, AutoClipEntity.BUCKET_NOISE),
                    minConfidence = filter.minConfidence,
                    strictGreaterThan = filter.strictGreaterThan
                )
            }.getOrElse { err ->
                localControls.update {
                    it.copy(isImporting = false, errorMessage = "Bulk import failed: ${err.message}")
                }
                return@launch
            }
            val filterLabel = if (filter == ClipConfidenceFilter.ALL) "clean" else filter.label
            localControls.update {
                it.copy(
                    isImporting = false,
                    statusMessage = if (count > 0) {
                        "Imported $count $filterLabel clip(s) into Negative dataset."
                    } else {
                        "No unimported Speech or Noise clips match $filterLabel."
                    }
                )
            }
        }
    }

    fun deleteRemainingCleanUnimported() {
        deleteUnimportedBuckets(
            buckets = listOf(AutoClipEntity.BUCKET_SPEECH, AutoClipEntity.BUCKET_NOISE),
            label = "remaining Speech & Noise"
        )
    }

    fun deleteAllUnimportedInTab(tab: AutoClipTab) {
        deleteUnimportedBuckets(
            buckets = listOf(tab.bucket),
            label = tab.label
        )
    }

    private fun deleteUnimportedBuckets(buckets: List<String>, label: String) {
        if (localControls.value.isImporting || localControls.value.isDeleting) return
        val playingPath = audioPlayer.state.value.activeFilePath
        if (playingPath != null) {
            val playingWillBeDeleted = _uiState.value.allClips.any {
                it.filePath == playingPath && it.importedRecordingId == null && it.bucket in buckets
            }
            if (playingWillBeDeleted) {
                audioPlayer.stop()
            }
        }
        viewModelScope.launch {
            localControls.update { it.copy(isDeleting = true, errorMessage = null) }
            val deleted = runCatching {
                repo.deleteUnimportedClips(buckets)
            }.getOrElse { err ->
                localControls.update {
                    it.copy(isDeleting = false, errorMessage = "Delete failed: ${err.message}")
                }
                return@launch
            }
            localControls.update {
                it.copy(
                    isDeleting = false,
                    statusMessage = if (deleted > 0) {
                        "Deleted $deleted unimported $label clip(s). Already-imported clips in Negative dataset were kept."
                    } else {
                        "No unimported $label clips to delete."
                    }
                )
            }
        }
    }

    fun deleteRawRecording(raw: AutoRawRecordingEntity) {
        viewModelScope.launch {
            runCatching { repo.deleteRawRecording(raw.id) }
                .onSuccess {
                    localControls.update {
                        it.copy(statusMessage = "Deleted raw WAV ${raw.fileName}. Extracted clips were kept.")
                    }
                }
                .onFailure { err ->
                    localControls.update { it.copy(errorMessage = err.message) }
                }
        }
    }

    fun clearMessages() {
        localControls.update { it.copy(statusMessage = null, errorMessage = null) }
    }

    private fun checkMicPermission(): Boolean =
        ContextCompat.checkSelfPermission(
            app,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED

    private fun checkNotificationPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                app,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    private fun checkBatteryUnrestricted(): Boolean {
        val pm = app.getSystemService(Context.POWER_SERVICE) as PowerManager
        return pm.isIgnoringBatteryOptimizations(app.packageName)
    }

    override fun onCleared() {
        audioPlayer.release()
        btRouter.release()
        wakeEngineHelper.release()
        super.onCleared()
    }
}
