package com.voicetrainer.app.autocollect

import com.voicetrainer.app.data.AutoClipEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoCollectFilterTest {
    @Test
    fun matchesConfidenceHandlesStrictGreaterThanAndInclusiveThresholds() {
        // Strict >90%
        assertFalse(AutoCollectRepository.matchesConfidence(0.90f, 0.90f, strictGreaterThan = true))
        assertTrue(AutoCollectRepository.matchesConfidence(0.901f, 0.90f, strictGreaterThan = true))
        assertTrue(AutoCollectRepository.matchesConfidence(0.97f, 0.90f, strictGreaterThan = true))

        // Inclusive >=70% (Noise) and >=75%
        assertFalse(AutoCollectRepository.matchesConfidence(0.699f, 0.70f, strictGreaterThan = false))
        assertTrue(AutoCollectRepository.matchesConfidence(0.70f, 0.70f, strictGreaterThan = false))
        assertFalse(AutoCollectRepository.matchesConfidence(0.749f, 0.75f, strictGreaterThan = false))
        assertTrue(AutoCollectRepository.matchesConfidence(0.75f, 0.75f, strictGreaterThan = false))

        // All
        assertTrue(AutoCollectRepository.matchesConfidence(0.0f, 0.0f, strictGreaterThan = false))
    }

    @Test
    fun selectCleanImportCandidatesExcludesReviewImportedAndLowConfidence() {
        val clips = listOf(
            sampleClip("sp_hi", AutoClipEntity.BUCKET_SPEECH, 0.95f),
            sampleClip("sp_edge", AutoClipEntity.BUCKET_SPEECH, 0.90f),
            sampleClip("sp_imp", AutoClipEntity.BUCKET_SPEECH, 0.98f, importedId = "rec_1"),
            sampleClip("no_hi", AutoClipEntity.BUCKET_NOISE, 0.92f),
            sampleClip("no_70", AutoClipEntity.BUCKET_NOISE, 0.70f),
            sampleClip("rev_hi", AutoClipEntity.BUCKET_REVIEW, 0.99f)
        )

        val above90 = AutoCollectRepository.selectCleanImportCandidates(
            clips = clips,
            minConfidence = 0.90f,
            strictGreaterThan = true
        )
        assertEquals(listOf("sp_hi", "no_hi"), above90.map { it.id })

        val atLeast70 = AutoCollectRepository.selectCleanImportCandidates(
            clips = clips,
            minConfidence = 0.70f,
            strictGreaterThan = false
        )
        assertEquals(listOf("sp_hi", "sp_edge", "no_hi", "no_70"), atLeast70.map { it.id })
    }

    private fun sampleClip(
        id: String,
        bucket: String,
        confidence: Float,
        importedId: String? = null
    ) = AutoClipEntity(
        id = id,
        rawId = "raw_1",
        fileName = "$id.wav",
        filePath = "/tmp/$id.wav",
        bucket = bucket,
        detectedStartSample = 0L,
        detectedEndSample = 16_000L,
        expandedStartSample = 0L,
        expandedEndSample = 16_000L,
        durationMs = 1_000L,
        confidence = confidence,
        importedRecordingId = importedId,
        createdAtMs = 1L
    )
}
