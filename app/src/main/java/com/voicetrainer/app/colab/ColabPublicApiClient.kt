package com.voicetrainer.app.colab

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * REST client for Google's official Colaboratory Public API (`https://colaboratory.googleapis.com`).
 * Handles subscription checks, runtime spec discovery, runtime provisioning via LRO polling,
 * proxy token refresh, and runtime teardown.
 */
class ColabPublicApiClient(
    private val baseUrl: String = DEFAULT_BASE_URL,
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()
) {

    suspend fun getSubscription(accessToken: String): Result<ColabSubscription> =
        withContext(Dispatchers.IO) {
            runCatching {
                val json = executeGet(accessToken, "v1beta/subscription")
                ColabJsonCodec.parseSubscription(json)
            }
        }

    suspend fun listRuntimeSpecs(accessToken: String): Result<List<ColabRuntimeSpec>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val json = executeGet(accessToken, "v1beta/runtimespecs")
                ColabJsonCodec.parseRuntimeSpecs(json)
            }
        }

    suspend fun listRuntimes(accessToken: String): Result<List<ColabRuntime>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val json = executeGet(accessToken, "v1beta/runtimes")
                ColabJsonCodec.parseRuntimes(json)
            }
        }

    suspend fun getRuntime(accessToken: String, runtimeName: String): Result<ColabRuntime> =
        withContext(Dispatchers.IO) {
            runCatching {
                val normalized = normalizeRuntimeName(runtimeName)
                val json = executeGet(accessToken, "v1beta/$normalized")
                ColabJsonCodec.parseRuntime(json)
            }
        }

    suspend fun createRuntime(
        accessToken: String,
        spec: ColabRuntimeSpecKey,
        runtimeId: String = generateRuntimeId(),
        requestId: String = UUID.randomUUID().toString(),
        maxWaitAttempts: Int = 20,
        pollDelayMs: Long = 2_000L
    ): Result<ColabRuntime> = withContext(Dispatchers.IO) {
        runCatching {
            val url = "${baseUrl.trimEnd('/')}/v1beta/runtimes".toHttpUrl().newBuilder()
                .addQueryParameter("runtimeId", runtimeId)
                .addQueryParameter("requestId", requestId)
                .build()

            val bodyJson = ColabJsonCodec.buildCreateRuntimeBody(spec)
            val req = Request.Builder()
                .url(url)
                .header("Authorization", "Bearer $accessToken")
                .header("Accept", "application/json")
                .post(bodyJson.toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()

            var op = httpClient.newCall(req).execute().use { resp ->
                val respBody = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    throw buildApiException(resp.code, respBody, "CreateRuntime")
                }
                ColabJsonCodec.parseOperation(respBody)
            }

            var attempts = 0
            while (!op.done && attempts < maxWaitAttempts) {
                attempts++
                if (op.name.isBlank()) break
                delay(pollDelayMs)
                val opPath = if (op.name.startsWith("v1/")) op.name else "v1/${op.name}"
                val waitUrl = "${baseUrl.trimEnd('/')}/$opPath:wait".toHttpUrl().newBuilder()
                    .addQueryParameter("timeout", "30s")
                    .build()
                val waitReq = Request.Builder()
                    .url(waitUrl)
                    .header("Authorization", "Bearer $accessToken")
                    .header("Accept", "application/json")
                    .get()
                    .build()
                op = httpClient.newCall(waitReq).execute().use { resp ->
                    val respBody = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        throw buildApiException(resp.code, respBody, "WaitOperation")
                    }
                    ColabJsonCodec.parseOperation(respBody)
                }
            }

            if (!op.done) {
                throw ColabApiException(
                    httpStatus = 504,
                    message = "Colab runtime creation timed out waiting for provisioning."
                )
            }

            if (op.errorCode != null) {
                when (op.errorCode) {
                    6 -> { // ALREADY_EXISTS -> retrieve existing runtime
                        return@runCatching getRuntime(accessToken, "runtimes/$runtimeId").getOrThrow()
                    }
                    9 -> throw ColabApiException(
                        httpStatus = 412,
                        rpcCode = 9,
                        message = op.errorMessage ?: "Too many active runtimes or insufficient quota/capacity."
                    )
                    7 -> throw ColabApiException(
                        httpStatus = 403,
                        rpcCode = 7,
                        message = op.errorMessage ?: "Permission denied for requested runtime spec."
                    )
                    3 -> throw ColabApiException(
                        httpStatus = 400,
                        rpcCode = 3,
                        message = op.errorMessage ?: "Invalid or unavailable runtime specification."
                    )
                    else -> throw ColabApiException(
                        httpStatus = 500,
                        rpcCode = op.errorCode,
                        message = op.errorMessage ?: "Runtime provisioning failed (code ${op.errorCode})."
                    )
                }
            }

            op.runtime ?: getRuntime(accessToken, "runtimes/$runtimeId").getOrThrow()
        }
    }

    suspend fun deleteRuntime(accessToken: String, runtimeName: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                val normalized = normalizeRuntimeName(runtimeName)
                val url = "${baseUrl.trimEnd('/')}/v1beta/$normalized".toHttpUrl().newBuilder()
                    .addQueryParameter("allowMissing", "true")
                    .build()
                val req = Request.Builder()
                    .url(url)
                    .header("Authorization", "Bearer $accessToken")
                    .delete()
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    val body = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        throw buildApiException(resp.code, body, "DeleteRuntime")
                    }
                }
                Unit
            }
        }

    private fun executeGet(accessToken: String, relativePath: String): String {
        val url = "${baseUrl.trimEnd('/')}/$relativePath"
        val req = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $accessToken")
            .header("Accept", "application/json")
            .get()
            .build()
        return httpClient.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw buildApiException(resp.code, body, relativePath)
            }
            body
        }
    }

    private fun buildApiException(code: Int, body: String, contextLabel: String): ColabApiException {
        val googleMsg = ColabJsonCodec.extractGoogleErrorMessage(body)
        val hint = if (code == 403) {
            " (Ensure 'colaboratory.googleapis.com' is enabled/allowlisted on your OAuth project, or use Manual Notebook mode.)"
        } else {
            ""
        }
        return ColabApiException(
            httpStatus = code,
            message = "Colab API $contextLabel failed ($code): $googleMsg$hint"
        )
    }

    private fun normalizeRuntimeName(runtimeName: String): String {
        val trimmed = runtimeName.trim().trimStart('/')
        return if (trimmed.startsWith("runtimes/")) trimmed else "runtimes/$trimmed"
    }

    companion object {
        const val DEFAULT_BASE_URL = "https://colaboratory.googleapis.com"

        fun generateRuntimeId(): String {
            val shortHex = UUID.randomUUID().toString().replace("-", "").take(12)
            return "vt-$shortHex"
        }
    }
}
