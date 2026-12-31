package com.voicetrainer.app.data

import android.content.Context
import com.voicetrainer.app.audio.AudioConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Local SharedPreferences-backed store for user settings (wake phrase & Colab broker preferences).
 * Never stores hardcoded credentials or persists OAuth access tokens.
 */
class AppPreferences(context: Context) {
    private val prefs = context.getSharedPreferences("voice_trainer_prefs", Context.MODE_PRIVATE)

    private val _wakePhrase = MutableStateFlow(
        prefs.getString(KEY_WAKE_PHRASE, AudioConfig.DEFAULT_WAKE_PHRASE)
            ?.takeIf { it.isNotBlank() } ?: AudioConfig.DEFAULT_WAKE_PHRASE
    )
    val wakePhrase: StateFlow<String> = _wakePhrase.asStateFlow()

    private val _colabOAuthBackendUrl = MutableStateFlow(
        prefs.getString(KEY_COLAB_OAUTH_BACKEND_URL, DEFAULT_OAUTH_BACKEND_URL)
            ?.takeIf { it.isNotBlank() } ?: DEFAULT_OAUTH_BACKEND_URL
    )
    val colabOAuthBackendUrl: StateFlow<String> = _colabOAuthBackendUrl.asStateFlow()

    private val _colabPreferredSpecKey = MutableStateFlow(
        prefs.getString(KEY_COLAB_PREFERRED_SPEC, "") ?: ""
    )
    val colabPreferredSpecKey: StateFlow<String> = _colabPreferredSpecKey.asStateFlow()

    private val _colabAutoDeleteRuntime = MutableStateFlow(
        prefs.getBoolean(KEY_COLAB_AUTO_DELETE_RUNTIME, true)
    )
    val colabAutoDeleteRuntime: StateFlow<Boolean> = _colabAutoDeleteRuntime.asStateFlow()

    fun setWakePhrase(phrase: String) {
        val cleaned = phrase.trim().ifBlank { AudioConfig.DEFAULT_WAKE_PHRASE }
        prefs.edit().putString(KEY_WAKE_PHRASE, cleaned).apply()
        _wakePhrase.value = cleaned
    }

    fun resetWakePhrase() {
        setWakePhrase(AudioConfig.DEFAULT_WAKE_PHRASE)
    }

    fun setColabOAuthBackendUrl(url: String) {
        val cleaned = url.trim().trimEnd('/').ifBlank { DEFAULT_OAUTH_BACKEND_URL }
        prefs.edit().putString(KEY_COLAB_OAUTH_BACKEND_URL, cleaned).apply()
        _colabOAuthBackendUrl.value = cleaned
    }

    fun setColabPreferredSpecKey(storageKey: String) {
        prefs.edit().putString(KEY_COLAB_PREFERRED_SPEC, storageKey).apply()
        _colabPreferredSpecKey.value = storageKey
    }

    fun setColabAutoDeleteRuntime(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_COLAB_AUTO_DELETE_RUNTIME, enabled).apply()
        _colabAutoDeleteRuntime.value = enabled
    }

    companion object {
        const val DEFAULT_OAUTH_BACKEND_URL = "https://voice-trainer-oauth-broker.netlify.app"
        private const val KEY_WAKE_PHRASE = "wake_phrase"
        private const val KEY_COLAB_OAUTH_BACKEND_URL = "colab_oauth_backend_url"
        private const val KEY_COLAB_PREFERRED_SPEC = "colab_preferred_spec"
        private const val KEY_COLAB_AUTO_DELETE_RUNTIME = "colab_auto_delete_runtime"
    }
}
