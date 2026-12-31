package com.voicetrainer.app.colab

import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ColabProxyClientTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun uploadFileSplitsLargeFileIntoNumberedChunksEndingWithMinusOne() = runBlocking {
        val chunkValues = mutableListOf<Any?>()
        val pathsSeen = mutableListOf<String>()
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                pathsSeen += req.url.encodedPath
                assertEquals("px-token", req.header("X-Colab-Runtime-Proxy-Token"))
                val buf = Buffer()
                req.body?.writeTo(buf)
                val bodyMap = MiniJson.parseObject(buf.readUtf8())
                if (bodyMap.str("type") == "file") {
                    chunkValues += bodyMap["chunk"]
                }
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body("{}".toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()

        val proxy = ColabProxyClient(httpClient = client, wsClient = client)
        val localFile = File(tempFolder.root, "dataset.zip").apply {
            writeBytes(ByteArray(3_000) { (it % 127).toByte() })
        }
        val conn = ColabConnectionInfo("https://proxy.example", "px-token", "")

        proxy.uploadFile(conn, localFile, "content/vt_work/dataset.zip", chunkSizeBytes = 1024).getOrThrow()

        assertTrue(pathsSeen.contains("/api/contents/content"))
        assertTrue(pathsSeen.contains("/api/contents/content/vt_work"))
        assertEquals(listOf<Any?>(1L, 2L, -1L), chunkValues)
    }

    @Test
    fun downloadFileAndCreateSessionWorkAgainstProxyEndpoints() = runBlocking {
        val payload = byteArrayOf(0x08, 0x07, 0x12, 0x03, 0x41, 0x42, 0x43)
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                when {
                    req.method == "POST" && req.url.encodedPath == "/api/sessions" ->
                        Response.Builder()
                            .request(req).protocol(Protocol.HTTP_1_1).code(201).message("Created")
                            .body("""{"id":"sess-99","kernel":{"id":"kern-42"}}""".toResponseBody("application/json".toMediaType()))
                            .build()
                    req.method == "GET" && req.url.encodedPath == "/files/content/out/hello_max.onnx" ->
                        Response.Builder()
                            .request(req).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                            .body(payload.toResponseBody("application/octet-stream".toMediaType()))
                            .build()
                    else ->
                        Response.Builder()
                            .request(req).protocol(Protocol.HTTP_1_1).code(404).message("Not Found")
                            .body("{}".toResponseBody("application/json".toMediaType()))
                            .build()
                }
            }
            .build()

        val proxy = ColabProxyClient(httpClient = client, wsClient = client)
        val conn = ColabConnectionInfo("https://proxy.example", "tok", "")

        val sess = proxy.createSession(conn, "vt-test").getOrThrow()
        assertEquals("sess-99", sess.sessionId)
        assertEquals("kern-42", sess.kernelId)

        val dest = File(tempFolder.root, "hello_max.onnx")
        proxy.downloadFile(conn, "content/out/hello_max.onnx", dest).getOrThrow()
        assertTrue(dest.exists())
        assertEquals(payload.toList(), dest.readBytes().toList())
    }
}
