package com.voicetrainer.app.ml

import ai.onnxruntime.NodeInfo
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import java.io.File

data class OnnxValidationResult(
    val isValid: Boolean,
    val inputSignature: String,
    val outputSignature: String,
    val message: String
)

/**
 * Validates ONNX models using Microsoft ONNX Runtime Android.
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
