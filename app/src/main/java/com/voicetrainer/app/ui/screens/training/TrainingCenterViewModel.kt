package com.voicetrainer.app.ui.screens.training

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.voicetrainer.app.VoiceTrainerApp
import com.voicetrainer.app.audio.AudioConfig
import com.voicetrainer.app.colab.ColabAuthSession
import com.voicetrainer.app.colab.ColabRuntime
import com.voicetrainer.app.colab.ColabRuntimeSpec
import com.voicetrainer.app.colab.ColabRuntimeSpecKey
import com.voicetrainer.app.colab.ColabSubscriptionTier
import com.voicetrainer.app.colab.RemoteTrainingWorker
import com.voicetrainer.app.colab.TrainingPreset
import com.voicetrainer.app.data.RecordingEntity
import com.voicetrainer.app.data.RemoteJobEntity
import com.voicetrainer.app.data.TrainingRunEntity
import com.voicetrainer.app.dataset.DatasetStatistics
import com.voicetrainer.app.dataset.DatasetStatsCalculator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID

data class TrainingCenterUiState(
    val wakePhrase: String = AudioConfig.DEFAULT_WAKE_PHRASE,
    val stats: DatasetStatistics = DatasetStatistics(),
    val trainingRuns: List<TrainingRunEntity> = emptyList(),
    val authSession: ColabAuthSession = ColabAuthSession(),
    val savedBackendUrl: String = "",
    val subscriptionTier: ColabSubscriptionTier? = null,
    val runtimeSpecs: List<ColabRuntimeSpec> = emptyList(),
    val activeRuntimes: List<ColabRuntime> = emptyList(),
    val selectedSpecKey: ColabRuntimeSpecKey = ColabRuntimeSpecKey.DEFAULT_CPU,
    val selectedPreset: TrainingPreset = TrainingPreset.WAKE_WORD_FAST,
    val modelVersion: String = "v1.0.0",
    val autoDeleteRuntime: Boolean = true,
    val latestJob: RemoteJobEntity? = null,
    val isAuthBusy: Boolean = false,
    val hasPendingPkce: Boolean = false,
    val isCheckingApi: Boolean = false,
    val statusMessage: String? = null,
    val errorMessage: String? = null
)

class TrainingCenterViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as VoiceTrainerApp
    private val preferences = app.preferences
    private val datasetRepository = app.datasetRepository
    private val trainingRepository = app.trainingRepository
    private val colabAuthManager = app.colabAuthManager
    private val colabPublicApiClient = app.colabPublicApiClient
    private val orchestrator = app.remoteTrainingOrchestrator
    private val workManager = WorkManager.getInstance(app)

    private val _uiState = MutableStateFlow(TrainingCenterUiState())
    val uiState: StateFlow<TrainingCenterUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch { datasetRepository.syncDiskWithDatabase() }
        viewModelScope.launch {
            colabAuthManager.hasPendingPkce.collect { pending ->
                _uiState.update { it.copy(hasPendingPkce = pending) }
            }
        }
        viewModelScope.launch {
            preferences.colabOAuthBackendUrl.collect { url ->
                _uiState.update { it.copy(savedBackendUrl = url) }
            }
        }

        viewModelScope.launch {
            combine(
                preferences.wakePhrase,
                datasetRepository.observeAllRecordings(),
                trainingRepository.observeTrainingRuns(),
                colabAuthManager.session,
                combine(
                    preferences.colabPreferredSpecKey,
                    preferences.colabAutoDeleteRuntime,
                    orchestrator.observeLatestJob()
                ) { spec, autoDel, latestJob -> Triple(spec, autoDel, latestJob) }
            ) { phrase, recordings, runs, auth, (prefSpec, autoDelete, latestJob) ->
                val parsedSpec = ColabRuntimeSpecKey.fromStorageKey(prefSpec)
                    ?: _uiState.value.selectedSpecKey

                _uiState.value.copy(
                    wakePhrase = phrase,
                    stats = DatasetStatsCalculator.compute(recordings),
                    trainingRuns = runs,
                    authSession = auth,
                    selectedSpecKey = parsedSpec,
                    autoDeleteRuntime = autoDelete,
                    latestJob = latestJob
                )
            }.collect { updated ->
                _uiState.value = updated
            }
        }
    }

    fun signInViaBackendBroker(backendUrl: String) {
        val cleaned = backendUrl.trim().trimEnd('/')
        preferences.setColabOAuthBackendUrl(cleaned)
        viewModelScope.launch {
            _uiState.update { it.copy(isAuthBusy = true, statusMessage = null, errorMessage = null) }
            colabAuthManager.signInViaBackendBroker(cleaned)
                .onSuccess { sess ->
                    _uiState.update {
                        it.copy(
                            isAuthBusy = false,
                            statusMessage = "Signed in via Server${sess.accountEmail.takeIf(String::isNotBlank)?.let { e -> " as $e" } ?: ""}."
                        )
                    }
                    checkColabApiAccess()
                }
                .onFailure { err ->
                    if (err is CancellationException) return@onFailure
                    _uiState.update {
                        it.copy(
                            isAuthBusy = false,
                            errorMessage = err.message ?: "Server OAuth sign-in failed"
                        )
                    }
                }
        }
    }

    fun cancelPendingSignIn() {
        colabAuthManager.cancelPendingSignIn()
        _uiState.update { it.copy(isAuthBusy = false, statusMessage = "Sign-in cancelled.") }
    }

    fun completeSignInFromCallbackUrl(rawUrl: String) {
        viewModelScope.launch {
            _uiState.update { it.copy(isAuthBusy = true, statusMessage = "Exchanging authorization code...", errorMessage = null) }
            colabAuthManager.completeFromCallbackUrl(rawUrl)
                .onSuccess { sess ->
                    _uiState.update {
                        it.copy(
                            isAuthBusy = false,
                            statusMessage = "Signed in${sess.accountEmail.takeIf(String::isNotBlank)?.let { e -> " as $e" } ?: ""}."
                        )
                    }
                    checkColabApiAccess()
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            isAuthBusy = false,
                            errorMessage = err.message ?: "Could not complete OAuth from callback URL"
                        )
                    }
                }
        }
    }

    fun signOutColab() {
        colabAuthManager.signOut()
        _uiState.update {
            it.copy(
                subscriptionTier = null,
                runtimeSpecs = emptyList(),
                activeRuntimes = emptyList(),
                statusMessage = "Cleared Colab OAuth session.",
                errorMessage = null
            )
        }
    }

    fun checkColabApiAccess() {
        viewModelScope.launch {
            _uiState.update { it.copy(isCheckingApi = true, errorMessage = null) }
            val token = colabAuthManager.getValidAccessToken().getOrElse { err ->
                _uiState.update { it.copy(isCheckingApi = false, errorMessage = err.message) }
                return@launch
            }

            val subRes = colabPublicApiClient.getSubscription(token)
            if (subRes.isFailure) {
                _uiState.update {
                    it.copy(
                        isCheckingApi = false,
                        errorMessage = subRes.exceptionOrNull()?.message ?: "Colab API check failed"
                    )
                }
                return@launch
            }

            val specs = colabPublicApiClient.listRuntimeSpecs(token).getOrDefault(emptyList())
            val runtimes = colabPublicApiClient.listRuntimes(token).getOrDefault(emptyList())
            val eligibleSpecs = specs.filter { it.eligible }

            val currentSpec = _uiState.value.selectedSpecKey
            val preferred = if (eligibleSpecs.any { it.key == currentSpec }) {
                currentSpec
            } else {
                eligibleSpecs.firstOrNull { it.key.accelerator == "T4" }?.key
                    ?: eligibleSpecs.firstOrNull()?.key
                    ?: currentSpec
            }
            preferences.setColabPreferredSpecKey(preferred.storageKey())

            _uiState.update {
                it.copy(
                    isCheckingApi = false,
                    subscriptionTier = subRes.getOrNull()?.tier,
                    runtimeSpecs = specs,
                    activeRuntimes = runtimes,
                    selectedSpecKey = preferred,
                    statusMessage = "Connected: ${subRes.getOrNull()?.tier?.displayName ?: "OK"} • " +
                        "${eligibleSpecs.size} eligible hardware spec(s), ${runtimes.size} active runtime(s)."
                )
            }
        }
    }

    fun selectPreset(preset: TrainingPreset) {
        _uiState.update { it.copy(selectedPreset = preset) }
    }

    fun selectSpecKey(specKey: ColabRuntimeSpecKey) {
        preferences.setColabPreferredSpecKey(specKey.storageKey())
        _uiState.update { it.copy(selectedSpecKey = specKey) }
    }

    fun updateModelVersion(version: String) {
        _uiState.update { it.copy(modelVersion = version) }
    }

    fun setAutoDeleteRuntime(enabled: Boolean) {
        preferences.setColabAutoDeleteRuntime(enabled)
    }

    fun startRemoteTraining() {
        val state = _uiState.value
        if (!state.authSession.isSignedIn) {
            _uiState.update {
                it.copy(errorMessage = "Sign in with Google in Colab API Connection first.")
            }
            return
        }
        if (state.stats.positiveCount < 5 || state.stats.negativeCount < 5) {
            _uiState.update {
                it.copy(
                    errorMessage = "Record at least 5 Positive and 5 Negative clips first " +
                        "(have ${state.stats.positiveCount} pos, ${state.stats.negativeCount} neg)."
                )
            }
            return
        }

        val jobId = UUID.randomUUID().toString().take(8)
        val req = OneTimeWorkRequestBuilder<RemoteTrainingWorker>()
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()
            )
            .setInputData(
                workDataOf(
                    RemoteTrainingWorker.KEY_JOB_ID to jobId,
                    RemoteTrainingWorker.KEY_PRESET to state.selectedPreset.name,
                    RemoteTrainingWorker.KEY_SPEC to state.selectedSpecKey.storageKey(),
                    RemoteTrainingWorker.KEY_MODEL_VERSION to state.modelVersion.trim().ifBlank { "v1.0.0" },
                    RemoteTrainingWorker.KEY_AUTO_DELETE_RUNTIME to state.autoDeleteRuntime
                )
            )
            .build()

        _uiState.update { it.copy(statusMessage = "Queued remote Colab training job #$jobId...", errorMessage = null) }
        workManager.enqueueUniqueWork(
            RemoteTrainingWorker.UNIQUE_WORK_NAME,
            ExistingWorkPolicy.REPLACE,
            req
        )
    }

    fun cancelRemoteTraining() {
        workManager.cancelUniqueWork(RemoteTrainingWorker.UNIQUE_WORK_NAME)
        _uiState.update { it.copy(statusMessage = "Requested training job cancellation.") }
    }

    fun releaseRuntime(runtimeName: String) {
        viewModelScope.launch {
            orchestrator.releaseRuntime(runtimeName)
                .onSuccess {
                    _uiState.update {
                        it.copy(
                            activeRuntimes = it.activeRuntimes.filterNot { rt -> rt.name == runtimeName },
                            statusMessage = "Released runtime $runtimeName."
                        )
                    }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(errorMessage = err.message ?: "Failed to release runtime")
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
