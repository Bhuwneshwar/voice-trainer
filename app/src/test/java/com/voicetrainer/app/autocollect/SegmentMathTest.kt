package com.voicetrainer.app.autocollect

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SegmentMathTest {
    @Test
    fun expandWithPaddingClampsToFileBounds() {
        val rawLength = 50_000L
        val nearStart = SegmentMath.expandWithPadding(SegmentMath.Interval(4_000L, 12_000L), rawLength)
        assertEquals(0L, nearStart.startSample)
        assertEquals(28_000L, nearStart.endSample)

        val nearEnd = SegmentMath.expandWithPadding(SegmentMath.Interval(40_000L, 48_000L), rawLength)
        assertEquals(24_000L, nearEnd.startSample)
        assertEquals(50_000L, nearEnd.endSample)
    }

    @Test
    fun splitToMaxDurationPreservesExactSampleCountWithoutGaps() {
        val interval = SegmentMath.Interval(1_000L, 351_000L) // 350,000 samples
        val parts = SegmentMath.splitToMaxDuration(interval, SegmentMath.TEN_SECONDS)
        assertEquals(3, parts.size)
        assertEquals(SegmentMath.Interval(1_000L, 161_000L), parts[0])
        assertEquals(SegmentMath.Interval(161_000L, 321_000L), parts[1])
        assertEquals(SegmentMath.Interval(321_000L, 351_000L), parts[2])
        assertEquals(350_000L, parts.sumOf { it.length })
    }

    @Test
    fun overlapsUsesHalfOpenIntervals() {
        val a = SegmentMath.Interval(100L, 200L)
        assertFalse(SegmentMath.overlaps(a, SegmentMath.Interval(200L, 300L)))
        assertFalse(SegmentMath.overlaps(a, SegmentMath.Interval(0L, 100L)))
        assertTrue(SegmentMath.overlaps(a, SegmentMath.Interval(199L, 250L)))
    }

    @Test
    fun durationMsMatches16kHz() {
        assertEquals(1_000L, SegmentMath.durationMs(SegmentMath.ONE_SECOND))
        assertEquals(10_000L, SegmentMath.durationMs(SegmentMath.TEN_SECONDS))
        assertEquals(600_000L, SegmentMath.durationMs(SegmentMath.TEN_MINUTES))
    }
}
