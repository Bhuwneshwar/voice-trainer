package com.voicetrainer.app

import com.voicetrainer.app.audio.QualityStatus
import com.voicetrainer.app.audio.SampleCategory
import com.voicetrainer.app.data.RecordingEntity
import com.voicetrainer.app.data.UploadRecordEntity
import com.voicetrainer.app.drive.DriveManifest
import com.voicetrainer.app.drive.DriveManifestCodec
import com.voicetrainer.app.drive.DriveManifestEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DriveManifestTest {

    private fun fakeRec(id: String, name: String, category: SampleCategory, sha: String) =
        RecordingEntity(
            id = id,
            fileName = name,
            filePath = "/tmp/$name",
            category = category.name,
            wakePhrase = if (category == SampleCategory.POSITIVE) "Hello Max" else "",
            environmentTag = "Normal",
            notes = "",
            durationMs = 1_000L,
            sizeBytes = 32_044L,
            sampleRateHz = 16_000,
            channels = 1,
            bitsPerSample = 16,
            rmsDbfs = -18.0,
            peakAmplitude = 12_000,
            qualityStatus = QualityStatus.GOOD.name,
            isValidWav = true,
            sha256 = sha,
            createdAtMs = 1_000L,
            updatedAtMs = 1_000L
        )

    @Test
    fun serializeAndParseRoundTripPreservesEntries() {
        val manifest = DriveManifest(
            schemaVersion = 1,
            updatedAtUtc = "2026-12-21T01:40:00Z",
            wakePhrase = "Hello Max",
            entries = listOf(
                DriveManifestEntry(
                    recordingId = "rec-1",
                    relativePath = "positive/hello_1.wav",
                    category = SampleCategory.POSITIVE.name,
                    fileName = "hello_1.wav",
                    sha256 = "abc123",
                    sizeBytes = 32_044L,
                    durationMs = 1_000L,
                    uploadedAtMs = 9_999L
                )
            )
        )

        val json = DriveManifestCodec.serialize(manifest)
        val parsed = DriveManifestCodec.parse(json)

        assertEquals("Hello Max", parsed.wakePhrase)
        assertEquals(1, parsed.entries.size)
        assertEquals("positive/hello_1.wav", parsed.entries[0].relativePath)
        assertEquals("abc123", parsed.entries[0].sha256)
        assertEquals(32_044L, parsed.entries[0].sizeBytes)
    }

    @Test
    fun buildSyncPlanSkipsDuplicatesAndRetriesFailedOnly() {
        val rec1 = fakeRec("r1", "pos1.wav", SampleCategory.POSITIVE, "hash1")
        val rec2 = fakeRec("r2", "neg1.wav", SampleCategory.NEGATIVE, "hash2")
        val rec3 = fakeRec("r3", "neg2.wav", SampleCategory.NEGATIVE, "hash3")

        val manifest = DriveManifest(
            wakePhrase = "Hello Max",
            entries = listOf(
                DriveManifestEntry(
                    recordingId = "r1",
                    relativePath = "positive/pos1.wav",
                    category = SampleCategory.POSITIVE.name,
                    fileName = "pos1.wav",
                    sha256 = "hash1",
                    sizeBytes = 32_044L,
                    durationMs = 1_000L,
                    uploadedAtMs = 1_000L
                )
            )
        )

        val localRecords = listOf(
            UploadRecordEntity(
                id = "t::r2",
                recordingId = "r2",
                targetKey = "t",
                fileName = "neg1.wav",
                category = SampleCategory.NEGATIVE.name,
                sha256 = "hash2",
                status = UploadRecordEntity.STATUS_FAILED,
                remoteFileId = "",
                errorMessage = "Timeout",
                attemptCount = 1,
                updatedAtMs = 2_000L
            )
        )

        val fullPlan = DriveManifestCodec.buildSyncPlan(
            localRecordings = listOf(rec1, rec2, rec3),
            remoteManifest = manifest,
            localUploadRecords = localRecords,
            retryFailedOnly = false
        )
        assertEquals(listOf("r2", "r3"), fullPlan.toUpload.map { it.id })
        assertEquals(listOf("r1"), fullPlan.skippedDuplicates.map { it.id })

        val retryPlan = DriveManifestCodec.buildSyncPlan(
            localRecordings = listOf(rec1, rec2, rec3),
            remoteManifest = manifest,
            localUploadRecords = localRecords,
            retryFailedOnly = true
        )
        assertEquals(listOf("r2"), retryPlan.toUpload.map { it.id })
        assertTrue(retryPlan.skippedDuplicates.map { it.id }.containsAll(listOf("r1", "r3")))
    }
}
