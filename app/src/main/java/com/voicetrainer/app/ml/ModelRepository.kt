package com.voicetrainer.app.ml

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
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
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * Manages local ONNX models: import, HTTPS download, SAF Drive scan, validation,
 * activation, deletion, and export for external assistant apps.
 */
class ModelRepository(
    private val context: Context,
    private val dao: ModelDao,
    private val preferences: AppPreferences,
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .build()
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

    suspend fun downloadFromUrl(
        url: String,
        pipelineType: String,
        version: String,
        wakePhrase: String = preferences.wakePhrase.value,
        onProgress: (Int) -> Unit = {}
    ): Result<ModelEntity> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanUrl = url.trim()
            require(cleanUrl.startsWith("https://") || cleanUrl.startsWith("http://")) {
                "URL must start with https:// or http://"
            }

            val urlFileName = cleanUrl.substringAfterLast('/').substringBefore('?')
                .takeIf { it.endsWith(".onnx", ignoreCase = true) }
                ?: if (pipelineType == TrainingRunEntity.PIPELINE_WAKE_WORD) {
                    "hello_max.onnx"
                } else {
                    "voice_verifier.onnx"
                }
            val safeName = sanitizeModelFileName(urlFileName)
            val tempFile = File(modelsDir, "dl_${System.currentTimeMillis()}_$safeName")

            try {
                val request = Request.Builder().url(cleanUrl).get().build()
                httpClient.newCall(request).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        throw IllegalStateException("Download failed with HTTP ${resp.code}")
                    }
                    val body = resp.body ?: throw IllegalStateException("Empty response body")
                    val totalBytes = body.contentLength()
                    var downloaded = 0L
                    BufferedInputStream(body.byteStream(), 32 * 1024).use { input ->
                        BufferedOutputStream(FileOutputStream(tempFile), 32 * 1024).use { out ->
                            val buf = ByteArray(16 * 1024)
                            while (true) {
                                val read = input.read(buf)
                                if (read <= 0) break
                                out.write(buf, 0, read)
                                downloaded += read
                                if (totalBytes > 0) {
                                    onProgress(((downloaded * 100L) / totalBytes).toInt().coerceIn(0, 100))
                                }
                            }
                            out.flush()
                        }
                    }
                }

                finalizeImportedFile(
                    tempFile = tempFile,
                    safeName = safeName,
                    pipelineType = pipelineType,
                    version = version,
                    wakePhrase = wakePhrase,
                    sourceLabel = "Downloaded"
                )
            } catch (t: Throwable) {
                if (tempFile.exists()) tempFile.delete()
                throw t
            }
        }
    }

    suspend fun importFromSafFolder(treeUri: Uri): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            val found = mutableListOf<Triple<Uri, String, String>>()
            val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
            scanSafTreeForOnnx(treeUri, rootDocId, depth = 0, out = found)

            var importedCount = 0
            for ((docUri, name, inferredPipeline) in found) {
                val res = importFromUri(
                    uri = docUri,
                    pipelineType = inferredPipeline,
                    version = "v1.0.0",
                    sourceLabel = "Drive SAF"
                )
                if (res.isSuccess) importedCount++
            }
            importedCount
        }
    }

    suspend fun testInference(id: String): Result<InferenceCheckResult> =
        withContext(Dispatchers.IO) {
            runCatching {
                val entity = dao.getById(id) ?: throw IllegalStateException("Model not found")
                OnnxModelValidator.runSanityInference(File(entity.filePath))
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

    private fun scanSafTreeForOnnx(
        treeUri: Uri,
        parentDocId: String,
        depth: Int,
        out: MutableList<Triple<Uri, String, String>>
    ) {
        if (depth > 3) return
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE
        )
        context.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
            while (cursor.moveToNext()) {
                val docId = cursor.getString(0) ?: continue
                val name = cursor.getString(1) ?: continue
                val mime = cursor.getString(2) ?: ""
                val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                    if (name.equals("models", ignoreCase = true) ||
                        name.equals("wake_word", ignoreCase = true) ||
                        name.equals("voice_verification", ignoreCase = true)
                    ) {
                        scanSafTreeForOnnx(treeUri, docId, depth + 1, out)
                    }
                } else if (name.endsWith(".onnx", ignoreCase = true)) {
                    val pipeline = if (name.contains("verif", ignoreCase = true) ||
                        name.contains("speaker", ignoreCase = true)
                    ) {
                        TrainingRunEntity.PIPELINE_VOICE_VERIFICATION
                    } else {
                        TrainingRunEntity.PIPELINE_WAKE_WORD
                    }
                    out += Triple(docUri, name, pipeline)
                }
            }
        }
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
