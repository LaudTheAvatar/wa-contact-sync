package com.wa.contactsync.data.entity

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "captured_contacts")
data class CapturedContactEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val phoneNumber: String,
    val normalizedNumber: String,
    val displayName: String,
    val extractedName: String?,
    val source: String, // WhatsApp, WhatsAppBusiness, Accessibility, Manual
    val status: String, // PENDING, SAVED, IGNORED, FAILED
    val googleAccount: String?,
    val tag: String = "Unknown",
    val notes: String = "",
    val timestamp: Long = System.currentTimeMillis(),
    val lastActivityTime: Long = System.currentTimeMillis()
)
