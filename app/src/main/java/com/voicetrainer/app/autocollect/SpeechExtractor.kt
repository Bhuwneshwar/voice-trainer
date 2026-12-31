package com.voicetrainer.app.autocollect

import com.voicetrainer.app.data.AutoClipDao
import com.voicetrainer.app.data.AutoClipEntity
import com.voicetrainer.app.data.AutoRawRecordingEntity
import java.io.File

data class DetectedSpeech(
    val interval: SegmentMath.Interval,
    val confidence: Float
)

/**
 * Pass 1: extracts speech segments from an immutable raw WAV via Silero VAD V5 ONNX.
 * - Independent segments (never merged), ±1 s padding clamped to boundaries, <= 10 s chunks.
 * - Optional wake-word leakage guard: if [wakeWordScorer] scores >= [wakeLeakThreshold],
 *   routes the clip to [AutoClipEntity.BUCKET_REVIEW] so wake phrases never poison negative data.
 */
class SpeechExtractor(
    private val silero: SileroVad,
    private val clipsBaseDir: File,
    private val clipDao: AutoClipDao,
    private val vadHigh: Float = 0.35f,
    private val vadLow: Float = 0.15f,
    private val onsetFrames: Int = 2,
    private val offsetFrames: Int = 10,
    private val wakeLeakThreshold: Float = 0.35f
) {
    suspend fun process(
        raw: AutoRawRecordingEntity,
        wakeWordScorer: ((ShortArray) -> Float?)? = null,
        shouldStop: () -> Boolean = { false },
        onProgress: suspend (Int) -> Unit = {}
    ): List<SegmentMath.Interval> {
        val file = File(raw.filePath)
        if (!file.exists()) throw IllegalStateException("Raw file missing: ${raw.fileName}")

        silero.awaitReady()
        silero.resetState()

        val detected = mutableListOf<DetectedSpeech>()
        WavPcmReader(file).use { reader ->
            detected += detectSpeechSegments(
                totalSamples = reader.totalSamples,
                frameSize = SileroVad.FRAME_SAMPLES,
                readFrame = { maxSamples -> reader.readNext(maxSamples) },
                vadProbability = { frame -> silero.processOrThrow(frame) },
                vadHigh = vadHigh,
                vadLow = vadLow,
                onsetFrames = onsetFrames,
                offsetFrames = offsetFrames,
                shouldStop = shouldStop,
                onProgress = onProgress
            )
            if (shouldStop()) return emptyList()
        }

        val writer = AutoClipWriter(clipsBaseDir, clipDao, raw)
        WavPcmReader(file).use { reader ->
            detected.forEachIndexed { index, speech ->
                if (shouldStop()) return emptyList()
                val interval = speech.interval
                val expanded = SegmentMath.expandWithPadding(interval, reader.totalSamples)
                val parts = SegmentMath.splitToMaxDuration(expanded)
                parts.forEachIndexed { partIndex, part ->
                    if (shouldStop()) return emptyList()
                    val pcm = reader.readRange(part.startSample, part.endSample) ?: return@forEachIndexed
                    val wakeScore = wakeWordScorer?.invoke(pcm)
                    val bucket = classifySpeechBucket(wakeScore, wakeLeakThreshold)
                    val reason = if (bucket == AutoClipEntity.BUCKET_REVIEW) {
                        "possible_wake_word_leak"
                    } else {
                        "silero_vad_speech"
                    }
                    writer.write(
                        pcm = pcm,
                        meta = AutoClipMeta(
                            bucket = bucket,
                            detected = interval,
                            expanded = expanded,
                            output = part,
                            segmentIndex = index + 1,
                            partIndex = partIndex + 1,
                            confidence = speech.confidence,
                            wakeWordScore = wakeScore,
                            saveReason = reason
                        )
                    )
                }
            }
        }
        return detected.map { it.interval }
    }

    companion object {
        fun classifySpeechBucket(wakeWordScore: Float?, threshold: Float = 0.35f): String {
            return if (wakeWordScore != null && wakeWordScore >= threshold) {
                AutoClipEntity.BUCKET_REVIEW
            } else {
                AutoClipEntity.BUCKET_SPEECH
            }
        }

        internal suspend fun detectSpeechSegments(
            totalSamples: Long,
            frameSize: Int,
            readFrame: (Int) -> PcmChunk?,
            vadProbability: (ShortArray) -> Float,
            vadHigh: Float,
            vadLow: Float,
            onsetFrames: Int,
            offsetFrames: Int,
            shouldStop: () -> Boolean = { false },
            onProgress: suspend (Int) -> Unit = {}
        ): List<DetectedSpeech> {
            val detected = mutableListOf<DetectedSpeech>()
            var active = false
            var candidateStartSample = 0L
            var startSample = 0L
            var lastSpeechEndSample = 0L
            var candidatePeakProb = 0f
            var peakProb = 0f
            var above = 0
            var below = 0
            var framesRead = 0L
            var lastReportedPct = -1
            val totalFrames = maxOf(1L, (totalSamples + frameSize - 1) / frameSize)

            while (!shouldStop()) {
                val chunk = readFrame(frameSize) ?: break
                val frame = if (chunk.length == frameSize) {
                    chunk.pcm
                } else {
                    chunk.pcm.copyOf(frameSize).also { it.fill(0, chunk.length, frameSize) }
                }
                framesRead++
                val prob = vadProbability(frame)
                val high = prob >= vadHigh
                val low = prob <= vadLow
                val frameEnd = minOf(chunk.startSample + chunk.length, totalSamples)

                if (!active) {
                    if (high) {
                        if (above == 0) {
                            candidateStartSample = chunk.startSample
                            candidatePeakProb = prob
                        } else {
                            candidatePeakProb = maxOf(candidatePeakProb, prob)
                        }
                        above++
                        if (above >= onsetFrames) {
                            active = true
                            startSample = candidateStartSample
                            lastSpeechEndSample = frameEnd
                            peakProb = candidatePeakProb
                            above = 0
                            below = 0
                            candidatePeakProb = 0f
                        }
                    } else {
                        above = 0
                        candidatePeakProb = 0f
                    }
                } else {
                    peakProb = maxOf(peakProb, prob)
                    if (low) {
                        below++
                        if (below >= offsetFrames) {
                            val endSample = maxOf(startSample, lastSpeechEndSample)
                            if (endSample > startSample) {
                                detected.add(DetectedSpeech(SegmentMath.Interval(startSample, endSample), peakProb))
                            }
                            active = false
                            above = 0
                            below = 0
                            peakProb = 0f
                            candidatePeakProb = 0f
                        }
                    } else {
                        below = 0
                        lastSpeechEndSample = frameEnd
                    }
                }

                val pct = (framesRead * 100L / totalFrames).toInt().coerceIn(0, 99)
                if (pct >= lastReportedPct + 5) {
                    lastReportedPct = pct
                    onProgress(pct)
                }
            }
            if (shouldStop()) return emptyList()
            if (active) {
                val endSample = maxOf(startSample, lastSpeechEndSample)
                if (endSample > startSample) {
                    detected.add(DetectedSpeech(SegmentMath.Interval(startSample, endSample), peakProb))
                }
            }
            onProgress(100)
            return detected
        }
    }
}
