package com.wa.contactsync.service

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.wa.contactsync.data.AppDatabase
import com.wa.contactsync.data.ContactsRepository
import com.wa.contactsync.data.entity.ActivityLogEntity
import com.wa.contactsync.data.entity.CapturedContactEntity
import com.wa.contactsync.domain.NameExtractionUtils
import com.wa.contactsync.domain.PhoneNumberUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class NotificationCaptureService : NotificationListenerService() {

    private val serviceJob = SupervisorJob()
    private val serviceScope = CoroutineScope(Dispatchers.IO + serviceJob)
    private lateinit var database: AppDatabase
    private lateinit var contactsRepository: ContactsRepository

    override fun onCreate() {
        super.onCreate()
        database = AppDatabase.getDatabase(applicationContext)
        contactsRepository = ContactsRepository(applicationContext)
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        super.onNotificationPosted(sbn)
        if (sbn == null) return

        val packageName = sbn.packageName
        if (packageName != "com.whatsapp" && packageName != "com.whatsapp.w4b") {
            return
        }

        val notification = sbn.notification
        if ((notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0) {
            return
        }

        val extras = notification.extras
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: return
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString() ?: ""
        val isGroup = extras.getBoolean("android.isGroupConversation", false)

        if (isGroup) {
            return // Skip group chat notifications to avoid saving group names as contacts
        }

        serviceScope.launch {
            try {
                // Extract phone number from title or messaging style
                val rawNumber = extractPhoneNumber(title) ?: return@launch
                val normalizedNumber = PhoneNumberUtils.normalize(rawNumber)

                if (normalizedNumber.length < 7) return@launch

                // Check if already in device contacts
                if (contactsRepository.isContactExists(normalizedNumber)) {
                    return@launch
                }

                // Check if already recorded in app database
                val existing = database.contactDao().getContactByNumber(normalizedNumber)
                if (existing != null) {
                    return@launch
                }

                // Extract push name from title (e.g., "+1234567890 (~Alex)") or message text
                val pushName = extractPushName(title)
                val smartName = NameExtractionUtils.extractName(text)
                val displayName = smartName ?: pushName ?: normalizedNumber

                val settings = database.appSettingsDao().getSettings()
                val autoSave = settings?.autoCaptureEnabled == true && !(settings.reviewBeforeSaving)
                val status = if (autoSave) "SAVED" else "PENDING"

                val contactEntity = CapturedContactEntity(
                    phoneNumber = rawNumber,
                    normalizedNumber = normalizedNumber,
                    displayName = displayName,
                    extractedName = smartName,
                    source = if (packageName == "com.whatsapp.w4b") "WhatsApp Business" else "WhatsApp",
                    status = status,
                    googleAccount = settings?.selectedGoogleAccount
                )

                val contactId = database.contactDao().insertContact(contactEntity)

                if (autoSave) {
                    val saved = contactsRepository.saveContactToDevice(
                        displayName = displayName,
                        phoneNumber = rawNumber,
                        prefix = settings?.contactPrefix ?: "WA - ",
                        usePrefix = settings?.usePrefix == true,
                        googleAccountEmail = settings?.selectedGoogleAccount,
                        note = "Captured from WhatsApp notification"
                    )
                    if (!saved) {
                        database.contactDao().updateContact(contactEntity.copy(id = contactId, status = "FAILED"))
                    }
                }

                database.activityLogDao().insertLog(
                    ActivityLogEntity(
                        title = "Contact Discovered",
                        description = "Discovered $displayName ($normalizedNumber) from WhatsApp",
                        type = "SUCCESS"
                    )
                )
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    private fun extractPhoneNumber(title: String): String? {
        // Look for phone number pattern in title
        val phoneRegex = Regex("\\+?[0-9\\s\\-\\(\\)]{7,20}")
        val match = phoneRegex.find(title)
        return match?.value?.trim()
    }

    private fun extractPushName(title: String): String? {
        // Look for (~Name) pattern
        val pushRegex = Regex("\\(~([^)]+)\\)")
        val match = pushRegex.find(title)
        return match?.groupValues?.get(1)?.trim()
    }

    override fun onDestroy() {
        super.onDestroy()
        serviceJob.cancel()
    }
}
