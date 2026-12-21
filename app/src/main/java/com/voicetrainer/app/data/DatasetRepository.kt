package com.voicetrainer.app.data

import android.content.Context
import com.voicetrainer.app.audio.AudioConfig
import com.voicetrainer.app.audio.AudioQualityValidator
import com.voicetrainer.app.audio.SampleCategory
import com.voicetrainer.app.audio.WavFormat
import com.voicetrainer.app.storage.FileHashUtil
import com.voicetrainer.app.storage.LocalRecordingStore
import com.voicetrainer.app.storage.SavedRecording
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/**
 * Single source of truth coordinating Room metadata and on-disk WAV files.
 */
class DatasetRepository(
    private val context: Context,
    private val dao: RecordingDao,
    private val uploadRecordDao: UploadRecordDao,
    private val store: LocalRecordingStore,
    private val preferences: AppPreferences
) {
    private val syncMutex = Mutex()

    fun observeAllRecordings(): Flow<List<RecordingEntity>> = dao.observeAll()

    fun observeRecording(id: String): Flow<RecordingEntity?> = dao.observeById(id)

    suspend fun getAllOnce(): List<RecordingEntity> = withContext(Dispatchers.IO) {
        dao.getAllOnce()
    }

    suspend fun syncDiskWithDatabase() = withContext(Dispatchers.IO) {
        syncMutex.withLock {
            val diskFiles = store.listRecordings()
            val diskPathSet = diskFiles.map { it.file.absolutePath }.toSet()

            val existingRows = dao.getAllOnce()
            for (row in existingRows) {
                if (row.filePath !in diskPathSet) {
                    dao.deleteById(row.id)
                }
            }

            for (diskRec in diskFiles) {
                val existing = dao.getByFilePath(diskRec.file.absolutePath)
                if (existing == null) {
                    val entity = buildEntityFromSaved(
                        id = UUID.randomUUID().toString(),
                        saved = diskRec,
                        wakePhrase = if (diskRec.category == SampleCategory.POSITIVE) {
                            preferences.wakePhrase.value
                        } else {
                            ""
                        },
                        environmentTag = "Unspecified",
                        notes = ""
                    )
                    dao.upsert(entity)
                }
            }
        }
    }

    suspend fun saveStagedRecording(
        stagedWavFile: File,
        requestedName: String,
        category: SampleCategory,
        environmentTag: String = "Normal",
        notes: String = "",
        reRecordTargetId: String? = null
    ): Result<RecordingEntity> = withContext(Dispatchers.IO) {
        runCatching {
            val existingTarget = if (reRecordTargetId != null) dao.getById(reRecordTargetId) else null
            val overwriteFile = existingTarget?.let { File(it.filePath) }

            val saved = store.saveStagedRecording(
                stagedWavFile = stagedWavFile,
                requestedName = requestedName,
                category = category,
                overwriteTarget = overwriteFile
            ).getOrThrow()

            val phrase = if (category == SampleCategory.POSITIVE) {
                preferences.wakePhrase.value
            } else {
                ""
            }

            val entity = if (existingTarget != null) {
                buildEntityFromSaved(
                    id = existingTarget.id,
                    saved = saved,
                    wakePhrase = phrase,
                    environmentTag = existingTarget.environmentTag.ifBlank { environmentTag },
                    notes = existingTarget.notes.ifBlank { notes },
                    createdAtOverride = existingTarget.createdAtMs
                )
            } else {
                buildEntityFromSaved(
                    id = UUID.randomUUID().toString(),
                    saved = saved,
                    wakePhrase = phrase,
                    environmentTag = environmentTag,
                    notes = notes
                )
            }

            dao.upsert(entity)
            entity
        }
    }

    suspend fun renameRecording(id: String, newName: String): Result<RecordingEntity> =
        withContext(Dispatchers.IO) {
            runCatching {
                val entity = dao.getById(id)
                    ?: throw IllegalStateException("Recording not found")
                val category = SampleCategory.valueOf(entity.category)
                val file = File(entity.filePath)
                val validation = WavFormat.validateWavFile(file)
                val quality = AudioQualityValidator.analyzeWavFile(file)
                val currentSaved = SavedRecording(
                    id = entity.id,
                    fileName = entity.fileName,
                    file = file,
                    category = category,
                    sizeBytes = file.length(),
                    createdAtMs = entity.createdAtMs,
                    wavValidation = validation,
                    qualityReport = quality
                )
                val renamed = store.renameRecording(currentSaved, newName).getOrThrow()
                val updated = entity.copy(
                    fileName = renamed.fileName,
                    filePath = renamed.file.absolutePath,
                    updatedAtMs = System.currentTimeMillis()
                )
                dao.upsert(updated)
                updated
            }
        }

    suspend fun switchCategory(id: String, newCategory: SampleCategory): Result<RecordingEntity> =
        withContext(Dispatchers.IO) {
            runCatching {
                val entity = dao.getById(id)
                    ?: throw IllegalStateException("Recording not found")
                if (entity.category == newCategory.name) return@runCatching entity

                val srcFile = File(entity.filePath)
                require(srcFile.exists()) { "Audio file missing on disk" }

                val targetDir = store.categoryDir(newCategory)
                var destFile = File(targetDir, entity.fileName)
                if (destFile.exists()) {
                    val base = entity.fileName.removeSuffix(".wav")
                    var counter = 1
                    while (destFile.exists()) {
                        destFile = File(targetDir, "${base}_$counter.wav")
                        counter++
                    }
                }

                if (!srcFile.renameTo(destFile)) {
                    srcFile.copyTo(destFile, overwrite = false)
                    srcFile.delete()
                }

                val updated = entity.copy(
                    fileName = destFile.name,
                    filePath = destFile.absolutePath,
                    category = newCategory.name,
                    wakePhrase = if (newCategory == SampleCategory.POSITIVE) {
                        entity.wakePhrase.ifBlank { preferences.wakePhrase.value }
                    } else {
                        ""
                    },
                    updatedAtMs = System.currentTimeMillis()
                )
                dao.upsert(updated)
                updated
            }
        }

    suspend fun updateMetadata(
        id: String,
        environmentTag: String,
        notes: String,
        wakePhrase: String
    ): Result<RecordingEntity> = withContext(Dispatchers.IO) {
        runCatching {
            val entity = dao.getById(id)
                ?: throw IllegalStateException("Recording not found")
            val updated = entity.copy(
                environmentTag = environmentTag.trim().ifBlank { "Unspecified" },
                notes = notes.trim(),
                wakePhrase = if (entity.category == SampleCategory.POSITIVE.name) {
                    wakePhrase.trim().ifBlank { preferences.wakePhrase.value }
                } else {
                    ""
                },
                updatedAtMs = System.currentTimeMillis()
            )
            dao.upsert(updated)
            updated
        }
    }

    suspend fun deleteRecording(id: String): Boolean = withContext(Dispatchers.IO) {
        val entity = dao.getById(id) ?: return@withContext false
        val file = File(entity.filePath)
        val fileDeleted = !file.exists() || file.delete()
        if (fileDeleted) {
            dao.deleteById(id)
            uploadRecordDao.deleteForRecording(id)
        }
        fileDeleted
    }

    private fun buildEntityFromSaved(
        id: String,
        saved: SavedRecording,
        wakePhrase: String,
        environmentTag: String,
        notes: String,
        createdAtOverride: Long? = null
    ): RecordingEntity {
        val now = System.currentTimeMillis()
        val sha256 = FileHashUtil.sha256Hex(saved.file)
        return RecordingEntity(
            id = id,
            fileName = saved.fileName,
            filePath = saved.file.absolutePath,
            category = saved.category.name,
            wakePhrase = wakePhrase,
            environmentTag = environmentTag,
            notes = notes,
            durationMs = saved.wavValidation.durationMs,
            sizeBytes = saved.sizeBytes,
            sampleRateHz = if (saved.wavValidation.sampleRateHz > 0) {
                saved.wavValidation.sampleRateHz
            } else {
                AudioConfig.SAMPLE_RATE_HZ
            },
            channels = if (saved.wavValidation.channels > 0) {
                saved.wavValidation.channels
            } else {
                AudioConfig.CHANNEL_COUNT
            },
            bitsPerSample = if (saved.wavValidation.bitsPerSample > 0) {
                saved.wavValidation.bitsPerSample
            } else {
                AudioConfig.BITS_PER_SAMPLE
            },
            rmsDbfs = saved.qualityReport.rmsDbfs,
            peakAmplitude = saved.qualityReport.peakAmplitude,
            qualityStatus = saved.qualityReport.status.name,
            isValidWav = saved.wavValidation.isValid,
            sha256 = sha256,
            createdAtMs = createdAtOverride ?: saved.createdAtMs,
            updatedAtMs = now
        )
    }
}
