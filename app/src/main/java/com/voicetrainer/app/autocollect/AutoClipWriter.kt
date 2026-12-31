package com.voicetrainer.app.autocollect

import com.voicetrainer.app.audio.WavFormat
import com.voicetrainer.app.data.AutoClipDao
import com.voicetrainer.app.data.AutoClipEntity
import com.voicetrainer.app.data.AutoRawRecordingEntity
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID

internal data class AutoClipMeta(
    val bucket: String,
    val detected: SegmentMath.Interval,
    val expanded: SegmentMath.Interval,
    val output: SegmentMath.Interval,
    val segmentIndex: Int,
    val partIndex: Int,
    val confidence: Float,
    val wakeWordScore: Float? = null,
    val yamnetTopLabel: String = "",
    val saveReason: String = ""
)

internal class AutoClipWriter(
    private val clipsBaseDir: File,
    private val clipDao: AutoClipDao,
    private val raw: AutoRawRecordingEntity
) {
    suspend fun write(pcm: ShortArray, meta: AutoClipMeta): AutoClipEntity {
        val folderName = when (meta.bucket) {
            AutoClipEntity.BUCKET_SPEECH -> "Speech"
            AutoClipEntity.BUCKET_NOISE -> "BackgroundNoise"
            else -> "Review"
        }
        val dir = File(clipsBaseDir, folderName).apply { mkdirs() }
        val prefix = meta.bucket.lowercase()
        val rawStem = raw.fileName.removeSuffix(".wav")
        val fileName = "${prefix}_${rawStem}_s%03d_p%02d.wav".format(meta.segmentIndex, meta.partIndex)
        val outFile = File(dir, fileName)

        val pcmBytes = ByteArray(pcm.size * 2)
        ByteBuffer.wrap(pcmBytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().put(pcm)
        val header = WavFormat.buildWavHeader(pcmBytes.size.toLong())
        BufferedOutputStream(FileOutputStream(outFile), 16 * 1024).use { out ->
            out.write(header)
            out.write(pcmBytes)
            out.flush()
        }

        val entity = AutoClipEntity(
            id = UUID.randomUUID().toString(),
            rawId = raw.id,
            fileName = fileName,
            filePath = outFile.absolutePath,
            bucket = meta.bucket,
            detectedStartSample = meta.detected.startSample,
            detectedEndSample = meta.detected.endSample,
            expandedStartSample = meta.expanded.startSample,
            expandedEndSample = meta.expanded.endSample,
            durationMs = SegmentMath.durationMs(pcm.size.toLong()),
            confidence = meta.confidence,
            wakeWordScore = meta.wakeWordScore,
            yamnetTopLabel = meta.yamnetTopLabel,
            saveReason = meta.saveReason,
            importedRecordingId = null,
            createdAtMs = System.currentTimeMillis()
        )
        clipDao.upsert(entity)
        return entity
    }
}
