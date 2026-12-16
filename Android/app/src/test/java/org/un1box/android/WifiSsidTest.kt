package org.un1box.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WifiSsidTest {
    @Test
    fun limitsAsciiTo32Bytes() {
        val result = sanitizeWifiSsid("a".repeat(40))
        assertEquals(32, result.toByteArray(Charsets.UTF_8).size)
    }

    @Test
    fun limitsArabicByUtf8Bytes() {
        val result = sanitizeWifiSsid("ا".repeat(40))
        assertEquals(32, result.toByteArray(Charsets.UTF_8).size)
        assertEquals(16, result.length)
    }

    @Test
    fun neverSplitsSupplementaryCharacters() {
        val result = sanitizeWifiSsid("🙂".repeat(12))
        assertEquals(8, result.toByteArray(Charsets.UTF_8).size)
        assertEquals(2, result.codePointCount(0, result.length))
    }

    @Test
    fun removesLineBreaksAndNul() {
        assertEquals("ab", sanitizeWifiSsid("a\\r\\nb\\u0000"))
    }

    @Test
    fun alwaysRespectsTheOctetLimit() {
        val result = sanitizeWifiSsid("نص🙂شبكة".repeat(20))
        assertTrue(result.toByteArray(Charsets.UTF_8).size <= 32)
    }
}
