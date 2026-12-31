package com.voicetrainer.app.data

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "auto_raw_recordings")
data class AutoRawRecordingEntity(
    @PrimaryKey val id: String,
    val fileName: String,
    val filePath: String,
    val sampleCount: Long,
    val status: String,
    val speechProgress: Int = 0,
    val noiseProgress: Int = 0,
    val errorMessage: String? = null,
    val startedAtMs: Long,
    val endedAtMs: Long
) {
    companion object {
        const val STATUS_RECORDED = "RECORDED"
        const val STATUS_SPEECH_PROCESSING = "SPEECH_PROCESSING"
        const val STATUS_NOISE_PROCESSING = "NOISE_PROCESSING"
        const val STATUS_DONE = "DONE"
        const val STATUS_FAILED = "FAILED"
    }
}
