package com.voicetrainer.app.ml

import ai.onnxruntime.NodeInfo
import ai.onnxruntime.OnnxJavaType
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import java.io.File
import java.nio.FloatBuffer
import java.util.Collections

data class OnnxValidationResult(
    val isValid: Boolean,
    val inputSignature: String,
    val outputSignature: String,
    val message: String
)

data class InferenceCheckResult(
    val success: Boolean,
    val latencyMs: Long,
    val outputSummary: String
)

/**
 * Validates ONNX models and runs sanity inference checks using Microsoft ONNX Runtime Android.
 */
object OnnxModelValidator {

    fun validate(file: File): OnnxValidationResult {
        val preflight = OnnxHeaderInspector.inspectFile(file)
        if (preflight.isFailure) {
            return OnnxValidationResult(
                isValid = false,
                inputSignature = "N/A",
                outputSignature = "N/A",
                message = preflight.exceptionOrNull()?.message ?: "Invalid ONNX header"
            )
        }

        return try {
            val env = OrtEnvironment.getEnvironment()
            val opts = OrtSession.SessionOptions()
            env.createSession(file.absolutePath, opts).use { session ->
                val inSig = formatNodeMap(session.inputInfo)
                val outSig = formatNodeMap(session.outputInfo)
                OnnxValidationResult(
                    isValid = true,
                    inputSignature = inSig,
                    outputSignature = outSig,
                    message = "Verified with ONNX Runtime"
                )
            }
        } catch (t: Throwable) {
            OnnxValidationResult(
                isValid = false,
                inputSignature = "N/A",
                outputSignature = "N/A",
                message = t.message ?: "ONNX Runtime failed to load model"
            )
        }
    }

    fun runSanityInference(file: File): InferenceCheckResult {
        val startNs = System.nanoTime()
        return try {
            val env = OrtEnvironment.getEnvironment()
            val opts = OrtSession.SessionOptions()
            env.createSession(file.absolutePath, opts).use { session ->
                val firstEntry = session.inputInfo.entries.firstOrNull()
                    ?: return InferenceCheckResult(false, 0L, "Model defines no inputs")
                val tensorInfo = firstEntry.value.info as? TensorInfo
                    ?: return InferenceCheckResult(false, 0L, "First input is not a Tensor")

                if (tensorInfo.type != OnnxJavaType.FLOAT) {
                    return InferenceCheckResult(
                        false,
                        0L,
                        "Unsupported input type ${tensorInfo.type} for automatic zero-tensor test"
                    )
                }

                // Replace dynamic dimensions (-1 or <= 0) with 1 (or 151 for mel frames)
                val concreteShape = LongArray(tensorInfo.shape.size) { idx ->
                    val dim = tensorInfo.shape[idx]
                    if (dim > 0L) dim else if (idx == tensorInfo.shape.lastIndex && tensorInfo.shape.size == 3) 151L else 1L
                }
                val numElements = concreteShape.fold(1L) { acc, d -> acc * d }.toInt()
                val zeros = FloatBuffer.allocate(numElements)

                OnnxTensor.createTensor(env, zeros, concreteShape).use { inputTensor ->
                    val inputs = Collections.singletonMap(firstEntry.key, inputTensor)
                    session.run(inputs).use { result ->
                        val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L
                        val outVal = result.firstOrNull()?.value?.value
                        val outDesc = when (outVal) {
                            is Array<*> -> outVal.contentDeepToString().take(80)
                            is FloatArray -> outVal.contentToString().take(80)
                            else -> outVal?.toString()?.take(80) ?: "ok"
                        }
                        InferenceCheckResult(
                            success = true,
                            latencyMs = elapsedMs,
                            outputSummary = "Shape ${concreteShape.contentToString()} -> $outDesc"
                        )
                    }
                }
            }
        } catch (t: Throwable) {
            InferenceCheckResult(
                success = false,
                latencyMs = (System.nanoTime() - startNs) / 1_000_000L,
                outputSummary = t.message ?: "Inference failed"
            )
        }
    }

    private fun formatNodeMap(nodes: Map<String, NodeInfo>): String {
        if (nodes.isEmpty()) return "None"
        return nodes.entries.joinToString("; ") { (name, info) ->
            val tensorInfo = info.info as? TensorInfo
            if (tensorInfo != null) {
                "$name: ${tensorInfo.type}${tensorInfo.shape.contentToString()}"
            } else {
                "$name: ${info.info.javaClass.simpleName}"
            }
        }
    }
}
