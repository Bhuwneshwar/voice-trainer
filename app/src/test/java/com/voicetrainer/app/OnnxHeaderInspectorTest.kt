package com.voicetrainer.app

import com.voicetrainer.app.ml.OnnxHeaderInspector
import org.junit.Assert.assertTrue
import org.junit.Test

class OnnxHeaderInspectorTest {

    @Test
    fun acceptsValidOnnxProtobufHeaderAndRejectsHtmlZipPickle() {
        // ONNX ModelProto typically begins with field 1 (ir_version, wire type 0 -> tag 0x08)
        val validPrefix = byteArrayOf(0x08, 0x07, 0x12, 0x07, 0x70, 0x79, 0x74, 0x6F, 0x72, 0x63, 0x68)
        assertTrue(OnnxHeaderInspector.inspectPrefixBytes(validPrefix).isSuccess)

        val htmlError = "<!DOCTYPE html><html>Error</html>".toByteArray(Charsets.US_ASCII)
        assertTrue(OnnxHeaderInspector.inspectPrefixBytes(htmlError).isFailure)

        val zipHeader = byteArrayOf(0x50, 0x4B, 0x03, 0x04, 0x14, 0x00, 0x00, 0x00)
        assertTrue(OnnxHeaderInspector.inspectPrefixBytes(zipHeader).isFailure)

        val pickleHeader = byteArrayOf(0x80.toByte(), 0x04, 0x95.toByte(), 0x10, 0x00, 0x00, 0x00, 0x00)
        assertTrue(OnnxHeaderInspector.inspectPrefixBytes(pickleHeader).isFailure)
    }
}
