package com.voicetrainer.app.autocollect

/**
 * Pure sample-index arithmetic for lossless extraction and splitting (16 kHz mono).
 */
object SegmentMath {
    const val SAMPLE_RATE = 16_000
    const val ONE_SECOND = 16_000L
    const val TEN_SECONDS = 160_000L
    const val TEN_MINUTES = 9_600_000L

    data class Interval(val startSample: Long, val endSample: Long) {
        val length: Long get() = endSample - startSample
    }

    fun expandWithPadding(
        detected: Interval,
        rawSampleCount: Long,
        paddingSamples: Long = ONE_SECOND
    ): Interval {
        val start = (detected.startSample - paddingSamples).coerceAtLeast(0)
        val end = (detected.endSample + paddingSamples).coerceAtMost(rawSampleCount)
        return Interval(start, maxOf(start, end))
    }

    fun splitToMaxDuration(interval: Interval, maxSamples: Long = TEN_SECONDS): List<Interval> {
        require(maxSamples > 0)
        if (interval.length <= 0) return emptyList()
        val result = mutableListOf<Interval>()
        var pos = interval.startSample
        while (pos < interval.endSample) {
            val end = minOf(pos + maxSamples, interval.endSample)
            result.add(Interval(pos, end))
            pos = end
        }
        return result
    }

    fun overlaps(a: Interval, b: Interval): Boolean =
        a.startSample < b.endSample && b.startSample < a.endSample

    fun durationMs(samples: Long): Long = samples * 1000L / SAMPLE_RATE
}
