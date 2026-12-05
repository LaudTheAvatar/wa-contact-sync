package com.wa.contactsync

import com.wa.contactsync.domain.NotificationRules
import com.wa.contactsync.domain.PhoneNumberUtils
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationFilteringTest {

    @Test
    fun testEligibleWhatsAppDirectMessage() {
        assertTrue(NotificationRules.isEligible("com.whatsapp", 0, isGroupConversation = false))
    }

    @Test
    fun testEligibleWhatsAppBusinessDirectMessage() {
        assertTrue(NotificationRules.isEligible("com.whatsapp.w4b", 0, isGroupConversation = false))
    }

    @Test
    fun testRejectOtherPackageNotifications() {
        assertFalse(NotificationRules.isEligible("com.facebook.orca", 0, isGroupConversation = false))
    }

    @Test
    fun testRejectGroupConversations() {
        assertFalse(NotificationRules.isEligible("com.whatsapp", 0, isGroupConversation = true))
    }

    @Test
    fun testRejectGroupSummaryNotifications() {
        assertFalse(
            NotificationRules.isEligible(
                "com.whatsapp",
                NotificationRules.FLAG_GROUP_SUMMARY,
                isGroupConversation = false
            )
        )
    }

    @Test
    fun testExtractPhoneNumberFromTitle() {
        val title = "+1 (555) 345-6789"
        assertEquals("+1 (555) 345-6789", PhoneNumberUtils.findPhoneNumber(title))
    }

    @Test
    fun testExtractPhoneNumberAndPushNameFromTitle() {
        val title = "+44 7911 123456 (~Eleanor)"
        val phone = PhoneNumberUtils.findPhoneNumber(title)
        val pushName = NotificationRules.extractPushName(title)
        assertEquals("+44 7911 123456", phone)
        assertEquals("Eleanor", pushName)
    }

    @Test
    fun testExtractNoPushNameWhenAbsent() {
        assertNull(NotificationRules.extractPushName("+1 800 555 0199"))
    }

    @Test
    fun testPhoneMentionedInsideSentenceIsNotAPhoneOnlyMatch() {
        assertNull(PhoneNumberUtils.extractPhoneOnly("Call me on +1 555 345 6789 tomorrow"))
        assertEquals(
            "+1 555 345 6789",
            PhoneNumberUtils.extractPhoneOnly("+1 555 345 6789")
        )
    }
}
