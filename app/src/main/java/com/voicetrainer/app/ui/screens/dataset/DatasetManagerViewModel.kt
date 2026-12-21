package com.voicetrainer.app.ui.screens.dataset

import android.app.Application
import android.content.ContentValues
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.voicetrainer.app.VoiceTrainerApp
import com.voicetrainer.app.audio.AudioConfig
import com.voicetrainer.app.audio.AudioPlayer
import com.voicetrainer.app.audio.PlaybackState
import com.voicetrainer.app.audio.QualityStatus
import com.voicetrainer.app.audio.SampleCategory
import com.voicetrainer.app.data.RecordingEntity
import com.voicetrainer.app.dataset.DatasetStatistics
import com.voicetrainer.app.dataset.DatasetStatsCalculator
import com.voicetrainer.app.storage.ZipDatasetExporter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class CategoryFilter(val label: String) {
    ALL("All"),
    POSITIVE("Positive"),
    NEGATIVE("Negative")
}

enum class QualityFilter(val label: String) {
    ALL("All Quality"),
    GOOD_ONLY("Good Only"),
    ISSUES_ONLY("Check / Poor")
}

data class DatasetManagerUiState(
    val wakePhrase: String = AudioConfig.DEFAULT_WAKE_PHRASE,
    val selectedCategory: CategoryFilter = CategoryFilter.ALL,
    val selectedQuality: QualityFilter = QualityFilter.ALL,
    val searchQuery: String = "",
    val allRecordings: List<RecordingEntity> = emptyList(),
    val filteredRecordings: List<RecordingEntity> = emptyList(),
    val stats: DatasetStatistics = DatasetStatistics(),
    val playback: PlaybackState = PlaybackState(),
    val isExporting: Boolean = false,
    val statusMessage: String? = null,
    val errorMessage: String? = null
)

class DatasetManagerViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as VoiceTrainerApp
    private val repository = app.datasetRepository
    private val preferences = app.preferences
    private val audioPlayer = AudioPlayer()

    private val filterCategory = MutableStateFlow(CategoryFilter.ALL)
    private val filterQuality = MutableStateFlow(QualityFilter.ALL)
    private val searchQuery = MutableStateFlow("")

    private val _uiState = MutableStateFlow(DatasetManagerUiState())
    val uiState: StateFlow<DatasetManagerUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch { repository.syncDiskWithDatabase() }

        viewModelScope.launch {
            combine(
                repository.observeAllRecordings(),
                preferences.wakePhrase,
                filterCategory,
                filterQuality,
                searchQuery
            ) { list, phrase, catFilter, qualFilter, query ->
                val stats = DatasetStatsCalculator.compute(list)
                val q = query.trim().lowercase(Locale.US)
                val filtered = list.filter { rec ->
                    val matchesCat = when (catFilter) {
                        CategoryFilter.ALL -> true
                        CategoryFilter.POSITIVE -> rec.category == SampleCategory.POSITIVE.name
                        CategoryFilter.NEGATIVE -> rec.category == SampleCategory.NEGATIVE.name
                    }
                    val matchesQuality = when (qualFilter) {
                        QualityFilter.ALL -> true
                        QualityFilter.GOOD_ONLY -> rec.qualityStatus == QualityStatus.GOOD.name
                        QualityFilter.ISSUES_ONLY -> rec.qualityStatus != QualityStatus.GOOD.name
                    }
                    val matchesQuery = q.isEmpty() ||
                        rec.fileName.lowercase(Locale.US).contains(q) ||
                        rec.environmentTag.lowercase(Locale.US).contains(q) ||
                        rec.notes.lowercase(Locale.US).contains(q) ||
                        rec.wakePhrase.lowercase(Locale.US).contains(q)
                    matchesCat && matchesQuality && matchesQuery
                }
                _uiState.value.copy(
                    wakePhrase = phrase,
                    selectedCategory = catFilter,
                    selectedQuality = qualFilter,
                    searchQuery = query,
                    allRecordings = list,
                    filteredRecordings = filtered,
                    stats = stats
                )
            }.collect { updated ->
                _uiState.value = updated
            }
        }

        viewModelScope.launch {
            audioPlayer.state.collect { pb ->
                _uiState.update { it.copy(playback = pb) }
            }
        }
    }

    fun setCategoryFilter(filter: CategoryFilter) {
        filterCategory.value = filter
    }

    fun setQualityFilter(filter: QualityFilter) {
        filterQuality.value = filter
    }

    fun setSearchQuery(query: String) {
        searchQuery.value = query
    }

    fun refreshSync() {
        viewModelScope.launch { repository.syncDiskWithDatabase() }
    }

    fun togglePlayback(recording: RecordingEntity) {
        val current = _uiState.value.playback
        if (current.isPlaying && current.activeFilePath == recording.filePath) {
            audioPlayer.stop()
        } else {
            audioPlayer.playWav(File(recording.filePath)) { msg ->
                _uiState.update { it.copy(errorMessage = msg) }
            }
        }
    }

    fun stopPlayback() {
        audioPlayer.stop()
    }

    fun deleteRecording(recording: RecordingEntity) {
        viewModelScope.launch {
            if (_uiState.value.playback.activeFilePath == recording.filePath) {
                audioPlayer.stop()
            }
            val ok = repository.deleteRecording(recording.id)
            _uiState.update {
                if (ok) {
                    it.copy(statusMessage = "Deleted ${recording.fileName}", errorMessage = null)
                } else {
                    it.copy(errorMessage = "Could not delete ${recording.fileName}")
                }
            }
        }
    }

    fun exportDatasetZipToUri(uri: Uri) {
        val list = _uiState.value.allRecordings
        if (list.isEmpty()) {
            _uiState.update { it.copy(errorMessage = "No recordings to export.") }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isExporting = true, statusMessage = null, errorMessage = null) }
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    app.contentResolver.openOutputStream(uri)?.use { stream ->
                        ZipDatasetExporter.exportToStream(
                            recordings = list,
                            wakePhrase = _uiState.value.wakePhrase,
                            outputStream = stream
                        )
                    } ?: throw IllegalStateException("Cannot open selected destination")
                }
            }
            result.onSuccess { summary ->
                _uiState.update {
                    it.copy(
                        isExporting = false,
                        statusMessage = "Exported ZIP: ${summary.exportedCount} clips " +
                            "(${summary.positiveCount} positive, ${summary.negativeCount} negative)."
                    )
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        isExporting = false,
                        errorMessage = err.message ?: "ZIP export failed"
                    )
                }
            }
        }
    }

    fun exportDatasetZipToDownloads() {
        val list = _uiState.value.allRecordings
        if (list.isEmpty()) {
            _uiState.update { it.copy(errorMessage = "No recordings to export.") }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isExporting = true, statusMessage = null, errorMessage = null) }
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
                    val fileName = "VoiceTrainer_dataset_$stamp.zip"
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        val values = ContentValues().apply {
                            put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                            put(MediaStore.MediaColumns.MIME_TYPE, "application/zip")
                            put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                        }
                        val resolver = app.contentResolver
                        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                            ?: throw IllegalStateException("Could not create ZIP in Downloads")
                        val summary = resolver.openOutputStream(uri)?.use { stream ->
                            ZipDatasetExporter.exportToStream(
                                recordings = list,
                                wakePhrase = _uiState.value.wakePhrase,
                                outputStream = stream
                            )
                        } ?: throw IllegalStateException("Could not write ZIP stream")
                        "/sdcard/Download/$fileName" to summary
                    } else {
                        @Suppress("DEPRECATION")
                        val dir = Environment.getExternalStoragePublicDirectory(
                            Environment.DIRECTORY_DOWNLOADS
                        ).apply { mkdirs() }
                        val outFile = File(dir, fileName)
                        val summary = FileOutputStream(outFile).use { stream ->
                            ZipDatasetExporter.exportToStream(
                                recordings = list,
                                wakePhrase = _uiState.value.wakePhrase,
                                outputStream = stream
                            )
                        }
                        outFile.absolutePath to summary
                    }
                }
            }
            result.onSuccess { (path, summary) ->
                _uiState.update {
                    it.copy(
                        isExporting = false,
                        statusMessage = "ZIP saved to $path (${summary.exportedCount} clips)."
                    )
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        isExporting = false,
                        errorMessage = err.message ?: "Downloads ZIP export failed"
                    )
                }
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        audioPlayer.release()
    }
}
