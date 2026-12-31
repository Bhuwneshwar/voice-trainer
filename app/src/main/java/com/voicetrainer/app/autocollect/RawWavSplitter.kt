package com.voicetrainer.app.autocollect

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

data class RawSegment(
    val fileName: String,
    val filePath: String,
    val sampleCount: Long,
    val startedAtMs: Long,
    val endedAtMs: Long
)

/**
 * Streams PCM16 mono 16 kHz samples into immutable 10-minute raw WAV files.
 * Raw files are never modified or deleted automatically after completion.
 */
class RawWavSplitter(
    private val rawDir: File,
    private val onSegmentCompleted: (RawSegment) -> Unit,
    private val onError: (Throwable) -> Unit,
    private val maxSamplesPerFile: Long = SegmentMath.TEN_MINUTES
) {
    private var writer: RandomAccessFile? = null
    private var currentFile: File? = null
    private var samplesInFile = 0L
    private var fileStartedAt = 0L
    private var nextIndex = 1
    private val writeBuffer: ByteBuffer = ByteBuffer.allocate(32_768).order(ByteOrder.LITTLE_ENDIAN)

    init {
        rawDir.mkdirs()
        nextIndex = maxOf(1, existingMaxIndex() + 1)
    }

    fun write(pcm: ShortArray, length: Int, timestampMs: Long) {
        if (length <= 0) return
        try {
            if (writer == null) openNext(timestampMs)
            var offset = 0
            while (offset < length) {
                if (samplesInFile >= maxSamplesPerFile) {
                    closeCurrent(timestampMs)
                    openNext(timestampMs)
                }
                val remainingInFile = (maxSamplesPerFile - samplesInFile).toInt()
                val take = minOf(length - offset, remainingInFile, writeBuffer.remaining() / 2)
                for (i in offset until offset + take) {
                    writeBuffer.putShort(pcm[i])
                }
                samplesInFile += take
                offset += take
                if (writeBuffer.hasRemaining() && samplesInFile < maxSamplesPerFile) continue
                flushBuffer()
            }
        } catch (e: Throwable) {
            onError(e)
        }
    }

    fun finish(timestampMs: Long) {
        try {
            if (writer != null) {
                flushBuffer()
                closeCurrent(timestampMs)
            }
        } catch (e: Throwable) {
            onError(e)
        }
    }

    private fun openNext(timestampMs: Long) {
        val file = File(rawDir, "raw_%06d.wav".format(nextIndex++))
        val raf = RandomAccessFile(file, "rw")
        raf.setLength(0)
        raf.write(ByteArray(44))
        writer = raf
        currentFile = file
        samplesInFile = 0L
        fileStartedAt = timestampMs
        writeBuffer.clear()
    }

    private fun flushBuffer() {
        writeBuffer.flip()
        if (!writeBuffer.hasRemaining()) {
            writeBuffer.clear()
            return
        }
        val bytes = ByteArray(writeBuffer.remaining())
        writeBuffer.get(bytes)
        writer?.write(bytes)
        writeBuffer.clear()
    }

    private fun closeCurrent(timestampMs: Long) {
        flushBuffer()
        val raf = writer ?: return
        val dataSize = samplesInFile * 2L
        val riffSize = 36L + dataSize
        raf.seek(0)
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        header.put("RIFF".toByteArray(Charsets.US_ASCII))
        header.putInt(riffSize.toInt())
        header.put("WAVE".toByteArray(Charsets.US_ASCII))
        header.put("fmt ".toByteArray(Charsets.US_ASCII))
        header.putInt(16)
        header.putShort(1)
        header.putShort(1)
        header.putInt(16_000)
        header.putInt(32_000)
        header.putShort(2)
        header.putShort(16)
        header.put("data".toByteArray(Charsets.US_ASCII))
        header.putInt(dataSize.toInt())
        raf.write(header.array())
        raf.close()
        writer = null

        currentFile?.let { file ->
            if (samplesInFile > 0L) {
                onSegmentCompleted(
                    RawSegment(
                        fileName = file.name,
                        filePath = file.absolutePath,
                        sampleCount = samplesInFile,
                        startedAtMs = fileStartedAt,
                        endedAtMs = timestampMs
                    )
                )
            } else {
                file.delete()
            }
        }
        currentFile = null
        samplesInFile = 0L
    }

    private fun existingMaxIndex(): Int {
        var max = 0
        rawDir.listFiles()?.forEach { f ->
            val n = f.name
            if (n.startsWith("raw_") && n.endsWith(".wav")) {
                val idx = n.removePrefix("raw_").removeSuffix(".wav").toIntOrNull() ?: 0
                if (idx > max) max = idx
            }
        }
        return max
    }
}
