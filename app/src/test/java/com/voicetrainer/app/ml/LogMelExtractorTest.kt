package com.voicetrainer.app.ml

import com.voicetrainer.app.audio.WavFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

class LogMelExtractorTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun extractsExact64By151CmvnLogMelWithoutNaN() {
        val sr = LogMelExtractor.SAMPLE_RATE
        val pcm = ShortArray(LogMelExtractor.TARGET_SAMPLES) { i ->
            (sin(2.0 * PI * 440.0 * i / sr) * 18000.0).toInt().toShort()
        }

        val (features, frames) = LogMelExtractor.extractLogMelCmvn(pcm)
        assertEquals(151, frames)
        assertEquals(64 * 151, features.size)
        assertTrue(features.all { it.isFinite() })

        // Verify per-bin CMVN mean ~= 0 and std ~= 1 for non-constant bins
        val bin20Offset = 20 * frames
        val mean = (0 until frames).map { features[bin20Offset + it] }.average()
        val std = sqrt((0 until frames).map {
            val d = features[bin20Offset + it] - mean
            d * d
        }.sum() / (frames - 1))
        assertTrue("Expected mean near 0, got $mean", abs(mean) < 1e-3)
        assertTrue("Expected std near 1, got $std", abs(std - 1.0) < 1e-2)
    }

    @Test
    fun handlesSilenceAndReadsStandardWav() {
        val silence = ShortArray(16000)
        val (features, frames) = LogMelExtractor.extractLogMelCmvn(silence)
        assertEquals(151, frames)
        assertTrue(features.all { it.isFinite() })

        val samples = ShortArray(8000) { (it % 1000).toShort() }
        val pcmBytes = ByteBuffer.allocate(samples.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        samples.forEach { pcmBytes.putShort(it) }

        val wav = File(tempFolder.root, "sample.wav")
        wav.writeBytes(WavFormat.buildWavHeader(pcmBytes.array().size.toLong()) + pcmBytes.array())

        val readBack = LogMelExtractor.readWavPcm16Mono(wav)
        assertEquals(samples.size, readBack.size)
        assertEquals(samples[123], readBack[123])
    }
}
