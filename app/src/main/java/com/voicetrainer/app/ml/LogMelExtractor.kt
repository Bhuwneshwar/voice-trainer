package com.voicetrainer.app.ml

import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Pure-Kotlin 64-bin Log-Mel spectrogram extractor + WAV PCM16 mono reader.
 * Matches `torchaudio.transforms.MelSpectrogram(sample_rate=16000, n_fft=512,
 * win_length=400, hop_length=160, n_mels=64)` with peak normalization and per-bin CMVN,
 * producing exact shape `[64, 151]` for a 24,000-sample (1.5 s) clip.
 */
object LogMelExtractor {
    const val SAMPLE_RATE = 16000
    const val TARGET_SAMPLES = 24000
    const val N_FFT = 512
    const val WIN_LENGTH = 400
    const val HOP_LENGTH = 160
    const val N_MELS = 64
    private const val N_FREQS = N_FFT / 2 + 1 // 257
    private const val PAD = N_FFT / 2 // 256
    private const val EPS = 1e-6f

    private val paddedHannWindow: FloatArray by lazy {
        val win = FloatArray(N_FFT)
        val offset = (N_FFT - WIN_LENGTH) / 2
        for (i in 0 until WIN_LENGTH) {
            // Periodic Hann window matching torch.hann_window(WIN_LENGTH, periodic=True)
            win[offset + i] = (0.5 * (1.0 - cos(2.0 * PI * i / WIN_LENGTH))).toFloat()
        }
        win
    }

    private val melFilterbank: Array<FloatArray> by lazy {
        buildHtkMelFilterbank(
            sampleRate = SAMPLE_RATE,
            nFft = N_FFT,
            nMels = N_MELS,
            fMin = 0.0,
            fMax = SAMPLE_RATE / 2.0
        )
    }

    /**
     * Converts raw int16 PCM samples into row-major `[N_MELS, numFrames]` float array
     * ready for ONNX tensor `[1, 64, 151]`.
     */
    fun extractLogMelCmvn(
        pcmSamples: ShortArray,
        targetSamples: Int = TARGET_SAMPLES
    ): Pair<FloatArray, Int> {
        val audio = FloatArray(targetSamples)
        var maxAbs = 0f
        val copyCount = minOf(pcmSamples.size, targetSamples)
        for (i in 0 until copyCount) {
            val v = pcmSamples[i] / 32768f
            audio[i] = v
            val a = abs(v)
            if (a > maxAbs) maxAbs = a
        }
        val denom = maxAbs + EPS
        for (i in 0 until targetSamples) {
            audio[i] /= denom
        }

        // Center reflect padding matching torch.stft(..., center=True, pad_mode="reflect")
        val padded = FloatArray(targetSamples + 2 * PAD)
        for (i in 0 until PAD) {
            padded[i] = audio[(PAD - i).coerceIn(0, targetSamples - 1)]
        }
        System.arraycopy(audio, 0, padded, PAD, targetSamples)
        for (i in 0 until PAD) {
            padded[PAD + targetSamples + i] = audio[(targetSamples - 2 - i).coerceIn(0, targetSamples - 1)]
        }

        val numFrames = 1 + (padded.size - N_FFT) / HOP_LENGTH
        val out = FloatArray(N_MELS * numFrames)
        val real = FloatArray(N_FFT)
        val imag = FloatArray(N_FFT)
        val powerSpec = FloatArray(N_FREQS)
        val window = paddedHannWindow
        val fb = melFilterbank

        for (frameIdx in 0 until numFrames) {
            val start = frameIdx * HOP_LENGTH
            for (i in 0 until N_FFT) {
                real[i] = padded[start + i] * window[i]
                imag[i] = 0f
            }
            fftRadix2(real, imag)
            for (k in 0 until N_FREQS) {
                val r = real[k]
                val im = imag[k]
                powerSpec[k] = r * r + im * im
            }
            for (m in 0 until N_MELS) {
                val weights = fb[m]
                var energy = 0f
                for (k in 0 until N_FREQS) {
                    val w = weights[k]
                    if (w != 0f) energy += w * powerSpec[k]
                }
                out[m * numFrames + frameIdx] = ln((energy + EPS).toDouble()).toFloat()
            }
        }

        // Per-mel-bin CMVN across time axis matching PyTorch (lm - mean) / (std + 1e-6)
        for (m in 0 until N_MELS) {
            val rowOffset = m * numFrames
            var sum = 0.0
            for (t in 0 until numFrames) {
                sum += out[rowOffset + t]
            }
            val mean = (sum / numFrames).toFloat()
            var varSum = 0.0
            val varDenom = max(1, numFrames - 1) // Bessel correction matches torch.std()
            for (t in 0 until numFrames) {
                val d = out[rowOffset + t] - mean
                varSum += d * d
            }
            val std = sqrt(varSum / varDenom).toFloat() + EPS
            for (t in 0 until numFrames) {
                out[rowOffset + t] = (out[rowOffset + t] - mean) / std
            }
        }

        return out to numFrames
    }

