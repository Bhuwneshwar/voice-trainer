package com.voicetrainer.app.audio

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

data class WavValidationResult(
    val isValid: Boolean,
    val sampleRateHz: Int = 0,
    val channels: Int = 0,
    val bitsPerSample: Int = 0,
    val dataBytes: Long = 0L,
    val durationMs: Long = 0L,
    val errorMessage: String? = null
)

/**
 * Builds and validates standard RIFF/WAVE PCM 16-bit mono 16 kHz headers and files.
 */
object WavFormat {

    fun buildWavHeader(
        pcmDataSizeBytes: Long,
        sampleRateHz: Int = AudioConfig.SAMPLE_RATE_HZ,
        channels: Int = AudioConfig.CHANNEL_COUNT,
        bitsPerSample: Int = AudioConfig.BITS_PER_SAMPLE
    ): ByteArray {
        require(pcmDataSizeBytes >= 0) { "PCM size cannot be negative" }
        val byteRate = sampleRateHz * channels * (bitsPerSample / 8)
        val blockAlign = channels * (bitsPerSample / 8)
        val riffChunkSize = (36L + pcmDataSizeBytes).coerceAtMost(UInt.MAX_VALUE.toLong()).toInt()
        val dataChunkSize = pcmDataSizeBytes.coerceAtMost(UInt.MAX_VALUE.toLong()).toInt()

        val buffer = ByteBuffer.allocate(AudioConfig.WAV_HEADER_SIZE).order(ByteOrder.LITTLE_ENDIAN)
        // RIFF chunk descriptor
        buffer.put("RIFF".toByteArray(Charsets.US_ASCII))
        buffer.putInt(riffChunkSize)
        buffer.put("WAVE".toByteArray(Charsets.US_ASCII))
        // fmt sub-chunk
        buffer.put("fmt ".toByteArray(Charsets.US_ASCII))
        buffer.putInt(16) // PCM fmt chunk size
        buffer.putShort(1.toShort()) // AudioFormat = 1 (PCM)
        buffer.putShort(channels.toShort())
        buffer.putInt(sampleRateHz)
        buffer.putInt(byteRate)
        buffer.putShort(blockAlign.toShort())
        buffer.putShort(bitsPerSample.toShort())
        // data sub-chunk
        buffer.put("data".toByteArray(Charsets.US_ASCII))
        buffer.putInt(dataChunkSize)
        return buffer.array()
    }

    fun writePcmFileToWav(pcmFile: File, wavFile: File): WavValidationResult {
        require(pcmFile.exists()) { "Source PCM file does not exist: ${pcmFile.absolutePath}" }
        val pcmBytes = pcmFile.length()
        val header = buildWavHeader(pcmBytes)
        wavFile.parentFile?.mkdirs()

        val tempWav = File(wavFile.parentFile, "${wavFile.name}.tmp")
        try {
            BufferedOutputStream(FileOutputStream(tempWav), 16 * 1024).use { out ->
                out.write(header)
                BufferedInputStream(FileInputStream(pcmFile), 16 * 1024).use { input ->
                    val buf = ByteArray(8192)
                    while (true) {
                        val read = input.read(buf)
                        if (read <= 0) break
                        out.write(buf, 0, read)
                    }
                }
                out.flush()
            }
            if (wavFile.exists() && !wavFile.delete()) {
                throw IllegalStateException("Could not replace existing WAV file")
            }
            if (!tempWav.renameTo(wavFile)) {
                tempWav.copyTo(wavFile, overwrite = true)
                tempWav.delete()
            }
        } catch (t: Throwable) {
            tempWav.delete()
            throw t
        }
        return validateWavFile(wavFile)
    }

