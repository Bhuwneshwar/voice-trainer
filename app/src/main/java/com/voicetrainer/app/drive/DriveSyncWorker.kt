package com.voicetrainer.app.drive

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.voicetrainer.app.VoiceTrainerApp

/**
 * Background WorkManager worker executing user-initiated dataset sync and failed-upload retries.
 */
class DriveSyncWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext as VoiceTrainerApp
        val retryFailedOnly = inputData.getBoolean(KEY_RETRY_FAILED_ONLY, false)

        val outcome = app.driveSyncRepository.syncDataset(
            retryFailedOnly = retryFailedOnly,
            onProgress = { prog ->
                setProgress(
                    workDataOf(
                        KEY_COMPLETED to prog.completedCount,
                        KEY_TOTAL to prog.totalCount,
                        KEY_CURRENT_FILE to prog.currentFileName,
                        KEY_UPLOADED to prog.uploadedCount,
                        KEY_SKIPPED to prog.skippedDuplicates,
                        KEY_FAILED to prog.failedCount
                    )
                )
            }
        )

        return outcome.fold(
            onSuccess = { res ->
                Result.success(
                    workDataOf(
                        KEY_SUMMARY to res.summaryText,
                        KEY_UPLOADED to res.uploadedCount,
                        KEY_SKIPPED to res.skippedDuplicates,
                        KEY_FAILED to res.failedCount
                    )
                )
            },
            onFailure = { err ->
                Result.failure(
                    workDataOf(
                        KEY_ERROR to (err.message ?: "Drive sync failed")
                    )
                )
            }
        )
    }

    companion object {
        const val UNIQUE_WORK_NAME = "voice_trainer_drive_sync"
        const val KEY_RETRY_FAILED_ONLY = "retry_failed_only"
        const val KEY_COMPLETED = "completed"
        const val KEY_TOTAL = "total"
        const val KEY_CURRENT_FILE = "current_file"
        const val KEY_UPLOADED = "uploaded"
        const val KEY_SKIPPED = "skipped"
        const val KEY_FAILED = "failed"
        const val KEY_SUMMARY = "summary"
        const val KEY_ERROR = "error"
    }
}
