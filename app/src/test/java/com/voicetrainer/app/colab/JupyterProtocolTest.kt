package com.voicetrainer.app.colab

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class JupyterProtocolTest {

    @Test
    fun buildsExecuteRequestAndParsesStreamReplyAndError() {
        val reqJson = JupyterProtocol.buildExecuteRequestJson("m-1", "s-1", "print('hi')")
        val reqObj = MiniJson.parseObject(reqJson)
        assertEquals("execute_request", reqObj.obj("header")?.str("msg_type"))
        assertEquals("m-1", reqObj.obj("header")?.str("msg_id"))
        assertEquals("print('hi')", reqObj.obj("content")?.str("code"))

        val streamMsg = JupyterProtocol.parseServerMessage(
            """{"msg_type":"stream","parent_header":{"msg_id":"m-1"},"content":{"name":"stdout","text":"Epoch 1/10\n"}}"""
        )!!
        assertEquals("m-1", streamMsg.parentMsgId)
        val streamEvent = streamMsg.event as JupyterEvent.Stream
        assertEquals("stdout", streamEvent.streamName)
        assertEquals("Epoch 1/10\n", streamEvent.text)

        val errMsg = JupyterProtocol.parseServerMessage(
            """{"msg_type":"error","parent_header":{"msg_id":"m-1"},"content":{"ename":"RuntimeError","evalue":"boom","traceback":["tb1"]}}"""
        )!!
        val errEvent = errMsg.event as JupyterEvent.ErrorOutput
        assertEquals("RuntimeError", errEvent.errorName)
        assertEquals("boom", errEvent.errorValue)
    }

    @Test
    fun convertsUrlsAndComputesChunkIndices() {
        val ws = JupyterProtocol.toWebSocketUrl(
            baseHttpUrl = "https://proxy.colab.example/",
            kernelId = "k-123",
            sessionId = "s-456",
            proxyToken = "tok+abc="
        )
        assertTrue(ws.startsWith("wss://proxy.colab.example/api/kernels/k-123/channels?"))
        assertTrue(ws.contains("session_id=s-456"))
        assertTrue(ws.contains("colab-runtime-proxy-token=tok%2Babc%3D"))

        assertNull(JupyterProtocol.chunkIndexFor(0, 1))
        assertEquals(1, JupyterProtocol.chunkIndexFor(0, 3))
        assertEquals(2, JupyterProtocol.chunkIndexFor(1, 3))
        assertEquals(-1, JupyterProtocol.chunkIndexFor(2, 3))
    }
}
