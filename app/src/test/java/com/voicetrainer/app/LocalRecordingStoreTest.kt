package com.voicetrainer.app

import com.voicetrainer.app.audio.AudioConfig
import com.voicetrainer.app.audio.SampleCategory
import com.voicetrainer.app.audio.WavFormat
import com.voicetrainer.app.storage.LocalRecordingStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class LocalRecordingStoreTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun createDummyWav(file: File, pcmBytes: Int = 32_000) {
        val pcm = File(tempFolder.root, "tmp_${System.nanoTime()}.pcm")
        pcm.writeBytes(ByteArray(pcmBytes) { 0x20 })
        WavFormat.writePcmFileToWav(pcm, file)
        pcm.delete()
    }

    @Test
    fun saveRenameAndDeleteRecordingAcrossCategories() {
        val store = LocalRecordingStore(tempFolder.root)
        val staged1 = store.createStagingWavFile()
        createDummyWav(staged1)

        val savedPos = store.saveStagedRecording(
            stagedWavFile = staged1,
            requestedName = "Hello Max Take 1!",
            category = SampleCategory.POSITIVE
        ).getOrThrow()

        assertEquals("Hello_Max_Take_1.wav", savedPos.fileName)
        assertEquals(SampleCategory.POSITIVE, savedPos.category)

        val staged2 = store.createStagingWavFile()
        createDummyWav(staged2)
        val savedNeg = store.saveStagedRecording(
            stagedWavFile = staged2,
            requestedName = "room_noise",
            category = SampleCategory.NEGATIVE
        ).getOrThrow()

        val counts = store.computeCounts()
        assertEquals(2, counts.totalCount)
        assertEquals(1, counts.positiveCount)
        assertEquals(1, counts.negativeCount)
        assertEquals(2L * (AudioConfig.WAV_HEADER_SIZE + 32_000L), counts.totalBytes)

        val renamed = store.renameRecording(savedPos, "hello_max_quiet").getOrThrow()
        assertEquals("hello_max_quiet.wav", renamed.fileName)

        assertTrue(store.deleteRecording(savedNeg))
        assertEquals(1, store.computeCounts().totalCount)
    }
}
