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
        if (intent.action != Intent.ACTION_BOOT_COMPLETED &&
            intent.action != Intent.ACTION_MY_PACKAGE_REPLACED
        ) {
            return
        }

        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val database = AppDatabase.getDatabase(context)
                database.activityLogDao().insertLog(
                    ActivityLogEntity(
                        title = "Device restarted",
                        description = "WA Contact Sync is ready. Notification access is restored by Android.",
                        type = "INFO"
                    )
                )
            } catch (e: Exception) {
                e.printStackTrace()
            } finally {
                pendingResult.finish()
            }
        }
    }
}
