package com.wa.contactsync.data.entity

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "app_settings")
data class AppSettingsEntity(
    @PrimaryKey
    val id: Int = 1,
    val contactPrefix: String = "WA - ",
    val usePrefix: Boolean = true,
    val smartNamingEnabled: Boolean = true,
    val accessibilityEnabled: Boolean = false,
    val autoCaptureEnabled: Boolean = true,
    val reviewBeforeSaving: Boolean = false,
    val selectedGoogleAccount: String? = null
)
