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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.voicetrainer.app.VoiceTrainerApp
import com.voicetrainer.app.audio.AudioConfig
import com.voicetrainer.app.colab.ColabAuthSession
import com.voicetrainer.app.colab.ColabOAuthHelper
import com.voicetrainer.app.colab.ColabRuntime
import com.voicetrainer.app.colab.ColabRuntimeSpec
import com.voicetrainer.app.colab.ColabRuntimeSpecKey
import com.voicetrainer.app.colab.ColabSubscriptionTier
import com.voicetrainer.app.colab.RemoteTrainingWorker
import com.voicetrainer.app.colab.TrainingPreset
import com.voicetrainer.app.data.AppPreferences
import com.voicetrainer.app.data.RecordingEntity
import com.voicetrainer.app.data.RemoteJobEntity
import com.voicetrainer.app.data.TrainingRunEntity
import com.voicetrainer.app.dataset.DatasetStatistics
import com.voicetrainer.app.dataset.DatasetStatsCalculator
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
    val lastDriveSyncSummary: String? = null,
    val wakeWordColabUrl: String = AppPreferences.DEFAULT_COLAB_URL,
    val voiceVerifyColabUrl: String = AppPreferences.DEFAULT_COLAB_URL,
    val trainingRuns: List<TrainingRunEntity> = emptyList(),
    // Headless Colab API state
    val authSession: ColabAuthSession = ColabAuthSession(),
    val savedClientId: String = "",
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
                preferences.lastDriveSyncSummary,
                preferences.colabWakeWordUrl,
                preferences.colabVoiceVerifyUrl,
                datasetRepository.observeAllRecordings(),
                trainingRepository.observeTrainingRuns(),
                colabAuthManager.session,
                preferences.colabOAuthClientId,
                preferences.colabPreferredSpecKey,
                preferences.colabAutoDeleteRuntime,
                orchestrator.observeLatestJob()
            ) { values ->
                val phrase = values[0] as String
                val syncSummary = values[1] as String?
                val wwUrl = values[2] as String
                val vvUrl = values[3] as String
                @Suppress("UNCHECKED_CAST")
                val recordings = values[4] as List<RecordingEntity>
                @Suppress("UNCHECKED_CAST")
                val runs = values[5] as List<TrainingRunEntity>
                val auth = values[6] as ColabAuthSession
                val clientId = values[7] as String
                val prefSpec = values[8] as String
                val autoDelete = values[9] as Boolean
                val latestJob = values[10] as RemoteJobEntity?

                val parsedSpec = ColabRuntimeSpecKey.fromStorageKey(prefSpec)
                    ?: _uiState.value.selectedSpecKey

                _uiState.value.copy(
                    wakePhrase = phrase,
                    stats = DatasetStatsCalculator.compute(recordings),
                    lastDriveSyncSummary = syncSummary,
                    wakeWordColabUrl = wwUrl,
                    voiceVerifyColabUrl = vvUrl,
                    trainingRuns = runs,
                    authSession = auth,
                    savedClientId = clientId,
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

    fun importClientSecretJson(
        uri: Uri,
        onImported: (clientId: String, clientSecret: String) -> Unit
    ) {
        viewModelScope.launch {
            runCatching {
                val rawJson = withContext(Dispatchers.IO) {
                    app.contentResolver.openInputStream(uri)?.use { input ->
                        input.bufferedReader(Charsets.UTF_8).readText()
                    } ?: throw IllegalStateException("Could not open selected JSON file.")
                }
                ColabOAuthHelper.parseClientSecretJson(rawJson)
            }.onSuccess { (clientId, clientSecret) ->
                preferences.setColabOAuthClientId(clientId)
                onImported(clientId, clientSecret)
                _uiState.update {
                    it.copy(
                        statusMessage = if (clientSecret.isNotBlank()) {
                            "Imported Client ID & Secret from JSON."
                        } else {
                            "Imported Client ID (no client_secret found in JSON)."
                        },
                        errorMessage = null
                    )
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(errorMessage = err.message ?: "Invalid client_secret.json file")
                }
            }
        }
    }

    fun signInWithGooglePkce(clientId: String, clientSecret: String) {
        preferences.setColabOAuthClientId(clientId)
        viewModelScope.launch {
            _uiState.update { it.copy(isAuthBusy = true, statusMessage = null, errorMessage = null) }
            colabAuthManager.signInWithPkceBrowser(clientId, clientSecret)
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
                    if (err is CancellationException) return@onFailure
                    _uiState.update {
                        it.copy(
                            isAuthBusy = false,
                            errorMessage = err.message ?: "Google OAuth sign-in failed"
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

    fun saveManualToken(rawToken: String) {
        viewModelScope.launch {
            _uiState.update { it.copy(isAuthBusy = true, statusMessage = null, errorMessage = null) }
            colabAuthManager.saveManualAccessToken(rawToken)
                .onSuccess {
                    _uiState.update {
                        it.copy(isAuthBusy = false, statusMessage = "Access token saved securely in Keystore.")
                    }
                    checkColabApiAccess()
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(isAuthBusy = false, errorMessage = err.message ?: "Invalid token")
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
                it.copy(errorMessage = "Sign in or paste an OAuth access token in Colab API Setup first.")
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
