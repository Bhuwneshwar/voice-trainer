package com.voicetrainer.app.data

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "remote_training_jobs")
data class RemoteJobEntity(
    @PrimaryKey val id: String,
    val preset: String,
    val pipelineType: String,
    val wakePhrase: String,
    val modelFileName: String,
    val modelVersion: String,
    val runtimeName: String,
    val runtimeSpecLabel: String,
    val autoDeleteRuntime: Boolean,
    val status: String,
    val progressPercent: Int,
    val currentStep: String,
    val logTail: String,
    val errorMessage: String?,
    val createdAtMs: Long,
    val updatedAtMs: Long
) {
    val isActive: Boolean
        get() = status in ACTIVE_STATUSES

    companion object {
        const val STATUS_QUEUED = "QUEUED"
        const val STATUS_PROVISIONING = "PROVISIONING"
        const val STATUS_UPLOADING = "UPLOADING"
        const val STATUS_TRAINING = "TRAINING"
        const val STATUS_DOWNLOADING = "DOWNLOADING"
        const val STATUS_SUCCEEDED = "SUCCEEDED"
        const val STATUS_FAILED = "FAILED"
        const val STATUS_CANCELLED = "CANCELLED"

        val ACTIVE_STATUSES = setOf(
            STATUS_QUEUED,
            STATUS_PROVISIONING,
            STATUS_UPLOADING,
            STATUS_TRAINING,
            STATUS_DOWNLOADING
        )
    }
}