    /**
     * Reads PCM 16-bit mono samples from a WAV file (scans RIFF chunks safely).
     */
    fun readWavPcm16Mono(file: File): ShortArray {
        val bytes = FileInputStream(file).use { it.readBytes() }
        require(bytes.size >= 44) { "WAV file too small (${bytes.size} bytes)" }
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val riff = String(bytes, 0, 4, Charsets.US_ASCII)
        val wave = String(bytes, 8, 4, Charsets.US_ASCII)
        require(riff == "RIFF" && wave == "WAVE") { "Not a valid RIFF/WAVE file" }

        var offset = 12
        var channels = 1
        var bitsPerSample = 16
        var dataStart = -1
        var dataSize = 0
        while (offset + 8 <= bytes.size) {
            val chunkId = String(bytes, offset, 4, Charsets.US_ASCII)
            val chunkSize = buf.getInt(offset + 4)
            val bodyStart = offset + 8
            if (chunkId == "fmt " && bodyStart + 16 <= bytes.size) {
                channels = buf.getShort(bodyStart + 2).toInt() and 0xFFFF
                bitsPerSample = buf.getShort(bodyStart + 14).toInt() and 0xFFFF
            } else if (chunkId == "data") {
                dataStart = bodyStart
                dataSize = chunkSize.coerceAtMost(bytes.size - bodyStart)
                break
            }
            val paddedSize = chunkSize + (chunkSize and 1)
            offset = bodyStart + paddedSize
        }

        require(dataStart >= 0 && dataSize > 0) { "WAV data chunk not found" }
        require(bitsPerSample == 16) { "Expected 16-bit PCM WAV (got $bitsPerSample-bit)" }
        require(channels >= 1) { "Invalid channel count: $channels" }

        val totalFrames = dataSize / (2 * channels)
        val out = ShortArray(totalFrames)
        for (i in 0 until totalFrames) {
            out[i] = buf.getShort(dataStart + i * 2 * channels)
        }
        return out
    }

    private fun hzToMelHtk(hz: Double): Double = 2595.0 * log10(1.0 + hz / 700.0)

    private fun melToHzHtk(mel: Double): Double = 700.0 * (10.0.pow(mel / 2595.0) - 1.0)

    private fun buildHtkMelFilterbank(
        sampleRate: Int,
        nFft: Int,
        nMels: Int,
        fMin: Double,
        fMax: Double
    ): Array<FloatArray> {
        val allFreqs = DoubleArray(N_FREQS) { k ->
            k.toDouble() * (sampleRate / 2.0) / (nFft / 2)
        }
        val mMin = hzToMelHtk(fMin)
        val mMax = hzToMelHtk(fMax)
        val mPts = DoubleArray(nMels + 2) { i ->
            mMin + (mMax - mMin) * i / (nMels + 1)
        }
        val fPts = DoubleArray(nMels + 2) { i -> melToHzHtk(mPts[i]) }

        return Array(nMels) { m ->
            val fLeft = fPts[m]
            val fCenter = fPts[m + 1]
            val fRight = fPts[m + 2]
            val weights = FloatArray(N_FREQS)
            for (k in 0 until N_FREQS) {
                val f = allFreqs[k]
                val down = (f - fLeft) / max(1e-12, fCenter - fLeft)
                val up = (fRight - f) / max(1e-12, fRight - fCenter)
                val w = minOf(down, up)
                if (w > 0.0) weights[k] = w.toFloat()
            }
            weights
        }
    }

    private fun fftRadix2(real: FloatArray, imag: FloatArray) {
        val n = real.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while ((j and bit) != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j xor bit
            if (i < j) {
                val tr = real[i]; real[i] = real[j]; real[j] = tr
                val ti = imag[i]; imag[i] = imag[j]; imag[j] = ti
            }
        }
        var len = 2
        while (len <= n) {
            val angle = -2.0 * PI / len
            val wLenR = cos(angle).toFloat()
            val wLenI = sin(angle).toFloat()
            val half = len shr 1
            var i = 0
            while (i < n) {
                var wR = 1f
                var wI = 0f
                for (k in 0 until half) {
                    val uR = real[i + k]
                    val uI = imag[i + k]
                    val vR = real[i + k + half] * wR - imag[i + k + half] * wI
                    val vI = real[i + k + half] * wI + imag[i + k + half] * wR
                    real[i + k] = uR + vR
                    imag[i + k] = uI + vI
                    real[i + k + half] = uR - vR
                    imag[i + k + half] = uI - vI
                    val nextWR = wR * wLenR - wI * wLenI
                    wI = wR * wLenI + wI * wLenR
                    wR = nextWR
                }
                i += len
            }
            len = len shl 1
        }
    }
}
