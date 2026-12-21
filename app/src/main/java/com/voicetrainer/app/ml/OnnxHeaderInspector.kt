package com.voicetrainer.app.ml

import java.io.File
import java.io.FileInputStream

/**
 * Pure-Kotlin ONNX protobuf pre-flight validator (safe for JVM unit tests and Android).
 * Rejects common corrupt/HTML error downloads before handing bytes to native ONNX Runtime.
 */
object OnnxHeaderInspector {

    fun inspectFile(file: File): Result<Unit> = runCatching {
        require(file.exists() && file.isFile) { "Model file does not exist" }
        val size = file.length()
        require(size >= 16L) { "File too small ($size bytes) to be a valid ONNX model" }

        val prefix = ByteArray(64.coerceAtMost(size.toInt()))
        FileInputStream(file).use { input ->
            val read = input.read(prefix)
            require(read >= 16) { "Unable to read ONNX file header" }
        }
        inspectPrefixBytes(prefix).getOrThrow()
    }

    fun inspectPrefixBytes(prefix: ByteArray): Result<Unit> = runCatching {
        require(prefix.size >= 8) { "Model header shorter than 8 bytes" }

        val textHead = String(prefix, 0, prefix.size.coerceAtMost(32), Charsets.US_ASCII).trimStart()
        require(!textHead.startsWith("<") && !textHead.startsWith("{")) {
            "File looks like HTML/JSON text instead of binary ONNX protobuf"
        }
        // Reject ZIP/PK archives (e.g., someone picked a .zip instead of .onnx)
        require(!(prefix[0] == 0x50.toByte() && prefix[1] == 0x4B.toByte())) {
            "File is a ZIP archive, not an unzipped .onnx model"
        }
        // Reject Python pickle protocol headers (0x80 0x02..0x05)
        require(!(prefix[0] == 0x80.toByte() && prefix[1] in 2..5)) {
            "Python pickle (.pkl) files are not supported on Android; export ONNX instead"
        }

        // First byte of an ONNX ModelProto protobuf message is a valid field tag:
        // field number 1..8, wire type 0 (varint) or 2 (length-delimited) -> (field << 3) | wireType
        val firstByte = prefix[0].toInt() and 0xFF
        val wireType = firstByte and 0x07
        val fieldNumber = firstByte ushr 3
        require(fieldNumber in 1..15 && (wireType == 0 || wireType == 2)) {
            "Header does not start with a valid ONNX ModelProto protobuf tag (0x${firstByte.toString(16)})"
        }
    }
}
