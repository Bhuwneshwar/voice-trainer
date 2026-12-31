package com.voicetrainer.app.autocollect

import com.voicetrainer.app.data.AutoClipEntity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class SpeechDetectorTest {
    @Test
    fun detectsSeparateBurstsIgnoresSingleSpikeAndFlushesTrailingSegment() = runBlocking {
        val frameSize = 512
        val probs = floatArrayOf(
            0.05f, 0.80f, 0.05f,                   // single high spike (ignored, onsetFrames=2)
            0.60f, 0.90f, 0.40f, 0.10f, 0.10f,     // burst 1 + brief dip (< offsetFrames=3) -> stays active
            0.70f, 0.05f, 0.05f, 0.05f,            // ends after 3 low frames
            0.05f, 0.50f, 0.65f, 0.85f             // trailing burst 2 flushed at EOF
        )
        var cursor = 0
        val segments = SpeechExtractor.detectSpeechSegments(
            totalSamples = probs.size.toLong() * frameSize,
            frameSize = frameSize,
            readFrame = { max ->
                if (cursor >= probs.size) {
                    null
                } else {
                    val start = cursor.toLong() * frameSize
                    cursor++
                    PcmChunk(ShortArray(max), max, start)
                }
            },
            vadProbability = { probs[cursor - 1] },
            vadHigh = 0.35f,
            vadLow = 0.15f,
            onsetFrames = 2,
            offsetFrames = 3
        )

        assertEquals(2, segments.size)
        // Burst 1: frames 3..8 inclusive -> samples [3*512, 9*512)
        assertEquals(SegmentMath.Interval(3L * frameSize, 9L * frameSize), segments[0].interval)
        assertEquals(0.90f, segments[0].confidence, 0.0001f)
        // Burst 2: frames 13..15 inclusive -> samples [13*512, 16*512)
        assertEquals(SegmentMath.Interval(13L * frameSize, 16L * frameSize), segments[1].interval)
        assertEquals(0.85f, segments[1].confidence, 0.0001f)
    }

    @Test
    fun classifySpeechBucketRoutesPossibleWakeWordToReview() {
        assertEquals(AutoClipEntity.BUCKET_SPEECH, SpeechExtractor.classifySpeechBucket(null))
        assertEquals(AutoClipEntity.BUCKET_SPEECH, SpeechExtractor.classifySpeechBucket(0.10f))
        assertEquals(AutoClipEntity.BUCKET_SPEECH, SpeechExtractor.classifySpeechBucket(0.349f))
        assertEquals(AutoClipEntity.BUCKET_REVIEW, SpeechExtractor.classifySpeechBucket(0.35f))
        assertEquals(AutoClipEntity.BUCKET_REVIEW, SpeechExtractor.classifySpeechBucket(0.92f))
        assertEquals(AutoClipEntity.BUCKET_SPEECH, SpeechExtractor.classifySpeechBucket(0.45f, threshold = 0.50f))
        assertEquals(AutoClipEntity.BUCKET_REVIEW, SpeechExtractor.classifySpeechBucket(0.50f, threshold = 0.50f))
    }
}
