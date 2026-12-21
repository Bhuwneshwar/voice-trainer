package com.voicetrainer.app

import com.voicetrainer.app.data.AppPreferences
import org.junit.Assert.assertEquals
import org.junit.Test

class AppPreferencesExtractTest {

    @Test
    fun extractDriveFolderIdHandlesFullUrlAndRawId() {
        val url = "https://drive.google.com/drive/folders/1AbCdEf_987654-xyz?usp=sharing"
        assertEquals("1AbCdEf_987654-xyz", AppPreferences.extractDriveFolderId(url))
        assertEquals("1AbCdEf_987654-xyz", AppPreferences.extractDriveFolderId("  1AbCdEf_987654-xyz  "))
        assertEquals("", AppPreferences.extractDriveFolderId("   "))
    }
}
