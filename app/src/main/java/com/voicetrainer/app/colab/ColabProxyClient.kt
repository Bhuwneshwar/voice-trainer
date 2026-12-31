package com.voicetrainer.app.colab

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.URLEncoder
import java.util.Base64
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Data-plane client talking directly to a provisioned Colab runtime proxy (`connectionInfo.url`):
 * - Creates directories and uploads files via Jupyter `/api/contents/{path}` (chunked base64)
 * - Downloads output artifacts (`.onnx`, reports, configs) via `/files/{path}`
 * - Opens Jupyter sessions via `/api/sessions` and executes Python over WebSocket `/api/kernels/{id}/channels`
 */
class ColabProxyClient(
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(300, TimeUnit.SECONDS)
        .writeTimeout(300, TimeUnit.SECONDS)
        .build(),
    private val wsClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .pingInterval(25, TimeUnit.SECONDS)
        .build()
) {

    suspend fun ensureDirectory(
        connectionInfo: ColabConnectionInfo,
        remoteDirPath: String
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val segments = remoteDirPath.trim('/').split('/').filter { it.isNotBlank() }
            var current = ""
            for (seg in segments) {
                current = if (current.isEmpty()) seg else "$current/$seg"
                val url = buildContentsUrl(connectionInfo, current)
                val body = MiniJson.stringify(mapOf("type" to "directory"))
                val req = Request.Builder()
                    .url(url)
                    .header("X-Colab-Runtime-Proxy-Token", connectionInfo.token)
                    .header("X-Colab-Client-Agent", "voice-trainer")
                    .put(body.toRequestBody(JSON_MEDIA_TYPE))
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful && resp.code != 409) {
                        val txt = resp.body?.string().orEmpty()
                        throw IllegalStateException("Create directory '$current' failed (${resp.code}): ${txt.take(180)}")
                    }
                }
            }
        }
    }

    suspend fun uploadFile(
        connectionInfo: ColabConnectionInfo,
        localFile: File,
        remotePath: String,
        chunkSizeBytes: Int = JupyterProtocol.DEFAULT_CHUNK_BYTES,
        onProgress: (uploadedBytes: Long, totalBytes: Long) -> Unit = { _, _ -> }
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            require(localFile.exists() && localFile.isFile) { "Local file not found: ${localFile.path}" }
            val normalizedRemote = remotePath.trimStart('/')
            val parentDir = normalizedRemote.substringBeforeLast('/', "")
            if (parentDir.isNotBlank()) {
                ensureDirectory(connectionInfo, parentDir).getOrThrow()
            }

            val totalBytes = localFile.length()
            val totalParts = ((totalBytes + chunkSizeBytes - 1) / chunkSizeBytes).toInt().coerceAtLeast(1)
            val fileName = normalizedRemote.substringAfterLast('/')
            val url = buildContentsUrl(connectionInfo, normalizedRemote)

            BufferedInputStream(FileInputStream(localFile), 64 * 1024).use { input ->
                val chunkBuf = ByteArray(chunkSizeBytes.coerceAtLeast(1024))
                var bytesSent = 0L
                for (partIdx in 0 until totalParts) {
                    val read = readFullChunk(input, chunkBuf)
                    val slice = if (read == chunkBuf.size) chunkBuf else chunkBuf.copyOf(read)
                    val b64 = Base64.getEncoder().encodeToString(slice)

                    val payload = linkedMapOf<String, Any?>(
                        "name" to fileName,
                        "path" to normalizedRemote,
                        "type" to "file",
                        "format" to "base64",
                        "content" to b64
                    )
                    JupyterProtocol.chunkIndexFor(partIdx, totalParts)?.let { chunkNum ->
                        payload["chunk"] = chunkNum
                    }

                    val req = Request.Builder()
                        .url(url)
                        .header("X-Colab-Runtime-Proxy-Token", connectionInfo.token)
                        .header("X-Colab-Client-Agent", "voice-trainer")
                        .put(MiniJson.stringify(payload).toRequestBody(JSON_MEDIA_TYPE))
                        .build()

                    httpClient.newCall(req).execute().use { resp ->
                        if (!resp.isSuccessful) {
                            val txt = resp.body?.string().orEmpty()
                            throw IllegalStateException("Upload '$normalizedRemote' failed (${resp.code}): ${txt.take(180)}")
                        }
                    }

                    bytesSent += read
                    onProgress(bytesSent, totalBytes)
                }
            }
        }
    }

    suspend fun downloadFile(
        connectionInfo: ColabConnectionInfo,
        remotePath: String,
        destFile: File,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit = { _, _ -> }
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanPath = encodePathSegments(remotePath.trimStart('/'))
            val url = "${connectionInfo.url.trimEnd('/')}/files/$cleanPath".toHttpUrl().newBuilder()
                .addQueryParameter("authuser", "0")
                .addQueryParameter("colab-runtime-proxy-token", connectionInfo.token)
                .build()

            val req = Request.Builder()
                .url(url)
                .header("X-Colab-Runtime-Proxy-Token", connectionInfo.token)
                .header("X-Colab-Client-Agent", "voice-trainer")
                .get()
                .build()

            destFile.parentFile?.mkdirs()
            val tempFile = File(destFile.parentFile, "${destFile.name}.part")
            try {
                httpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        val txt = resp.body?.string().orEmpty()
                        throw IllegalStateException("Download '$remotePath' failed (${resp.code}): ${txt.take(180)}")
                    }
                    val body = resp.body ?: throw IllegalStateException("Empty download body for $remotePath")
                    val totalBytes = body.contentLength()
                    var downloaded = 0L
                    BufferedInputStream(body.byteStream(), 32 * 1024).use { input ->
                        BufferedOutputStream(FileOutputStream(tempFile), 32 * 1024).use { out ->
                            val buf = ByteArray(16 * 1024)
                            while (true) {
                                val read = input.read(buf)
                                if (read <= 0) break
                                out.write(buf, 0, read)
                                downloaded += read
                                onProgress(downloaded, totalBytes)
                            }
                            out.flush()
                        }
                    }
                }
                if (destFile.exists()) destFile.delete()
                if (!tempFile.renameTo(destFile)) {
                    tempFile.copyTo(destFile, overwrite = true)
                    tempFile.delete()
                }
                destFile
            } catch (t: Throwable) {
                tempFile.delete()
                throw t
            }
        }
    }

    suspend fun createSession(
        connectionInfo: ColabConnectionInfo,
        sessionName: String = "voice-trainer-${UUID.randomUUID().toString().take(8)}"
    ): Result<JupyterSessionInfo> = withContext(Dispatchers.IO) {
        runCatching {
            val url = "${connectionInfo.url.trimEnd('/')}/api/sessions".toHttpUrl().newBuilder()
                .addQueryParameter("authuser", "0")
                .addQueryParameter("colab-runtime-proxy-token", connectionInfo.token)
                .build()

            val body = MiniJson.stringify(
                mapOf(
                    "name" to sessionName,
                    "path" to sessionName,
                    "type" to "notebook",
                    "kernel" to mapOf("name" to "python3")
                )
            )
            val req = Request.Builder()
                .url(url)
                .header("X-Colab-Runtime-Proxy-Token", connectionInfo.token)
                .header("X-Colab-Client-Agent", "voice-trainer")
                .post(body.toRequestBody(JSON_MEDIA_TYPE))
                .build()

            httpClient.newCall(req).execute().use { resp ->
                val respBody = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    throw IllegalStateException("Create Jupyter session failed (${resp.code}): ${respBody.take(180)}")
                }
                val root = MiniJson.parseObject(respBody)
                val sessionId = root.str("id")
                    ?: throw IllegalStateException("Missing session id in response")
                val kernelId = root.obj("kernel")?.str("id")
                    ?: throw IllegalStateException("Missing kernel id in response")
                JupyterSessionInfo(sessionId = sessionId, kernelId = kernelId)
            }
        }
    }

    suspend fun deleteSession(
        connectionInfo: ColabConnectionInfo,
        sessionId: String
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val url = "${connectionInfo.url.trimEnd('/')}/api/sessions/$sessionId".toHttpUrl().newBuilder()
                .addQueryParameter("authuser", "0")
                .addQueryParameter("colab-runtime-proxy-token", connectionInfo.token)
                .build()
            val req = Request.Builder()
                .url(url)
                .header("X-Colab-Runtime-Proxy-Token", connectionInfo.token)
                .header("X-Colab-Client-Agent", "voice-trainer")
                .delete()
                .build()
            httpClient.newCall(req).execute().use { /* ignore 404 on cleanup */ }
            Unit
        }
    }

    suspend fun executeCodeStreaming(
        connectionInfo: ColabConnectionInfo,
        kernelId: String,
        code: String,
        onStreamChunk: (streamName: String, text: String) -> Unit = { _, _ -> }
    ): Result<JupyterExecutionOutcome> = withContext(Dispatchers.IO) {
        val wsSessionId = UUID.randomUUID().toString()
        val msgId = UUID.randomUUID().toString()
        val wsUrl = JupyterProtocol.toWebSocketUrl(
            baseHttpUrl = connectionInfo.url,
            kernelId = kernelId,
            sessionId = wsSessionId,
            proxyToken = connectionInfo.token
        )

        val deferred = CompletableDeferred<JupyterExecutionOutcome>()
        val firstDoneSignal = CompletableDeferred<Unit>()
        val stdoutBuilder = StringBuilder()
        val stderrBuilder = StringBuilder()
        var resultText: String? = null
        var errorSummary: String? = null
        val sawReply = AtomicBoolean(false)
        val sawIdle = AtomicBoolean(false)
        val replyOk = AtomicBoolean(true)

        val req = Request.Builder()
            .url(wsUrl)
            .header("X-Colab-Runtime-Proxy-Token", connectionInfo.token)
            .header("X-Colab-Client-Agent", "voice-trainer")
            .build()

        var socketRef: WebSocket? = null

        fun buildOutcome() = JupyterExecutionOutcome(
            success = replyOk.get() && errorSummary == null,
            stdout = stdoutBuilder.toString(),
            stderr = stderrBuilder.toString(),
            resultText = resultText,
            errorSummary = errorSummary
        )

        fun tryComplete() {
            if (sawReply.get() && sawIdle.get() && !deferred.isCompleted) {
                deferred.complete(buildOutcome())
                firstDoneSignal.complete(Unit)
            }
        }

        val listener = object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                val frame = JupyterProtocol.buildExecuteRequestJson(
                    msgId = msgId,
                    sessionId = wsSessionId,
                    code = code
                )
                webSocket.send(frame)
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                val parsed = JupyterProtocol.parseServerMessage(text) ?: return
                if (parsed.parentMsgId != null && parsed.parentMsgId != msgId) return

                when (val ev = parsed.event) {
                    is JupyterEvent.Stream -> {
                        if (ev.streamName == "stderr") {
                            stderrBuilder.append(ev.text)
                        } else {
                            stdoutBuilder.append(ev.text)
                        }
                        onStreamChunk(ev.streamName, ev.text)
                    }
                    is JupyterEvent.ExecuteResult -> {
                        resultText = ev.text
                    }
                    is JupyterEvent.ErrorOutput -> {
                        replyOk.set(false)
                        errorSummary = "${ev.errorName}: ${ev.errorValue}"
                        val joined = ev.traceback.joinToString("\n")
                        stderrBuilder.appendLine(joined.ifBlank { errorSummary })
                        onStreamChunk("stderr", "$errorSummary\n")
                    }
                    is JupyterEvent.ExecuteReply -> {
                        sawReply.set(true)
                        if (ev.status != "ok") {
                            replyOk.set(false)
                            if (errorSummary == null) errorSummary = "Kernel execution status: ${ev.status}"
                        }
                        tryComplete()
                        firstDoneSignal.complete(Unit)
                    }
                    is JupyterEvent.Status -> {
                        if (ev.executionState == "idle" && (parsed.parentMsgId == msgId || sawReply.get())) {
                            sawIdle.set(true)
                            tryComplete()
                            firstDoneSignal.complete(Unit)
                        } else if (ev.executionState == "dead" && !deferred.isCompleted) {
                            deferred.complete(
                                JupyterExecutionOutcome(
                                    success = false,
                                    stdout = stdoutBuilder.toString(),
                                    stderr = stderrBuilder.toString(),
                                    resultText = resultText,
                                    errorSummary = "Colab kernel died (possibly out of memory)."
                                )
                            )
                            firstDoneSignal.complete(Unit)
                        }
                    }
                    is JupyterEvent.Other -> Unit
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (!deferred.isCompleted) {
                    deferred.completeExceptionally(
                        IllegalStateException(
                            "WebSocket execution error (${response?.code ?: "conn"}): ${t.message}",
                            t
                        )
                    )
                    firstDoneSignal.complete(Unit)
                }
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (!deferred.isCompleted) {
                    if (sawReply.get() || sawIdle.get()) {
                        sawIdle.set(true)
                        sawReply.set(true)
                        tryComplete()
                    } else {
                        deferred.completeExceptionally(
                            IllegalStateException("Colab WebSocket closed early ($code): $reason")
                        )
                        firstDoneSignal.complete(Unit)
                    }
                }
            }
        }

        try {
            socketRef = wsClient.newWebSocket(req, listener)
            firstDoneSignal.await()
            val outcome = withTimeoutOrNull(5_000L) {
                deferred.await()
            } ?: buildOutcome()
            Result.success(outcome)
        } catch (ce: CancellationException) {
            runCatching {
                socketRef?.send(
                    JupyterProtocol.buildInterruptRequestJson(
                        msgId = UUID.randomUUID().toString(),
                        sessionId = wsSessionId
                    )
                )
            }
            throw ce
        } catch (t: Throwable) {
            Result.failure(t)
        } finally {
            runCatching { socketRef?.close(1000, "done") }
        }
    }

    private fun buildContentsUrl(connectionInfo: ColabConnectionInfo, remotePath: String) =
        "${connectionInfo.url.trimEnd('/')}/api/contents/${encodePathSegments(remotePath)}"
            .toHttpUrl()
            .newBuilder()
            .addQueryParameter("authuser", "0")
            .addQueryParameter("colab-runtime-proxy-token", connectionInfo.token)
            .build()

    private fun encodePathSegments(path: String): String =
        path.split('/')
            .filter { it.isNotBlank() }
            .joinToString("/") { URLEncoder.encode(it, "UTF-8").replace("+", "%20") }

    private fun readFullChunk(input: BufferedInputStream, buffer: ByteArray): Int {
        var total = 0
        while (total < buffer.size) {
            val read = input.read(buffer, total, buffer.size - total)
            if (read <= 0) break
            total += read
        }
        return total
    }

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}
