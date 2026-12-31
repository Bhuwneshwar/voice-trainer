package com.voicetrainer.app.autocollect

import com.voicetrainer.app.data.AutoClipDao
import com.voicetrainer.app.data.AutoClipEntity
import com.voicetrainer.app.data.AutoRawRecordingEntity
import java.io.File
import kotlin.math.sqrt

/**
 * Pass 2: extracts pure environmental background noise events from the same immutable raw WAV
 * using YAMNet TFLite, excluding Pass 1 Silero speech intervals (+0.5 s margin).
 * Mixed speech+noise windows go to [AutoClipEntity.BUCKET_REVIEW].
 */
class NoiseExtractor(
    private val yamnet: YamnetClassifier,
    private val clipsBaseDir: File,
    private val clipDao: AutoClipDao,
    private val silenceRms: Float = 0.004f,
    private val environmentalThreshold: Float = 0.10f,
    private val speechExclusionThreshold: Float = 0.20f,
    private val speechMarginSamples: Long = 8_000L
) {
    suspend fun process(
        raw: AutoRawRecordingEntity,
        speechIntervals: List<SegmentMath.Interval>,
        shouldStop: () -> Boolean = { false },
        onProgress: suspend (Int) -> Unit = {}
    ) {
        val file = File(raw.filePath)
        if (!file.exists()) throw IllegalStateException("Raw file missing: ${raw.fileName}")

        yamnet.awaitReady()
        val writer = AutoClipWriter(clipsBaseDir, clipDao, raw)

        WavPcmReader(file).use { reader ->
            val totalWindows = maxOf(
                1L,
                if (reader.totalSamples >= YamnetClassifier.WINDOW_SAMPLES) {
                    (reader.totalSamples - YamnetClassifier.WINDOW_SAMPLES) / YamnetClassifier.HOP_SAMPLES + 1
                } else {
                    1L
                }
            )
            var eventIndex = 0
            var reviewIndex = 0
            var windowsRead = 0L
            var lastReportedPct = -1

            var hasEvent = false
            var eventStart = 0L
            var eventEnd = 0L
            var eventTopLabel = ""
            var eventScore = 0f

            var start = 0L
            while (!shouldStop() && start + YamnetClassifier.WINDOW_SAMPLES <= reader.totalSamples) {
                val end = start + YamnetClassifier.WINDOW_SAMPLES
                val window = SegmentMath.Interval(start, end)
                val pcm = reader.readRange(start, end) ?: break
                windowsRead++

                val speechOverlap = speechIntervals.any { s ->
                    val padded = SegmentMath.Interval(
                        (s.startSample - speechMarginSamples).coerceAtLeast(0),
                        (s.endSample + speechMarginSamples).coerceAtMost(reader.totalSamples)
                    )
                    SegmentMath.overlaps(padded, window)
                }
                val rms = computeRms(pcm)
                val result = yamnet.classifyOrThrow(pcm)
                val usefulEnv =
                    result.environmentalScore >= environmentalThreshold &&
                        result.speechScore < speechExclusionThreshold &&
                        rms >= silenceRms
                val topLabel = result.topClasses.firstOrNull()?.first.orEmpty()

                if (rms < silenceRms || (!speechOverlap && !usefulEnv)) {
                    if (hasEvent) {
                        flushEvent(reader, writer, eventStart, eventEnd, eventTopLabel, eventScore, ++eventIndex)
                        hasEvent = false
                    }
                } else if (speechOverlap) {
                    if (hasEvent) {
                        flushEvent(reader, writer, eventStart, eventEnd, eventTopLabel, eventScore, ++eventIndex)
                        hasEvent = false
                    }
                    if (result.environmentalScore >= environmentalThreshold) {
                        val reviewPcm = reader.readRange(window.startSample, window.endSample)
                        if (reviewPcm != null) {
                            writer.write(
                                pcm = reviewPcm,
                                meta = AutoClipMeta(
                                    bucket = AutoClipEntity.BUCKET_REVIEW,
                                    detected = window,
                                    expanded = window,
                                    output = window,
                                    segmentIndex = ++reviewIndex,
                                    partIndex = 1,
                                    confidence = result.environmentalScore,
                                    yamnetTopLabel = topLabel,
                                    saveReason = "speech_noise_overlap"
                                )
                            )
                        }
                    }
                } else {
                    if (!hasEvent) {
                        eventStart = start
                        hasEvent = true
                    }
                    eventEnd = end
                    eventTopLabel = topLabel
                    eventScore = maxOf(eventScore, result.environmentalScore)
                }

                val pct = (windowsRead * 100L / totalWindows).toInt().coerceIn(0, 99)
                if (pct >= lastReportedPct + 5) {
                    lastReportedPct = pct
                    onProgress(pct)
                }
                start += YamnetClassifier.HOP_SAMPLES
            }
            if (shouldStop()) return
            if (hasEvent) {
                flushEvent(reader, writer, eventStart, eventEnd, eventTopLabel, eventScore, ++eventIndex)
            }
            onProgress(100)
        }
    }

    private suspend fun flushEvent(
        reader: WavPcmReader,
        writer: AutoClipWriter,
        start: Long,
        end: Long,
        topLabel: String,
        score: Float,
        eventIndex: Int
    ) {
        if (end <= start) return
        val event = SegmentMath.Interval(start, end)
        SegmentMath.splitToMaxDuration(event).forEachIndexed { partIndex, part ->
            val pcm = reader.readRange(part.startSample, part.endSample) ?: return@forEachIndexed
            writer.write(
                pcm = pcm,
                meta = AutoClipMeta(
                    bucket = AutoClipEntity.BUCKET_NOISE,
                    detected = event,
                    expanded = event,
                    output = part,
                    segmentIndex = eventIndex,
                    partIndex = partIndex + 1,
                    confidence = score,
                    yamnetTopLabel = topLabel,
                    saveReason = "yamnet_environmental"
                )
            )
        }
    }

    private fun computeRms(pcm: ShortArray): Float {
        var sum = 0.0
        for (s in pcm) {
            val f = s / 32768.0
            sum += f * f
        }
        return sqrt(sum / pcm.size).toFloat()
    }
}
