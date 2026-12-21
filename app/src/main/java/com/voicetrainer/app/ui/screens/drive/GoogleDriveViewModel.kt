package com.voicetrainer.app.ui.screens.drive

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.voicetrainer.app.VoiceTrainerApp
import com.voicetrainer.app.data.DriveSyncMode
import com.voicetrainer.app.data.RecordingEntity
import com.voicetrainer.app.data.UploadRecordEntity
import com.voicetrainer.app.drive.DriveSyncWorker
import com.voicetrainer.app.drive.DriveTokenHolder
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class RecordingSyncItem(
    val recording: RecordingEntity,
    val statusLabel: String,
    val errorMessage: String?
)

data class GoogleDriveUiState(
    val syncMode: DriveSyncMode = DriveSyncMode.SAF_TREE,
    val safFolderUri: String? = null,
    val safFolderLabel: String? = null,
    val hasSafPermission: Boolean = false,
    val restFolderId: String = "",
    val restToken: String = "",
    val lastSyncSummary: String? = null,
    val totalLocalCount: Int = 0,
    val syncedCount: Int = 0,
    val pendingCount: Int = 0,
    val failedCount: Int = 0,
    val items: List<RecordingSyncItem> = emptyList(),
    val isSyncRunning: Boolean = false,
    val progressCompleted: Int = 0,
    val progressTotal: Int = 0,
    val currentFileName: String = "",
    val statusMessage: String? = null,
    val errorMessage: String? = null
)

