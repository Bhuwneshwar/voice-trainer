package com.voicetrainer.app.autocollect

import com.voicetrainer.app.audio.WavFormat
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

class WavPcmReaderTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun readNextAndReadRangePreserveExactSamplesAndCursor() {
        val samples = ShortArray(1_024) { (it * 7 - 2_000).toShort() }
        val wavFile = writeWav(tempFolder.newFile("sample.wav"), samples)

        WavPcmReader(wavFile).use { reader ->
            assertEquals(1_024L, reader.totalSamples)

            val first = reader.readNext(300)!!
            assertEquals(0L, first.startSample)
            assertEquals(300, first.length)
            assertArrayEquals(samples.copyOfRange(0, 300), first.pcm)

            // Random access read should not disturb sequential cursor (currently 300).
            val slice = reader.readRange(500L, 510L)!!
            assertArrayEquals(samples.copyOfRange(500, 510), slice)

            val second = reader.readNext(400)!!
            assertEquals(300L, second.startSample)
            assertEquals(400, second.length)
            assertArrayEquals(samples.copyOfRange(300, 700), second.pcm)

            val third = reader.readNext(400)!!
            assertEquals(700L, third.startSample)
            assertEquals(324, third.length)
            assertArrayEquals(samples.copyOfRange(700, 1_024), third.pcm)

            assertNull(reader.readNext(100))
        }
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsNonWavHeader() {
        val bad = tempFolder.newFile("bad.wav")
        bad.writeBytes(ByteArray(64) { 1 })
        WavPcmReader(bad).use { }
    }

    private fun writeWav(file: File, pcm: ShortArray): File {
        val pcmBytes = ByteArray(pcm.size * 2)
        ByteBuffer.wrap(pcmBytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().put(pcm)
        file.outputStream().use { out ->
            out.write(WavFormat.buildWavHeader(pcmBytes.size.toLong()))
            out.write(pcmBytes)
        }
        return file
    }
}
