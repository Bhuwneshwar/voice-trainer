package com.voicetrainer.app.data

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "upload_records")
data class UploadRecordEntity(
    @PrimaryKey val id: String,
    val recordingId: String,
    val targetKey: String,
    val fileName: String,
    val category: String,
    val sha256: String,
    val status: String,
    val remoteFileId: String,
    val errorMessage: String?,
    val attemptCount: Int,
    val updatedAtMs: Long
) {
    companion object {
        const val STATUS_UPLOADED = "UPLOADED"
        const val STATUS_FAILED = "FAILED"

        fun compositeId(targetKey: String, recordingId: String): String =
            "$targetKey::$recordingId"
    }
}
