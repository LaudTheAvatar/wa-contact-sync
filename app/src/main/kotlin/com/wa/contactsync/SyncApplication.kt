package com.wa.contactsync

import android.app.Application
import com.wa.contactsync.data.AppDatabase
import com.wa.contactsync.data.entity.AppSettingsEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class SyncApplication : Application() {
    private val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        
        // Initialize default settings if they don't exist
        val database = AppDatabase.getDatabase(this)
        applicationScope.launch {
            val settings = database.appSettingsDao().getSettings()
            if (settings == null) {
                database.appSettingsDao().saveSettings(AppSettingsEntity())
            }
        }
    }
}
