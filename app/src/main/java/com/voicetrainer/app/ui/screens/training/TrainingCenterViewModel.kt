package com.voicetrainer.app.ui.screens.training

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.voicetrainer.app.VoiceTrainerApp
import com.voicetrainer.app.audio.AudioConfig
import com.voicetrainer.app.data.AppPreferences
import com.voicetrainer.app.data.TrainingRunEntity
import com.voicetrainer.app.dataset.DatasetStatistics
import com.voicetrainer.app.dataset.DatasetStatsCalculator
import com.voicetrainer.app.training.TrainingRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class TrainingCenterUiState(
    val wakePhrase: String = AudioConfig.DEFAULT_WAKE_PHRASE,
    val stats: DatasetStatistics = DatasetStatistics(),
    val lastDriveSyncSummary: String? = null,
    val wakeWordColabUrl: String = AppPreferences.DEFAULT_COLAB_URL,
    val voiceVerifyColabUrl: String = AppPreferences.DEFAULT_COLAB_URL,
    val trainingRuns: List<TrainingRunEntity> = emptyList(),
    val statusMessage: String? = null,
    val errorMessage: String? = null
)

class TrainingCenterViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as VoiceTrainerApp
    private val preferences = app.preferences
    private val datasetRepository = app.datasetRepository
    private val trainingRepository = app.trainingRepository

    private val _uiState = MutableStateFlow(TrainingCenterUiState())
    val uiState: StateFlow<TrainingCenterUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch { datasetRepository.syncDiskWithDatabase() }

        viewModelScope.launch {
            combine(
                preferences.wakePhrase,
                preferences.lastDriveSyncSummary,
                preferences.colabWakeWordUrl,
                preferences.colabVoiceVerifyUrl,
                datasetRepository.observeAllRecordings(),
                trainingRepository.observeTrainingRuns()
            ) { values ->
                val phrase = values[0] as String
                val syncSummary = values[1] as String?
                val wwUrl = values[2] as String
                val vvUrl = values[3] as String
                @Suppress("UNCHECKED_CAST")
                val recordings = values[4] as List<com.voicetrainer.app.data.RecordingEntity>
                @Suppress("UNCHECKED_CAST")
                val runs = values[5] as List<TrainingRunEntity>

                _uiState.value.copy(
                    wakePhrase = phrase,
                    stats = DatasetStatsCalculator.compute(recordings),
                    lastDriveSyncSummary = syncSummary,
                    wakeWordColabUrl = wwUrl,
                    voiceVerifyColabUrl = vvUrl,
                    trainingRuns = runs
                )
            }.collect { updated ->
                _uiState.value = updated
            }
        }
    }

    fun saveWakeWordColabUrl(url: String) {
        preferences.setColabWakeWordUrl(url)
        _uiState.update { it.copy(statusMessage = "Saved Wake-Word Colab URL.", errorMessage = null) }
    }

    fun saveVoiceVerifyColabUrl(url: String) {
        preferences.setColabVoiceVerifyUrl(url)
        _uiState.update { it.copy(statusMessage = "Saved Voice Verification Colab URL.", errorMessage = null) }
    }

    fun exportNotebookToDownloads(assetFileName: String) {
        viewModelScope.launch {
            trainingRepository.exportNotebookToDownloads(assetFileName).onSuccess { path ->
                _uiState.update {
                    it.copy(
                        statusMessage = "Exported $assetFileName to $path",
                        errorMessage = null
                    )
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(errorMessage = err.message ?: "Failed to export notebook")
                }
            }
        }
    }

    fun importTrainingReport(uri: Uri) {
        viewModelScope.launch {
            trainingRepository.importTrainingReportFromUri(uri).onSuccess { run ->
                _uiState.update {
                    it.copy(
                        statusMessage = "Imported ${run.modelName} (${run.modelVersion}) report.",
                        errorMessage = null
                    )
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(errorMessage = err.message ?: "Invalid training report JSON")
                }
            }
        }
    }
}
