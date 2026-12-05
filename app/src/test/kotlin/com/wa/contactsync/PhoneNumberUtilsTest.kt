package com.wa.contactsync

import com.wa.contactsync.domain.PhoneNumberUtils
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneNumberUtilsTest {

    @Test
    fun testNormalizeStandardInternationalNumber() {
        val input = "+1 (555) 234-5678"
        val normalized = PhoneNumberUtils.normalize(input, "US")
        assertEquals("+15552345678", normalized)
    }

    @Test
    fun testNormalizeUKNumberWithSpaces() {
        val input = "+44 7911 123456"
        val normalized = PhoneNumberUtils.normalize(input, "GB")
        assertEquals("+447911123456", normalized)
    }

    @Test
    fun testNormalizeLeadingZerosAndSpecialCharacters() {
        val input = "+1-800-555-0199"
        val normalized = PhoneNumberUtils.normalize(input, "US")
        assertEquals("+18005550199", normalized)
    }

    @Test
    fun testNormalizeFallbackForArbitraryDigits() {
        val input = "+999123456789"
        val normalized = PhoneNumberUtils.normalize(input, "US")
        assertTrue(normalized.startsWith("+"))
        assertTrue(normalized.contains("999123456789"))
    }
}
