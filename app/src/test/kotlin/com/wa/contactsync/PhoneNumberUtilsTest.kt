package com.wa.contactsync

import com.wa.contactsync.domain.PhoneNumberUtils
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneNumberUtilsTest {

    @Test
    fun testNormalizeStandardInternationalNumber() {
        val input = "+1 (555) 234-5678"
        assertEquals("+15552345678", PhoneNumberUtils.normalize(input, "US"))
    }

    @Test
    fun testNormalizeUKNumberWithSpaces() {
        val input = "+44 7911 123456"
        assertEquals("+447911123456", PhoneNumberUtils.normalize(input, "GB"))
    }

    @Test
    fun testNormalizeLeadingZerosAndSpecialCharacters() {
        val input = "+1-800-555-0199"
        assertEquals("+18005550199", PhoneNumberUtils.normalize(input, "US"))
    }

    @Test
    fun testNormalizeFallbackForArbitraryDigits() {
        val input = "+999123456789"
        val normalized = PhoneNumberUtils.normalize(input, "US")
        assertTrue(normalized.startsWith("+"))
        assertTrue(normalized.contains("999123456789"))
    }

    @Test
    fun testFindPhoneInPushNameTitle() {
        assertEquals(
            "+44 7911 123456",
            PhoneNumberUtils.findPhoneNumber("+44 7911 123456 (~Eleanor)")
        )
    }

    @Test
    fun testExtractPhoneOnlyRejectsSentence() {
        assertNull(PhoneNumberUtils.extractPhoneOnly("Message me on +44 7911 123456 please"))
    }

    @Test
    fun testExtractPhoneOnlyAcceptsBareNumberAndPushSuffix() {
        assertEquals("+44 7911 123456", PhoneNumberUtils.extractPhoneOnly("+44 7911 123456"))
        assertEquals(
            "+44 7911 123456",
            PhoneNumberUtils.extractPhoneOnly("+44 7911 123456 (~Eleanor)")
        )
    }

    @Test
    fun testDateIsNotPlausiblePhoneNumber() {
        assertNull(PhoneNumberUtils.findPhoneNumber("2024-12-05"))
    }
}
