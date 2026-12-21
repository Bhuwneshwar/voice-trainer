package com.voicetrainer.app

import com.voicetrainer.app.audio.AudioConfig
import com.voicetrainer.app.audio.WavFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class WavFormatTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun buildWavHeaderProducesValid16kMono16BitPcmHeader() {
        val pcmBytes = 32_000L // 1 second at 16 kHz mono 16-bit
        val header = WavFormat.buildWavHeader(pcmBytes)
        assertEquals(AudioConfig.WAV_HEADER_SIZE, header.size)

        val parsed = WavFormat.parseAndValidateHeader(
            headerBytes = header,
            actualFileBytes = AudioConfig.WAV_HEADER_SIZE + pcmBytes
        )
        assertTrue(parsed.isValid)
        assertEquals(16_000, parsed.sampleRateHz)
        assertEquals(1, parsed.channels)
        assertEquals(16, parsed.bitsPerSample)
        assertEquals(32_000L, parsed.dataBytes)
        assertEquals(1_000L, parsed.durationMs)
    }

    @Test
    fun rejectNon16kOrStereoHeader() {
        val stereo44k = WavFormat.buildWavHeader(
            pcmDataSizeBytes = 176_400L,
            sampleRateHz = 44_100,
            channels = 2,
            bitsPerSample = 16
        )
        val parsed = WavFormat.parseAndValidateHeader(stereo44k)
        assertFalse(parsed.isValid)
        assertTrue(parsed.errorMessage.orEmpty().contains("16000"))
        assertTrue(parsed.errorMessage.orEmpty().contains("mono"))
    }

    @Test
    fun writePcmFileToWavProducesValidPlayableFile() {
        val pcm = File(tempFolder.root, "sample.pcm")
        // 0.5 seconds of PCM = 16,000 bytes
        pcm.writeBytes(ByteArray(16_000) { 0x10 })
        val wav = File(tempFolder.root, "sample.wav")

        val result = WavFormat.writePcmFileToWav(pcm, wav)
        assertTrue(result.isValid)
        assertEquals(44L + 16_000L, wav.length())
        assertEquals(500L, result.durationMs)
    }
}
