package com.voicetrainer.app.autocollect

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class RawWavSplitterTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun splitsExactlyAndResumesNumberingWithoutOverwriting() {
        val rawDir = tempFolder.newFolder("Raw")
        val completed = mutableListOf<RawSegment>()
        var error: Throwable? = null

        val splitter1 = RawWavSplitter(
            rawDir = rawDir,
            onSegmentCompleted = { completed += it },
            onError = { error = it },
            maxSamplesPerFile = 100L
        )
        val stream = ShortArray(250) { (it + 1).toShort() }
        splitter1.write(stream, stream.size, timestampMs = 1_000L)
        splitter1.finish(timestampMs = 2_000L)

        assertNull(error)
        assertEquals(3, completed.size)
        assertEquals(listOf("raw_000001.wav", "raw_000002.wav", "raw_000003.wav"), completed.map { it.fileName })
        assertEquals(listOf(100L, 100L, 50L), completed.map { it.sampleCount })

        WavPcmReader(File(completed[0].filePath)).use { reader ->
            assertArrayEquals(stream.copyOfRange(0, 100), reader.readRange(0L, 100L))
        }
        WavPcmReader(File(completed[2].filePath)).use { reader ->
            assertArrayEquals(stream.copyOfRange(200, 250), reader.readRange(0L, 50L))
        }

        // New session in same directory continues numbering at raw_000004.wav.
        val completed2 = mutableListOf<RawSegment>()
        val splitter2 = RawWavSplitter(
            rawDir = rawDir,
            onSegmentCompleted = { completed2 += it },
            onError = { error = it },
            maxSamplesPerFile = 100L
        )
        splitter2.write(ShortArray(20) { 42 }, 20, timestampMs = 3_000L)
        splitter2.finish(timestampMs = 3_500L)

        assertNull(error)
        assertEquals(1, completed2.size)
        assertEquals("raw_000004.wav", completed2[0].fileName)
        assertEquals(20L, completed2[0].sampleCount)
    }
}
