package com.wa.contactsync.service

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.wa.contactsync.data.AppDatabase
import com.wa.contactsync.data.ContactsRepository
import com.wa.contactsync.data.entity.ActivityLogEntity
import com.wa.contactsync.data.entity.CapturedContactEntity
import com.wa.contactsync.domain.PhoneNumberUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class WhatsAppAccessibilityScanner : AccessibilityService() {

    private val serviceJob = SupervisorJob()
    private val serviceScope = CoroutineScope(Dispatchers.IO + serviceJob)
    private lateinit var database: AppDatabase
    private lateinit var contactsRepository: ContactsRepository

    override fun onCreate() {
        super.onCreate()
        database = AppDatabase.getDatabase(applicationContext)
        contactsRepository = ContactsRepository(applicationContext)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val packageName = event.packageName?.toString() ?: return
        if (packageName != "com.whatsapp" && packageName != "com.whatsapp.w4b") return

        val rootNode = rootInActiveWindow ?: return

        serviceScope.launch {
            try {
                scanNodeRecursively(rootNode, packageName)
            } catch (e: Exception) {
                e.printStackTrace()
            } finally {
                rootNode.recycle()
            }
        }
    }

    private suspend fun scanNodeRecursively(node: AccessibilityNodeInfo, packageName: String) {
        val text = node.text?.toString() ?: node.contentDescription?.toString()
        if (!text.isNullOrBlank()) {
            val phoneRegex = Regex("\\+?[0-9\\s\\-\\(\\)]{7,20}")
            val match = phoneRegex.find(text)
            if (match != null) {
                val rawNumber = match.value.trim()
                val normalizedNumber = PhoneNumberUtils.normalize(rawNumber)
                if (normalizedNumber.length >= 7) {
                    if (!contactsRepository.isContactExists(normalizedNumber)) {
                        val existing = database.contactDao().getContactByNumber(normalizedNumber)
                        if (existing == null) {
                            val settings = database.appSettingsDao().getSettings()
                            val contactEntity = CapturedContactEntity(
                                phoneNumber = rawNumber,
                                normalizedNumber = normalizedNumber,
                                displayName = normalizedNumber,
                                extractedName = null,
                                source = if (packageName == "com.whatsapp.w4b") "WA Business Scanner" else "WhatsApp Scanner",
                                status = "PENDING",
                                googleAccount = settings?.selectedGoogleAccount
                            )
                            database.contactDao().insertContact(contactEntity)
                            database.activityLogDao().insertLog(
                                ActivityLogEntity(
                                    title = "Scanned Contact",
                                    description = "Discovered $normalizedNumber via accessibility scanner",
                                    type = "INFO"
                                )
                            )
                        }
                    }
                }
            }
        }

        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            scanNodeRecursively(child, packageName)
            child.recycle()
        }
    }

    override fun onInterrupt() {
        // Required override
    }

    override fun onDestroy() {
        super.onDestroy()
        serviceJob.cancel()
    }
}
