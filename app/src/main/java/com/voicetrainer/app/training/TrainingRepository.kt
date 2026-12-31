package com.voicetrainer.app.training

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.voicetrainer.app.data.TrainingRunDao
import com.voicetrainer.app.data.TrainingRunEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

/**
 * Manages manual Google Colab notebook export, training report import, and run history.
 */
class TrainingRepository(
    private val context: Context,
    private val dao: TrainingRunDao
) {
    fun observeTrainingRuns(): Flow<List<TrainingRunEntity>> = dao.observeAll()

    suspend fun importReportFromJson(jsonText: String): Result<TrainingRunEntity> =
        withContext(Dispatchers.IO) {
            runCatching {
                val entity = TrainingReportParser.parseReportJson(jsonText).getOrThrow()
                dao.upsert(entity)
                entity
            }
        }

    suspend fun importTrainingReportFromUri(uri: Uri): Result<TrainingRunEntity> =
        withContext(Dispatchers.IO) {
            runCatching {
                val jsonText = context.contentResolver.openInputStream(uri)
                    ?.bufferedReader(Charsets.UTF_8)
                    ?.use { it.readText() }
                    ?: throw IllegalStateException("Could not open selected report file")
                val entity = TrainingReportParser.parseReportJson(jsonText).getOrThrow()
                dao.upsert(entity)
                entity
            }
        }

    suspend fun exportNotebookToDownloads(assetFileName: String): Result<String> =
        withContext(Dispatchers.IO) {
            runCatching {
                val bytes = context.assets.open("colab/$assetFileName").use { it.readBytes() }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val values = ContentValues().apply {
                        put(MediaStore.MediaColumns.DISPLAY_NAME, assetFileName)
                        put(MediaStore.MediaColumns.MIME_TYPE, "application/json")
                        put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                    }
                    val resolver = context.contentResolver
                    val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                        ?: throw IllegalStateException("Could not create notebook in Downloads")
                    resolver.openOutputStream(uri)?.use { out ->
                        out.write(bytes)
                        out.flush()
                    } ?: throw IllegalStateException("Could not write notebook to Downloads")
                    "/sdcard/Download/$assetFileName"
                } else {
                    @Suppress("DEPRECATION")
                    val dir = Environment.getExternalStoragePublicDirectory(
                        Environment.DIRECTORY_DOWNLOADS
                    ).apply { mkdirs() }
                    val outFile = File(dir, assetFileName)
                    FileOutputStream(outFile).use { out ->
                        out.write(bytes)
                        out.flush()
                    }
                    outFile.absolutePath
                }
            }
        }

    suspend fun exportNotebookToUri(assetFileName: String, targetUri: Uri): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                val bytes = context.assets.open("colab/$assetFileName").use { it.readBytes() }
                context.contentResolver.openOutputStream(targetUri)?.use { out ->
                    out.write(bytes)
                    out.flush()
                } ?: throw IllegalStateException("Could not open destination URI")
                Unit
            }
        }

    companion object {
        const val NOTEBOOK_WAKE_WORD = "01_wake_word_openwakeword.ipynb"
        const val NOTEBOOK_VOICE_VERIFY = "02_personal_voice_verification.ipynb"
    }
}
