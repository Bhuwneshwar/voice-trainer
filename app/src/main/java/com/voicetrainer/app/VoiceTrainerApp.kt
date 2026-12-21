package com.voicetrainer.app

import android.app.Application
import com.voicetrainer.app.data.AppPreferences
import com.voicetrainer.app.data.DatasetRepository
import com.voicetrainer.app.data.VoiceTrainerDatabase
import com.voicetrainer.app.diagnostics.CrashAndLogcatManager
import com.voicetrainer.app.drive.DriveSyncRepository
import com.voicetrainer.app.ml.ModelRepository
import com.voicetrainer.app.storage.LocalRecordingStore
import com.voicetrainer.app.training.TrainingRepository

/**
 * Application entry point holding shared local database, preferences, storage, sync, training, and ML repositories.
 */
class VoiceTrainerApp : Application() {

    val preferences: AppPreferences by lazy { AppPreferences(this) }
    val database: VoiceTrainerDatabase by lazy { VoiceTrainerDatabase.getInstance(this) }
    val recordingStore: LocalRecordingStore by lazy { LocalRecordingStore(filesDir) }
    val datasetRepository: DatasetRepository by lazy {
        DatasetRepository(
            context = this,
            dao = database.recordingDao(),
            uploadRecordDao = database.uploadRecordDao(),
            store = recordingStore,
            preferences = preferences
        )
    }
    val driveSyncRepository: DriveSyncRepository by lazy {
        DriveSyncRepository(
            context = this,
            preferences = preferences,
            datasetRepository = datasetRepository,
            uploadRecordDao = database.uploadRecordDao()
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

    override fun onCreate() {
        super.onCreate()
        CrashAndLogcatManager.install(this)
    }
}
