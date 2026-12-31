package com.voicetrainer.app.colab

import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ColabPublicApiClientTest {

    private fun fakeClient(handler: (okhttp3.Request) -> Pair<Int, String>): OkHttpClient {
        return OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val (code, body) = handler(req)
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(code)
                    .message(if (code in 200..299) "OK" else "Error")
                    .body(body.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()
    }

    @Test
    fun parsesSubscriptionRuntimeSpecsAndActiveRuntimes() = runBlocking {
        val client = ColabPublicApiClient(
            baseUrl = "https://colaboratory.example",
            httpClient = fakeClient { req ->
                assertEquals("Bearer test-token", req.header("Authorization"))
                when {
                    req.url.encodedPath == "/v1beta/subscription" ->
                        200 to """{"name":"subscription","tier":"SUBSCRIPTION_TIER_PRO"}"""
                    req.url.encodedPath == "/v1beta/runtimespecs" ->
                        200 to """
                            {
                              "runtimeSpecs": [
                                {"key":{"variant":"VARIANT_CPU","accelerator":"NONE","shape":"SHAPE_STANDARD"},"eligible":true},
                                {"key":{"variant":"VARIANT_GPU","accelerator":"T4","shape":"SHAPE_STANDARD"},"eligible":true},
                                {"key":{"variant":"VARIANT_GPU","accelerator":"A100","shape":"SHAPE_HIGHMEM"},"eligible":false}
                              ]
                            }
                        """.trimIndent()
                    req.url.encodedPath == "/v1beta/runtimes" ->
                        200 to """
                            {
                              "runtimes": [
                                {
                                  "name":"runtimes/vt-abc",
                                  "runtimeSpec":{"variant":"VARIANT_GPU","accelerator":"T4","shape":"SHAPE_STANDARD"},
                                  "connectionInfo":{"url":"https://proxy.example","token":"px-1","expireTime":"2026-12-30T16:00:00Z"}
                                }
                              ]
                            }
                        """.trimIndent()
                    else -> 404 to """{"error":{"message":"not found"}}"""
                }
            }
        )

        val sub = client.getSubscription("test-token").getOrThrow()
        assertEquals(ColabSubscriptionTier.SUBSCRIPTION_TIER_PRO, sub.tier)

        val specs = client.listRuntimeSpecs("test-token").getOrThrow()
        assertEquals(3, specs.size)
        assertTrue(specs[1].eligible)
        assertEquals("GPU (T4) • Standard", specs[1].key.displayLabel())
        assertFalse(specs[2].eligible)

        val runtimes = client.listRuntimes("test-token").getOrThrow()
        assertEquals(1, runtimes.size)
        assertEquals("vt-abc", runtimes[0].runtimeId)
        assertEquals("px-1", runtimes[0].connectionInfo?.token)
    }

    @Test
    fun createRuntimePollsLongRunningOperationUntilDone() = runBlocking {
        var calls = 0
        val client = ColabPublicApiClient(
            baseUrl = "https://colaboratory.example",
            httpClient = fakeClient { req ->
                calls++
                when {
                    req.method == "POST" && req.url.encodedPath == "/v1beta/runtimes" ->
                        200 to """{"name":"operations/op-123","done":false}"""
                    req.method == "GET" && req.url.encodedPath == "/v1/operations/op-123:wait" ->
                        200 to """
                            {
                              "name":"operations/op-123",
                              "done":true,
                              "response":{
                                "name":"runtimes/vt-111",
                                "runtimeSpec":{"variant":"VARIANT_GPU","accelerator":"T4","shape":"SHAPE_STANDARD"},
                                "connectionInfo":{"url":"https://proxy.example","token":"tok-9","expireTime":"2026-12-30T17:00:00Z"}
                              }
                            }
                        """.trimIndent()
                    else -> 500 to """{"error":{"message":"unexpected ${req.method} ${req.url}"}}"""
                }
            }
        )

        val rt = client.createRuntime(
            accessToken = "tok",
            spec = ColabRuntimeSpecKey.DEFAULT_T4,
            runtimeId = "vt-111",
            pollDelayMs = 1L
        ).getOrThrow()

        assertEquals(2, calls)
        assertEquals("runtimes/vt-111", rt.name)
        assertEquals("https://proxy.example", rt.connectionInfo?.url)
    }

    @Test
    fun createRuntimeMapsFailedPreconditionAndRecoversAlreadyExists() = runBlocking {
        val failedPrecondClient = ColabPublicApiClient(
            baseUrl = "https://colaboratory.example",
            httpClient = fakeClient { _ ->
                200 to """{"name":"operations/op-err","done":true,"error":{"code":9,"message":"quota exhausted"}}"""
            }
        )
        val err = failedPrecondClient.createRuntime("tok", ColabRuntimeSpecKey.DEFAULT_T4, pollDelayMs = 1L)
            .exceptionOrNull() as ColabApiException
        assertEquals(412, err.httpStatus)
        assertEquals(9, err.rpcCode)

        val alreadyExistsClient = ColabPublicApiClient(
            baseUrl = "https://colaboratory.example",
            httpClient = fakeClient { req ->
                when (req.method) {
                    "POST" -> 200 to """{"name":"operations/op-dup","done":true,"error":{"code":6,"message":"exists"}}"""
                    "GET" -> 200 to """
                        {
                          "name":"runtimes/vt-dup",
                          "runtimeSpec":{"variant":"VARIANT_CPU","accelerator":"NONE","shape":"SHAPE_STANDARD"},
                          "connectionInfo":{"url":"https://dup.example","token":"t","expireTime":"2026-12-30T18:00:00Z"}
                        }
                    """.trimIndent()
                    else -> 404 to "{}"
                }
            }
        )
        val recovered = alreadyExistsClient.createRuntime(
            accessToken = "tok",
            spec = ColabRuntimeSpecKey.DEFAULT_CPU,
            runtimeId = "vt-dup",
            pollDelayMs = 1L
        ).getOrThrow()
        assertEquals("runtimes/vt-dup", recovered.name)
    }

    @Test
    fun deleteRuntimeAndForbiddenHintWorkProperly() = runBlocking {
        var sawAllowMissing = false
        val client = ColabPublicApiClient(
            baseUrl = "https://colaboratory.example",
            httpClient = fakeClient { req ->
                when (req.method) {
                    "DELETE" -> {
                        sawAllowMissing = req.url.queryParameter("allowMissing") == "true"
                        200 to "{}"
                    }
                    else -> 403 to """{"error":{"message":"API not enabled"}}"""
                }
            }
        )

        client.deleteRuntime("tok", "runtimes/vt-1").getOrThrow()
        assertTrue(sawAllowMissing)

        val ex = client.getSubscription("tok").exceptionOrNull() as ColabApiException
        assertEquals(403, ex.httpStatus)
        assertTrue(ex.message.contains("colaboratory.googleapis.com"))
    }
}
