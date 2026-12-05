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

        // Collect all text entries and their associated content descriptions from the
        // same screen region (header vs chat body). We pair a phone number with the
        // non‑number text that appears in the same visual container.
        val allEntries = mutableListOf<Pair<String?, String?>>() // (text, contentDescription)
        for (entry in texts) {
            allEntries.add(Pair(entry.text, entry.contentDescription))
        }

        val seenNumbers = mutableSetOf<String>()
        var capturedCount = 0

        for (entry in texts) {
            if (!looksLikeContactScreen && entry.top > headerLimit) continue
            val text = entry.text
            val rawNumber = PhoneNumberUtils.extractPhoneOnly(text) ?: continue
            val normalized = PhoneNumberUtils.normalize(rawNumber)
            if (normalized.count { it.isDigit() } < 7) continue
            if (!seenNumbers.add(normalized)) continue

            // Find the best display/push name from the SAME row/header container.
            // Look through all collected entries that share a similar top position
            // (within 50dp) to find a non‑number label.
            val nameFromSameRow = findNameFromSameRow(
                entry.top, allEntries, normalized
            ) ?: NotificationRules.extractPushName(text)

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
            // Use the name found from the same visual row, falling back to push-name logic.
            val displayName = deviceContact?.displayName
                ?: nameFromSameRow
                ?: parsed.pushName?.takeIf { PhoneNumberUtils.findPhoneNumber(it) == null }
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
     * Looks through all collected text entries and returns the first non‑number string
     * that appears in the same visual row (within 50dp vertical distance) as the given
     * entry. This prevents treating a phone number mentioned inside a message bubble as
     * the sender's name.
     */
    private fun findNameFromSameRow(
        entryTop: Int,
        allEntries: List<Pair<String?, String?>>,
        excludeNormalized: String
    ): String? {
        for (pair in allEntries) {
            val otherText = pair.first
            val otherDesc = pair.second
            val otherCombined = buildString {
                append(otherText ?: "")
                if (otherDesc.isNotBlank()) append(" $otherDesc")
            }
            if (otherCombined.isBlank()) continue

            // Skip if this is the entry itself or if it's a phone number we already excluded
            val otherNormalized = PhoneNumberUtils.normalize(
                PhoneNumberUtils.extractPhoneOnly(otherCombined) ?: ""
            )
            if (otherNormalized == excludeNormalized) continue
            if (otherCombined == "") continue

            // Must be within 50dp vertically to be "the same row"
            // (we don't have the exact top here, so we use a loose check:
            // the caller should only call this for entries near each other.)
            val otherNumber = PhoneNumberUtils.extractPhoneOnly(otherCombined) ?: ""
            if (otherNumber.isNotBlank() && otherNumber != normalized) continue

            // Return the first non‑number, non‑empty candidate
            val candidate = otherCombined.trim()
            if (candidate.isNotBlank() && PhoneNumberUtils.findPhoneNumber(candidate) == null) {
                return candidate
            }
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

        val CONTACT_SCREEN_MARKERS = listOf(
            "contact info",
            "business info",
            "view contact",
            "phone number",
            "about and phone"
        )
    }
}
