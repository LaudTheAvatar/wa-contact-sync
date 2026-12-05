package com.wa.contactsync.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.wa.contactsync.data.AppDatabase
import com.wa.contactsync.data.entity.ActivityLogEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            val database = AppDatabase.getDatabase(context)
            CoroutineScope(Dispatchers.IO).launch {
                database.activityLogDao().insertLog(
                    ActivityLogEntity(
                        title = "Device Restarted",
                        description = "WA Contact Sync background listener ready.",
                        type = "INFO"
                    )
                )
            }
        }
    }
}
