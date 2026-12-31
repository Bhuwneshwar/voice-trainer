package com.voicetrainer.app

import android.app.Application
import com.voicetrainer.app.autocollect.AutoCollectQueue
import com.voicetrainer.app.autocollect.AutoCollectRepository
import com.voicetrainer.app.colab.ColabAuthManager
import com.voicetrainer.app.colab.ColabProxyClient
import com.voicetrainer.app.colab.ColabPublicApiClient
import com.voicetrainer.app.colab.ColabTokenStore
import com.voicetrainer.app.colab.RemoteTrainingOrchestrator
import com.voicetrainer.app.data.AppPreferences
import com.voicetrainer.app.data.DatasetRepository
import com.voicetrainer.app.data.VoiceTrainerDatabase
import com.voicetrainer.app.diagnostics.CrashAndLogcatManager
import com.voicetrainer.app.ml.ModelRepository
import com.voicetrainer.app.storage.LocalRecordingStore
import com.voicetrainer.app.training.TrainingRepository

/**
 * Application entry point holding shared local database, preferences, storage, sync, training, Colab, and ML repositories.
 */
class VoiceTrainerApp : Application() {

    val preferences: AppPreferences by lazy { AppPreferences(this) }
    val database: VoiceTrainerDatabase by lazy { VoiceTrainerDatabase.getInstance(this) }
    val recordingStore: LocalRecordingStore by lazy { LocalRecordingStore(filesDir) }
    val datasetRepository: DatasetRepository by lazy {
        DatasetRepository(
            context = this,
            dao = database.recordingDao(),
            store = recordingStore,
            preferences = preferences
        )
    }
    val trainingRepository: TrainingRepository by lazy {
        TrainingRepository(
            context = this,
            dao = database.trainingRunDao()
        )
    }
    val modelRepository: ModelRepository by lazy {
        ModelRepository(
            context = this,
            dao = database.modelDao(),
            preferences = preferences
        )
    }
    val autoCollectRepository: AutoCollectRepository by lazy {
        AutoCollectRepository(
            context = this,
            rawDao = database.autoRawRecordingDao(),
            clipDao = database.autoClipDao(),
            datasetRepository = datasetRepository
        )
    }
    val autoCollectQueue: AutoCollectQueue by lazy {
        AutoCollectQueue(
            context = this,
            rawDao = database.autoRawRecordingDao(),
            clipDao = database.autoClipDao(),
            modelDao = database.modelDao(),
            clipsBaseDir = autoCollectRepository.extractedDir
        )
    }
    val colabTokenStore: ColabTokenStore by lazy { ColabTokenStore(this) }
    val colabAuthManager: ColabAuthManager by lazy { ColabAuthManager(this, colabTokenStore) }
    val colabPublicApiClient: ColabPublicApiClient by lazy { ColabPublicApiClient() }
    val colabProxyClient: ColabProxyClient by lazy { ColabProxyClient() }
    val remoteTrainingOrchestrator: RemoteTrainingOrchestrator by lazy {
        RemoteTrainingOrchestrator(
            context = this,
            preferences = preferences,
            authManager = colabAuthManager,
            publicApiClient = colabPublicApiClient,
            proxyClient = colabProxyClient,
            datasetRepository = datasetRepository,
            trainingRepository = trainingRepository,
            modelRepository = modelRepository,
            remoteJobDao = database.remoteJobDao()
        )
    }

    override fun onCreate() {
        super.onCreate()
        CrashAndLogcatManager.install(this)
    }
}
