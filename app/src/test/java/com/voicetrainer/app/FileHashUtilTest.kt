package com.voicetrainer.app

import com.voicetrainer.app.storage.FileHashUtil
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class FileHashUtilTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun sha256MatchesStandardTestVector() {
        val file = File(tempFolder.root, "abc.txt")
        file.writeText("abc", Charsets.UTF_8)
        val expected = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
        assertEquals(expected, FileHashUtil.sha256Hex(file))
        assertEquals(expected, FileHashUtil.sha256Hex("abc".toByteArray(Charsets.UTF_8)))
    }
}
