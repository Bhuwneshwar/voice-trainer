package com.voicetrainer.app.data

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "recordings")
data class RecordingEntity(
    @PrimaryKey val id: String,
    val fileName: String,
    val filePath: String,
    val category: String,
    val wakePhrase: String,
    val environmentTag: String,
    val notes: String,
    val durationMs: Long,
    val sizeBytes: Long,
    val sampleRateHz: Int,
    val channels: Int,
    val bitsPerSample: Int,
    val rmsDbfs: Double,
    val peakAmplitude: Int,
    val qualityStatus: String,
    val isValidWav: Boolean,
    val sha256: String,
    val createdAtMs: Long,
    val updatedAtMs: Long
)