    fun validateWavFile(file: File): WavValidationResult {
        if (!file.exists() || !file.isFile) {
            return WavValidationResult(isValid = false, errorMessage = "WAV file does not exist")
        }
        val length = file.length()
        if (length < AudioConfig.WAV_HEADER_SIZE) {
            return WavValidationResult(
                isValid = false,
                errorMessage = "File too small ($length bytes) for a valid WAV header"
            )
        }
        val header = ByteArray(AudioConfig.WAV_HEADER_SIZE)
        FileInputStream(file).use { input ->
            var offset = 0
            while (offset < header.size) {
                val n = input.read(header, offset, header.size - offset)
                if (n <= 0) break
                offset += n
            }
            if (offset < AudioConfig.WAV_HEADER_SIZE) {
                return WavValidationResult(isValid = false, errorMessage = "Incomplete WAV header")
            }
        }
        return parseAndValidateHeader(header, actualFileBytes = length)
    }

    fun parseAndValidateHeader(headerBytes: ByteArray, actualFileBytes: Long? = null): WavValidationResult {
        if (headerBytes.size < AudioConfig.WAV_HEADER_SIZE) {
            return WavValidationResult(isValid = false, errorMessage = "Header shorter than 44 bytes")
        }
        val riff = String(headerBytes, 0, 4, Charsets.US_ASCII)
        val wave = String(headerBytes, 8, 4, Charsets.US_ASCII)
        val fmt = String(headerBytes, 12, 4, Charsets.US_ASCII)
        if (riff != "RIFF" || wave != "WAVE" || fmt != "fmt ") {
            return WavValidationResult(isValid = false, errorMessage = "Invalid RIFF/WAVE/fmt signature")
        }

        val buf = ByteBuffer.wrap(headerBytes).order(ByteOrder.LITTLE_ENDIAN)
        val fmtSize = buf.getInt(16)
        val audioFormat = buf.getShort(20).toInt() and 0xFFFF
        val channels = buf.getShort(22).toInt() and 0xFFFF
        val sampleRate = buf.getInt(24)
        val bitsPerSample = buf.getShort(34).toInt() and 0xFFFF
        val dataTag = String(headerBytes, 36, 4, Charsets.US_ASCII)
        val dataSize = buf.getInt(40).toLong() and 0xFFFFFFFFL

        if (fmtSize != 16 || audioFormat != 1) {
            return WavValidationResult(
                isValid = false,
                sampleRateHz = sampleRate,
                channels = channels,
                bitsPerSample = bitsPerSample,
                dataBytes = dataSize,
                errorMessage = "Unsupported WAV encoding (expected uncompressed PCM)"
            )
        }
        if (dataTag != "data") {
            return WavValidationResult(
                isValid = false,
                sampleRateHz = sampleRate,
                channels = channels,
                bitsPerSample = bitsPerSample,
                errorMessage = "Expected standard 44-byte WAV data chunk at offset 36"
            )
        }

        val expectedErrors = mutableListOf<String>()
        if (sampleRate != AudioConfig.SAMPLE_RATE_HZ) {
            expectedErrors += "Expected ${AudioConfig.SAMPLE_RATE_HZ} Hz, got $sampleRate Hz"
        }
        if (channels != AudioConfig.CHANNEL_COUNT) {
            expectedErrors += "Expected mono (1 ch), got $channels ch"
        }
        if (bitsPerSample != AudioConfig.BITS_PER_SAMPLE) {
            expectedErrors += "Expected ${AudioConfig.BITS_PER_SAMPLE}-bit, got $bitsPerSample-bit"
        }
        if (actualFileBytes != null && actualFileBytes < AudioConfig.WAV_HEADER_SIZE + dataSize) {
            expectedErrors += "Truncated WAV payload"
        }

        val bytesPerSecond = (sampleRate * channels * (bitsPerSample / 8)).coerceAtLeast(1)
        val durationMs = (dataSize * 1000L) / bytesPerSecond

        return WavValidationResult(
            isValid = expectedErrors.isEmpty(),
            sampleRateHz = sampleRate,
            channels = channels,
            bitsPerSample = bitsPerSample,
            dataBytes = dataSize,
            durationMs = durationMs,
            errorMessage = expectedErrors.joinToString("; ").ifBlank { null }
        )
    }
}
