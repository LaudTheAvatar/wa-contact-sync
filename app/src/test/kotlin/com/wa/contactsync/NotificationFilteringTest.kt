package com.wa.contactsync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationFilteringTest {

    private val supportedPackages = setOf("com.whatsapp", "com.whatsapp.w4b")

    private fun isEligibleNotification(
        packageName: String,
        flags: Int,
        isGroup: Boolean
    ): Boolean {
        val flagGroupSummary = 0x00000200
        if (!supportedPackages.contains(packageName)) return false
        if ((flags and flagGroupSummary) != 0) return false
        if (isGroup) return false
        return true
    }

    private fun extractPhoneNumber(title: String): String? {
        val phoneRegex = Regex("\\+?[0-9\\s\\-\\(\\)]{7,20}")
        val match = phoneRegex.find(title)
        return match?.value?.trim()
    }

    private fun extractPushName(title: String): String? {
        val pushRegex = Regex("\\(~([^)]+)\\)")
        val match = pushRegex.find(title)
        return match?.groupValues?.get(1)?.trim()
    }

    @Test
    fun testEligibleWhatsAppDirectMessage() {
        val isEligible = isEligibleNotification("com.whatsapp", 0, isGroup = false)
        assertTrue(isEligible)
    }

    @Test
    fun testEligibleWhatsAppBusinessDirectMessage() {
        val isEligible = isEligibleNotification("com.whatsapp.w4b", 0, isGroup = false)
        assertTrue(isEligible)
    }

    @Test
    fun testRejectOtherPackageNotifications() {
        val isEligible = isEligibleNotification("com.facebook.orca", 0, isGroup = false)
        assertFalse(isEligible)
    }

    @Test
    fun testRejectGroupConversations() {
        val isEligible = isEligibleNotification("com.whatsapp", 0, isGroup = true)
        assertFalse(isEligible)
    }

    @Test
    fun testRejectGroupSummaryNotifications() {
        val flagGroupSummary = 0x00000200
        val isEligible = isEligibleNotification("com.whatsapp", flagGroupSummary, isGroup = false)
        assertFalse(isEligible)
    }

    @Test
    fun testExtractPhoneNumberFromTitle() {
        val title = "+1 (555) 345-6789"
        val extracted = extractPhoneNumber(title)
        assertEquals("+1 (555) 345-6789", extracted)
    }

    @Test
    fun testExtractPhoneNumberAndPushNameFromTitle() {
        val title = "+44 7911 123456 (~Eleanor)"
        val phone = extractPhoneNumber(title)
        val pushName = extractPushName(title)
        assertEquals("+44 7911 123456", phone)
        assertEquals("Eleanor", pushName)
    }

    @Test
    fun testExtractNoPushNameWhenAbsent() {
        val title = "+1 800 555 0199"
        val pushName = extractPushName(title)
        assertNull(pushName)
    }
}
