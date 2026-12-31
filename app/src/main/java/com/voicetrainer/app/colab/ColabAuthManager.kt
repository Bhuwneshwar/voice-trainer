package com.voicetrainer.app.colab

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import com.voicetrainer.app.MainActivity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.ConnectException
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.URLDecoder
import java.net.URLEncoder
import java.net.UnknownHostException
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

data class PendingPkceState(
    val redirectUri: String,
    val verifier: String,
    val state: String,
    val clientId: String,
    val clientSecret: String,
    val backendUrl: String = "",
    val createdAtMs: Long = System.currentTimeMillis()
) {
    val flowId: String
        get() = state.take(6)
}

/**
 * Pure-Kotlin PKCE (RFC 7636 S256) and Google OAuth 2.0 URL/token exchange helpers.
 */
object ColabOAuthHelper {
    const val GOOGLE_AUTH_ENDPOINT = "https://accounts.google.com/o/oauth2/v2/auth"
    const val GOOGLE_TOKEN_ENDPOINT = "https://oauth2.googleapis.com/token"
    const val GOOGLE_USERINFO_ENDPOINT = "https://www.googleapis.com/oauth2/v2/userinfo"
    const val RETURN_SCHEME = "voicetrainer"
    const val RETURN_HOST = "oauth-return"

    val COLAB_SCOPES = listOf(
        "openid",
        "https://www.googleapis.com/auth/userinfo.email",
        "https://www.googleapis.com/auth/userinfo.profile",
        "https://www.googleapis.com/auth/cloud-platform",
        "https://www.googleapis.com/auth/colaboratory"
    )

