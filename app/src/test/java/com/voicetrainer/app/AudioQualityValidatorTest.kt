package com.voicetrainer.app

import com.voicetrainer.app.audio.AudioConfig
import com.voicetrainer.app.audio.AudioQualityValidator
import com.voicetrainer.app.audio.QualityStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class AudioQualityValidatorTest {

    @Test
    fun cleanOneSecondSpeechLevelSinePassesWithGoodStatus() {
        val count = AudioConfig.SAMPLE_RATE_HZ // 1 second
        val samples = ShortArray(count) { idx ->
            val t = idx.toDouble() / AudioConfig.SAMPLE_RATE_HZ
            (8_000.0 * sin(2.0 * PI * 440.0 * t)).toInt().toShort()
        }

        val report = AudioQualityValidator.analyzePcmSamples(samples)
        assertEquals(1_000L, report.durationMs)
        assertFalse(report.isTooShort)
        assertFalse(report.isTooQuiet)
        assertFalse(report.isClipping)
        assertEquals(QualityStatus.GOOD, report.status)
    }

    @Test
    fun silentSamplesFlaggedAsPoorAndTooQuiet() {
        val samples = ShortArray(AudioConfig.SAMPLE_RATE_HZ) { 0 }
        val report = AudioQualityValidator.analyzePcmSamples(samples)
        assertTrue(report.isTooQuiet)
        assertEquals(QualityStatus.POOR, report.status)
    }

    @Test
    fun clippedSamplesFlaggedAsClipping() {
        val samples = ShortArray(AudioConfig.SAMPLE_RATE_HZ) { Short.MAX_VALUE }
        val report = AudioQualityValidator.analyzePcmSamples(samples)
        assertTrue(report.isClipping)
        assertEquals(QualityStatus.WARNING, report.status)
    }

    @Test
    fun shortClipFlaggedAsTooShortAndPoor() {
        val samples = ShortArray(3_200) { 6_000 } // 200ms
        val report = AudioQualityValidator.analyzePcmSamples(samples)
        assertEquals(200L, report.durationMs)
        assertTrue(report.isTooShort)
        assertEquals(QualityStatus.POOR, report.status)
    }
}
