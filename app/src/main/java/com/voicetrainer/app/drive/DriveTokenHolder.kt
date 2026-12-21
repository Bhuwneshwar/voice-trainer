package com.voicetrainer.app.drive

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Holds a user-supplied OAuth access token strictly in process memory.
 * No credentials, client secrets, or tokens are ever hardcoded or persisted to disk.
 */
object DriveTokenHolder {
    private val _accessToken = MutableStateFlow("")
    val accessToken: StateFlow<String> = _accessToken.asStateFlow()

    fun setToken(token: String) {
        _accessToken.value = token.trim()
    }

    fun clear() {
        _accessToken.value = ""
    }
}
