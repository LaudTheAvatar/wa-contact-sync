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
import com.wa.contactsync.domain.NameExtractionUtils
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

            // Name sources, in priority order. Random nearby message text must
            // NEVER become a name (chat-list previews sit right under the number):
            //  1. WhatsApp display/push name: the "~Name" label under the number
            //     (unknown-sender card / contact-info), or "(~Name)" in the number.
            //  2. A genuine header/contact-info label next to the number — only on
            //     contact screens, never on the chat list.
            //  3. A self-introduction ("im Sarah") in visible conversation text.
            val nameFromSameRow = findPushNameFromSameRow(entry, texts)
                ?: NotificationRules.extractPushName(text)
                ?: if (looksLikeContactScreen) findNameFromSameRow(entry, texts) else null
                ?: findIntroNameNear(entry, texts)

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
            // A real (letter-bearing) device name wins; a number-only device name
            // is upgraded with the on-screen WhatsApp display name when we have one.
            val deviceRealName = deviceContact?.displayName
                ?.takeIf { name -> name.any { it.isLetter() } }
            if (deviceContact != null && deviceRealName == null && nameFromSameRow != null) {
                contactsRepository.updateContactNameIfBetter(
                    normalizedNumber = normalized,
                    resolvedName = nameFromSameRow,
                    prefix = settings.contactPrefix,
                    usePrefix = settings.usePrefix
                )
            }
            val displayName: String = deviceRealName
                ?: nameFromSameRow
                ?: deviceContact?.displayName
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
    /**
     * WhatsApp's own display/push name is shown with a leading "~" directly under
     * the number (unknown-sender card in chat, contact-info screen), e.g.
     * "+1 (502) 701-4744" / "~FYP". This is the one explicit, trustworthy name
     * signal on screen — it is returned (tilde stripped) whenever present,
     * regardless of which screen type we are on.
     */
    private fun findPushNameFromSameRow(
        entry: ScannedText,
        texts: List<ScannedText>
    ): String? {
        for (other in texts) {
            if (other.text == entry.text) continue
            if (kotlin.math.abs(other.top - entry.top) > SAME_ROW_TOLERANCE_PX) continue
            val raw = other.text.trim()
            if (!raw.startsWith("~")) continue
            val cleaned = raw.removePrefix("~").trim()
            if (cleaned.length in 2..40 &&
                PhoneNumberUtils.findPhoneNumber(cleaned) == null
            ) {
                return cleaned
            }
        }
        return null
    }

    /**
     * Self-introduction ("im Sarah", "my name is ...") in visible conversation
     * text near this number. Only precise intro patterns count — arbitrary
     * capitalised words in messages are never treated as names.
     */
    private fun findIntroNameNear(
        entry: ScannedText,
        texts: List<ScannedText>
    ): String? {
        return texts
            .filter { kotlin.math.abs(it.top - entry.top) <= INTRO_SEARCH_RADIUS_PX }
            .sortedBy { kotlin.math.abs(it.top - entry.top) }
            .firstNotNullOfOrNull { NameExtractionUtils.extractName(it.text) }
    }

    private fun findNameFromSameRow(
        entry: ScannedText,
        texts: List<ScannedText>
    ): String? {
        val sameRow = texts.filter { other ->
            other.text != entry.text &&
                kotlin.math.abs(other.top - entry.top) <= SAME_ROW_TOLERANCE_PX
        }

        // Closest short, non-number, non-chrome label to the number. Callers only
        // use this on contact-info / header-card screens, where the label next to
        // the number IS the WhatsApp display name — never on the chat list, where
        // the text under a number is a message preview, not a name.
        var best: String? = null
        var bestDiff = Int.MAX_VALUE
        for (other in sameRow) {
            val candidate = other.text.trim().removePrefix("~").trim()
            if (candidate.length !in 2..40) continue
            if (PhoneNumberUtils.findPhoneNumber(candidate) != null) continue
            if (PhoneNumberUtils.extractPhoneOnly(candidate) != null) continue
            // A push name embedded in a label, e.g. "(~Eleanor)".
            NotificationRules.extractPushName(candidate)?.let { return it }

            val lower = candidate.lowercase(Locale.ROOT)
            if (lower in SCREEN_CHROME_EXACT) continue
            if (CONTACT_SCREEN_MARKERS.any { lower.contains(it) }) continue
            if (SCREEN_CHROME_MARKERS.any { lower.contains(it) }) continue

            val diff = kotlin.math.abs(other.top - entry.top)
            if (diff < bestDiff) {
                bestDiff = diff
                best = candidate
            }
        }
        return best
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

        /** Vertical window (px) around a number in which a self-introduction counts. */
        const val INTRO_SEARCH_RADIUS_PX = 1500

        val CONTACT_SCREEN_MARKERS = listOf(
            "contact info",
            "business info",
            "view contact",
            "phone number",
            "about and phone"
        )

        /** Substrings that mark WhatsApp UI chrome, never a person's display name. */
        val SCREEN_CHROME_MARKERS = listOf(
            "safety tools",
            "learn more",
            "not a contact",
            "no common groups",
            "end-to-end encrypted",
            "unread message"
        )

        /** Whole-label chrome (buttons / pills / hints) that must never become a name. */
        val SCREEN_CHROME_EXACT = setOf(
            "block", "add", "today", "message", "type a message"
        )
    }
}
