package com.voicetrainer.app.data

import android.content.Context
import com.voicetrainer.app.audio.AudioConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class DriveSyncMode {
    SAF_TREE,
    DRIVE_REST
}

/**
 * Local SharedPreferences-backed store for user settings (wake phrase, Drive folder URI/ID).
 * Never stores hardcoded credentials or persists OAuth access tokens.
 */
class AppPreferences(context: Context) {
    private val prefs = context.getSharedPreferences("voice_trainer_prefs", Context.MODE_PRIVATE)

    private val _wakePhrase = MutableStateFlow(
        prefs.getString(KEY_WAKE_PHRASE, AudioConfig.DEFAULT_WAKE_PHRASE)
            ?.takeIf { it.isNotBlank() } ?: AudioConfig.DEFAULT_WAKE_PHRASE
    )
    val wakePhrase: StateFlow<String> = _wakePhrase.asStateFlow()

    private val _driveSyncMode = MutableStateFlow(
        runCatching {
            DriveSyncMode.valueOf(
                prefs.getString(KEY_DRIVE_SYNC_MODE, DriveSyncMode.SAF_TREE.name)
                    ?: DriveSyncMode.SAF_TREE.name
            )
        }.getOrDefault(DriveSyncMode.SAF_TREE)
    )
    val driveSyncMode: StateFlow<DriveSyncMode> = _driveSyncMode.asStateFlow()

    private val _driveFolderUri = MutableStateFlow(prefs.getString(KEY_DRIVE_FOLDER_URI, null))
    val driveFolderUri: StateFlow<String?> = _driveFolderUri.asStateFlow()

    private val _driveFolderLabel = MutableStateFlow(prefs.getString(KEY_DRIVE_FOLDER_LABEL, null))
    val driveFolderLabel: StateFlow<String?> = _driveFolderLabel.asStateFlow()

    private val _driveRestFolderId = MutableStateFlow(
        prefs.getString(KEY_DRIVE_REST_FOLDER_ID, "") ?: ""
    )
    val driveRestFolderId: StateFlow<String> = _driveRestFolderId.asStateFlow()

    private val _lastDriveSyncSummary = MutableStateFlow(prefs.getString(KEY_LAST_DRIVE_SYNC, null))
    val lastDriveSyncSummary: StateFlow<String?> = _lastDriveSyncSummary.asStateFlow()

    private val _colabWakeWordUrl = MutableStateFlow(
        prefs.getString(KEY_COLAB_WAKE_WORD_URL, DEFAULT_COLAB_URL) ?: DEFAULT_COLAB_URL
    )
    val colabWakeWordUrl: StateFlow<String> = _colabWakeWordUrl.asStateFlow()

    private val _colabVoiceVerifyUrl = MutableStateFlow(
        prefs.getString(KEY_COLAB_VOICE_VERIFY_URL, DEFAULT_COLAB_URL) ?: DEFAULT_COLAB_URL
    )
    val colabVoiceVerifyUrl: StateFlow<String> = _colabVoiceVerifyUrl.asStateFlow()

    fun setWakePhrase(phrase: String) {
        val cleaned = phrase.trim().ifBlank { AudioConfig.DEFAULT_WAKE_PHRASE }
        prefs.edit().putString(KEY_WAKE_PHRASE, cleaned).apply()
        _wakePhrase.value = cleaned
    }

    fun resetWakePhrase() {
        setWakePhrase(AudioConfig.DEFAULT_WAKE_PHRASE)
    }

    fun setDriveSyncMode(mode: DriveSyncMode) {
        prefs.edit().putString(KEY_DRIVE_SYNC_MODE, mode.name).apply()
        _driveSyncMode.value = mode
    }

    fun setDriveFolder(uri: String?, label: String?) {
        prefs.edit()
            .putString(KEY_DRIVE_FOLDER_URI, uri)
            .putString(KEY_DRIVE_FOLDER_LABEL, label)
            .apply()
        _driveFolderUri.value = uri
        _driveFolderLabel.value = label
    }

    fun setDriveRestFolderId(rawInput: String) {
        val extracted = extractDriveFolderId(rawInput)
        prefs.edit().putString(KEY_DRIVE_REST_FOLDER_ID, extracted).apply()
        _driveRestFolderId.value = extracted
    }

    fun setLastDriveSyncSummary(summary: String?) {
        prefs.edit().putString(KEY_LAST_DRIVE_SYNC, summary).apply()
        _lastDriveSyncSummary.value = summary
    }

    fun setColabWakeWordUrl(url: String) {
        val cleaned = url.trim().ifBlank { DEFAULT_COLAB_URL }
        prefs.edit().putString(KEY_COLAB_WAKE_WORD_URL, cleaned).apply()
        _colabWakeWordUrl.value = cleaned
    }

    fun setColabVoiceVerifyUrl(url: String) {
        val cleaned = url.trim().ifBlank { DEFAULT_COLAB_URL }
        prefs.edit().putString(KEY_COLAB_VOICE_VERIFY_URL, cleaned).apply()
        _colabVoiceVerifyUrl.value = cleaned
    }

    companion object {
        const val DEFAULT_COLAB_URL = "https://colab.research.google.com/"
        private const val KEY_WAKE_PHRASE = "wake_phrase"
        private const val KEY_DRIVE_SYNC_MODE = "drive_sync_mode"
        private const val KEY_DRIVE_FOLDER_URI = "drive_folder_uri"
        private const val KEY_DRIVE_FOLDER_LABEL = "drive_folder_label"
        private const val KEY_DRIVE_REST_FOLDER_ID = "drive_rest_folder_id"
        private const val KEY_LAST_DRIVE_SYNC = "last_drive_sync"
        private const val KEY_COLAB_WAKE_WORD_URL = "colab_wake_word_url"
        private const val KEY_COLAB_VOICE_VERIFY_URL = "colab_voice_verify_url"

        fun extractDriveFolderId(input: String): String {
            val trimmed = input.trim()
            if (trimmed.isEmpty()) return ""
            val match = Regex("folders/([A-Za-z0-9_-]+)").find(trimmed)
            return match?.groupValues?.getOrNull(1) ?: trimmed
        }
    }
}
