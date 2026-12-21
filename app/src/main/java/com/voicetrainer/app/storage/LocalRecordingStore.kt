package com.voicetrainer.app.storage

import com.voicetrainer.app.audio.AudioQualityReport
import com.voicetrainer.app.audio.AudioQualityValidator
import com.voicetrainer.app.audio.SampleCategory
import com.voicetrainer.app.audio.WavFormat
import com.voicetrainer.app.audio.WavValidationResult
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class SavedRecording(
    val id: String,
    val fileName: String,
    val file: File,
    val category: SampleCategory,
    val sizeBytes: Long,
    val createdAtMs: Long,
    val wavValidation: WavValidationResult,
    val qualityReport: AudioQualityReport
)

data class DatasetCounts(
    val totalCount: Int = 0,
    val positiveCount: Int = 0,
    val negativeCount: Int = 0,
    val totalBytes: Long = 0L
)

/**
 * Manages WAV recordings under app-private dataset directories:
 * `<rootDir>/datasets/positive/` and `<rootDir>/datasets/negative/`.
 */
class LocalRecordingStore(private val rootDir: File) {

    private val datasetsDir: File get() = File(rootDir, "datasets").apply { mkdirs() }
    private val stagingDir: File get() = File(rootDir, "staging").apply { mkdirs() }

    fun categoryDir(category: SampleCategory): File =
        File(datasetsDir, category.folderName).apply { mkdirs() }

    fun createStagingWavFile(): File =
        File(stagingDir, "take_${System.currentTimeMillis()}.wav")

    fun suggestClipName(category: SampleCategory?): String {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val prefix = when (category) {
            SampleCategory.POSITIVE -> "pos"
            SampleCategory.NEGATIVE -> "neg"
            null -> "clip"
        }
        return "${prefix}_$stamp"
    }

    fun sanitizeClipName(rawName: String): String {
        val trimmed = rawName.trim().removeSuffix(".wav").removeSuffix(".WAV")
        val cleaned = trimmed.replace(Regex("[^A-Za-z0-9._-]"), "_")
            .replace(Regex("_+"), "_")
            .trim('_')
        return cleaned.ifBlank { "clip_${System.currentTimeMillis()}" }
    }

    fun saveStagedRecording(
        stagedWavFile: File,
        requestedName: String,
        category: SampleCategory,
        overwriteTarget: File? = null
    ): Result<SavedRecording> = runCatching {
        require(stagedWavFile.exists()) { "Staged WAV file missing" }
        val validation = WavFormat.validateWavFile(stagedWavFile)
        require(validation.isValid) { validation.errorMessage ?: "Invalid WAV format" }

        val targetFile = if (overwriteTarget != null) {
            overwriteTarget
        } else {
            val base = sanitizeClipName(requestedName)
            uniqueTargetFile(categoryDir(category), base)
        }

        targetFile.parentFile?.mkdirs()
        if (stagedWavFile.absolutePath != targetFile.absolutePath) {
            stagedWavFile.copyTo(targetFile, overwrite = true)
            stagedWavFile.delete()
        }

        toSavedRecording(targetFile, category)
    }

    fun renameRecording(recording: SavedRecording, newName: String): Result<SavedRecording> =
        runCatching {
            require(recording.file.exists()) { "Recording file no longer exists" }
            val cleanBase = sanitizeClipName(newName)
            val desiredFile = File(recording.file.parentFile, "$cleanBase.wav")
            if (desiredFile.absolutePath == recording.file.absolutePath) {
                return@runCatching recording
            }
            val finalTarget = if (desiredFile.exists()) {
                uniqueTargetFile(recording.file.parentFile!!, cleanBase)
            } else {
                desiredFile
            }
            if (!recording.file.renameTo(finalTarget)) {
                recording.file.copyTo(finalTarget, overwrite = false)
                recording.file.delete()
            }
            toSavedRecording(finalTarget, recording.category)
        }

    fun deleteRecording(recording: SavedRecording): Boolean {
        return !recording.file.exists() || recording.file.delete()
    }

    fun listRecordings(category: SampleCategory? = null): List<SavedRecording> {
        val categories = if (category != null) listOf(category) else SampleCategory.entries
        return categories.flatMap { cat ->
            categoryDir(cat).listFiles { f ->
                f.isFile && f.extension.equals("wav", ignoreCase = true)
            }.orEmpty().map { file ->
                toSavedRecording(file, cat)
            }
        }.sortedByDescending { it.createdAtMs }
    }

    fun computeCounts(): DatasetCounts {
        val posFiles = categoryDir(SampleCategory.POSITIVE).listFiles { f ->
            f.isFile && f.extension.equals("wav", ignoreCase = true)
        }.orEmpty()
        val negFiles = categoryDir(SampleCategory.NEGATIVE).listFiles { f ->
            f.isFile && f.extension.equals("wav", ignoreCase = true)
        }.orEmpty()
        val totalBytes = posFiles.sumOf { it.length() } + negFiles.sumOf { it.length() }
        return DatasetCounts(
            totalCount = posFiles.size + negFiles.size,
            positiveCount = posFiles.size,
            negativeCount = negFiles.size,
            totalBytes = totalBytes
        )
    }

    private fun toSavedRecording(file: File, category: SampleCategory): SavedRecording {
        val validation = WavFormat.validateWavFile(file)
        val quality = AudioQualityValidator.analyzeWavFile(file)
        return SavedRecording(
            id = "${category.folderName}/${file.name}",
            fileName = file.name,
            file = file,
            category = category,
            sizeBytes = file.length(),
            createdAtMs = file.lastModified(),
            wavValidation = validation,
            qualityReport = quality
        )
    }

    private fun uniqueTargetFile(dir: File, baseName: String): File {
        var candidate = File(dir, "$baseName.wav")
        var counter = 1
        while (candidate.exists()) {
            candidate = File(dir, "${baseName}_$counter.wav")
            counter++
        }
        return candidate
    }
}
