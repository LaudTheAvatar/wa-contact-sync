package com.wa.contactsync.data.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "captured_contacts",
    indices = [Index(value = ["normalizedNumber"], unique = true)]
)
data class CapturedContactEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val phoneNumber: String,
    val normalizedNumber: String,
    val displayName: String,
    val extractedName: String?,
    val pushName: String? = null,
    val source: String, // WhatsApp, WhatsApp Business, WhatsApp Call, Accessibility, Manual
    val status: String, // PENDING, SAVED, IGNORED, FAILED, EXISTING
    val googleAccount: String?,
    val tag: String = "Unknown",
    val notes: String = "",
    val nativeContactId: Long? = null,
    val timestamp: Long = System.currentTimeMillis(),
    val lastActivityTime: Long = System.currentTimeMillis(),
    val savedAt: Long? = null
)
