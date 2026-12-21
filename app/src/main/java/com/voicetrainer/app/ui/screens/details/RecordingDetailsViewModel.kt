package com.voicetrainer.app.ui.screens.details

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.voicetrainer.app.VoiceTrainerApp
import com.voicetrainer.app.audio.AudioPlayer
import com.voicetrainer.app.audio.PlaybackState
import com.voicetrainer.app.audio.SampleCategory
import com.voicetrainer.app.data.RecordingEntity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

data class RecordingDetailsUiState(
    val recording: RecordingEntity? = null,
    val environmentInput: String = "",
    val notesInput: String = "",
    val wakePhraseInput: String = "",
    val playback: PlaybackState = PlaybackState(),
    val statusMessage: String? = null,
    val errorMessage: String? = null,
    val deletedSuccessfully: Boolean = false
)

class RecordingDetailsViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as VoiceTrainerApp
    private val repository = app.datasetRepository
    private val audioPlayer = AudioPlayer()

    private val _uiState = MutableStateFlow(RecordingDetailsUiState())
    val uiState: StateFlow<RecordingDetailsUiState> = _uiState.asStateFlow()

    private var loadedId: String? = null

    init {
        viewModelScope.launch {
            audioPlayer.state.collect { pb ->
                _uiState.update { it.copy(playback = pb) }
            }
        }
    }

    fun bind(recordingId: String) {
        if (loadedId == recordingId) return
        loadedId = recordingId
        viewModelScope.launch {
            repository.observeRecording(recordingId).collect { rec ->
                _uiState.update { prev ->
                    val shouldSeedInputs = prev.recording == null && rec != null
                    prev.copy(
                        recording = rec,
                        environmentInput = if (shouldSeedInputs) rec!!.environmentTag else prev.environmentInput,
                        notesInput = if (shouldSeedInputs) rec!!.notes else prev.notesInput,
                        wakePhraseInput = if (shouldSeedInputs) rec!!.wakePhrase else prev.wakePhraseInput
                    )
                }
            }
        }
    }

    fun updateEnvironmentInput(value: String) {
        _uiState.update { it.copy(environmentInput = value) }
    }

    fun updateNotesInput(value: String) {
        _uiState.update { it.copy(notesInput = value) }
    }

    fun updateWakePhraseInput(value: String) {
        _uiState.update { it.copy(wakePhraseInput = value) }
    }

    fun togglePlayback() {
        val rec = _uiState.value.recording ?: return
        val current = _uiState.value.playback
        if (current.isPlaying && current.activeFilePath == rec.filePath) {
            audioPlayer.stop()
        } else {
            audioPlayer.playWav(File(rec.filePath)) { msg ->
                _uiState.update { it.copy(errorMessage = msg) }
            }
        }
    }

    fun stopPlayback() {
        audioPlayer.stop()
    }

    fun switchCategory(newCategory: SampleCategory) {
        val rec = _uiState.value.recording ?: return
        viewModelScope.launch {
            audioPlayer.stop()
            repository.switchCategory(rec.id, newCategory).onSuccess { updated ->
                _uiState.update {
                    it.copy(
                        wakePhraseInput = updated.wakePhrase,
                        statusMessage = "Moved to ${newCategory.displayName}",
                        errorMessage = null
                    )
                }
            }.onFailure { err ->
                _uiState.update { it.copy(errorMessage = err.message ?: "Failed to switch category") }
            }
        }
    }

    fun saveMetadata() {
        val rec = _uiState.value.recording ?: return
        viewModelScope.launch {
            repository.updateMetadata(
                id = rec.id,
                environmentTag = _uiState.value.environmentInput,
                notes = _uiState.value.notesInput,
                wakePhrase = _uiState.value.wakePhraseInput
            ).onSuccess {
                _uiState.update {
                    it.copy(statusMessage = "Metadata saved.", errorMessage = null)
                }
            }.onFailure { err ->
                _uiState.update { it.copy(errorMessage = err.message ?: "Failed to save metadata") }
            }
        }
    }

    fun renameRecording(newName: String) {
        val rec = _uiState.value.recording ?: return
        viewModelScope.launch {
            audioPlayer.stop()
            repository.renameRecording(rec.id, newName).onSuccess { updated ->
                _uiState.update {
                    it.copy(statusMessage = "Renamed to ${updated.fileName}", errorMessage = null)
                }
            }.onFailure { err ->
                _uiState.update { it.copy(errorMessage = err.message ?: "Rename failed") }
            }
        }
    }

    fun deleteRecording() {
        val rec = _uiState.value.recording ?: return
        viewModelScope.launch {
            audioPlayer.stop()
            val deleted = repository.deleteRecording(rec.id)
            _uiState.update {
                if (deleted) {
                    it.copy(deletedSuccessfully = true)
                } else {
                    it.copy(errorMessage = "Could not delete recording")
                }
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        audioPlayer.release()
    }
}
