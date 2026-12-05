package com.wa.contactsync.domain

import com.wa.contactsync.data.entity.CapturedContactEntity
import java.util.Locale
import java.util.concurrent.TimeUnit

data class ContactFilterState(
    val query: String = "",
    val status: String? = null,
    val source: String? = null,
    val tag: String? = null,
    val sinceDays: Int? = null
) {
    val isActive: Boolean
        get() = query.isNotBlank() || status != null || source != null || tag != null || sinceDays != null
}

object ContactFilter {

    fun apply(
        contacts: List<CapturedContactEntity>,
        state: ContactFilterState,
        now: Long = System.currentTimeMillis()
    ): List<CapturedContactEntity> {
        val query = state.query.trim().lowercase(Locale.ROOT)
        val cutoff = state.sinceDays?.let { now - TimeUnit.DAYS.toMillis(it.toLong()) }

        return contacts.filter { contact ->
            val matchesQuery = query.isEmpty() || listOf(
                contact.displayName,
                contact.phoneNumber,
                contact.normalizedNumber,
                contact.pushName.orEmpty(),
                contact.notes,
                contact.tag,
                contact.source
            ).any { it.lowercase(Locale.ROOT).contains(query) }

            matchesQuery &&
                (state.status == null || contact.status == state.status) &&
                (state.source == null || contact.source == state.source) &&
                (state.tag == null || contact.tag == state.tag) &&
                (cutoff == null || contact.timestamp >= cutoff)
        }
    }

    fun distinctSources(contacts: List<CapturedContactEntity>): List<String> {
        return contacts.map { it.source }.filter { it.isNotBlank() }.distinct().sorted()
    }

    fun distinctTags(contacts: List<CapturedContactEntity>): List<String> {
        return contacts.map { it.tag }.filter { it.isNotBlank() }.distinct().sorted()
    }
}
