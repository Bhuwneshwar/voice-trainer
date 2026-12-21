package com.voicetrainer.app

import com.voicetrainer.app.audio.QualityStatus
import com.voicetrainer.app.audio.SampleCategory
import com.voicetrainer.app.data.RecordingEntity
import com.voicetrainer.app.dataset.DatasetStatsCalculator
import org.junit.Assert.assertEquals
import org.junit.Test

class DatasetStatsCalculatorTest {

    private fun fakeRecording(
        id: String,
        category: SampleCategory,
        durationMs: Long,
        sizeBytes: Long,
        quality: QualityStatus = QualityStatus.GOOD,
        validWav: Boolean = true
    ) = RecordingEntity(
        id = id,
        fileName = "$id.wav",
        filePath = "/tmp/$id.wav",
        category = category.name,
        wakePhrase = if (category == SampleCategory.POSITIVE) "Hello Max" else "",
        environmentTag = "Normal",
        notes = "",
        durationMs = durationMs,
        sizeBytes = sizeBytes,
        sampleRateHz = 16_000,
        channels = 1,
        bitsPerSample = 16,
        rmsDbfs = -20.0,
        peakAmplitude = 10_000,
        qualityStatus = quality.name,
        isValidWav = validWav,
        sha256 = "0".repeat(64),
        createdAtMs = 1_000L,
        updatedAtMs = 1_000L
    )

    @Test
    fun computeAggregatesPositiveNegativeDurationsAndQuality() {
        val list = listOf(
            fakeRecording("1", SampleCategory.POSITIVE, 1_200L, 38_444L, QualityStatus.GOOD),
            fakeRecording("2", SampleCategory.POSITIVE, 800L, 25_644L, QualityStatus.WARNING),
            fakeRecording("3", SampleCategory.NEGATIVE, 3_000L, 96_044L, QualityStatus.GOOD)
        )

        val stats = DatasetStatsCalculator.compute(list)
        assertEquals(3, stats.totalCount)
        assertEquals(2, stats.positiveCount)
        assertEquals(1, stats.negativeCount)
        assertEquals(5_000L, stats.totalDurationMs)
        assertEquals(2_000L, stats.positiveDurationMs)
        assertEquals(3_000L, stats.negativeDurationMs)
        assertEquals(38_444L + 25_644L + 96_044L, stats.totalBytes)
        assertEquals(2, stats.goodQualityCount)
        assertEquals(1, stats.warningOrPoorCount)
        assertEquals(3, stats.validWavCount)
    }
}
