package com.voicetrainer.app.data

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "auto_clips")
data class AutoClipEntity(
    @PrimaryKey val id: String,
    val rawId: String,
    val fileName: String,
    val filePath: String,
    val bucket: String,
    val detectedStartSample: Long,
    val detectedEndSample: Long,
    val expandedStartSample: Long,
    val expandedEndSample: Long,
    val durationMs: Long,
    val confidence: Float,
    val wakeWordScore: Float? = null,
    val yamnetTopLabel: String = "",
    val saveReason: String = "",
    val importedRecordingId: String? = null,
    val createdAtMs: Long
) {
    companion object {
        const val BUCKET_SPEECH = "SPEECH"
        const val BUCKET_NOISE = "NOISE"
        const val BUCKET_REVIEW = "REVIEW"
    }
}