@OptIn(ExperimentalCoroutinesApi::class)
class GoogleDriveViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as VoiceTrainerApp
    private val preferences = app.preferences
    private val datasetRepository = app.datasetRepository
    private val driveSyncRepository = app.driveSyncRepository
    private val workManager = WorkManager.getInstance(app)

    private val _uiState = MutableStateFlow(GoogleDriveUiState())
    val uiState: StateFlow<GoogleDriveUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch { datasetRepository.syncDiskWithDatabase() }

        val targetKeyFlow = combine(
            preferences.driveSyncMode,
            preferences.driveFolderUri,
            preferences.driveRestFolderId
        ) { mode, safUri, restId ->
            when (mode) {
                DriveSyncMode.SAF_TREE -> safUri?.let { "saf:$it" }
                DriveSyncMode.DRIVE_REST -> restId.takeIf { it.isNotBlank() }?.let { "rest:$it" }
            }
        }

        val uploadRecordsFlow = targetKeyFlow.flatMapLatest { key ->
            if (key == null) flowOf(emptyList()) else driveSyncRepository.observeUploadRecords(key)
        }

        viewModelScope.launch {
            combine(
                preferences.driveSyncMode,
                preferences.driveFolderUri,
                preferences.driveFolderLabel,
                preferences.driveRestFolderId,
                preferences.lastDriveSyncSummary,
                DriveTokenHolder.accessToken,
                datasetRepository.observeAllRecordings(),
                uploadRecordsFlow
            ) { values ->
                val mode = values[0] as DriveSyncMode
                val safUri = values[1] as String?
                val safLabel = values[2] as String?
                val restId = values[3] as String
                val lastSummary = values[4] as String?
                val token = values[5] as String
                @Suppress("UNCHECKED_CAST")
                val recordings = values[6] as List<RecordingEntity>
                @Suppress("UNCHECKED_CAST")
                val records = values[7] as List<UploadRecordEntity>

                val recordById = records.associateBy { it.recordingId }
                var synced = 0
                var failed = 0
                var pending = 0

                val itemRows = recordings.map { rec ->
                    val uRec = recordById[rec.id]
                    when {
                        uRec != null &&
                            uRec.status == UploadRecordEntity.STATUS_UPLOADED &&
                            uRec.sha256.equals(rec.sha256, ignoreCase = true) -> {
                            synced++
                            RecordingSyncItem(rec, "Synced", null)
                        }
                        uRec != null && uRec.status == UploadRecordEntity.STATUS_FAILED -> {
                            failed++
                            RecordingSyncItem(rec, "Failed", uRec.errorMessage)
                        }
                        else -> {
                            pending++
                            RecordingSyncItem(rec, "Pending", null)
                        }
                    }
                }

                val hasSafPerm = safUri?.let {
                    runCatching { driveSyncRepository.verifySafAccess(Uri.parse(it)) }.getOrDefault(false)
                } ?: false

                _uiState.value.copy(
                    syncMode = mode,
                    safFolderUri = safUri,
                    safFolderLabel = safLabel,
                    hasSafPermission = hasSafPerm,
                    restFolderId = restId,
                    restToken = token,
                    lastSyncSummary = lastSummary,
                    totalLocalCount = recordings.size,
                    syncedCount = synced,
                    pendingCount = pending,
                    failedCount = failed,
                    items = itemRows
                )
            }.collect { updated ->
                _uiState.value = updated
            }
        }

        viewModelScope.launch {
            workManager.getWorkInfosForUniqueWorkFlow(DriveSyncWorker.UNIQUE_WORK_NAME)
                .collect { infos ->
                    val latest = infos.firstOrNull() ?: return@collect
                    when (latest.state) {
                        WorkInfo.State.ENQUEUED, WorkInfo.State.RUNNING -> {
                            _uiState.update {
                                it.copy(
                                    isSyncRunning = true,
                                    progressCompleted = latest.progress.getInt(DriveSyncWorker.KEY_COMPLETED, 0),
                                    progressTotal = latest.progress.getInt(DriveSyncWorker.KEY_TOTAL, 0),
                                    currentFileName = latest.progress.getString(DriveSyncWorker.KEY_CURRENT_FILE).orEmpty(),
                                    errorMessage = null
                                )
                            }
                        }
                        WorkInfo.State.SUCCEEDED -> {
                            val summary = latest.outputData.getString(DriveSyncWorker.KEY_SUMMARY)
                            _uiState.update {
                                it.copy(
                                    isSyncRunning = false,
                                    currentFileName = "",
                                    statusMessage = summary ?: it.statusMessage
                                )
                            }
                        }
                        WorkInfo.State.FAILED -> {
                            val err = latest.outputData.getString(DriveSyncWorker.KEY_ERROR)
                            _uiState.update {
                                it.copy(
                                    isSyncRunning = false,
                                    currentFileName = "",
                                    errorMessage = err ?: "Sync failed"
                                )
                            }
                        }
                        WorkInfo.State.CANCELLED -> {
                            _uiState.update {
                                it.copy(isSyncRunning = false, currentFileName = "")
                            }
                        }
                        else -> Unit
                    }
                }
        }
    }

    fun setSyncMode(mode: DriveSyncMode) {
        preferences.setDriveSyncMode(mode)
        _uiState.update { it.copy(errorMessage = null, statusMessage = null) }
    }

    fun onSafFolderPicked(uri: Uri) {
        val label = driveSyncRepository.saveSafFolderSelection(uri)
        _uiState.update {
            it.copy(
                statusMessage = "Selected SAF folder: $label",
                errorMessage = null
            )
        }
    }

    fun clearSafFolder() {
        preferences.setDriveFolder(null, null)
        _uiState.update { it.copy(statusMessage = "Cleared SAF folder selection.") }
    }

    fun saveRestFolderId(rawInput: String) {
        preferences.setDriveRestFolderId(rawInput)
        _uiState.update {
            it.copy(
                statusMessage = "Saved Drive Folder ID: ${preferences.driveRestFolderId.value}",
                errorMessage = null
            )
        }
    }

    fun updateRestToken(token: String) {
        DriveTokenHolder.setToken(token)
    }

    fun clearRestToken() {
        DriveTokenHolder.clear()
        _uiState.update { it.copy(statusMessage = "OAuth token cleared from memory.") }
    }

    fun startSync(retryFailedOnly: Boolean = false) {
        val state = _uiState.value
        if (state.totalLocalCount == 0) {
            _uiState.update { it.copy(errorMessage = "Record at least one WAV clip before syncing.") }
            return
        }
        if (state.syncMode == DriveSyncMode.SAF_TREE && !state.hasSafPermission) {
            _uiState.update { it.copy(errorMessage = "Select a writable Drive/SAF folder first.") }
            return
        }
        if (state.syncMode == DriveSyncMode.DRIVE_REST) {
            if (state.restFolderId.isBlank()) {
                _uiState.update { it.copy(errorMessage = "Enter a Google Drive Folder ID first.") }
                return
            }
            if (state.restToken.isBlank()) {
                _uiState.update { it.copy(errorMessage = "Enter an OAuth Access Token in memory first.") }
                return
            }
        }

        val constraints = if (state.syncMode == DriveSyncMode.DRIVE_REST) {
            Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
        } else {
            Constraints.NONE
        }

        val request = OneTimeWorkRequestBuilder<DriveSyncWorker>()
            .setConstraints(constraints)
            .setInputData(workDataOf(DriveSyncWorker.KEY_RETRY_FAILED_ONLY to retryFailedOnly))
            .build()

        _uiState.update { it.copy(statusMessage = null, errorMessage = null) }
        workManager.enqueueUniqueWork(
            DriveSyncWorker.UNIQUE_WORK_NAME,
            ExistingWorkPolicy.KEEP,
            request
        )
    }
}
