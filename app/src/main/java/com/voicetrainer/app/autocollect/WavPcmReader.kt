package com.voicetrainer.app.autocollect

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

data class PcmChunk(val pcm: ShortArray, val length: Int, val startSample: Long)

/**
 * Streaming random-access reader for 16 kHz mono PCM16 WAV files.
 * Never loads an entire 10-minute (19.2 MB) raw WAV into RAM.
 */
class WavPcmReader(file: File) : AutoCloseable {
    private val raf = RandomAccessFile(file, "r")
    val totalSamples: Long
    private val dataOffset: Long
    private var nextSample = 0L

    init {
        val header = ByteArray(44)
        if (raf.read(header) != 44 || String(header, 0, 4, Charsets.US_ASCII) != "RIFF" ||
            String(header, 8, 4, Charsets.US_ASCII) != "WAVE"
        ) {
            raf.close()
            throw IllegalArgumentException("Invalid RIFF/WAVE header: ${file.name}")
        }
        val channels = ByteBuffer.wrap(header, 22, 2).order(ByteOrder.LITTLE_ENDIAN).short
        val sampleRate = ByteBuffer.wrap(header, 24, 4).order(ByteOrder.LITTLE_ENDIAN).int
        val bits = ByteBuffer.wrap(header, 34, 2).order(ByteOrder.LITTLE_ENDIAN).short
        require(channels == 1.toShort() && sampleRate == 16_000 && bits == 16.toShort()) {
            "Unsupported WAV format (expected 16 kHz mono PCM16)"
        }
        val declaredDataSize = ByteBuffer.wrap(header, 40, 4).order(ByteOrder.LITTLE_ENDIAN).int
        if (declaredDataSize > 0 && String(header, 36, 4, Charsets.US_ASCII) == "data") {
            dataOffset = 44L
            totalSamples = declaredDataSize / 2L
        } else {
            raf.seek(12)
            val chunkHeader = ByteArray(8)
            var found = -1L
            var size = 0
            while (raf.read(chunkHeader) == 8) {
                val id = String(chunkHeader, 0, 4, Charsets.US_ASCII)
                val chunkSize = ByteBuffer.wrap(chunkHeader, 4, 4).order(ByteOrder.LITTLE_ENDIAN).int
                if (id == "data") {
                    found = raf.filePointer
                    size = chunkSize
                    break
                }
                raf.seek(raf.filePointer + chunkSize + (chunkSize and 1))
            }
            require(found > 0 && size > 0) { "Missing data chunk: ${file.name}" }
            dataOffset = found
            totalSamples = size / 2L
        }
        raf.seek(dataOffset)
    }

    fun readNext(maxSamples: Int): PcmChunk? {
        if (nextSample >= totalSamples) return null
        val toRead = minOf(maxSamples.toLong(), totalSamples - nextSample).toInt()
        val bytes = ByteArray(toRead * 2)
        var readBytes = 0
        while (readBytes < bytes.size) {
            val n = raf.read(bytes, readBytes, bytes.size - readBytes)
            if (n <= 0) break
            readBytes += n
        }
        val valid = readBytes / 2
        if (valid == 0) return null
        val bb = ByteBuffer.wrap(bytes, 0, valid * 2).order(ByteOrder.LITTLE_ENDIAN)
        val pcm = ShortArray(valid) { bb.short }
        val start = nextSample
        nextSample += valid
        return PcmChunk(pcm, valid, start)
    }

    fun readRange(startSample: Long, endSample: Long): ShortArray? {
        require(startSample >= 0 && endSample >= startSample && endSample <= totalSamples)
        val savedPos = raf.filePointer
        return try {
            val count = (endSample - startSample).toInt()
            raf.seek(dataOffset + startSample * 2)
            val bytes = ByteArray(count * 2)
            var read = 0
            while (read < bytes.size) {
                val n = raf.read(bytes, read, bytes.size - read)
                if (n <= 0) return null
                read += n
            }
            val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            ShortArray(count) { bb.short }
        } finally {
            raf.seek(savedPos)
        }
    }

    override fun close() {
        raf.close()
    }
}
