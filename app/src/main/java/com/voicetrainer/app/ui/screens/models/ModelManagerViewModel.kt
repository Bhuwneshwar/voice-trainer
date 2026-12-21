package com.voicetrainer.app.ui.screens.models

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.voicetrainer.app.VoiceTrainerApp
import com.voicetrainer.app.data.ModelEntity
import com.voicetrainer.app.data.TrainingRunEntity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class ModelPipelineFilter(val label: String) {
    ALL("All"),
    WAKE_WORD("Wake-Word"),
    VOICE_VERIFICATION("Voice Verification")
}

data class ModelManagerUiState(
    val filter: ModelPipelineFilter = ModelPipelineFilter.ALL,
    val models: List<ModelEntity> = emptyList(),
    val filteredModels: List<ModelEntity> = emptyList(),
    val safFolderUri: String? = null,
    val isBusy: Boolean = false,
    val downloadProgress: Int? = null,
    val statusMessage: String? = null,
    val errorMessage: String? = null
)

class ModelManagerViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as VoiceTrainerApp
    private val modelRepository = app.modelRepository
    private val preferences = app.preferences

    private val selectedFilter = MutableStateFlow(ModelPipelineFilter.ALL)

    private val _uiState = MutableStateFlow(ModelManagerUiState())
    val uiState: StateFlow<ModelManagerUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            combine(
                modelRepository.observeModels(),
                selectedFilter,
                preferences.driveFolderUri
            ) { list, filter, safUri ->
                val filtered = when (filter) {
                    ModelPipelineFilter.ALL -> list
                    ModelPipelineFilter.WAKE_WORD -> list.filter {
                        it.pipelineType == TrainingRunEntity.PIPELINE_WAKE_WORD
                    }
                    ModelPipelineFilter.VOICE_VERIFICATION -> list.filter {
                        it.pipelineType == TrainingRunEntity.PIPELINE_VOICE_VERIFICATION
                    }
                }
                _uiState.value.copy(
                    filter = filter,
                    models = list,
                    filteredModels = filtered,
                    safFolderUri = safUri
                )
            }.collect { updated ->
                _uiState.value = updated
            }
        }
    }

    fun setFilter(filter: ModelPipelineFilter) {
        selectedFilter.value = filter
    }

    fun importOnnxFromUri(uri: Uri, pipelineType: String, version: String) {
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true, statusMessage = null, errorMessage = null) }
            modelRepository.importFromUri(
                uri = uri,
                pipelineType = pipelineType,
                version = version
            ).onSuccess { model ->
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        statusMessage = "Imported & verified ${model.fileName} (${model.version})."
                    )
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        errorMessage = err.message ?: "Failed to import ONNX model"
                    )
                }
            }
        }
    }

    fun downloadOnnxFromUrl(url: String, pipelineType: String, version: String) {
        viewModelScope.launch {
            _uiState.update {
                it.copy(isBusy = true, downloadProgress = 0, statusMessage = null, errorMessage = null)
            }
            modelRepository.downloadFromUrl(
                url = url,
                pipelineType = pipelineType,
                version = version,
                onProgress = { pct ->
                    _uiState.update { it.copy(downloadProgress = pct) }
                }
            ).onSuccess { model ->
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        downloadProgress = null,
                        statusMessage = "Downloaded & verified ${model.fileName} (${model.version})."
                    )
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        downloadProgress = null,
                        errorMessage = err.message ?: "Model download failed"
                    )
                }
            }
        }
    }

    fun scanSafFolderForModels() {
        val rawUri = _uiState.value.safFolderUri ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true, statusMessage = null, errorMessage = null) }
            modelRepository.importFromSafFolder(Uri.parse(rawUri)).onSuccess { count ->
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        statusMessage = if (count > 0) {
                            "Imported $count ONNX model(s) from SAF folder."
                        } else {
                            "No valid .onnx models found in SAF models/ folders."
                        }
                    )
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        errorMessage = err.message ?: "Failed to scan SAF folder"
                    )
                }
            }
        }
    }

    fun toggleActivate(model: ModelEntity) {
        viewModelScope.launch {
            modelRepository.toggleActivate(model.id).onSuccess { updated ->
                _uiState.update {
                    it.copy(
                        statusMessage = if (updated.isActive) {
                            "Activated ${updated.fileName} (${updated.version})."
                        } else {
                            "Deactivated ${updated.fileName}."
                        },
                        errorMessage = null
                    )
                }
            }.onFailure { err ->
                _uiState.update { it.copy(errorMessage = err.message ?: "Activation failed") }
            }
        }
    }

    fun testInference(model: ModelEntity) {
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true, errorMessage = null) }
            modelRepository.testInference(model.id).onSuccess { res ->
                _uiState.update {
                    if (res.success) {
                        it.copy(
                            isBusy = false,
                            statusMessage = "${model.fileName} inference OK (${res.latencyMs} ms): ${res.outputSummary}"
                        )
                    } else {
                        it.copy(
                            isBusy = false,
                            errorMessage = "${model.fileName} check failed: ${res.outputSummary}"
                        )
                    }
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        errorMessage = err.message ?: "Inference check failed"
                    )
                }
            }
        }
    }

    fun exportToDownloads(model: ModelEntity) {
        viewModelScope.launch {
            modelRepository.exportModelBundleToDownloads(model.id).onSuccess { path ->
                _uiState.update {
                    it.copy(statusMessage = "Exported for assistant app: $path", errorMessage = null)
                }
            }.onFailure { err ->
                _uiState.update { it.copy(errorMessage = err.message ?: "Export failed") }
            }
        }
    }

    fun exportToUri(model: ModelEntity, targetUri: Uri) {
        viewModelScope.launch {
            modelRepository.exportModelToUri(model.id, targetUri).onSuccess { name ->
                _uiState.update {
                    it.copy(statusMessage = "Exported $name to selected location.", errorMessage = null)
                }
            }.onFailure { err ->
                _uiState.update { it.copy(errorMessage = err.message ?: "Export failed") }
            }
        }
    }

    fun deleteModel(model: ModelEntity) {
        viewModelScope.launch {
            val ok = modelRepository.deleteModel(model.id)
            _uiState.update {
                if (ok) {
                    it.copy(statusMessage = "Deleted ${model.fileName} (${model.version}).", errorMessage = null)
                } else {
                    it.copy(errorMessage = "Could not delete ${model.fileName}")
                }
            }
        }
    }
}
