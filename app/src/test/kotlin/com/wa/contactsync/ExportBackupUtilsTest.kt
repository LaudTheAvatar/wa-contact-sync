package com.wa.contactsync

import com.wa.contactsync.data.entity.CapturedContactEntity
import com.wa.contactsync.domain.ExportBackupUtils
import org.junit.Assert.assertTrue
import org.junit.Test

class ExportBackupUtilsTest {

    @Test
    fun testToVcfFormat() {
        val contacts = listOf(
            CapturedContactEntity(
                id = 1L,
                phoneNumber = "+15551234567",
                normalizedNumber = "+15551234567",
                displayName = "Alice Wonderland",
                extractedName = "Alice",
                source = "WhatsApp",
                status = "SAVED",
                googleAccount = "test@gmail.com",
                tag = "Client",
                notes = "Initial lead"
            )
        )

        val vcf = ExportBackupUtils.toVcf(contacts, "WA - ", true)
        assertTrue(vcf.contains("BEGIN:VCARD"))
        assertTrue(vcf.contains("FN:WA - Alice Wonderland"))
        assertTrue(vcf.contains("TEL;TYPE=CELL:+15551234567"))
        assertTrue(vcf.contains("NOTE:Initial lead"))
        assertTrue(vcf.contains("CATEGORIES:Client"))
        assertTrue(vcf.contains("END:VCARD"))
    }

    @Test
    fun testToCsvFormat() {
        val contacts = listOf(
            CapturedContactEntity(
                id = 1L,
                phoneNumber = "+15559876543",
                normalizedNumber = "+15559876543",
                displayName = "Bob Smith",
                extractedName = "Bob",
                source = "WhatsApp Business",
                status = "SAVED",
                googleAccount = "business@gmail.com",
                tag = "Partner",
                notes = "Wholesale inquiry"
            )
        )

        val csv = ExportBackupUtils.toCsv(contacts)
        assertTrue(csv.startsWith("Display Name,Phone Number,Normalized Number"))
        assertTrue(csv.contains("\"Bob Smith\""))
        assertTrue(csv.contains("\"+15559876543\""))
        assertTrue(csv.contains("\"WhatsApp Business\""))
        assertTrue(csv.contains("\"Partner\""))
        assertTrue(csv.contains("\"Wholesale inquiry\""))
    }
}
