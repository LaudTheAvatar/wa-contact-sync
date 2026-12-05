package com.wa.contactsync.service

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.wa.contactsync.data.AppDatabase
import com.wa.contactsync.data.ContactsRepository
import com.wa.contactsync.data.entity.ActivityLogEntity
import com.wa.contactsync.data.entity.AppSettingsEntity
import com.wa.contactsync.data.entity.CapturedContactEntity
import com.wa.contactsync.domain.NotificationRules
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

    private var lastScanAt = 0L

    override fun onCreate() {
        super.onCreate()
        database = AppDatabase.getDatabase(applicationContext)
        contactsRepository = ContactsRepository(applicationContext)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val packageName = event.packageName?.toString() ?: return
        if (!NotificationRules.isSupportedPackage(packageName)) return

        val manual = ScanRequest.consume()
        val now = System.currentTimeMillis()
        if (!manual && now - lastScanAt < 1_500L) return
        lastScanAt = now

        // Node inspection must happen on the main thread. We copy the visible text and
        // release the tree before doing any database or contacts work.
        val visibleText = mutableListOf<String>()
        val root = rootInActiveWindow ?: return
        try {
            collectTexts(root, visibleText, depth = 0)
        } catch (e: Exception) {
            e.printStackTrace()
        } finally {
            root.recycle()
        }

        if (visibleText.isEmpty()) return

        serviceScope.launch {
            try {
                processTexts(visibleText, packageName)
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    private fun collectTexts(node: AccessibilityNodeInfo, output: MutableList<String>, depth: Int) {
        if (depth > 30 || output.size >= 200) return

        node.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let(output::add)
        node.contentDescription?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let(output::add)

        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            try {
                collectTexts(child, output, depth + 1)
            } finally {
                child.recycle()
            }
        }
    }

    private suspend fun processTexts(texts: List<String>, packageName: String) {
        val settings = database.appSettingsDao().getSettings() ?: AppSettingsEntity()
        if (!settings.accessibilityScanEnabled) return
        if (!contactsRepository.hasContactsPermission()) return

        val seenNumbers = mutableSetOf<String>()
        var capturedCount = 0

        for (text in texts) {
            val rawNumber = PhoneNumberUtils.extractPhoneOnly(text) ?: continue
            val normalized = PhoneNumberUtils.normalize(rawNumber)
            if (normalized.count { it.isDigit() } < 7) continue
            if (!seenNumbers.add(normalized)) continue

            val existingRow = database.contactDao().getContactByNumber(normalized)
            if (existingRow != null) {
                if (existingRow.status != "EXISTING") {
                    database.contactDao().updateContact(
                        existingRow.copy(lastActivityTime = System.currentTimeMillis())
                    )
                }
                continue
            }

            val deviceContact = contactsRepository.findExistingContact(normalized)
            val pushName = NotificationRules.extractPushName(text)
            val displayName = deviceContact?.displayName ?: pushName ?: normalized
            val status = if (deviceContact != null) "EXISTING" else "PENDING"

            val entity = CapturedContactEntity(
                phoneNumber = rawNumber,
                normalizedNumber = normalized,
                displayName = displayName,
                extractedName = null,
                pushName = pushName,
                source = if (packageName == "com.whatsapp.w4b") {
                    "WhatsApp Business Scanner"
                } else {
                    "WhatsApp Scanner"
                },
                status = status,
                googleAccount = settings.selectedGoogleAccount
            )

            val inserted = database.contactDao().insertContact(entity)
            if (inserted > 0) {
                database.activityLogDao().insertLog(
                    ActivityLogEntity(
                        title = if (status == "EXISTING") "Existing contact skipped" else "Scanned contact",
                        description = if (status == "EXISTING") {
                            "$displayName ($normalized) is already in device contacts"
                        } else {
                            "$displayName ($normalized) discovered on the visible WhatsApp screen"
                        },
                        type = if (status == "EXISTING") "INFO" else "SUCCESS"
                    )
                )
                capturedCount++
            }

            if (capturedCount >= 50) break
        }
    }

    override fun onInterrupt() {
        // Read-only service; nothing to interrupt.
    }

    override fun onDestroy() {
        super.onDestroy()
        serviceJob.cancel()
    }
}
