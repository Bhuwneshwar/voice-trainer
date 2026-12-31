package com.voicetrainer.app.colab

import java.net.URLEncoder
import java.time.Instant

sealed class JupyterEvent {
    data class Stream(val streamName: String, val text: String) : JupyterEvent()
    data class ExecuteResult(val text: String) : JupyterEvent()
    data class ErrorOutput(val errorName: String, val errorValue: String, val traceback: List<String>) : JupyterEvent()
    data class Status(val executionState: String) : JupyterEvent()
    data class ExecuteReply(val status: String) : JupyterEvent()
    data class Other(val msgType: String) : JupyterEvent()
}

data class JupyterParsedMessage(
    val msgType: String,
    val parentMsgId: String?,
    val event: JupyterEvent
)

data class JupyterSessionInfo(
    val sessionId: String,
    val kernelId: String
)

data class JupyterExecutionOutcome(
    val success: Boolean,
    val stdout: String,
    val stderr: String,
    val resultText: String?,
    val errorSummary: String?
)

/**
 * Pure-Kotlin Jupyter Wire Protocol v5.3 message framing, parsing, URL, and chunk helpers.
 */
object JupyterProtocol {
    const val DEFAULT_CHUNK_BYTES = 10 * 1024 * 1024 // 10 MiB raw (~13.3 MiB base64, well under 50 MiB limit)

    fun buildExecuteRequestJson(
        msgId: String,
        sessionId: String,
        code: String
    ): String {
        val header = linkedMapOf<String, Any?>(
            "msg_id" to msgId,
            "username" to "voice-trainer",
            "session" to sessionId,
            "date" to Instant.now().toString(),
            "msg_type" to "execute_request",
            "version" to "5.3"
        )
        val content = linkedMapOf<String, Any?>(
            "code" to code,
            "silent" to false,
            "store_history" to true,
            "user_expressions" to emptyMap<String, Any?>(),
            "allow_stdin" to false,
            "stop_on_error" to true
        )
        val envelope = linkedMapOf<String, Any?>(
            "header" to header,
            "parent_header" to emptyMap<String, Any?>(),
            "metadata" to emptyMap<String, Any?>(),
            "channel" to "shell",
            "content" to content
        )
        return MiniJson.stringify(envelope)
    }

    fun buildInterruptRequestJson(msgId: String, sessionId: String): String {
        val header = linkedMapOf<String, Any?>(
            "msg_id" to msgId,
            "username" to "voice-trainer",
            "session" to sessionId,
            "date" to Instant.now().toString(),
            "msg_type" to "interrupt_request",
            "version" to "5.3"
        )
        return MiniJson.stringify(
            linkedMapOf(
                "header" to header,
                "parent_header" to emptyMap<String, Any?>(),
                "metadata" to emptyMap<String, Any?>(),
                "channel" to "control",
                "content" to emptyMap<String, Any?>()
            )
        )
    }

    fun parseServerMessage(rawJson: String): JupyterParsedMessage? {
        val root = runCatching { MiniJson.parseObject(rawJson) }.getOrNull() ?: return null
        val header = root.obj("header")
        val msgType = root.str("msg_type") ?: header?.str("msg_type") ?: return null
        val parentMsgId = root.obj("parent_header")?.str("msg_id")
        val content = root.obj("content") ?: emptyMap()

        val event = when (msgType) {
            "stream" -> JupyterEvent.Stream(
                streamName = content.str("name") ?: "stdout",
                text = content.str("text").orEmpty()
            )
            "execute_result" -> {
                val plain = content.obj("data")?.str("text/plain").orEmpty()
                JupyterEvent.ExecuteResult(plain)
            }
            "error" -> {
                val tb = content.arr("traceback").orEmpty().mapNotNull { it as? String }
                JupyterEvent.ErrorOutput(
                    errorName = content.str("ename") ?: "Error",
                    errorValue = content.str("evalue").orEmpty(),
                    traceback = tb
                )
            }
            "status" -> JupyterEvent.Status(
                executionState = content.str("execution_state").orEmpty()
            )
            "execute_reply" -> JupyterEvent.ExecuteReply(
                status = content.str("status") ?: "ok"
            )
            else -> JupyterEvent.Other(msgType)
        }

        return JupyterParsedMessage(
            msgType = msgType,
            parentMsgId = parentMsgId,
            event = event
        )
    }

    fun toWebSocketUrl(
        baseHttpUrl: String,
        kernelId: String,
        sessionId: String,
        proxyToken: String
    ): String {
        val trimmed = baseHttpUrl.trimEnd('/')
        val wsBase = when {
            trimmed.startsWith("https://") -> "wss://" + trimmed.removePrefix("https://")
            trimmed.startsWith("http://") -> "ws://" + trimmed.removePrefix("http://")
            else -> "wss://$trimmed"
        }
        val encodedToken = URLEncoder.encode(proxyToken, "UTF-8")
        val encodedSession = URLEncoder.encode(sessionId, "UTF-8")
        return "$wsBase/api/kernels/$kernelId/channels?session_id=$encodedSession&authuser=0&colab-runtime-proxy-token=$encodedToken"
    }

    /**
     * Returns chunk index values for Contents API PUT uploads:
     * single-chunk files omit `chunk` (`null`), multi-chunk files use `1, 2, ..., -1`.
     */
    fun chunkIndexFor(partIndexZeroBased: Int, totalParts: Int): Int? {
        if (totalParts <= 1) return null
        return if (partIndexZeroBased == totalParts - 1) -1 else partIndexZeroBased + 1
    }

    fun isTokenExpiringSoon(expireTimeIso: String, marginSeconds: Long = 300L): Boolean {
        if (expireTimeIso.isBlank()) return false
        return runCatching {
            val expiry = Instant.parse(expireTimeIso)
            Instant.now().plusSeconds(marginSeconds).isAfter(expiry)
        }.getOrDefault(false)
    }
}
