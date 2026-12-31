package com.voicetrainer.app.ui.screens.studio

import android.Manifest
import android.app.Application
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.voicetrainer.app.VoiceTrainerApp
import com.voicetrainer.app.audio.AudioConfig
import com.voicetrainer.app.audio.AudioInputStatus
import com.voicetrainer.app.audio.AudioPlayer
import com.voicetrainer.app.audio.AudioQualityReport
import com.voicetrainer.app.audio.AudioRecordEngine
import com.voicetrainer.app.audio.PlaybackState
import com.voicetrainer.app.audio.RecorderSnapshot
import com.voicetrainer.app.audio.RecorderStatus
import com.voicetrainer.app.audio.SampleCategory
import com.voicetrainer.app.data.RecordingEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

data class StagedTake(
    val wavFile: File,
    val qualityReport: AudioQualityReport,
    val clipName: String,
    val selectedCategory: SampleCategory? = null,
    val environmentTag: String = "Normal",
    val reRecordTarget: RecordingEntity? = null
)

data class RecordingStudioUiState(
    val hasMicPermission: Boolean = false,
    val permissionRequestedOnce: Boolean = false,
    val audioInput: AudioInputStatus = AudioInputStatus(),
    val useBluetoothMic: Boolean = true,
    val wakePhrase: String = AudioConfig.DEFAULT_WAKE_PHRASE,
    val recorder: RecorderSnapshot = RecorderSnapshot(),
    val playback: PlaybackState = PlaybackState(),
    val stagedTake: StagedTake? = null,
    val reRecordTarget: RecordingEntity? = null,
    val savedRecordings: List<RecordingEntity> = emptyList(),
    val statusMessage: String? = null,
    val errorMessage: String? = null,
    val isBusy: Boolean = false
)

class RecordingStudioViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as VoiceTrainerApp
    private val appContext = app.applicationContext
    private val store = app.recordingStore
    private val repository = app.datasetRepository
    private val preferences = app.preferences
    private val recordEngine = AudioRecordEngine(appContext)
    private val audioPlayer = AudioPlayer()

    private val _uiState = MutableStateFlow(RecordingStudioUiState())
    val uiState: StateFlow<RecordingStudioUiState> = _uiState.asStateFlow()

    init {
        refreshPermission()
        viewModelScope.launch {
            repository.syncDiskWithDatabase()
        }
        viewModelScope.launch {
            preferences.wakePhrase.collect { phrase ->
                _uiState.update { it.copy(wakePhrase = phrase) }
            }
        }
        viewModelScope.launch {
            repository.observeAllRecordings().collect { list ->
                _uiState.update { it.copy(savedRecordings = list) }
            }
        }
        viewModelScope.launch {
            recordEngine.snapshot.collect { snap ->
                _uiState.update { it.copy(recorder = snap) }
            }
        }
        viewModelScope.launch {
            recordEngine.audioInput.collect { input ->
                _uiState.update { it.copy(audioInput = input) }
            }
        }
        viewModelScope.launch {
            audioPlayer.state.collect { pb ->
                _uiState.update { it.copy(playback = pb) }
            }
        }
    }

    fun refreshPermission() {
        val granted = ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        recordEngine.refreshAudioDevices()
        _uiState.update { it.copy(hasMicPermission = granted) }
    }

    fun onBluetoothPermissionResult() {
        recordEngine.refreshAudioDevices()
    }

    fun setUseBluetoothMic(enabled: Boolean) {
        recordEngine.useBluetoothMic = enabled
        _uiState.update { it.copy(useBluetoothMic = enabled) }
    }

    fun onPermissionResult(granted: Boolean) {
        _uiState.update {
            it.copy(
                hasMicPermission = granted,
                permissionRequestedOnce = true,
                errorMessage = if (granted) null else "Microphone permission is required to record audio."
            )
        }
    }

    fun startRecording(reRecordTarget: RecordingEntity? = null) {
        refreshPermission()
        if (!_uiState.value.hasMicPermission) {
            _uiState.update { it.copy(errorMessage = "Please grant microphone permission first.") }
            return
        }
        viewModelScope.launch {
            audioPlayer.stop()
            deleteStagedTakeFile()
            _uiState.update {
                it.copy(
                    stagedTake = null,
                    reRecordTarget = reRecordTarget,
                    statusMessage = null,
                    errorMessage = null
                )
            }
            recordEngine.startNewRecording().onFailure { err ->
                _uiState.update {
                    it.copy(errorMessage = err.message ?: "Could not start recording")
                }
            }
        }
    }

    fun pauseRecording() {
        viewModelScope.launch {
            recordEngine.pauseRecording()
        }
    }

    fun resumeRecording() {
        viewModelScope.launch {
            recordEngine.resumeRecording().onFailure { err ->
                _uiState.update {
                    it.copy(errorMessage = err.message ?: "Could not resume recording")
                }
            }
        }
    }

    fun stopRecording() {
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true, errorMessage = null) }
            val stagedFile = withContext(Dispatchers.IO) { store.createStagingWavFile() }
            val result = recordEngine.stopAndSaveToWav(stagedFile)
            result.onSuccess { report ->
                val target = _uiState.value.reRecordTarget
                val suggestedName = target?.fileName?.removeSuffix(".wav")
                    ?: store.suggestClipName(null)
                val targetCat = target?.let { runCatching { SampleCategory.valueOf(it.category) }.getOrNull() }
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        stagedTake = StagedTake(
                            wavFile = stagedFile,
                            qualityReport = report,
                            clipName = suggestedName,
                            selectedCategory = targetCat,
                            environmentTag = target?.environmentTag?.ifBlank { "Normal" } ?: "Normal",
                            reRecordTarget = target
                        ),
                        statusMessage = if (target != null) {
                            "Re-recorded take ready for review."
                        } else {
                            "Recording ready. Select Positive or Negative before saving."
                        }
                    )
                }
            }.onFailure { err ->
                if (stagedFile.exists()) stagedFile.delete()
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        errorMessage = err.message ?: "Failed to save recording"
                    )
                }
            }
        }
    }

    fun discardActiveOrStaged() {
        viewModelScope.launch {
            audioPlayer.stop()
            recordEngine.discardRecording()
            deleteStagedTakeFile()
            _uiState.update {
                it.copy(
                    stagedTake = null,
                    reRecordTarget = null,
                    statusMessage = "Take discarded.",
                    errorMessage = null
                )
            }
        }
    }

    fun updateStagedClipName(name: String) {
        _uiState.update { state ->
            state.copy(stagedTake = state.stagedTake?.copy(clipName = name))
        }
    }

    fun updateStagedEnvironmentTag(tag: String) {
        _uiState.update { state ->
            state.copy(stagedTake = state.stagedTake?.copy(environmentTag = tag))
        }
    }

    fun selectStagedCategory(category: SampleCategory) {
        _uiState.update { state ->
            val current = state.stagedTake ?: return@update state
            val updatedName = if (current.reRecordTarget == null &&
                (current.clipName.startsWith("clip_") ||
                    current.clipName.startsWith("pos_") ||
                    current.clipName.startsWith("neg_"))
            ) {
                store.suggestClipName(category)
            } else {
                current.clipName
            }
            val updatedTag = if (current.environmentTag == "Normal" &&
                category == SampleCategory.NEGATIVE
            ) {
                "Conversation"
            } else if (current.environmentTag == "Conversation" &&
                category == SampleCategory.POSITIVE
            ) {
                "Normal"
            } else {
                current.environmentTag
            }
            state.copy(
                stagedTake = current.copy(
                    selectedCategory = category,
                    clipName = updatedName,
                    environmentTag = updatedTag
                )
            )
        }
    }

    fun saveStagedRecording() {
        val staged = _uiState.value.stagedTake ?: return
        val category = staged.selectedCategory
        if (category == null) {
            _uiState.update {
                it.copy(errorMessage = "Select Positive or Negative category before saving.")
            }
            return
        }

        viewModelScope.launch {
            audioPlayer.stop()
            _uiState.update { it.copy(isBusy = true, errorMessage = null) }
            val result = repository.saveStagedRecording(
                stagedWavFile = staged.wavFile,
                requestedName = staged.clipName,
                category = category,
                environmentTag = staged.environmentTag,
                reRecordTargetId = staged.reRecordTarget?.id
            )
            result.onSuccess { saved ->
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        stagedTake = null,
                        reRecordTarget = null,
                        statusMessage = "Saved ${saved.fileName} to ${category.displayName}"
                    )
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        errorMessage = err.message ?: "Could not save WAV recording"
                    )
                }
            }
        }
    }

    fun reRecordCurrentTake() {
        val target = _uiState.value.stagedTake?.reRecordTarget
        startRecording(reRecordTarget = target)
    }

    fun togglePlayback(file: File) {
        val current = _uiState.value.playback
        if (current.isPlaying && current.activeFilePath == file.absolutePath) {
            audioPlayer.stop()
        } else {
            audioPlayer.playWav(file) { msg ->
                _uiState.update { it.copy(errorMessage = msg) }
            }
        }
    }

    fun renameSavedRecording(recording: RecordingEntity, newName: String) {
        viewModelScope.launch {
            audioPlayer.stop()
            repository.renameRecording(recording.id, newName).onSuccess { updated ->
                _uiState.update {
                    it.copy(statusMessage = "Renamed to ${updated.fileName}", errorMessage = null)
                }
            }.onFailure { err ->
                _uiState.update { it.copy(errorMessage = err.message ?: "Rename failed") }
            }
        }
    }

    fun deleteSavedRecording(recording: RecordingEntity) {
        viewModelScope.launch {
            if (_uiState.value.playback.activeFilePath == recording.filePath) {
                audioPlayer.stop()
            }
            val deleted = repository.deleteRecording(recording.id)
            _uiState.update {
                if (deleted) {
                    it.copy(statusMessage = "Deleted ${recording.fileName}", errorMessage = null)
                } else {
                    it.copy(errorMessage = "Failed to delete ${recording.fileName}")
                }
            }
        }
    }

    fun onAppBackgrounded() {
        if (_uiState.value.recorder.status == RecorderStatus.RECORDING) {
            viewModelScope.launch {
                recordEngine.pauseRecording("Paused because app moved to background")
            }
        }
        if (_uiState.value.playback.isPlaying) {
            audioPlayer.stop()
        }
    }

    fun refreshDiskSync() {
        viewModelScope.launch {
            repository.syncDiskWithDatabase()
        }
    }

    private fun deleteStagedTakeFile() {
        _uiState.value.stagedTake?.wavFile?.let { file ->
            if (file.exists()) file.delete()
        }
    }

    override fun onCleared() {
        super.onCleared()
        audioPlayer.release()
        recordEngine.release()
        deleteStagedTakeFile()
    }
}
