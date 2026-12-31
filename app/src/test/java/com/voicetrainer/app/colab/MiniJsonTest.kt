package com.voicetrainer.app.colab

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MiniJsonTest {

    @Test
    fun parseAndStringifyNestedObjectsArraysAndEscapes() {
        val raw = """
            {
              "text": "hello \"world\"\nline2\\end",
              "num": 42,
              "flt": 3.25,
              "flag": true,
              "empty": null,
              "arr": [1, {"nested": "ok"}, false]
            }
        """.trimIndent()

        val parsed = MiniJson.parseObject(raw)
        assertEquals("hello \"world\"\nline2\\end", parsed.str("text"))
        assertEquals(42L, parsed.numLong("num"))
        assertEquals(3.25, parsed["flt"] as Double, 0.0001)
        assertEquals(true, parsed.bool("flag"))
        assertNull(parsed["empty"])

        val arr = parsed.arr("arr")!!
        assertEquals(3, arr.size)
        @Suppress("UNCHECKED_CAST")
        val nested = arr[1] as Map<String, Any?>
        assertEquals("ok", nested.str("nested"))

        val roundTripped = MiniJson.parseObject(MiniJson.stringify(parsed))
        assertEquals(parsed.str("text"), roundTripped.str("text"))
        assertEquals(42L, roundTripped.numLong("num"))
        assertTrue(roundTripped.bool("flag") == true)
    }

    @Test
    fun handlesUnicodeEscapes() {
        val parsed = MiniJson.parseObject("""{"u":"\u0041\u0042"}""")
        assertEquals("AB", parsed.str("u"))
    }
}
