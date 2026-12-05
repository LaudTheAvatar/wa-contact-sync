package com.wa.contactsync

import com.wa.contactsync.data.entity.ActivityLogEntity
import com.wa.contactsync.data.entity.AppSettingsEntity
import com.wa.contactsync.data.entity.CapturedContactEntity
import com.wa.contactsync.domain.ExportBackupUtils
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExportBackupUtilsTest {

    private val contact = CapturedContactEntity(
        id = 1L,
        phoneNumber = "+15551234567",
        normalizedNumber = "+15551234567",
        displayName = "Alice Wonderland",
        extractedName = "Alice",
        pushName = "Alice W",
        source = "WhatsApp",
        status = "SAVED",
        googleAccount = "test@gmail.com",
        tag = "Client",
        notes = "Initial lead",
        nativeContactId = 42L,
        savedAt = 1_700_000_000_000L
    )

    @Test
    fun testToVcfFormat() {
        val vcf = ExportBackupUtils.toVcf(listOf(contact), "WA - ", true)
        assertTrue(vcf.contains("BEGIN:VCARD"))
        assertTrue(vcf.contains("FN:WA - Alice Wonderland"))
        assertTrue(vcf.contains("TEL;TYPE=CELL:+15551234567"))
        assertTrue(vcf.contains("NOTE:Initial lead"))
        assertTrue(vcf.contains("CATEGORIES:Client"))
        assertTrue(vcf.contains("END:VCARD"))
    }

    @Test
    fun testToVcfEscapesSpecialCharacters() {
        val tricky = contact.copy(displayName = "Alice, Wonderland; Jr.\nSecond line")
        val vcf = ExportBackupUtils.toVcf(listOf(tricky), "WA - ", true)
        assertTrue(vcf.contains("FN:WA - Alice\\, Wonderland\\; Jr.\\nSecond line"))
        assertFalse(vcf.contains("FN:WA - Alice, Wonderland; Jr.\nSecond line"))
    }

    @Test
    fun testToCsvFormat() {
        val csv = ExportBackupUtils.toCsv(
            listOf(
                contact.copy(
                    phoneNumber = "+15559876543",
                    normalizedNumber = "+15559876543",
                    displayName = "Bob Smith",
                    source = "WhatsApp Business",
                    googleAccount = "business@gmail.com",
                    tag = "Partner",
                    notes = "Wholesale inquiry"
                )
            )
        )
        assertTrue(csv.startsWith("Display Name,Phone Number,Normalized Number"))
        assertTrue(csv.contains("\"Bob Smith\""))
        assertTrue(csv.contains("\"+15559876543\""))
        assertTrue(csv.contains("\"WhatsApp Business\""))
        assertTrue(csv.contains("\"Partner\""))
        assertTrue(csv.contains("\"Wholesale inquiry\""))
    }

    @Test
    fun testCsvEscapesQuotesAndNewlines() {
        val csv = ExportBackupUtils.toCsv(
            listOf(contact.copy(displayName = "Say \"hi\"\nthere", notes = "line1\nline2"))
        )
        assertTrue(csv.contains("\"Say \"\"hi\"\" there\""))
        assertTrue(csv.contains("\"line1 line2\""))
    }

    @Test
    fun testBackupRoundTrip() {
        val settings = AppSettingsEntity(
            contactPrefix = "WA - ",
            usePrefix = true,
            smartNamingEnabled = false,
            accessibilityScanEnabled = true,
            autoCaptureEnabled = true,
            reviewBeforeSaving = true,
            selectedGoogleAccount = "test@gmail.com"
        )
        val logs = listOf(
            ActivityLogEntity(
                id = 5L,
                title = "Contact saved",
                description = "Saved Alice",
                type = "SUCCESS",
                timestamp = 1_700_000_000_000L
            )
        )

        val json = ExportBackupUtils.toBackupJson(listOf(contact), settings, logs)
        val payload = ExportBackupUtils.parseBackup(json)

        assertEquals(1, payload.version)
        assertNotNull(payload.settings)
        assertEquals("WA - ", payload.settings?.contactPrefix)
        assertFalse(payload.settings?.smartNamingEnabled ?: true)
        assertTrue(payload.settings?.accessibilityScanEnabled ?: false)
        assertEquals("test@gmail.com", payload.settings?.selectedGoogleAccount)

        assertEquals(1, payload.contacts.size)
        val restored = payload.contacts.first()
        assertEquals("Alice Wonderland", restored.displayName)
        assertEquals("Alice W", restored.pushName)
        assertEquals(42L, restored.nativeContactId)
        assertEquals(1_700_000_000_000L, restored.savedAt)

        assertEquals(1, payload.logs.size)
        assertEquals("Contact saved", payload.logs.first().title)
    }

    @Test(expected = IllegalArgumentException::class)
    fun testRejectsNonBackupJson() {
        ExportBackupUtils.parseBackup("{\"hello\":\"world\"}")
    }
}
