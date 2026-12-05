package com.wa.contactsync

import com.wa.contactsync.data.entity.CapturedContactEntity
import com.wa.contactsync.domain.ContactFilter
import com.wa.contactsync.domain.ContactFilterState
import org.junit.Assert.assertEquals
import org.junit.Test

class ContactFilterTest {

    private val now = 1_700_000_000_000L
    private val day = 86_400_000L

    private val contacts = listOf(
        CapturedContactEntity(
            id = 1L,
            phoneNumber = "+15550000001",
            normalizedNumber = "+15550000001",
            displayName = "Alice",
            extractedName = "Alice",
            source = "WhatsApp",
            status = "PENDING",
            googleAccount = null,
            tag = "Lead",
            notes = "asked about pricing",
            timestamp = now - 2 * day
        ),
        CapturedContactEntity(
            id = 2L,
            phoneNumber = "+15550000002",
            normalizedNumber = "+15550000002",
            displayName = "Bob",
            extractedName = "Bob",
            source = "WhatsApp Business",
            status = "SAVED",
            googleAccount = "test@gmail.com",
            tag = "Customer",
            timestamp = now - 10 * day
        )
    )

    @Test
    fun testSearchByName() {
        val result = ContactFilter.apply(contacts, ContactFilterState(query = "ali"), now)
        assertEquals(listOf(1L), result.map { it.id })
    }

    @Test
    fun testSearchByNotes() {
        val result = ContactFilter.apply(contacts, ContactFilterState(query = "pricing"), now)
        assertEquals(listOf(1L), result.map { it.id })
    }

    @Test
    fun testFilterByStatusAndTag() {
        val result = ContactFilter.apply(
            contacts,
            ContactFilterState(status = "SAVED", tag = "Customer"),
            now
        )
        assertEquals(listOf(2L), result.map { it.id })
    }

    @Test
    fun testFilterByDate() {
        val result = ContactFilter.apply(contacts, ContactFilterState(sinceDays = 7), now)
        assertEquals(listOf(1L), result.map { it.id })
    }

    @Test
    fun testDistinctSourcesAndTags() {
        assertEquals(listOf("WhatsApp", "WhatsApp Business"), ContactFilter.distinctSources(contacts))
        assertEquals(listOf("Customer", "Lead"), ContactFilter.distinctTags(contacts))
    }
}