    fun generateCodeVerifier(): String {
        val bytes = ByteArray(32)
        SecureRandom().nextBytes(bytes)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    fun generateState(): String {
        val bytes = ByteArray(16)
        SecureRandom().nextBytes(bytes)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    fun computeS256Challenge(verifier: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(verifier.toByteArray(Charsets.US_ASCII))
        return Base64.getUrlEncoder().withoutPadding().encodeToString(digest)
    }

    fun buildAuthorizationUrl(
        clientId: String,
        redirectUri: String,
        codeChallenge: String,
        state: String,
        scopes: List<String> = COLAB_SCOPES
    ): String {
        val params = listOf(
            "client_id" to clientId.trim(),
            "redirect_uri" to redirectUri,
            "response_type" to "code",
            "scope" to scopes.joinToString(" "),
            "code_challenge" to codeChallenge,
            "code_challenge_method" to "S256",
            "state" to state,
            "access_type" to "offline",
            "prompt" to "consent"
        )
        val query = params.joinToString("&") { (k, v) ->
            "${urlEncode(k)}=${urlEncode(v)}"
        }
        return "$GOOGLE_AUTH_ENDPOINT?$query"
    }

    fun parseLoopbackQuery(requestLine: String): Map<String, String> {
        val pathPart = requestLine.split(' ').getOrNull(1) ?: return emptyMap()
        return parseQueryString(pathPart.substringAfter('?', ""))
    }

    fun parseCallbackUrl(fullUrl: String): Map<String, String> {
        val cleaned = fullUrl.trim().substringBefore('#')
        val query = cleaned.substringAfter('?', "")
        return parseQueryString(query)
    }

    fun isCallbackRequestLine(requestLine: String): Boolean {
        val pathPart = requestLine.split(' ').getOrNull(1) ?: return false
        val pathOnly = pathPart.substringBefore('?')
        return pathOnly == "/callback"
    }

    /**
     * Parses a Google Cloud OAuth `client_secret_*.json` file (`installed` or `web` wrapper).
     */
    fun parseClientSecretJson(rawJson: String): Pair<String, String> {
        val root = MiniJson.parseObject(rawJson)
        val inner = root.obj("installed") ?: root.obj("web") ?: root
        val clientId = inner.str("client_id")?.trim().orEmpty()
        val clientSecret = inner.str("client_secret")?.trim().orEmpty()
        require(clientId.isNotBlank()) {
            "client_id missing in JSON. Select the Google Cloud OAuth client_secret_*.json file."
        }
        return clientId to clientSecret
    }

    fun normalizeBackendUrl(rawUrl: String): String {
        val cleaned = rawUrl.trim().trimEnd('/')
        require(cleaned.startsWith("https://")) {
            "Backend server URL must start with https:// (e.g. https://your-site.netlify.app)"
        }
        return cleaned
    }

    private fun parseQueryString(query: String): Map<String, String> {
        if (query.isBlank()) return emptyMap()
        val result = LinkedHashMap<String, String>()
        for (pair in query.split('&')) {
            val eqIdx = pair.indexOf('=')
            if (eqIdx <= 0) continue
            val key = URLDecoder.decode(pair.substring(0, eqIdx), "UTF-8")
            val value = URLDecoder.decode(pair.substring(eqIdx + 1), "UTF-8")
            result[key] = value
        }
        return result
    }

    private fun urlEncode(value: String): String = URLEncoder.encode(value, "UTF-8")
}

/**
 * Manages user-initiated Google OAuth 2.0 PKCE authentication (non-blocking loopback server
 * with identity-scoped flow cancellation, encrypted PKCE state persistence across process death,
 * header draining, auto-return deep link, and manual callback-URL completion fallback)
 * plus manual access token support.
 */
class ColabAuthManager(
    private val context: Context,
    private val tokenStore: ColabTokenStore,
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()
) {
    private val tag = "ColabOAuth"
    private val refreshMutex = Mutex()
    private val completeMutex = Mutex()
    private val authScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var activeServerSocket: ServerSocket? = null

    @Volatile
    private var pendingPkce: PendingPkceState? = tokenStore.loadPendingPkce()

    private val _hasPendingPkce = MutableStateFlow(pendingPkce != null)
    val hasPendingPkce: StateFlow<Boolean> = _hasPendingPkce.asStateFlow()

    val session: StateFlow<ColabAuthSession> = tokenStore.session

    fun cancelPendingSignIn(reason: String = "cancelled by user") {
        val prevPending = pendingPkce
        val prevSocket = activeServerSocket
        if (prevPending != null || prevSocket != null) {
            Log.i(tag, "Closing pending OAuth flow=${prevPending?.flowId ?: "none"} ($reason)")
        }
        pendingPkce = null
        tokenStore.clearPendingPkce()
        _hasPendingPkce.value = false
        activeServerSocket = null
        runCatching { prevSocket?.close() }
    }

    suspend fun getValidAccessToken(): Result<String> = refreshMutex.withLock {
        val current = tokenStore.current()
        if (current.isAccessTokenValid()) {
            return Result.success(current.accessToken)
        }
        val canRefreshDirect = current.refreshToken.isNotBlank() && current.clientId.isNotBlank()
        val canRefreshBroker = current.refreshToken.isNotBlank() && current.backendUrl.isNotBlank()
        if (!canRefreshDirect && !canRefreshBroker) {
            return Result.failure(
                IllegalStateException("Colab OAuth session missing or expired. Sign in or paste a fresh access token.")
            )
        }
        return refreshAccessToken(current)
    }

    suspend fun saveManualAccessToken(rawToken: String): Result<ColabAuthSession> =
        withContext(Dispatchers.IO) {
            runCatching {
                val token = rawToken.trim().removePrefix("Bearer ").trim()
                require(token.isNotBlank()) { "Access token cannot be empty" }
                val email = fetchUserEmail(token).orEmpty()
                val updated = ColabAuthSession(
                    accessToken = token,
                    refreshToken = "",
                    expiresAtMs = System.currentTimeMillis() + 50 * 60_000L,
                    accountEmail = email,
                    isManualToken = true
                )
                tokenStore.save(updated)
                updated
            }
        }

    /**
     * Completes a pending PKCE login when the user pastes the browser's redirect URL
     * (works even if HyperOS froze the loopback socket or killed the app in background).
     */
    suspend fun completeFromCallbackUrl(rawCallbackUrl: String): Result<ColabAuthSession> =
        withContext(Dispatchers.IO) {
            runCatching {
                val pending = pendingPkce ?: tokenStore.loadPendingPkce()?.also {
                    pendingPkce = it
                    _hasPendingPkce.value = true
                }
                val params = ColabOAuthHelper.parseCallbackUrl(rawCallbackUrl)
                Log.i(
                    tag,
                    "completeFromCallbackUrl [hasPending=${pending != null}, flow=${pending?.flowId ?: "none"}, " +
                        "hasCode=${!params["code"].isNullOrBlank()}, hasState=${!params["state"].isNullOrBlank()}, " +
                        "hasError=${!params["error"].isNullOrBlank()}]"
                )
                if (pending == null) {
                    throw IllegalStateException("No active OAuth sign-in session. Tap 'Sign in with Google' first.")
                }
                require(params.isNotEmpty()) { "Invalid callback URL — expected ?code=...&state=..." }
                val result = completeWithParams(params, pending)
                if (pendingPkce === pending || pendingPkce == null) {
                    val sock = activeServerSocket
                    activeServerSocket = null
                    runCatching { sock?.close() }
                }
                result
            }.onFailure { err ->
                Log.w(tag, "completeFromCallbackUrl failed: ${err.javaClass.simpleName}: ${err.message}", err)
            }
        }

    /**
     * One-tap OAuth sign-in via a self-hosted HTTPS backend broker (e.g. Netlify Functions).
     * The backend holds `GOOGLE_CLIENT_SECRET`; end users need zero GCP credentials.
     */
    suspend fun signInViaBackendBroker(backendBaseUrl: String): Result<ColabAuthSession> =
        withContext(Dispatchers.IO) {
            val cleanBase = runCatching { ColabOAuthHelper.normalizeBackendUrl(backendBaseUrl) }
                .getOrElse { return@withContext Result.failure(it) }
            val configRes = fetchBackendConfig(cleanBase)
            val (clientId, scopes) = configRes.getOrElse { return@withContext Result.failure(it) }
            signInWithPkceBrowser(
                clientId = clientId,
                clientSecret = "",
                backendUrl = cleanBase,
                scopes = scopes
            )
        }

    /**
     * Launches the system browser with PKCE OAuth 2.0 and listens on a short-lived
     * `127.0.0.1` loopback port for Google's redirect callback.
     */
    suspend fun signInWithPkceBrowser(
        clientId: String,
        clientSecret: String = "",
        backendUrl: String = "",
        scopes: List<String> = ColabOAuthHelper.COLAB_SCOPES
    ): Result<ColabAuthSession> = withContext(authScope.coroutineContext) {
        var myServer: ServerSocket? = null
        var myPending: PendingPkceState? = null
        runCatching {
            val cleanClientId = clientId.trim()
            require(cleanClientId.isNotBlank()) {
                "Enter your Google Cloud OAuth Client ID first."
            }

            cancelPendingSignIn("superseded by new sign-in")

            val verifier = ColabOAuthHelper.generateCodeVerifier()
            val challenge = ColabOAuthHelper.computeS256Challenge(verifier)
            val state = ColabOAuthHelper.generateState()

            val server = ServerSocket().apply {
                reuseAddress = true
                bind(InetSocketAddress("127.0.0.1", 0), 16)
                soTimeout = 300_000
            }
            myServer = server

            val redirectUri = "http://127.0.0.1:${server.localPort}/callback"
            val pending = PendingPkceState(
                redirectUri = redirectUri,
                verifier = verifier,
                state = state,
                clientId = cleanClientId,
                clientSecret = clientSecret.trim(),
                backendUrl = backendUrl.trim().trimEnd('/')
            )
            myPending = pending
            activeServerSocket = server
            pendingPkce = pending
            tokenStore.savePendingPkce(pending)
            _hasPendingPkce.value = true

            val authUrl = ColabOAuthHelper.buildAuthorizationUrl(
                clientId = cleanClientId,
                redirectUri = redirectUri,
                codeChallenge = challenge,
                state = state,
                scopes = scopes.ifEmpty { ColabOAuthHelper.COLAB_SCOPES }
            )

            Log.i(
                tag,
                "Starting OAuth loopback listener [flow=${pending.flowId}, port=${server.localPort}, thread=${Thread.currentThread().name}]"
            )

            val callbackDeferred = CompletableDeferred<Map<String, String>>()
            val acceptedFlag = AtomicBoolean(false)

            // Start the accept loop on a dedicated daemon thread so hanging Chrome preconnects
            // never block incoming `/callback?code=...` requests.
            val acceptThread = Thread({
                Log.i(tag, "Accept loop active [flow=${pending.flowId}, port=${server.localPort}]")
                try {
                    while (!server.isClosed && pendingPkce === pending && !acceptedFlag.get()) {
                        val clientSock = try {
                            server.accept()
                        } catch (te: SocketTimeoutException) {
                            Log.w(tag, "Accept timed out [flow=${pending.flowId}, port=${server.localPort}]")
                            callbackDeferred.completeExceptionally(
                                IllegalStateException("Timed out waiting for Google OAuth callback (5 min).")
                            )
                            break
                        } catch (se: SocketException) {
                            if (acceptedFlag.get() || pendingPkce !== pending) {
                                Log.i(
                                    tag,
                                    "Accept loop ended [flow=${pending.flowId}, port=${server.localPort}, superseded=${pendingPkce !== pending}]"
                                )
                                if (pendingPkce !== pending && !callbackDeferred.isCompleted) {
                                    callbackDeferred.completeExceptionally(
                                        CancellationException("OAuth flow ${pending.flowId} superseded or cancelled.")
                                    )
                                }
                            } else {
                                Log.w(tag, "Unexpected accept SocketException [flow=${pending.flowId}, port=${server.localPort}]", se)
                                callbackDeferred.completeExceptionally(se)
                            }
                            break
                        }

                        Thread({
                            handleClientSocket(clientSock, pending, acceptedFlag, callbackDeferred, server)
                        }, "ColabOAuth-conn-${pending.flowId}").apply {
                            isDaemon = true
                            start()
                        }
                    }
                } catch (t: Throwable) {
                    if (!callbackDeferred.isCompleted) {
                        callbackDeferred.completeExceptionally(t)
                    }
                } finally {
                    if (!callbackDeferred.isCompleted && pendingPkce !== pending) {
                        callbackDeferred.completeExceptionally(
                            CancellationException("OAuth flow ${pending.flowId} superseded or cancelled.")
                        )
                    }
                }
            }, "ColabOAuth-accept-${pending.flowId}").apply {
                isDaemon = true
                start()
            }

            withContext(Dispatchers.Main) {
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(authUrl)).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                Log.i(tag, "Launching browser for OAuth [flow=${pending.flowId}, port=${server.localPort}]")
                context.startActivity(intent)
            }

            val params = callbackDeferred.await()
            // Keep reference clean; join briefly if accept thread is winding down.
            runCatching { acceptThread.join(200) }

            // Bring app to foreground BEFORE token exchange so Android/HyperOS restores
            // network & DNS access for this UID (avoids background UnknownHostException).
            bringAppToForeground()
            delay(800L)

            completeWithParams(params, pending)
        }.onFailure { err ->
            val flow = myPending?.flowId ?: "none"
            if (err is CancellationException) {
                Log.i(tag, "OAuth flow=$flow stopped: ${err.message}")
            } else {
                Log.w(
                    tag,
                    "OAuth flow=$flow failed [${err.javaClass.simpleName}: ${err.message}]",
                    err
                )
            }
        }.also {
            val server = myServer
            if (server != null) {
                if (activeServerSocket === server) {
                    activeServerSocket = null
                }
                runCatching { server.close() }
            }
        }
    }

    private fun handleClientSocket(
        clientSock: Socket,
        pending: PendingPkceState,
        acceptedFlag: AtomicBoolean,
        callbackDeferred: CompletableDeferred<Map<String, String>>,
        server: ServerSocket
    ) {
        clientSock.use { sock ->
            try {
                sock.soTimeout = 10_000
                Log.i(tag, "Incoming loopback connection [flow=${pending.flowId}, from=${sock.remoteSocketAddress}]")
                val reader = BufferedReader(InputStreamReader(sock.getInputStream()))
                val requestLine = reader.readLine().orEmpty()
                while (true) {
                    val headerLine = reader.readLine() ?: break
                    if (headerLine.isEmpty()) break
                }

                if (requestLine.isBlank()) {
                    Log.i(tag, "Ignoring empty preconnect socket [flow=${pending.flowId}]")
                    return
                }
                val safePath = requestLine.substringBefore('?')
                if (!ColabOAuthHelper.isCallbackRequestLine(requestLine)) {
                    Log.i(tag, "Ignoring non-callback path='$safePath' [flow=${pending.flowId}]")
                    val notFound = "HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
                    sock.getOutputStream().write(notFound.toByteArray(Charsets.US_ASCII))
                    sock.getOutputStream().flush()
                    return
                }

                val params = ColabOAuthHelper.parseLoopbackQuery(requestLine)
                val hasCode = !params["code"].isNullOrBlank()
                val hasError = !params["error"].isNullOrBlank()
                if (!hasCode && !hasError) {
                    Log.i(tag, "Ignoring /callback without code or error [flow=${pending.flowId}]")
                    writeHtmlResponse(
                        sock,
                        "Waiting for Google OAuth...",
                        "Return to Voice Trainer and wait or paste this page URL in the app."
                    )
                    return
                }

                Log.i(tag, "Received valid OAuth callback [flow=${pending.flowId}, hasCode=$hasCode, hasError=$hasError]")
                writeHtmlResponse(
                    sock,
                    if (hasError) "Google Sign-In Failed" else "Google Colab Sign-In Complete",
                    if (hasError) {
                        "Error: ${params["error"]}. You can return to Voice Trainer."
                    } else {
                        "Authorization received! Returning to Voice Trainer..."
                    },
                    autoReturnDeepLink = !hasError
                )
                if (acceptedFlag.compareAndSet(false, true)) {
                    callbackDeferred.complete(params)
                    runCatching { server.close() }
                }
            } catch (t: Throwable) {
                Log.i(tag, "Loopback worker finished [flow=${pending.flowId}]: ${t.javaClass.simpleName}: ${t.message}")
            }
        }
    }

    fun signOut() {
        cancelPendingSignIn("signed out")
        tokenStore.clear()
    }

    private suspend fun completeWithParams(
        params: Map<String, String>,
        pending: PendingPkceState
    ): ColabAuthSession = completeMutex.withLock {
        val currentSession = tokenStore.current()
        if (pendingPkce == null && currentSession.isAccessTokenValid() && !currentSession.isManualToken) {
            return currentSession
        }

        val oauthErr = params["error"]
        if (!oauthErr.isNullOrBlank()) {
            if (pendingPkce === pending) {
                pendingPkce = null
                tokenStore.clearPendingPkce()
                _hasPendingPkce.value = false
            }
            throw IllegalStateException("Google OAuth failed: $oauthErr")
        }
        val returnedState = params["state"]
        if (returnedState != pending.state) {
            throw IllegalStateException("OAuth state mismatch. Please start Sign in with Google again.")
        }
        val code = params["code"]?.takeIf { it.isNotBlank() }
            ?: throw IllegalStateException("Authorization code missing in OAuth callback")

        Log.i(tag, "Exchanging OAuth authorization code [flow=${pending.flowId}, broker=${pending.backendUrl.isNotBlank()}]...")
        val exchanged = exchangeAuthorizationCodeWithRetry(
            code = code,
            redirectUri = pending.redirectUri,
            verifier = pending.verifier,
            clientId = pending.clientId,
            clientSecret = pending.clientSecret,
            backendUrl = pending.backendUrl,
            flowId = pending.flowId
        )
        tokenStore.save(exchanged)
        if (pendingPkce === pending) {
            pendingPkce = null
            tokenStore.clearPendingPkce()
            _hasPendingPkce.value = false
        }
        Log.i(tag, "OAuth token exchange succeeded [flow=${pending.flowId}]")
        exchanged
    }

    private fun escapeHtml(text: String): String = text
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")

    private fun writeHtmlResponse(
        clientSock: Socket,
        heading: String,
        bodyText: String,
        autoReturnDeepLink: Boolean = false
    ) {
        val safeHeading = escapeHtml(heading)
        val safeBodyText = escapeHtml(bodyText)
        val returnUrl = "${ColabOAuthHelper.RETURN_SCHEME}://${ColabOAuthHelper.RETURN_HOST}"
        val refreshTag = if (autoReturnDeepLink) {
            "<meta http-equiv=\"refresh\" content=\"0;url=$returnUrl\">"
        } else {
            ""
        }
        val htmlBody = """
            <!doctype html>
            <html>
            <head>
              <meta charset="utf-8">
              <meta name="viewport" content="width=device-width,initial-scale=1">
              $refreshTag
              <title>Voice Trainer</title>
            </head>
            <body style="font-family:sans-serif;background:#080D1A;color:#F1F5F9;padding:28px;text-align:center;">
              <h2 style="color:#00E5FF;">$safeHeading</h2>
              <p style="color:#CBD5E1;">$safeBodyText</p>
              <a href="$returnUrl" style="display:inline-block;margin-top:16px;padding:12px 22px;background:#00E5FF;color:#080D1A;text-decoration:none;border-radius:10px;font-weight:bold;">Open Voice Trainer</a>
            </body>
            </html>
        """.trimIndent()
        val bytes = htmlBody.toByteArray(Charsets.UTF_8)
        val resp = "HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\n" +
            "Content-Length: ${bytes.size}\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n"
        clientSock.getOutputStream().write(resp.toByteArray(Charsets.US_ASCII))
        clientSock.getOutputStream().write(bytes)
        clientSock.getOutputStream().flush()
    }

    private fun bringAppToForeground() {
        runCatching {
            val intent = Intent(context, MainActivity::class.java).apply {
                addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP or
                        Intent.FLAG_ACTIVITY_CLEAR_TOP
                )
            }
            context.startActivity(intent)
        }
    }

