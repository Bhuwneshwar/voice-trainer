package com.voicetrainer.app.training

import android.content.Context
import android.net.Uri
import com.voicetrainer.app.data.TrainingRunDao
import com.voicetrainer.app.data.TrainingRunEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext

/**
 * Manages training evaluation report imports and persisted run history.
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
}
