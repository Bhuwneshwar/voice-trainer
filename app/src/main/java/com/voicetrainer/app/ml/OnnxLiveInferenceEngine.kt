package com.voicetrainer.app.ml

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import com.voicetrainer.app.colab.MiniJson
import com.voicetrainer.app.colab.str
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.FloatBuffer
import java.util.Collections
import java.util.concurrent.TimeUnit

data class LiveModelScore(
    val probability: Float,
    val latencyMs: Long,
    val detail: String = ""
)

/**
 * Runs real audio inference on Android via ONNX Runtime for BOTH:
 * 1. `voice_verifier.onnx`: pure-Kotlin 64-bin Log-Mel + CMVN -> `[1, 64, 151]`
 * 2. `hello_max.onnx`: `melspectrogram.onnx` -> `mel/10 + 2` -> `embedding_model.onnx` -> `[1, 16, 96]`
 */
class OnnxLiveInferenceEngine(
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .build()
) {
    private val env: OrtEnvironment by lazy { OrtEnvironment.getEnvironment() }
    private val sessionLock = Any()

    private var cachedVerifierPath: String? = null
    private var verifierSession: OrtSession? = null

    private var cachedWakePath: String? = null
    private var wakeSession: OrtSession? = null

    private var melspecSession: OrtSession? = null
    private var embeddingSession: OrtSession? = null

    fun hasOwwFeatureModels(filesDir: File): Boolean {
        val dir = owwRuntimeDir(filesDir)
        val mel = File(dir, MELSPEC_FILE)
        val emb = File(dir, EMBEDDING_FILE)
        return mel.exists() && mel.length() > 100_000L &&
            emb.exists() && emb.length() > 100_000L
    }

    suspend fun downloadOwwFeatureModels(
        filesDir: File,
        onStatus: (String) -> Unit = {}
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val dir = owwRuntimeDir(filesDir).apply { mkdirs() }
            for (fname in listOf(MELSPEC_FILE, EMBEDDING_FILE)) {
                val dest = File(dir, fname)
                if (dest.exists() && dest.length() > 100_000L) continue
                onStatus("Downloading $fname...")
                val tmp = File(dir, "$fname.part")
                try {
                    val req = Request.Builder().url("$OWW_RELEASE_BASE/$fname").get().build()
                    httpClient.newCall(req).execute().use { resp ->
                        if (!resp.isSuccessful) {
                            throw IllegalStateException("Download $fname failed (HTTP ${resp.code})")
                        }
                        val body = resp.body ?: throw IllegalStateException("Empty body for $fname")
                        BufferedInputStream(body.byteStream(), 32 * 1024).use { input ->
                            BufferedOutputStream(FileOutputStream(tmp), 32 * 1024).use { out ->
                                input.copyTo(out)
                                out.flush()
                            }
                        }
                    }
                    if (dest.exists()) dest.delete()
                    if (!tmp.renameTo(dest)) {
                        tmp.copyTo(dest, overwrite = true)
                        tmp.delete()
                    }
                } catch (t: Throwable) {
                    tmp.delete()
                    throw t
                }
            }
            // Invalidate cached feature sessions so new files load cleanly.
            synchronized(sessionLock) {
                runCatching { melspecSession?.close() }
                runCatching { embeddingSession?.close() }
                melspecSession = null
                embeddingSession = null
            }
        }
    }

    fun loadVerifierThreshold(filesDir: File, version: String): Float {
        val modelsDir = File(filesDir, "models")
        val files = modelsDir.listFiles { f -> f.name.endsWith("_config.json") } ?: return DEFAULT_VERIFIER_THRESHOLD
        val preferred = files.firstOrNull { it.name.startsWith("${version}_") } ?: files.maxByOrNull { it.lastModified() }
        return preferred?.let { cfgFile ->
            runCatching {
                val map = MiniJson.parseObject(cfgFile.readText(Charsets.UTF_8))
                (map["decision_threshold"] as? Number)?.toFloat()
                    ?: map.str("decision_threshold")?.toFloatOrNull()
            }.getOrNull()
        }?.coerceIn(0.05f, 0.99f) ?: DEFAULT_VERIFIER_THRESHOLD
    }

    fun runVoiceVerifier(modelFile: File, pcmSamples: ShortArray): Result<LiveModelScore> =
        runCatching {
            val startNs = System.nanoTime()
            val (logMel, numFrames) = LogMelExtractor.extractLogMelCmvn(pcmSamples)
            val shape = longArrayOf(1L, LogMelExtractor.N_MELS.toLong(), numFrames.toLong())

            synchronized(sessionLock) {
                val session = getOrCreateVerifierSession(modelFile)
                val inputName = session.inputInfo.keys.first()
                OnnxTensor.createTensor(env, FloatBuffer.wrap(logMel), shape).use { tensor ->
                    session.run(Collections.singletonMap(inputName, tensor)).use { result ->
                        val prob = extractScalarProbability(result.firstOrNull()?.value?.value)
                        val elapsed = (System.nanoTime() - startNs) / 1_000_000L
                        LiveModelScore(
                            probability = prob.coerceIn(0f, 1f),
                            latencyMs = elapsed,
                            detail = "Log-Mel [1, 64, $numFrames]"
                        )
                    }
                }
            }
        }

    fun runWakeWord(filesDir: File, modelFile: File, pcmSamples: ShortArray): Result<LiveModelScore> =
        runCatching {
            val dir = owwRuntimeDir(filesDir)
            val melFile = File(dir, MELSPEC_FILE)
            val embFile = File(dir, EMBEDDING_FILE)
            require(hasOwwFeatureModels(filesDir)) {
                "Download openWakeWord feature models first (~2.4 MB)."
            }

            val startNs = System.nanoTime()
            // Match TrainingScriptFactory.kt: 32,000 samples (2.0 s @ 16 kHz), unnormalized int16 range cast to float32.
            val targetSamples = 32_000
            val pcmFloat = FloatArray(targetSamples)
            val copyCount = minOf(pcmSamples.size, targetSamples)
            for (i in 0 until copyCount) {
                pcmFloat[i] = pcmSamples[i].toFloat()
            }

            synchronized(sessionLock) {
                val (melSess, embSess) = getOrCreateOwwFeatureSessions(melFile, embFile)
                val wwSess = getOrCreateWakeSession(modelFile)

                val melInName = melSess.inputInfo.keys.first()
                val melShape = longArrayOf(1L, targetSamples.toLong())
                val (melFlat, melFrames, melBins) = OnnxTensor.createTensor(env, FloatBuffer.wrap(pcmFloat), melShape).use { tensor ->
                    melSess.run(Collections.singletonMap(melInName, tensor)).use { res ->
                        flattenMelOutput(res.firstOrNull()?.value?.value)
                    }
                }

                // Scale mel output as required by openWakeWord: mel / 10.0 + 2.0
                for (i in melFlat.indices) {
                    melFlat[i] = melFlat[i] / 10.0f + 2.0f
                }

                val windowLen = 76
                val stride = 8
                val embInName = embSess.inputInfo.keys.first()
                val embList = ArrayList<FloatArray>()
                var startFrame = 0
                while (startFrame + windowLen <= melFrames) {
                    val winBuf = FloatArray(windowLen * melBins)
                    System.arraycopy(melFlat, startFrame * melBins, winBuf, 0, winBuf.size)
                    val embShape = longArrayOf(1L, windowLen.toLong(), melBins.toLong(), 1L)
                    OnnxTensor.createTensor(env, FloatBuffer.wrap(winBuf), embShape).use { tensor ->
                        embSess.run(Collections.singletonMap(embInName, tensor)).use { res ->
                            embList += flattenFloatArray(res.firstOrNull()?.value?.value, 96)
                        }
                    }
                    startFrame += stride
                }

                // Build [1, 16, 96] (last 16 embedding frames, left-zero-padded if fewer)
                val targetFrames = 16
                val featDim = 96
                val wwInput = FloatArray(targetFrames * featDim)
                val keepCount = minOf(embList.size, targetFrames)
                val srcStart = embList.size - keepCount
                val dstStart = targetFrames - keepCount
                for (i in 0 until keepCount) {
                    val vec = embList[srcStart + i]
                    System.arraycopy(vec, 0, wwInput, (dstStart + i) * featDim, minOf(vec.size, featDim))
                }

                val wwInName = wwSess.inputInfo.keys.first()
                val wwShape = longArrayOf(1L, targetFrames.toLong(), featDim.toLong())
                val prob = OnnxTensor.createTensor(env, FloatBuffer.wrap(wwInput), wwShape).use { tensor ->
                    wwSess.run(Collections.singletonMap(wwInName, tensor)).use { res ->
                        extractScalarProbability(res.firstOrNull()?.value?.value)
                    }
                }

                val elapsed = (System.nanoTime() - startNs) / 1_000_000L
                LiveModelScore(
                    probability = prob.coerceIn(0f, 1f),
                    latencyMs = elapsed,
                    detail = "OWW [1, 16, 96] (${embList.size} emb)"
                )
            }
        }

    fun release() {
        synchronized(sessionLock) {
            runCatching { verifierSession?.close() }
            runCatching { wakeSession?.close() }
            runCatching { melspecSession?.close() }
            runCatching { embeddingSession?.close() }
            verifierSession = null
            wakeSession = null
            melspecSession = null
            embeddingSession = null
            cachedVerifierPath = null
            cachedWakePath = null
        }
    }

    private fun getOrCreateVerifierSession(modelFile: File): OrtSession {
        if (cachedVerifierPath == modelFile.absolutePath && verifierSession != null) {
            return verifierSession!!
        }
        runCatching { verifierSession?.close() }
        val s = env.createSession(modelFile.absolutePath, OrtSession.SessionOptions())
        verifierSession = s
        cachedVerifierPath = modelFile.absolutePath
        return s
    }

    private fun getOrCreateWakeSession(modelFile: File): OrtSession {
        if (cachedWakePath == modelFile.absolutePath && wakeSession != null) {
            return wakeSession!!
        }
        runCatching { wakeSession?.close() }
        val s = env.createSession(modelFile.absolutePath, OrtSession.SessionOptions())
        wakeSession = s
        cachedWakePath = modelFile.absolutePath
        return s
    }

    private fun getOrCreateOwwFeatureSessions(melFile: File, embFile: File): Pair<OrtSession, OrtSession> {
        val m = melspecSession ?: env.createSession(melFile.absolutePath, OrtSession.SessionOptions()).also {
            melspecSession = it
        }
        val e = embeddingSession ?: env.createSession(embFile.absolutePath, OrtSession.SessionOptions()).also {
            embeddingSession = it
        }
        return m to e
    }

    private fun flattenMelOutput(value: Any?): Triple<FloatArray, Int, Int> {
        // Expected shape from melspectrogram.onnx: [1, 1, T, 32] (or [1, T, 32])
        val floats = ArrayList<Float>(16_384)
        var frames = 0
        var bins = 32
        fun walk(node: Any?, depth: Int) {
            when (node) {
                is FloatArray -> {
                    bins = node.size
                    frames++
                    for (v in node) floats += v
                }
                is Array<*> -> {
                    for (child in node) walk(child, depth + 1)
                }
            }
        }
        walk(value, 0)
        return Triple(floats.toFloatArray(), frames, bins)
    }

    private fun flattenFloatArray(value: Any?, expectedLen: Int): FloatArray {
        val out = FloatArray(expectedLen)
        var idx = 0
        fun walk(node: Any?) {
            if (idx >= expectedLen) return
            when (node) {
                is FloatArray -> {
                    for (v in node) {
                        if (idx >= expectedLen) break
                        out[idx++] = v
                    }
                }
                is Array<*> -> for (child in node) walk(child)
            }
        }
        walk(value)
        return out
    }

    private fun extractScalarProbability(value: Any?): Float {
        return when (value) {
            is Float -> value
            is Double -> value.toFloat()
            is FloatArray -> value.firstOrNull() ?: 0f
            is Array<*> -> extractScalarProbability(value.firstOrNull())
            else -> 0f
        }
    }

    companion object {
        const val MELSPEC_FILE = "melspectrogram.onnx"
        const val EMBEDDING_FILE = "embedding_model.onnx"
        const val DEFAULT_VERIFIER_THRESHOLD = 0.60f
        const val DEFAULT_WAKE_THRESHOLD = 0.50f
        private const val OWW_RELEASE_BASE =
            "https://github.com/dscripka/openWakeWord/releases/download/v0.5.1"

        fun owwRuntimeDir(filesDir: File): File = File(filesDir, "oww_runtime")
    }
}