    private fun fetchBackendConfig(backendUrl: String): Result<Pair<String, List<String>>> =
        runCatching {
            val req = Request.Builder()
                .url("$backendUrl/oauth/config")
                .header("Accept", "application/json")
                .get()
                .build()
            httpClient.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    throw IllegalStateException("Server config failed (${resp.code}): ${ColabJsonCodec.extractGoogleErrorMessage(body)}")
                }
                val obj = MiniJson.parseObject(body)
                val cid = obj.str("client_id")?.trim().orEmpty()
                require(cid.isNotBlank()) { "Server /oauth/config returned empty client_id" }
                val scopes = obj.arr("scopes").orEmpty().mapNotNull { it as? String }.filter { it.isNotBlank() }
                cid to scopes
            }
        }

    private suspend fun exchangeAuthorizationCodeWithRetry(
        code: String,
        redirectUri: String,
        verifier: String,
        clientId: String,
        clientSecret: String,
        backendUrl: String,
        flowId: String
    ): ColabAuthSession {
        val backoffMs = longArrayOf(1_000L, 2_000L)
        var lastError: Exception? = null
        for (attempt in 0..backoffMs.size) {
            try {
                return if (backendUrl.isNotBlank()) {
                    exchangeAuthorizationCodeViaBackend(
                        backendUrl = backendUrl,
                        code = code,
                        redirectUri = redirectUri,
                        verifier = verifier,
                        clientId = clientId
                    )
                } else {
                    exchangeAuthorizationCode(
                        code = code,
                        redirectUri = redirectUri,
                        verifier = verifier,
                        clientId = clientId,
                        clientSecret = clientSecret
                    )
                }
            } catch (e: Exception) {
                val isRetryableNetwork = e is UnknownHostException || e is ConnectException
                if (!isRetryableNetwork) throw e
                lastError = e
                Log.w(
                    tag,
                    "Token endpoint unreachable [flow=$flowId, attempt=${attempt + 1}/${backoffMs.size + 1}]: " +
                        "${e.javaClass.simpleName}: ${e.message}"
                )
                if (attempt < backoffMs.size) {
                    delay(backoffMs[attempt])
                }
            }
        }
        val targetHost = if (backendUrl.isNotBlank()) backendUrl else "oauth2.googleapis.com"
        throw IllegalStateException(
            "Unable to reach $targetHost (${lastError?.javaClass?.simpleName}: ${lastError?.message}). " +
                "Check Voice Trainer → App Info → Data usage (Wi-Fi / Mobile data / Background data), " +
                "VPN/Private DNS, and Battery saver = No restrictions, then try again."
        )
    }

    private fun exchangeAuthorizationCodeViaBackend(
        backendUrl: String,
        code: String,
        redirectUri: String,
        verifier: String,
        clientId: String
    ): ColabAuthSession {
        val payload = MiniJson.stringify(
            mapOf(
                "code" to code,
                "redirect_uri" to redirectUri,
                "code_verifier" to verifier
            )
        )
        val req = Request.Builder()
            .url("$backendUrl/oauth/exchange")
            .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()
        httpClient.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw IllegalStateException("Server token exchange failed (${resp.code}): ${ColabJsonCodec.extractGoogleErrorMessage(body)}")
            }
            val obj = MiniJson.parseObject(body)
            val access = obj.str("access_token").orEmpty()
            val refresh = obj.str("refresh_token").orEmpty()
            val expiresIn = obj.numLong("expires_in") ?: 3600L
            val email = obj.str("email").orEmpty()
            require(access.isNotBlank()) { "Server returned empty access_token" }
            return ColabAuthSession(
                accessToken = access,
                refreshToken = refresh,
                expiresAtMs = System.currentTimeMillis() + expiresIn * 1000L,
                clientId = clientId,
                clientSecret = "",
                backendUrl = backendUrl,
                accountEmail = email,
                isManualToken = false
            )
        }
    }

    internal fun exchangeAuthorizationCode(
        code: String,
        redirectUri: String,
        verifier: String,
        clientId: String,
        clientSecret: String
    ): ColabAuthSession {
        val formBuilder = FormBody.Builder()
            .add("grant_type", "authorization_code")
            .add("code", code)
            .add("redirect_uri", redirectUri)
            .add("client_id", clientId)
            .add("code_verifier", verifier)
        if (clientSecret.isNotBlank()) {
            formBuilder.add("client_secret", clientSecret)
        }

        val req = Request.Builder()
            .url(ColabOAuthHelper.GOOGLE_TOKEN_ENDPOINT)
            .post(formBuilder.build())
            .build()

        httpClient.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw IllegalStateException("Token exchange failed (${resp.code}): ${ColabJsonCodec.extractGoogleErrorMessage(body)}")
            }
            val obj = MiniJson.parseObject(body)
            val access = obj.str("access_token").orEmpty()
            val refresh = obj.str("refresh_token").orEmpty()
            val expiresIn = obj.numLong("expires_in") ?: 3600L
            require(access.isNotBlank()) { "Token endpoint returned empty access_token" }
            val email = fetchUserEmail(access).orEmpty()
            return ColabAuthSession(
                accessToken = access,
                refreshToken = refresh,
                expiresAtMs = System.currentTimeMillis() + expiresIn * 1000L,
                clientId = clientId,
                clientSecret = clientSecret,
                accountEmail = email,
                isManualToken = false
            )
        }
    }

    internal fun refreshAccessToken(current: ColabAuthSession): Result<String> = runCatching {
        if (current.backendUrl.isNotBlank()) {
            val payload = MiniJson.stringify(mapOf("refresh_token" to current.refreshToken))
            val req = Request.Builder()
                .url("${current.backendUrl.trimEnd('/')}/oauth/refresh")
                .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()
            httpClient.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    throw IllegalStateException("Server OAuth refresh failed (${resp.code}): ${ColabJsonCodec.extractGoogleErrorMessage(body)}")
                }
                val obj = MiniJson.parseObject(body)
                val access = obj.str("access_token").orEmpty()
                val expiresIn = obj.numLong("expires_in") ?: 3600L
                require(access.isNotBlank()) { "Server refresh returned empty access_token" }
                tokenStore.save(
                    current.copy(
                        accessToken = access,
                        expiresAtMs = System.currentTimeMillis() + expiresIn * 1000L
                    )
                )
                return@runCatching access
            }
        }

        val formBuilder = FormBody.Builder()
            .add("grant_type", "refresh_token")
            .add("refresh_token", current.refreshToken)
            .add("client_id", current.clientId)
        if (current.clientSecret.isNotBlank()) {
            formBuilder.add("client_secret", current.clientSecret)
        }

        val req = Request.Builder()
            .url(ColabOAuthHelper.GOOGLE_TOKEN_ENDPOINT)
            .post(formBuilder.build())
            .build()

        httpClient.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw IllegalStateException("OAuth refresh failed (${resp.code}): ${ColabJsonCodec.extractGoogleErrorMessage(body)}")
            }
            val obj = MiniJson.parseObject(body)
            val access = obj.str("access_token").orEmpty()
            val expiresIn = obj.numLong("expires_in") ?: 3600L
            require(access.isNotBlank()) { "Refresh returned empty access_token" }
            tokenStore.save(
                current.copy(
                    accessToken = access,
                    expiresAtMs = System.currentTimeMillis() + expiresIn * 1000L
                )
            )
            access
        }
    }

    private fun fetchUserEmail(accessToken: String): String? {
        return runCatching {
            val req = Request.Builder()
                .url(ColabOAuthHelper.GOOGLE_USERINFO_ENDPOINT)
                .header("Authorization", "Bearer $accessToken")
                .get()
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val body = resp.body?.string().orEmpty()
                MiniJson.parseObject(body).str("email")
            }
        }.getOrNull()
    }
}
