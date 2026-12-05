package com.wa.contactsync.data.entity

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "activity_logs")
data class ActivityLogEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val title: String,
    val description: String,
    val type: String, // INFO, SUCCESS, WARNING, ERROR
    val timestamp: Long = System.currentTimeMillis()
)
