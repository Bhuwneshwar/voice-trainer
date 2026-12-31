package com.voicetrainer.app.ml

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import com.voicetrainer.app.data.AppPreferences
import com.voicetrainer.app.data.ModelDao
import com.voicetrainer.app.data.ModelEntity
import com.voicetrainer.app.data.TrainingRunEntity
import com.voicetrainer.app.storage.FileHashUtil
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.UUID

/**
 * Manages local ONNX models: import, validation, activation, deletion, and export
 * for external assistant apps.
 */
class ModelRepository(
    private val context: Context,
    private val dao: ModelDao,
    private val preferences: AppPreferences
) {
    private val modelsDir: File
        get() = File(context.filesDir, "models").apply { mkdirs() }

    fun observeModels(): Flow<List<ModelEntity>> = dao.observeAll()

    suspend fun importFromLocalFile(
        localFile: File,
        displayName: String,
        pipelineType: String,
        version: String,
        wakePhrase: String = preferences.wakePhrase.value,
        sourceLabel: String = "Colab Remote"
    ): Result<ModelEntity> = withContext(Dispatchers.IO) {
        runCatching {
            require(localFile.exists() && localFile.isFile) { "Downloaded ONNX file not found" }
            val safeName = sanitizeModelFileName(displayName)
            val tempFile = File(modelsDir, "tmp_${System.currentTimeMillis()}_$safeName")
            try {
                localFile.copyTo(tempFile, overwrite = true)
                finalizeImportedFile(
                    tempFile = tempFile,
                    safeName = safeName,
                    pipelineType = pipelineType,
                    version = version,
                    wakePhrase = wakePhrase,
                    sourceLabel = sourceLabel
                )
            } catch (t: Throwable) {
                if (tempFile.exists()) tempFile.delete()
                throw t
            }
        }
    }

    suspend fun importFromUri(
        uri: Uri,
        pipelineType: String,
        version: String,
        wakePhrase: String = preferences.wakePhrase.value,
        sourceLabel: String = "Imported"
    ): Result<ModelEntity> = withContext(Dispatchers.IO) {
        runCatching {
            val displayName = resolveDisplayName(uri)
                ?: if (pipelineType == TrainingRunEntity.PIPELINE_WAKE_WORD) {
                    "hello_max.onnx"
                } else {
                    "voice_verifier.onnx"
                }
            val safeName = sanitizeModelFileName(displayName)
            val tempFile = File(modelsDir, "tmp_${System.currentTimeMillis()}_$safeName")

            try {
                context.contentResolver.openInputStream(uri)?.use { input ->
                    BufferedOutputStream(FileOutputStream(tempFile), 32 * 1024).use { out ->
                        input.copyTo(out)
                        out.flush()
                    }
                } ?: throw IllegalStateException("Cannot open selected ONNX file")

                finalizeImportedFile(
                    tempFile = tempFile,
                    safeName = safeName,
                    pipelineType = pipelineType,
                    version = version,
                    wakePhrase = wakePhrase,
                    sourceLabel = sourceLabel
                )
            } catch (t: Throwable) {
                if (tempFile.exists()) tempFile.delete()
                throw t
            }
        }
    }

    suspend fun toggleActivate(id: String): Result<ModelEntity> = withContext(Dispatchers.IO) {
        runCatching {
            val entity = dao.getById(id) ?: throw IllegalStateException("Model not found")
            if (!entity.isValidOnnx) {
                throw IllegalStateException("Cannot activate an invalid ONNX model")
            }
            val nextActive = !entity.isActive
            if (nextActive) {
                dao.deactivatePipeline(entity.pipelineType)
            }
            dao.setActive(entity.id, nextActive)
            entity.copy(isActive = nextActive)
        }
    }

    suspend fun deleteModel(id: String): Boolean = withContext(Dispatchers.IO) {
        val entity = dao.getById(id) ?: return@withContext false
        val file = File(entity.filePath)
        val deleted = !file.exists() || file.delete()
        if (deleted) dao.deleteById(id)
        deleted
    }

    suspend fun exportModelToUri(id: String, targetUri: Uri): Result<String> =
        withContext(Dispatchers.IO) {
            runCatching {
                val entity = dao.getById(id) ?: throw IllegalStateException("Model not found")
                val srcFile = File(entity.filePath)
                require(srcFile.exists()) { "Model file missing on disk" }
                context.contentResolver.openOutputStream(targetUri)?.use { out ->
                    BufferedInputStream(FileInputStream(srcFile), 32 * 1024).use { input ->
                        input.copyTo(out)
                    }
                    out.flush()
                } ?: throw IllegalStateException("Could not open export destination")
                entity.fileName
            }
        }

    suspend fun exportModelBundleToDownloads(id: String): Result<String> =
        withContext(Dispatchers.IO) {
            runCatching {
                val entity = dao.getById(id) ?: throw IllegalStateException("Model not found")
                val srcFile = File(entity.filePath)
                require(srcFile.exists()) { "Model file missing on disk" }

                val outName = "${entity.version}_${entity.fileName}"
                val metaName = "${entity.version}_${entity.fileName.removeSuffix(".onnx")}_metadata.json"
                val metaJson = buildAssistantIntegrationJson(entity)

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    writeDownloadsFile(outName, "application/octet-stream", srcFile.readBytes())
                    writeDownloadsFile(metaName, "application/json", metaJson.toByteArray(Charsets.UTF_8))
                    "/sdcard/Download/$outName (+ $metaName)"
                } else {
                    @Suppress("DEPRECATION")
                    val dir = Environment.getExternalStoragePublicDirectory(
                        Environment.DIRECTORY_DOWNLOADS
                    ).apply { mkdirs() }
                    val outModel = File(dir, outName)
                    srcFile.copyTo(outModel, overwrite = true)
                    File(dir, metaName).writeText(metaJson, Charsets.UTF_8)
                    outModel.absolutePath
                }
            }
        }

    private suspend fun finalizeImportedFile(
        tempFile: File,
        safeName: String,
        pipelineType: String,
        version: String,
        wakePhrase: String,
        sourceLabel: String
    ): ModelEntity {
        val validation = OnnxModelValidator.validate(tempFile)
        if (!validation.isValid) {
            tempFile.delete()
            throw IllegalArgumentException(validation.message)
        }

        val sha256 = FileHashUtil.sha256Hex(tempFile)
        val cleanVersion = version.trim().ifBlank { "v1.0.0" }
        val targetFile = uniqueModelFile("${cleanVersion}_$safeName")
        if (!tempFile.renameTo(targetFile)) {
            tempFile.copyTo(targetFile, overwrite = true)
            tempFile.delete()
        }

        val entity = ModelEntity(
            id = UUID.randomUUID().toString(),
            fileName = safeName,
            filePath = targetFile.absolutePath,
            pipelineType = pipelineType,
            version = cleanVersion,
            wakePhrase = if (pipelineType == TrainingRunEntity.PIPELINE_WAKE_WORD) {
                wakePhrase.trim()
            } else {
                ""
            },
            sizeBytes = targetFile.length(),
            sha256 = sha256,
            isValidOnnx = true,
            validationMessage = validation.message,
            inputSignature = validation.inputSignature,
            outputSignature = validation.outputSignature,
            isActive = false,
            sourceLabel = sourceLabel,
            importedAtMs = System.currentTimeMillis()
        )
        dao.upsert(entity)
        return entity
    }

    private fun writeDownloadsFile(fileName: String, mimeType: String, bytes: ByteArray) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
                put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException("Cannot create $fileName in Downloads")
            resolver.openOutputStream(uri)?.use { out ->
                out.write(bytes)
                out.flush()
            } ?: throw IllegalStateException("Cannot write $fileName in Downloads")
        }
    }

    private fun buildAssistantIntegrationJson(entity: ModelEntity): String {
        return """
            {
              "model_file": "${entity.fileName}",
              "pipeline_type": "${entity.pipelineType}",
              "version": "${entity.version}",
              "wake_phrase": "${entity.wakePhrase}",
              "sha256": "${entity.sha256}",
              "input_signature": "${entity.inputSignature}",
              "output_signature": "${entity.outputSignature}",
              "audio_requirements": "WAV PCM 16-bit mono 16000 Hz",
              "security_note": "Wake-word detection does not authenticate speaker identity; pair with separate voice verification and note replay attack limitations."
            }
        """.trimIndent()
    }

    private fun resolveDisplayName(uri: Uri): String? {
        return runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) cursor.getString(0) else null
                }
        }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/')
    }

    private fun sanitizeModelFileName(raw: String): String {
        val base = raw.trim().removeSuffix(".onnx").removeSuffix(".ONNX")
            .replace(Regex("[^A-Za-z0-9._-]"), "_")
            .trim('_')
            .ifBlank { "model" }
        return "$base.onnx"
    }

    private fun uniqueModelFile(fileName: String): File {
        var candidate = File(modelsDir, fileName)
        var counter = 1
        val base = fileName.removeSuffix(".onnx")
        while (candidate.exists()) {
            candidate = File(modelsDir, "${base}_$counter.onnx")
            counter++
        }
        return candidate
    }
}
