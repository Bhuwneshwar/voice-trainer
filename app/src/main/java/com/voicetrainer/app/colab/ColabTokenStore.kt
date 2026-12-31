package com.voicetrainer.app.colab

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class ColabAuthSession(
    val accessToken: String = "",
    val refreshToken: String = "",
    val expiresAtMs: Long = 0L,
    val clientId: String = "",
    val clientSecret: String = "",
    val backendUrl: String = "",
    val accountEmail: String = "",
    val isManualToken: Boolean = false
) {
    val isSignedIn: Boolean
        get() = accessToken.isNotBlank() || refreshToken.isNotBlank()

    fun isAccessTokenValid(nowMs: Long = System.currentTimeMillis()): Boolean {
        if (accessToken.isBlank()) return false
        if (expiresAtMs <= 0L) return true
        return nowMs < (expiresAtMs - 60_000L)
    }
}

/**
 * Persists user-obtained Google Colab OAuth tokens encrypted via AndroidKeyStore AES-256-GCM.
 * Never embeds or ships hardcoded OAuth credentials or tokens.
 */
class ColabTokenStore(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val _session = MutableStateFlow(loadInternal())
    val session: StateFlow<ColabAuthSession> = _session.asStateFlow()

    fun current(): ColabAuthSession = _session.value

    fun save(session: ColabAuthSession) {
        val map = linkedMapOf<String, Any?>(
            "accessToken" to session.accessToken,
            "refreshToken" to session.refreshToken,
            "expiresAtMs" to session.expiresAtMs,
            "clientId" to session.clientId,
            "clientSecret" to session.clientSecret,
            "backendUrl" to session.backendUrl,
            "accountEmail" to session.accountEmail,
            "isManualToken" to session.isManualToken
        )
        val json = MiniJson.stringify(map)
        val encrypted = encrypt(json)
        prefs.edit().putString(KEY_PAYLOAD, encrypted).apply()
        _session.value = session
    }

    fun clear() {
        prefs.edit().remove(KEY_PAYLOAD).apply()
        _session.value = ColabAuthSession()
    }

    fun savePendingPkce(pending: PendingPkceState) {
        val map = linkedMapOf<String, Any?>(
            "redirectUri" to pending.redirectUri,
            "verifier" to pending.verifier,
            "state" to pending.state,
            "clientId" to pending.clientId,
            "clientSecret" to pending.clientSecret,
            "backendUrl" to pending.backendUrl,
            "createdAtMs" to pending.createdAtMs
        )
        prefs.edit().putString(KEY_PENDING_PKCE, encrypt(MiniJson.stringify(map))).apply()
    }

    fun loadPendingPkce(maxAgeMs: Long = 15 * 60_000L): PendingPkceState? {
        val raw = prefs.getString(KEY_PENDING_PKCE, null) ?: return null
        val decrypted = decrypt(raw) ?: run {
            clearPendingPkce()
            return null
        }
        val parsed = runCatching {
            val map = MiniJson.parseObject(decrypted)
            val createdAt = map.numLong("createdAtMs") ?: 0L
            if (createdAt <= 0L || (System.currentTimeMillis() - createdAt) > maxAgeMs) {
                return@runCatching null
            }
            val redirectUri = map.str("redirectUri").orEmpty()
            val verifier = map.str("verifier").orEmpty()
            val state = map.str("state").orEmpty()
            val clientId = map.str("clientId").orEmpty()
            if (redirectUri.isBlank() || verifier.isBlank() || state.isBlank() || clientId.isBlank()) {
                return@runCatching null
            }
            PendingPkceState(
                redirectUri = redirectUri,
                verifier = verifier,
                state = state,
                clientId = clientId,
                clientSecret = map.str("clientSecret").orEmpty(),
                backendUrl = map.str("backendUrl").orEmpty(),
                createdAtMs = createdAt
            )
        }.getOrNull()
        if (parsed == null) clearPendingPkce()
        return parsed
    }

    fun clearPendingPkce() {
        prefs.edit().remove(KEY_PENDING_PKCE).apply()
    }

    private fun loadInternal(): ColabAuthSession {
        val raw = prefs.getString(KEY_PAYLOAD, null) ?: return ColabAuthSession()
        val decrypted = decrypt(raw) ?: return ColabAuthSession()
        return runCatching {
            val map = MiniJson.parseObject(decrypted)
            ColabAuthSession(
                accessToken = map.str("accessToken").orEmpty(),
                refreshToken = map.str("refreshToken").orEmpty(),
                expiresAtMs = map.numLong("expiresAtMs") ?: 0L,
                clientId = map.str("clientId").orEmpty(),
                clientSecret = map.str("clientSecret").orEmpty(),
                backendUrl = map.str("backendUrl").orEmpty(),
                accountEmail = map.str("accountEmail").orEmpty(),
                isManualToken = map.bool("isManualToken") ?: false
            )
        }.getOrDefault(ColabAuthSession())
    }

    private fun getOrCreateKey(): SecretKey {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = ks.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }

    private fun encrypt(plainText: String): String {
        val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val iv = cipher.iv
        val cipherBytes = cipher.doFinal(plainText.toByteArray(Charsets.UTF_8))
        val ivB64 = Base64.encodeToString(iv, Base64.NO_WRAP)
        val dataB64 = Base64.encodeToString(cipherBytes, Base64.NO_WRAP)
        return "$ivB64:$dataB64"
    }

    private fun decrypt(encoded: String): String? {
        val parts = encoded.split(':', limit = 2)
        if (parts.size != 2) return null
        return runCatching {
            val iv = Base64.decode(parts[0], Base64.NO_WRAP)
            val cipherBytes = Base64.decode(parts[1], Base64.NO_WRAP)
            val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(128, iv))
            String(cipher.doFinal(cipherBytes), Charsets.UTF_8)
        }.getOrNull()
    }

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "voice_trainer_colab_oauth_v1"
        private const val AES_GCM_TRANSFORMATION = "AES/GCM/NoPadding"
        private const val PREFS_NAME = "colab_auth_secure"
        private const val KEY_PAYLOAD = "encrypted_session"
        private const val KEY_PENDING_PKCE = "encrypted_pending_pkce"
    }
}
