package com.voicetrainer.app.audio

/**
 * Standard audio recording and dataset format constants required by openWakeWord
 * and personal voice verification pipelines.
 */
object AudioConfig {
    const val SAMPLE_RATE_HZ = 16_000
    const val CHANNEL_COUNT = 1
    const val BITS_PER_SAMPLE = 16
    const val BYTES_PER_SAMPLE = BITS_PER_SAMPLE / 8
    const val BYTE_RATE = SAMPLE_RATE_HZ * CHANNEL_COUNT * BYTES_PER_SAMPLE
    const val BLOCK_ALIGN = CHANNEL_COUNT * BYTES_PER_SAMPLE
    const val WAV_HEADER_SIZE = 44

    const val MIN_VALID_DURATION_MS = 400L
    const val RECOMMENDED_MAX_DURATION_MS = 10_000L
    const val DEFAULT_WAKE_PHRASE = "Hello Max"
}

/**
 * Explicit user-selected dataset category. Never auto-assigned to POSITIVE.
 */
enum class SampleCategory(val folderName: String, val displayName: String) {
    POSITIVE("positive", "Positive (Wake Phrase)"),
    NEGATIVE("negative", "Negative (Speech / Noise)")
}
