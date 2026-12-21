package com.voicetrainer.app.data

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "models")
data class ModelEntity(
    @PrimaryKey val id: String,
    val fileName: String,
    val filePath: String,
    val pipelineType: String,
    val version: String,
    val wakePhrase: String,
    val sizeBytes: Long,
    val sha256: String,
    val isValidOnnx: Boolean,
    val validationMessage: String,
    val inputSignature: String,
    val outputSignature: String,
    val isActive: Boolean,
    val sourceLabel: String,
    val importedAtMs: Long
)
