package com.voicetrainer.app.dataset

import com.voicetrainer.app.audio.QualityStatus
import com.voicetrainer.app.audio.SampleCategory
import com.voicetrainer.app.data.RecordingEntity

data class DatasetStatistics(
    val totalCount: Int = 0,
    val positiveCount: Int = 0,
    val negativeCount: Int = 0,
    val totalDurationMs: Long = 0L,
    val positiveDurationMs: Long = 0L,
    val negativeDurationMs: Long = 0L,
    val averageDurationMs: Long = 0L,
    val totalBytes: Long = 0L,
    val validWavCount: Int = 0,
    val goodQualityCount: Int = 0,
    val warningOrPoorCount: Int = 0
)

/**
 * Computes summary statistics across positive/negative dataset recordings.
 */
object DatasetStatsCalculator {
    fun compute(recordings: List<RecordingEntity>): DatasetStatistics {
        if (recordings.isEmpty()) return DatasetStatistics()

        var posCount = 0
        var negCount = 0
        var totalDur = 0L
        var posDur = 0L
        var negDur = 0L
        var totalBytes = 0L
        var validWav = 0
        var goodCount = 0
        var warnPoorCount = 0

        for (rec in recordings) {
            totalDur += rec.durationMs
            totalBytes += rec.sizeBytes
            if (rec.isValidWav) validWav++
            if (rec.qualityStatus == QualityStatus.GOOD.name) {
                goodCount++
            } else {
                warnPoorCount++
            }
            if (rec.category == SampleCategory.POSITIVE.name) {
                posCount++
                posDur += rec.durationMs
            } else {
                negCount++
                negDur += rec.durationMs
            }
        }

        return DatasetStatistics(
            totalCount = recordings.size,
            positiveCount = posCount,
            negativeCount = negCount,
            totalDurationMs = totalDur,
            positiveDurationMs = posDur,
            negativeDurationMs = negDur,
            averageDurationMs = totalDur / recordings.size,
            totalBytes = totalBytes,
            validWavCount = validWav,
            goodQualityCount = goodCount,
            warningOrPoorCount = warnPoorCount
        )
    }
}
