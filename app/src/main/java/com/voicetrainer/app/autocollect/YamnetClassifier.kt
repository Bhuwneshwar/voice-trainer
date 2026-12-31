package com.voicetrainer.app.autocollect

import android.content.Context
import android.util.Log
import org.tensorflow.lite.Interpreter
import java.io.FileInputStream
import java.nio.channels.FileChannel
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

data class YamnetResult(
    val topClasses: List<Pair<String, Float>>,
    val environmentalScore: Float,
    val speechScore: Float
)

/**
 * YAMNet 521-class environmental sound classifier via TensorFlow Lite (`assets/models/yamnet.tflite`).
 */
class YamnetClassifier(context: Context) {
    private val tag = "YamnetClassifier"
    private val lock = Any()
    private val loadLatch = CountDownLatch(1)

    @Volatile
    var status: AutoModelStatus = AutoModelStatus.LOADING
        private set

    @Volatile
    var lastError: String = ""
        private set

    private var interpreter: Interpreter? = null
    private val labels = mutableListOf<String>()
    private val inputBuffer = FloatArray(WINDOW_SAMPLES)
    private val outputBuffer = Array(1) { FloatArray(CLASS_COUNT) }
    private val speechIndices: Set<Int>

    init {
        val labelText = runCatching {
            context.assets.open("models/yamnet_label_list.txt").use { it.readBytes().toString(Charsets.UTF_8) }
        }.getOrDefault("")
        labelText.lineSequence().filter { it.isNotBlank() }.forEach { labels.add(it.trim()) }
        speechIndices = labels.indices.filter { idx ->
            val n = labels[idx].lowercase()
            if (n.contains("singing bowl")) return@filter false
            n.contains("speech") || n.contains("conversation") || n.contains("narration") ||
                n.contains("singing") || n.contains("shout") || n.contains("yell") ||
                n.contains("babbling") || n.contains("whisper") || n.contains("talking")
        }.toSet()

        Thread({
            try {
                val mmf = context.assets.openFd("models/yamnet.tflite").use { fd ->
                    FileInputStream(fd.fileDescriptor).use { fis ->
                        fis.channel.map(FileChannel.MapMode.READ_ONLY, fd.startOffset, fd.declaredLength)
                    }
                }
                val options = Interpreter.Options().apply { setNumThreads(2) }
                val interp = Interpreter(mmf, options)
                synchronized(lock) {
                    interpreter = interp
                    status = AutoModelStatus.READY
                    lastError = ""
                }
            } catch (e: Throwable) {
                lastError = e.message ?: e.javaClass.simpleName
                status = AutoModelStatus.ERROR
                Log.e(tag, "Failed to load YAMNet TFLite", e)
            } finally {
                loadLatch.countDown()
            }
        }, "Yamnet-Loader").apply { isDaemon = true }.start()
    }

    fun awaitReady(timeoutSeconds: Long = 30L) {
        if (!loadLatch.await(timeoutSeconds, TimeUnit.SECONDS)) {
            throw IllegalStateException("YAMNet model load timed out after ${timeoutSeconds}s")
        }
        if (status != AutoModelStatus.READY || interpreter == null) {
            throw IllegalStateException("YAMNet failed to load: ${lastError.ifBlank { status.name }}")
        }
    }

    fun classifyOrThrow(pcm: ShortArray): YamnetResult {
        require(pcm.size >= WINDOW_SAMPLES) { "Expected >= $WINDOW_SAMPLES samples, got ${pcm.size}" }
        synchronized(lock) {
            val interp = interpreter
            if (status != AutoModelStatus.READY || interp == null) {
                throw IllegalStateException("YAMNet is not ready ($status): $lastError")
            }
            for (i in 0 until WINDOW_SAMPLES) {
                inputBuffer[i] = (pcm[i].toFloat() / 32768f).coerceIn(-1f, 1f)
            }
            outputBuffer[0].fill(0f)
            interp.run(inputBuffer, outputBuffer)
            val scores = outputBuffer[0]

            var speechScore = 0f
            for (idx in speechIndices) speechScore = maxOf(speechScore, scores[idx])

            val topEnv = scores.indices
                .filterNot { it in speechIndices }
                .map { it to scores[it] }
                .sortedByDescending { it.second }
                .take(3)
                .map { (idx, score) -> (labels.getOrNull(idx) ?: "class_$idx") to score }

            return YamnetResult(
                topClasses = topEnv,
                environmentalScore = topEnv.firstOrNull()?.second ?: 0f,
                speechScore = speechScore
            )
        }
    }

    fun close() {
        synchronized(lock) {
            runCatching { interpreter?.close() }
            interpreter = null
        }
    }

    companion object {
        const val WINDOW_SAMPLES = 15_600
        const val HOP_SAMPLES = 7_680
        const val CLASS_COUNT = 521
    }
}
