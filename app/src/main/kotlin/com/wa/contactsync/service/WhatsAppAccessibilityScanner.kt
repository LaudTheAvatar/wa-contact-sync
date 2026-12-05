package com.wa.contactsync.service

import android.accessibilityservice.AccessibilityService
import android.graphics.Rect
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
import java.util.Locale

class WhatsAppAccessibilityScanner : AccessibilityService() {

    private val serviceJob = SupervisorJob()
    private val serviceScope = CoroutineScope(Dispatchers.IO + serviceJob)

    private lateinit var database: AppDatabase
    private lateinit var contactsRepository: ContactsRepository

    private var lastScanAt = 0L

    private data class ScannedText(val text: String, val top: Int)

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
        val root = rootInActiveWindow ?: return
        val rootBounds = Rect()
        root.getBoundsInScreen(rootBounds)
        val screenHeight = rootBounds.height().coerceAtLeast(1)
        val visibleText = mutableListOf<ScannedText>()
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
                processTexts(visibleText, screenHeight, packageName)
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    private fun collectTexts(
        node: AccessibilityNodeInfo,
        output: MutableList<ScannedText>,
        depth: Int
    ) {
        if (depth > 30 || output.size >= 200) return

        val bounds = Rect()
        node.getBoundsInScreen(bounds)
        node.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }
            ?.let { output.add(ScannedText(it, bounds.top)) }
        node.contentDescription?.toString()?.trim()?.takeIf { it.isNotEmpty() }
            ?.let { output.add(ScannedText(it, bounds.top)) }

        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            try {
                collectTexts(child, output, depth + 1)
            } finally {
                child.recycle()
            }
        }
    }

    private suspend fun processTexts(
        texts: List<ScannedText>,
        screenHeight: Int,
        packageName: String
    ) {
        val settings = database.appSettingsDao().getSettings() ?: AppSettingsEntity()
        if (!settings.accessibilityScanEnabled) return
        if (!contactsRepository.hasContactsPermission()) return

        // A chat screen shows the sender near the top. On a real contact-info screen the
        // number can be lower, so that screen is detected explicitly. This keeps numbers
        // typed inside message bubbles from being mistaken for contact info.
        val looksLikeContactScreen = texts.any { entry ->
            val lower = entry.text.lowercase(Locale.ROOT)
            CONTACT_SCREEN_MARKERS.any { lower.contains(it) }
        }
        val headerLimit = (screenHeight * HEADER_FRACTION).toInt()

        val seenNumbers = mutableSetOf<String>()
        var capturedCount = 0

        for (entry in texts) {
            if (!looksLikeContactScreen && entry.top > headerLimit) continue
            val text = entry.text
            val rawNumber = PhoneNumberUtils.extractPhoneOnly(text) ?: continue
            val normalized = PhoneNumberUtils.normalize(rawNumber)
            if (normalized.count { it.isDigit() } < 7) continue
            if (!seenNumbers.add(normalized)) continue

            // Find the best display/push name from the SAME row/header container:
            // non-number text collected at (nearly) the same vertical position.
            val nameFromSameRow = findNameFromSameRow(entry, texts)
                ?: NotificationRules.extractPushName(text)

            val existingRow = database.contactDao().getContactByNumber(normalized)
            if (existingRow != null) {
                if (existingRow.status != "EXISTING") {
                    // Upgrade a number-only stored record (and its linked device
                    // contact, if any) when the screen pairing found a real name.
                    val improved = nameFromSameRow?.takeIf {
                        existingRow.displayName.none { ch -> ch.isLetter() }
                    }
                    if (improved != null && existingRow.nativeContactId != null) {
                        contactsRepository.renameNativeContact(
                            existingRow.nativeContactId,
                            com.wa.contactsync.domain.ExportBackupUtils.prefixedName(
                                improved, settings.contactPrefix, settings.usePrefix
                            )
                        )
                    } else if (improved != null) {
                        contactsRepository.updateContactNameIfBetter(
                            normalizedNumber = normalized,
                            resolvedName = improved,
                            prefix = settings.contactPrefix,
                            usePrefix = settings.usePrefix
                        )
                    }
                    database.contactDao().updateContact(
                        existingRow.copy(
                            displayName = improved ?: existingRow.displayName,
                            pushName = nameFromSameRow ?: existingRow.pushName,
                            lastActivityTime = System.currentTimeMillis()
                        )
                    )
                }
                continue
            }

            val deviceContact = contactsRepository.findExistingContact(normalized)
            // Use the name found from the same visual row, falling back to the number.
            val displayName: String = deviceContact?.displayName
                ?: nameFromSameRow
                ?: normalized
            val status = if (deviceContact != null) "EXISTING" else "PENDING"

            val entity = CapturedContactEntity(
                phoneNumber = rawNumber,
                normalizedNumber = normalized,
                displayName = displayName,
                extractedName = null,
                pushName = nameFromSameRow,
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

    /**
     * Returns the first non-number string collected at (nearly) the same vertical
     * position as [entry] — i.e. the label shown in the same chat row / header as
     * the number. Both node text and content descriptions were collected as
     * separate [ScannedText] entries, so the WhatsApp display name sitting next to
     * a number on screen pairs with it here instead of the number being saved alone.
     */
    private fun findNameFromSameRow(
        entry: ScannedText,
        texts: List<ScannedText>
    ): String? {
        for (other in texts) {
            if (other.text == entry.text) continue
            if (kotlin.math.abs(other.top - entry.top) > SAME_ROW_TOLERANCE_PX) continue

            val candidate = other.text.trim()
            if (candidate.length < 2) continue
            // Skip the number entry itself and anything that is (or contains) a number.
            if (PhoneNumberUtils.findPhoneNumber(candidate) != null) continue
            if (PhoneNumberUtils.extractPhoneOnly(candidate) != null) continue
            // Skip screen chrome labels that would otherwise win the pairing.
            val lower = candidate.lowercase(Locale.ROOT)
            if (CONTACT_SCREEN_MARKERS.any { lower.contains(it) }) continue
            // A push name embedded in the number's own text, e.g. "(~Eleanor)".
            NotificationRules.extractPushName(candidate)?.let { return it }
            return candidate
        }
        return null
    }

    override fun onInterrupt() {
        // Read-only service; nothing to interrupt.
    }

    override fun onDestroy() {
        super.onDestroy()
        serviceJob.cancel()
    }

    private companion object {
        const val HEADER_FRACTION = 0.35f

        /** Max vertical distance (px) for two visible texts to count as the same row. */
        const val SAME_ROW_TOLERANCE_PX = 150

        val CONTACT_SCREEN_MARKERS = listOf(
            "contact info",
            "business info",
            "view contact",
            "phone number",
            "about and phone"
        )
    }
}
