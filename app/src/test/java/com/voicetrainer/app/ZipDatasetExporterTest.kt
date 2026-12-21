package com.voicetrainer.app

import com.voicetrainer.app.audio.QualityStatus
import com.voicetrainer.app.audio.SampleCategory
import com.voicetrainer.app.audio.WavFormat
import com.voicetrainer.app.data.RecordingEntity
import com.voicetrainer.app.storage.FileHashUtil
import com.voicetrainer.app.storage.ZipDatasetExporter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipInputStream

class ZipDatasetExporterTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun createWav(name: String): File {
        val pcm = File(tempFolder.root, "$name.pcm")
        pcm.writeBytes(ByteArray(16_000) { 0x15 })
        val wav = File(tempFolder.root, "$name.wav")
        WavFormat.writePcmFileToWav(pcm, wav)
        pcm.delete()
        return wav
    }

    @Test
    fun exportToStreamBundlesCategoryFoldersAndManifestJson() {
        val posWav = createWav("pos_1")
        val negWav = createWav("neg_1")

        val entities = listOf(
            RecordingEntity(
                id = "id-pos-1",
                fileName = posWav.name,
                filePath = posWav.absolutePath,
                category = SampleCategory.POSITIVE.name,
                wakePhrase = "Hello Max",
                environmentTag = "Normal",
                notes = "Clear take",
                durationMs = 500L,
                sizeBytes = posWav.length(),
                sampleRateHz = 16_000,
                channels = 1,
                bitsPerSample = 16,
                rmsDbfs = -18.0,
                peakAmplitude = 12_000,
                qualityStatus = QualityStatus.GOOD.name,
                isValidWav = true,
                sha256 = FileHashUtil.sha256Hex(posWav),
                createdAtMs = 1_000L,
                updatedAtMs = 1_000L
            ),
            RecordingEntity(
                id = "id-neg-1",
                fileName = negWav.name,
                filePath = negWav.absolutePath,
                category = SampleCategory.NEGATIVE.name,
                wakePhrase = "",
                environmentTag = "Background Noise",
                notes = "",
                durationMs = 500L,
                sizeBytes = negWav.length(),
                sampleRateHz = 16_000,
                channels = 1,
                bitsPerSample = 16,
                rmsDbfs = -32.0,
                peakAmplitude = 4_000,
                qualityStatus = QualityStatus.GOOD.name,
                isValidWav = true,
                sha256 = FileHashUtil.sha256Hex(negWav),
                createdAtMs = 2_000L,
                updatedAtMs = 2_000L
            )
        )

        val baos = ByteArrayOutputStream()
        val summary = ZipDatasetExporter.exportToStream(entities, "Hello Max", baos)
        assertEquals(2, summary.exportedCount)
        assertEquals(1, summary.positiveCount)
        assertEquals(1, summary.negativeCount)
        assertEquals(0, summary.skippedMissingCount)

        val entryNames = mutableListOf<String>()
        var manifestText = ""
        ZipInputStream(ByteArrayInputStream(baos.toByteArray())).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                entryNames += entry.name
                if (entry.name == "manifest.json") {
                    manifestText = zis.readBytes().toString(Charsets.UTF_8)
                }
                zis.closeEntry()
            }
        }

        assertTrue("positive/pos_1.wav" in entryNames)
        assertTrue("negative/neg_1.wav" in entryNames)
        assertTrue("manifest.json" in entryNames)
        assertTrue(manifestText.contains("\"wake_phrase\": \"Hello Max\""))
        assertTrue(manifestText.contains("\"positive\": 1"))
        assertTrue(manifestText.contains("\"negative\": 1"))
    }
}
