package com.voicetrainer.app.autocollect

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.util.Log
import java.nio.FloatBuffer
import java.nio.LongBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

enum class AutoModelStatus {
    LOADING,
    READY,
    ERROR
}

/**
 * Silero VAD V5 streaming inference via ONNX Runtime (`assets/models/silero_vad.onnx`).
 */
class SileroVad(context: Context) {
    private val tag = "SileroVad"
    private val lock = Any()
    private val loadLatch = CountDownLatch(1)

    @Volatile
    var status: AutoModelStatus = AutoModelStatus.LOADING
        private set

    @Volatile
    var lastError: String = ""
        private set

    private var env: OrtEnvironment? = null
    private var session: OrtSession? = null
    private val state = FloatArray(STATE_SIZE)
    private val contextBuffer = FloatArray(CONTEXT_SIZE)
    private val inputBuffer = FloatArray(INPUT_SAMPLES)
    private val stateBuffer = FloatArray(STATE_SIZE)
    private val srBuffer = longArrayOf(SAMPLE_RATE)
    private var scalarSr = true

    init {
        Thread({
            try {
                val modelBytes = context.assets.open("models/silero_vad.onnx").use { it.readBytes() }
                val ortEnv = OrtEnvironment.getEnvironment()
                val ortSession = OrtSession.SessionOptions().use { opts ->
                    opts.setIntraOpNumThreads(1)
                    opts.setInterOpNumThreads(1)
                    ortEnv.createSession(modelBytes, opts)
                }
                synchronized(lock) {
                    env = ortEnv
                    session = ortSession
                    status = AutoModelStatus.READY
                    lastError = ""
                }
            } catch (e: Throwable) {
                lastError = e.message ?: e.javaClass.simpleName
                status = AutoModelStatus.ERROR
                Log.e(tag, "Failed to load Silero VAD", e)
            } finally {
                loadLatch.countDown()
            }
        }, "SileroVad-Loader").apply { isDaemon = true }.start()
    }

    fun awaitReady(timeoutSeconds: Long = 30L) {
        if (!loadLatch.await(timeoutSeconds, TimeUnit.SECONDS)) {
            throw IllegalStateException("Silero VAD model load timed out after ${timeoutSeconds}s")
        }
        if (status != AutoModelStatus.READY || session == null || env == null) {
            throw IllegalStateException("Silero VAD failed to load: ${lastError.ifBlank { status.name }}")
        }
    }

    fun processOrThrow(pcm: ShortArray, offset: Int = 0, length: Int = FRAME_SAMPLES): Float {
        require(length == FRAME_SAMPLES) { "Expected $FRAME_SAMPLES samples, got $length" }
        synchronized(lock) {
            val ortSession = session
            val ortEnv = env
            if (status != AutoModelStatus.READY || ortSession == null || ortEnv == null) {
                throw IllegalStateException("Silero VAD is not ready ($status): $lastError")
            }
            System.arraycopy(contextBuffer, 0, inputBuffer, 0, CONTEXT_SIZE)
            for (i in 0 until FRAME_SAMPLES) {
                inputBuffer[CONTEXT_SIZE + i] = (pcm[offset + i].toFloat() / 32768f).coerceIn(-1f, 1f)
            }
            System.arraycopy(state, 0, stateBuffer, 0, STATE_SIZE)
            return try {
                executeInference(ortEnv, ortSession)
            } catch (e: Throwable) {
                val msg = (e.message ?: "").lowercase()
                if (scalarSr && (msg.contains("sr") || msg.contains("rank") || msg.contains("shape") || msg.contains("dimension"))) {
                    scalarSr = false
                    executeInference(ortEnv, ortSession)
                } else {
                    lastError = e.message ?: e.javaClass.simpleName
                    status = AutoModelStatus.ERROR
                    throw e
                }
            }
        }
    }

    private fun executeInference(ortEnv: OrtEnvironment, ortSession: OrtSession): Float {
        val srShape = if (scalarSr) longArrayOf() else longArrayOf(1)
        OnnxTensor.createTensor(ortEnv, FloatBuffer.wrap(inputBuffer), longArrayOf(1, INPUT_SAMPLES.toLong())).use { inputTensor ->
            OnnxTensor.createTensor(ortEnv, FloatBuffer.wrap(stateBuffer), longArrayOf(2, 1, 128)).use { stateTensor ->
                OnnxTensor.createTensor(ortEnv, LongBuffer.wrap(srBuffer), srShape).use { srTensor ->
                    ortSession.run(
                        mapOf("input" to inputTensor, "state" to stateTensor, "sr" to srTensor),
                        setOf("output", "stateN")
                    ).use { result ->
                        val out = (result.get("output").get() as OnnxTensor).floatBuffer
                        val nextState = (result.get("stateN").get() as OnnxTensor).floatBuffer
                        val prob = out.get(0).coerceIn(0f, 1f)
                        nextState.get(state, 0, STATE_SIZE)
                        System.arraycopy(inputBuffer, FRAME_SAMPLES, contextBuffer, 0, CONTEXT_SIZE)
                        return prob
                    }
                }
            }
        }
    }

    fun resetState() {
        synchronized(lock) {
            state.fill(0f)
            contextBuffer.fill(0f)
        }
    }

    fun close() {
        synchronized(lock) {
            runCatching { session?.close() }
            session = null
            env = null
        }
    }

    companion object {
        const val FRAME_SAMPLES = 512
        const val CONTEXT_SIZE = 64
        const val INPUT_SAMPLES = CONTEXT_SIZE + FRAME_SAMPLES
        const val STATE_SIZE = 2 * 1 * 128
        const val SAMPLE_RATE = 16_000L
    }
}
