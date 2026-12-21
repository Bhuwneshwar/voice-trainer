package com.voicetrainer.app.audio

import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sqrt

enum class QualityStatus {
    GOOD,
    WARNING,
    POOR
}

data class AudioQualityReport(
    val durationMs: Long,
    val sampleCount: Long,
    val peakAmplitude: Int,
    val rmsDbfs: Double,
    val clippingRatio: Double,
    val isClipping: Boolean,
    val isTooQuiet: Boolean,
    val isTooShort: Boolean,
    val status: QualityStatus,
    val issues: List<String>
)

/**
 * Evaluates 16-bit mono 16 kHz PCM audio quality (duration, loudness, clipping, silence).
 */
object AudioQualityValidator {
    private const val CLIPPING_THRESHOLD = 32_400
    private const val CLIPPING_RATIO_WARNING = 0.01
    private const val TOO_QUIET_RMS_DBFS = -45.0
    private const val SILENT_PEAK_THRESHOLD = 150

    fun analyzeWavFile(wavFile: File): AudioQualityReport {
        val validation = WavFormat.validateWavFile(wavFile)
        if (!validation.isValid) {
            return AudioQualityReport(
                durationMs = validation.durationMs,
                sampleCount = 0L,
                peakAmplitude = 0,
                rmsDbfs = -96.0,
                clippingRatio = 0.0,
                isClipping = false,
                isTooQuiet = true,
                isTooShort = true,
                status = QualityStatus.POOR,
                issues = listOf(validation.errorMessage ?: "Invalid WAV file")
            )
        }

        var sampleCount = 0L
        var peak = 0
        var clippedCount = 0L
        var sumSquares = 0.0

        BufferedInputStream(FileInputStream(wavFile), 16 * 1024).use { input ->
            var skipped = 0L
            while (skipped < AudioConfig.WAV_HEADER_SIZE) {
                val s = input.skip(AudioConfig.WAV_HEADER_SIZE - skipped)
                if (s <= 0) break
                skipped += s
            }
            val buf = ByteArray(8192)
            while (true) {
                val bytesRead = input.read(buf)
                if (bytesRead <= 1) break
                val usableBytes = bytesRead - (bytesRead % 2)
                var i = 0
                while (i < usableBytes) {
                    val lo = buf[i].toInt() and 0xFF
                    val hi = buf[i + 1].toInt()
                    val sample = ((hi shl 8) or lo).toShort().toInt()
                    val absSample = abs(sample)
                    if (absSample > peak) peak = absSample
                    if (absSample >= CLIPPING_THRESHOLD) clippedCount++
                    sumSquares += sample.toDouble() * sample.toDouble()
                    sampleCount++
                    i += 2
                }
            }
        }

        return buildReport(
            sampleCount = sampleCount,
            peakAmplitude = peak,
            clippedCount = clippedCount,
            sumSquares = sumSquares
        )
    }

    fun analyzePcmSamples(samples: ShortArray): AudioQualityReport {
        var peak = 0
        var clippedCount = 0L
        var sumSquares = 0.0
        for (s in samples) {
            val v = s.toInt()
            val absSample = abs(v)
            if (absSample > peak) peak = absSample
            if (absSample >= CLIPPING_THRESHOLD) clippedCount++
            sumSquares += v.toDouble() * v.toDouble()
        }
        return buildReport(
            sampleCount = samples.size.toLong(),
            peakAmplitude = peak,
            clippedCount = clippedCount,
            sumSquares = sumSquares
        )
    }

    private fun buildReport(
        sampleCount: Long,
        peakAmplitude: Int,
        clippedCount: Long,
        sumSquares: Double
    ): AudioQualityReport {
        val durationMs = (sampleCount * 1000L) / AudioConfig.SAMPLE_RATE_HZ
        val rms = if (sampleCount > 0) sqrt(sumSquares / sampleCount.toDouble()) else 0.0
        val rmsDbfs = if (rms > 1.0) 20.0 * log10(rms / 32767.0) else -96.0
        val clippingRatio = if (sampleCount > 0) clippedCount.toDouble() / sampleCount.toDouble() else 0.0

        val isClipping = clippingRatio >= CLIPPING_RATIO_WARNING
        val isTooQuiet = rmsDbfs < TOO_QUIET_RMS_DBFS || peakAmplitude < SILENT_PEAK_THRESHOLD
        val isTooShort = durationMs < AudioConfig.MIN_VALID_DURATION_MS

        val issues = mutableListOf<String>()
        if (isTooShort) {
            issues += "Clip is shorter than ${AudioConfig.MIN_VALID_DURATION_MS} ms (${durationMs} ms)"
        }
        if (peakAmplitude < SILENT_PEAK_THRESHOLD) {
            issues += "Signal is near silence (peak $peakAmplitude / 32767)"
        } else if (isTooQuiet) {
            issues += "Level is very quiet (${"%.1f".format(rmsDbfs)} dBFS)"
        }
        if (isClipping) {
            issues += "Audio clipping detected (${"%.1f".format(clippingRatio * 100)}% clipped)"
        }

        val status = when {
            isTooShort || peakAmplitude < SILENT_PEAK_THRESHOLD -> QualityStatus.POOR
            isClipping || isTooQuiet -> QualityStatus.WARNING
            else -> QualityStatus.GOOD
        }

        return AudioQualityReport(
            durationMs = durationMs,
            sampleCount = sampleCount,
            peakAmplitude = peakAmplitude,
            rmsDbfs = rmsDbfs,
            clippingRatio = clippingRatio,
            isClipping = isClipping,
            isTooQuiet = isTooQuiet,
            isTooShort = isTooShort,
            status = status,
            issues = issues
        )
    }
}
