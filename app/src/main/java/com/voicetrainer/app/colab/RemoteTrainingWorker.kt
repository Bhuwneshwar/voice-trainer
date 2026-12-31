package com.voicetrainer.app.colab

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.voicetrainer.app.VoiceTrainerApp
import java.util.UUID

/**
 * Long-running WorkManager Foreground Worker that keeps headless Colab training alive
 * reliably even when the user switches apps or locks the screen.
 */
class RemoteTrainingWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext as VoiceTrainerApp
        val jobId = inputData.getString(KEY_JOB_ID) ?: UUID.randomUUID().toString()
        val presetName = inputData.getString(KEY_PRESET) ?: TrainingPreset.WAKE_WORD_FAST.name
        val preset = runCatching { TrainingPreset.valueOf(presetName) }
            .getOrDefault(TrainingPreset.WAKE_WORD_FAST)
        val specRaw = inputData.getString(KEY_SPEC) ?: ""
        val spec = ColabRuntimeSpecKey.fromStorageKey(specRaw)
            ?: if (preset.recommendsGpu) ColabRuntimeSpecKey.DEFAULT_T4 else ColabRuntimeSpecKey.DEFAULT_CPU
        val modelVersion = inputData.getString(KEY_MODEL_VERSION)?.ifBlank { "v1.0.0" } ?: "v1.0.0"
        val autoDelete = inputData.getBoolean(KEY_AUTO_DELETE_RUNTIME, true)

        ensureNotificationChannel()
        runCatching { setForeground(createForegroundInfo(0, "Starting Colab training...")) }

        val outcome = app.remoteTrainingOrchestrator.runJob(
            jobId = jobId,
            preset = preset,
            spec = spec,
            modelVersion = modelVersion,
            autoDeleteRuntime = autoDelete,
            onNotificationUpdate = { pct, step ->
                runCatching { setForeground(createForegroundInfo(pct, step)) }
                setProgress(workDataOf(KEY_PROGRESS to pct, KEY_STEP to step, KEY_JOB_ID to jobId))
            }
        )

        return outcome.fold(
            onSuccess = { job ->
                Result.success(
                    workDataOf(
                        KEY_JOB_ID to job.id,
                        KEY_STEP to job.currentStep
                    )
                )
            },
            onFailure = { err ->
                Result.failure(
                    workDataOf(
                        KEY_JOB_ID to jobId,
                        KEY_ERROR to (err.message ?: "Remote training failed")
                    )
                )
            }
        )
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Colab Remote Training",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Shows progress while Voice Trainer trains models on Google Colab"
            }
            manager.createNotificationChannel(channel)
        }
    }

    private fun createForegroundInfo(progressPct: Int, stepText: String): ForegroundInfo {
        val notification = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setContentTitle("Voice Trainer • Colab Training")
            .setContentText(stepText)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(100, progressPct, progressPct <= 0)
            .build()

        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            ForegroundInfo(NOTIFICATION_ID, notification)
        }
    }

    companion object {
        const val UNIQUE_WORK_NAME = "voice_trainer_remote_colab_training"
        const val CHANNEL_ID = "voice_trainer_colab_jobs"
        const val NOTIFICATION_ID = 4021

        const val KEY_JOB_ID = "job_id"
        const val KEY_PRESET = "preset"
        const val KEY_SPEC = "spec"
        const val KEY_MODEL_VERSION = "model_version"
        const val KEY_AUTO_DELETE_RUNTIME = "auto_delete_runtime"
        const val KEY_PROGRESS = "progress"
        const val KEY_STEP = "step"
        const val KEY_ERROR = "error"
    }
}
