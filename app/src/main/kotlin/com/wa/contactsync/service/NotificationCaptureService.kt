package com.wa.contactsync.service

import android.app.Notification
import android.content.ComponentName
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.wa.contactsync.data.AppDatabase
import com.wa.contactsync.data.ContactsRepository
import com.wa.contactsync.data.entity.ActivityLogEntity
import com.wa.contactsync.data.entity.AppSettingsEntity
import com.wa.contactsync.data.entity.CapturedContactEntity
import com.wa.contactsync.domain.ExportBackupUtils
import com.wa.contactsync.domain.NameExtractionUtils
import com.wa.contactsync.domain.NotificationRules
import com.wa.contactsync.domain.PhoneNumberUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class NotificationCaptureService : NotificationListenerService() {

    private val serviceJob = SupervisorJob()
    private val serviceScope = CoroutineScope(Dispatchers.IO + serviceJob)
    private val processMutex = Mutex()

    private lateinit var database: AppDatabase
    private lateinit var contactsRepository: ContactsRepository

    private var lastPermissionLogAt = 0L

    private val recentNotificationKeys = object : LinkedHashMap<String, Long>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Long>?): Boolean {
            return size > 100
        }
    }

    override fun onCreate() {
        super.onCreate()
        database = AppDatabase.getDatabase(applicationContext)
        contactsRepository = ContactsRepository(applicationContext)
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        super.onNotificationPosted(sbn)
        if (sbn == null) return
        if (!NotificationRules.isSupportedPackage(sbn.packageName)) return

        val notification = sbn.notification ?: return
        if ((notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return
        if (notification.extras?.getBoolean("android.isGroupConversation", false) == true) return
        if (!shouldProcess(sbn.key)) return

        val parsed = WhatsAppNotificationParser.parse(sbn) ?: return

        serviceScope.launch {
            processMutex.withLock {
                try {
                    process(parsed)
                } catch (e: Exception) {
                    e.printStackTrace()
                }
            }
        }
    }

    private suspend fun process(parsed: WhatsAppNotificationParser.ParsedNotification) {
        val settings = database.appSettingsDao().getSettings() ?: AppSettingsEntity()
        if (!settings.autoCaptureEnabled) return

        if (!contactsRepository.hasContactsPermission()) {
            logPermissionProblemOnce()
            return
        }

        val normalized = parsed.normalizedPhoneNumber
        val existingRow = database.contactDao().getContactByNumber(normalized)
        val deviceContact = contactsRepository.findExistingContact(normalized)

        // Resolve the best available name once, from every source, BEFORE branching:
        // message self-introduction > notification extras > WhatsApp push name.
        val smartName = if (settings.smartNamingEnabled) {
            NameExtractionUtils.extractName(parsed.messageText)
        } else {
            null
        }
        val extrasName = extrasDisplayName(parsed)
        val pushName = cleanNameCandidate(parsed.pushName)
            ?.takeIf { PhoneNumberUtils.findPhoneNumber(it) == null }
        val resolvedName = smartName ?: extrasName ?: pushName

        if (deviceContact != null) {
            // The number already exists in device contacts. Do NOT blindly skip:
            // if we now have a real name and the device contact is still
            // number-only (or prefix+number), upgrade it in place.
            var action = "SKIPPED"
            var upgradedName: String? = null
            if (resolvedName != null && contactsRepository.updateContactNameIfBetter(
                    normalizedNumber = normalized,
                    resolvedName = resolvedName,
                    prefix = settings.contactPrefix,
                    usePrefix = settings.usePrefix
                )
            ) {
                upgradedName = ExportBackupUtils.prefixedName(
                    resolvedName, settings.contactPrefix, settings.usePrefix
                )
                action = "UPDATED"
            }
            val finalName = upgradedName ?: deviceContact.displayName ?: resolvedName ?: normalized

            if (existingRow == null) {
                val existingEntity = CapturedContactEntity(
                    phoneNumber = parsed.rawPhoneNumber,
                    normalizedNumber = normalized,
                    displayName = finalName,
                    extractedName = smartName,
                    pushName = pushName,
                    source = sourceLabel(parsed),
                    status = "EXISTING",
                    googleAccount = settings.selectedGoogleAccount
                )
                val inserted = database.contactDao().insertContact(existingEntity)
                if (inserted > 0) {
                    database.activityLogDao().insertLog(
                        ActivityLogEntity(
                            title = "Existing contact skipped",
                            description = "${existingEntity.displayName} ($normalized) is already in device contacts",
                            type = "INFO"
                        )
                    )
                }
            } else if (existingRow.status == "PENDING" || existingRow.status == "FAILED") {
                database.contactDao().updateContact(
                    existingRow.copy(
                        status = "EXISTING",
                        displayName = upgradedName ?: existingRow.displayName,
                        pushName = pushName ?: existingRow.pushName,
                        extractedName = smartName ?: existingRow.extractedName,
                        lastActivityTime = System.currentTimeMillis()
                    )
                )
            }
            logDiagnostics(parsed, settings, pushName, smartName, finalName, action)
            return
        }

        if (existingRow != null) {
            if (existingRow.status == "EXISTING") {
                // The device contact was deleted after we marked it as existing.
                val revivedName = resolvedName ?: normalized
                database.contactDao().updateContact(
                    existingRow.copy(
                        status = "PENDING",
                        displayName = revivedName,
                        pushName = pushName,
                        extractedName = smartName ?: existingRow.extractedName,
                        lastActivityTime = System.currentTimeMillis()
                    )
                )
                database.activityLogDao().insertLog(
                    ActivityLogEntity(
                        title = "Contact re-detected",
                        description = "$revivedName ($normalized) is no longer in device contacts and is awaiting review",
                        type = "WARNING"
                    )
                )
                logDiagnostics(parsed, settings, pushName, smartName, revivedName, "UPDATED")
            } else {
                // Known to us but not (or no longer) on the device as found.
                // A later message may finally carry a name: upgrade the stored
                // record AND the device contact instead of only touching the time.
                var action = "SKIPPED"
                var dbName = existingRow.displayName
                val improved = resolvedName?.takeIf {
                    isWeakName(existingRow.displayName, normalized, settings)
                }
                if (improved != null) {
                    val prefixed = ExportBackupUtils.prefixedName(
                        improved, settings.contactPrefix, settings.usePrefix
                    )
                    if (existingRow.nativeContactId != null) {
                        contactsRepository.renameNativeContact(existingRow.nativeContactId, prefixed)
                    } else {
                        contactsRepository.updateContactNameIfBetter(
                            normalizedNumber = normalized,
                            resolvedName = improved,
                            prefix = settings.contactPrefix,
                            usePrefix = settings.usePrefix
                        )
                    }
                    dbName = improved
                    action = "UPDATED"
                }
                database.contactDao().updateContact(
                    existingRow.copy(
                        displayName = dbName,
                        pushName = pushName ?: existingRow.pushName,
                        extractedName = smartName ?: existingRow.extractedName,
                        lastActivityTime = System.currentTimeMillis()
                    )
                )
                logDiagnostics(parsed, settings, pushName, smartName, dbName, action)
            }
            return
        }

        // Brand-new number: priority is name-from-message > extras > push > number.
        // The prefix is applied inside saveContactToDevice (and therefore also
        // covers this number-only fallback: "WA - +234...").
        val displayName = resolvedName ?: normalized

        val entity = CapturedContactEntity(
            phoneNumber = parsed.rawPhoneNumber,
            normalizedNumber = normalized,
            displayName = displayName,
            extractedName = smartName,
            pushName = pushName,
            source = sourceLabel(parsed),
            status = "PENDING",
            googleAccount = settings.selectedGoogleAccount
        )
        val contactId = database.contactDao().insertContact(entity)
        if (contactId <= 0L) {
            logDiagnostics(parsed, settings, pushName, smartName, displayName, "SKIPPED")
            return
        }
        logDiagnostics(parsed, settings, pushName, smartName, displayName, "INSERTED")

        database.activityLogDao().insertLog(
            ActivityLogEntity(
                title = "New number detected",
                description = "$displayName ($normalized) via ${entity.source}",
                type = "INFO"
            )
        )

        if (smartName != null && smartName != pushName) {
            database.activityLogDao().insertLog(
                ActivityLogEntity(
                    title = "Name extracted",
                    description = "Identified \"$smartName\" from the message content",
                    type = "SUCCESS"
                )
            )
        }

        val autoSave = !settings.reviewBeforeSaving
        if (!autoSave) {
            database.activityLogDao().insertLog(
                ActivityLogEntity(
                    title = "Contact awaiting review",
                    description = "$displayName ($normalized) is waiting for your decision",
                    type = "INFO"
                )
            )
            return
        }

        val rawContactId = contactsRepository.saveContactToDevice(
            displayName = displayName,
            phoneNumber = parsed.rawPhoneNumber,
            normalizedNumber = normalized,
            prefix = settings.contactPrefix,
            usePrefix = settings.usePrefix,
            googleAccountEmail = settings.selectedGoogleAccount
        )

        if (rawContactId != null) {
            database.contactDao().updateContact(
                entity.copy(
                    id = contactId,
                    status = "SAVED",
                    nativeContactId = rawContactId,
                    savedAt = System.currentTimeMillis(),
                    lastActivityTime = System.currentTimeMillis()
                )
            )
            contactsRepository.requestSync(settings.selectedGoogleAccount)
            database.activityLogDao().insertLog(
                ActivityLogEntity(
                    title = "Contact saved",
                    description = "Saved $displayName ($normalized) to device contacts",
                    type = "SUCCESS"
                )
            )
        } else {
            database.contactDao().updateContact(
                entity.copy(
                    id = contactId,
                    status = "FAILED",
                    lastActivityTime = System.currentTimeMillis()
                )
            )
            database.activityLogDao().insertLog(
                ActivityLogEntity(
                    title = "Capture failed",
                    description = "Could not save $displayName ($normalized). Check contacts permission and account selection.",
                    type = "ERROR"
                )
            )
        }
    }

    private fun buildDisplayName(
        parsed: WhatsAppNotificationParser.ParsedNotification,
        settings: AppSettingsEntity
    ): String {
        val smartName = if (settings.smartNamingEnabled) {
            NameExtractionUtils.extractName(parsed.messageText)
        } else {
            null
        }
        val pushName = cleanNameCandidate(parsed.pushName)
            ?.takeIf { PhoneNumberUtils.findPhoneNumber(it) == null }
        return smartName ?: extrasDisplayName(parsed) ?: pushName ?: parsed.normalizedPhoneNumber
    }

    /**
     * One detailed Activity Log entry per processed notification, showing the exact
     * values at every stage of name resolution:
     * Title=[...] | Conv=[...] | Sub=[...] | Msg=[...] | Senders=[...] |
     * PushName=[...] | MsgName=[...] | Prefix=[...] | Final=[...] | DBAction=[...]
     */
    private suspend fun logDiagnostics(
        parsed: WhatsAppNotificationParser.ParsedNotification,
        settings: AppSettingsEntity,
        pushName: String?,
        msgName: String?,
        finalName: String,
        action: String
    ) {
        database.activityLogDao().insertLog(
            ActivityLogEntity(
                title = "Name resolution diagnostics",
                description = "Title=[${parsed.rawTitle.orEmpty()}] | " +
                    "Conv=[${parsed.conversationTitle.orEmpty()}] | " +
                    "Sub=[${parsed.rawSubText.orEmpty()}] | " +
                    "Msg=[${parsed.messageText}] | " +
                    "Senders=[${parsed.senderNames.joinToString("; ")}] | " +
                    "PushName=[${pushName.orEmpty()}] | " +
                    "MsgName=[${msgName.orEmpty()}] | " +
                    "Prefix=[${settings.contactPrefix}] | " +
                    "Final=[${finalName}] | DBAction=[$action]",
                type = "INFO"
            )
        )
    }

    /** True when [name] carries no real name yet (blank / number / prefix+number). */
    private fun isWeakName(
        name: String?,
        normalized: String,
        settings: AppSettingsEntity
    ): Boolean {
        if (name.isNullOrBlank()) return true
        var candidate = name.trim()
        if (settings.usePrefix && settings.contactPrefix.isNotBlank() &&
            candidate.startsWith(settings.contactPrefix)
        ) {
            candidate = candidate.removePrefix(settings.contactPrefix).trim()
        }
        if (candidate == normalized) return true
        return candidate.none { it.isLetter() }
    }

    /**
     * Best display/push name carried by the notification extras themselves
     * (conversation title first, then title, sub-text, big text), cleaned and
     * rejected if it is just a phone number / timestamp / count.
     */
    private fun extrasDisplayName(
        parsed: WhatsAppNotificationParser.ParsedNotification
    ): String? {
        val candidates = listOf(
            parsed.conversationTitle,
            parsed.rawTitle,
            parsed.rawSubText,
            parsed.bigText
        )
        return candidates
            .mapNotNull { cleanNameCandidate(it) }
            .firstOrNull { PhoneNumberUtils.findPhoneNumber(it) == null }
    }

    /**
     * Normalises a raw candidate string into a plausible display name: trims,
     * strips a leading "~" (WhatsApp push-name marker) and "WhatsApp:" /
     * "WhatsApp Business:" prefixes, and rejects blanks.
     */
    private fun cleanNameCandidate(raw: String?): String? {
        var candidate = raw?.trim().orEmpty()
        if (candidate.isEmpty()) return null
        candidate = candidate.removePrefix("~").trim()
        for (prefix in listOf("WhatsApp Business:", "WhatsApp:")) {
            if (candidate.startsWith(prefix, ignoreCase = true)) {
                candidate = candidate.substring(prefix.length).trim()
            }
        }
        return candidate.takeIf { it.isNotEmpty() }
    }

    private fun sourceLabel(parsed: WhatsAppNotificationParser.ParsedNotification): String {
        val business = parsed.packageName == "com.whatsapp.w4b"
        return when {
            parsed.isCall && business -> "WhatsApp Business Call"
            parsed.isCall -> "WhatsApp Call"
            business -> "WhatsApp Business"
            else -> "WhatsApp"
        }
    }

    private fun shouldProcess(key: String): Boolean {
        synchronized(recentNotificationKeys) {
            val now = System.currentTimeMillis()
            val lastSeen = recentNotificationKeys[key]
            if (lastSeen != null && now - lastSeen < 3_000L) return false
            recentNotificationKeys[key] = now
            return true
        }
    }

    private suspend fun logPermissionProblemOnce() {
        val now = System.currentTimeMillis()
        if (now - lastPermissionLogAt < 10 * 60 * 1000L) return
        lastPermissionLogAt = now
        database.activityLogDao().insertLog(
            ActivityLogEntity(
                title = "Permission unavailable",
                description = "Contacts permission is missing. Grant it to save captured contacts.",
                type = "ERROR"
            )
        )
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        try {
            serviceScope.launch {
                database.activityLogDao().insertLog(
                    ActivityLogEntity(
                        title = "Capture service connected",
                        description = "WhatsApp notification listener is active",
                        type = "INFO"
                    )
                )
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        try {
            NotificationListenerService.requestRebind(
                ComponentName(this, NotificationCaptureService::class.java)
            )
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        serviceJob.cancel()
    }
}
