package com.voicetrainer.app.autocollect

import android.content.Context
import com.voicetrainer.app.audio.SampleCategory
import com.voicetrainer.app.data.AutoClipDao
import com.voicetrainer.app.data.AutoClipEntity
import com.voicetrainer.app.data.AutoRawRecordingDao
import com.voicetrainer.app.data.AutoRawRecordingEntity
import com.voicetrainer.app.data.DatasetRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/**
 * Manages app-private auto-collected raw WAVs, extracted staging clips,
 * bucket reassignment, manual cleanup, and safe import into Voice Trainer's NEGATIVE dataset.
 * Never auto-classifies any clip as POSITIVE.
 */
class AutoCollectRepository(
    context: Context,
    private val rawDao: AutoRawRecordingDao,
    private val clipDao: AutoClipDao,
    private val datasetRepository: DatasetRepository
) {
    val rootDir: File = File(context.filesDir, "auto_collect").apply { mkdirs() }
    val rawDir: File = File(rootDir, "Raw").apply { mkdirs() }
    val extractedDir: File = File(rootDir, "Extracted").apply { mkdirs() }

    fun observeRawRecordings(): Flow<List<AutoRawRecordingEntity>> = rawDao.observeAll()

    fun observeClips(): Flow<List<AutoClipEntity>> = clipDao.observeAll()

    suspend fun recordCompletedRaw(segment: RawSegment): AutoRawRecordingEntity =
        withContext(Dispatchers.IO) {
            val entity = AutoRawRecordingEntity(
                id = UUID.randomUUID().toString(),
                fileName = segment.fileName,
                filePath = segment.filePath,
                sampleCount = segment.sampleCount,
                status = AutoRawRecordingEntity.STATUS_RECORDED,
                startedAtMs = segment.startedAtMs,
                endedAtMs = segment.endedAtMs
            )
            rawDao.upsert(entity)
            entity
        }

    suspend fun moveClipBucket(clipId: String, newBucket: String) = withContext(Dispatchers.IO) {
        clipDao.updateBucket(clipId, newBucket)
    }

    suspend fun deleteClip(clipId: String) = withContext(Dispatchers.IO) {
        val clip = clipDao.getById(clipId) ?: return@withContext
        val file = File(clip.filePath)
        if (file.exists()) file.delete()
        clipDao.deleteById(clipId)
    }

    suspend fun deleteRawRecording(rawId: String) = withContext(Dispatchers.IO) {
        val raw = rawDao.getById(rawId) ?: return@withContext
        val file = File(raw.filePath)
        if (file.exists()) file.delete()
        rawDao.deleteById(rawId)
    }

    suspend fun importClipToNegative(clip: AutoClipEntity): Result<String> =
        withContext(Dispatchers.IO) {
            runCatching {
                val srcFile = File(clip.filePath)
                require(srcFile.exists()) { "Clip file missing: ${clip.fileName}" }
                if (clip.importedRecordingId != null) {
                    return@runCatching clip.importedRecordingId
                }
                val tempCopy = File(extractedDir, "import_${System.currentTimeMillis()}_${clip.fileName}")
                try {
                    srcFile.copyTo(tempCopy, overwrite = true)

                    val envTag = when (clip.bucket) {
                        AutoClipEntity.BUCKET_NOISE -> {
                            val label = clip.yamnetTopLabel.ifBlank { "Ambient" }.take(24)
                            "Auto-Noise: $label"
                        }
                        else -> "Auto-Speech"
                    }
                    val reqName = "neg_${clip.fileName.removeSuffix(".wav")}"
                    val saved = datasetRepository.saveStagedRecording(
                        stagedWavFile = tempCopy,
                        requestedName = reqName,
                        category = SampleCategory.NEGATIVE,
                        environmentTag = envTag,
                        notes = "Auto-collected (${clip.saveReason}, conf=${"%.2f".format(clip.confidence)})"
                    ).getOrThrow()
                    clipDao.markImported(clip.id, saved.id)
                    saved.id
                } finally {
                    if (tempCopy.exists()) tempCopy.delete()
                }
            }
        }

    suspend fun importAllCleanToNegative(
        buckets: List<String>,
        minConfidence: Float = 0f,
        strictGreaterThan: Boolean = false
    ): Int =
        withContext(Dispatchers.IO) {
            val safeBuckets = buckets.filter {
                it == AutoClipEntity.BUCKET_SPEECH || it == AutoClipEntity.BUCKET_NOISE
            }
            if (safeBuckets.isEmpty()) return@withContext 0
            val candidates = selectCleanImportCandidates(
                clips = clipDao.getUnimportedByBuckets(safeBuckets),
                minConfidence = minConfidence,
                strictGreaterThan = strictGreaterThan
            )
            var count = 0
            for (clip in candidates) {
                if (importClipToNegative(clip).isSuccess) count++
            }
            count
        }

    suspend fun deleteUnimportedClips(buckets: List<String>): Int =
        withContext(Dispatchers.IO) {
            if (buckets.isEmpty()) return@withContext 0
            val targets = clipDao.getUnimportedByBuckets(buckets)
            if (targets.isEmpty()) return@withContext 0
            for (clip in targets) {
                val file = File(clip.filePath)
                if (file.exists()) file.delete()
            }
            clipDao.deleteUnimportedByBuckets(buckets)
        }

    companion object {
        fun matchesConfidence(
            confidence: Float,
            minConfidence: Float,
            strictGreaterThan: Boolean
        ): Boolean {
            return if (strictGreaterThan) {
                confidence > minConfidence
            } else {
                confidence >= minConfidence
            }
        }

        fun selectCleanImportCandidates(
            clips: List<AutoClipEntity>,
            minConfidence: Float = 0f,
            strictGreaterThan: Boolean = false
        ): List<AutoClipEntity> {
            return clips.filter { clip ->
                clip.importedRecordingId == null &&
                    (clip.bucket == AutoClipEntity.BUCKET_SPEECH || clip.bucket == AutoClipEntity.BUCKET_NOISE) &&
                    matchesConfidence(clip.confidence, minConfidence, strictGreaterThan)
            }
        }
    }
}
