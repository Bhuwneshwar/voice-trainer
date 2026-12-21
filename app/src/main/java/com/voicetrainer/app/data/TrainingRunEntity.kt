package com.voicetrainer.app.data

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "training_runs")
data class TrainingRunEntity(
    @PrimaryKey val id: String,
    val pipelineType: String,
    val modelName: String,
    val modelVersion: String,
    val wakePhrase: String,
    val trainedAtUtc: String,
    val trainedAtMs: Long,
    val positiveSamplesUsed: Int,
    val negativeSamplesUsed: Int,
    val unseenTestSamples: Int,
    val falseAcceptanceRate: Double,
    val falseRejectionRate: Double,
    val precision: Double,
    val recall: Double,
    val accuracy: Double,
    val notes: String
) {
    companion object {
        const val PIPELINE_WAKE_WORD = "WAKE_WORD"
        const val PIPELINE_VOICE_VERIFICATION = "VOICE_VERIFICATION"
    }
}
