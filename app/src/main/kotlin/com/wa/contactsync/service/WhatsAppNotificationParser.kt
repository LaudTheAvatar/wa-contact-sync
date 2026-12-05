package com.wa.contactsync.service

import android.app.Notification
import android.app.Person
import android.os.Build
import android.os.Bundle
import android.os.Parcelable
import android.service.notification.StatusBarNotification
import com.wa.contactsync.domain.NotificationRules
import com.wa.contactsync.domain.PhoneNumberUtils

/**
 * Extracts the sender identity from a WhatsApp / WhatsApp Business notification.
 *
 * WhatsApp exposes a phone number only when the sender is not in the user's address book.
 * For saved contacts the notification usually contains just the address-book name, so
 * there is nothing new to capture and we return null.
 */
object WhatsAppNotificationParser {

    private const val EXTRA_IS_GROUP_CONVERSATION = "android.isGroupConversation"

    private val TIME_LIKE = Regex("""^\d{1,2}:\d{2}.*""")

    data class ParsedNotification(
        val packageName: String,
        val rawPhoneNumber: String,
        val normalizedPhoneNumber: String,
        val pushName: String?,
        val messageText: String,
        val isCall: Boolean,
        val rawTitle: String? = null,
        val conversationTitle: String? = null,
        val rawSubText: String? = null,
        val bigText: String? = null,
        /** Every raw sender string seen (MessagingStyle Person names / bundle senders). */
        val senderNames: List<String> = emptyList()
    )

    fun parse(sbn: StatusBarNotification): ParsedNotification? {
        val notification = sbn.notification ?: return null
        val extras = notification.extras ?: return null
        val isGroup = extras.getBoolean(EXTRA_IS_GROUP_CONVERSATION, false)
        if (!NotificationRules.isEligible(sbn.packageName, notification.flags, isGroup)) return null

        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        val conversationTitle =
            extras.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)?.toString()
        val subText = extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString()
        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()

        val senderNames = mutableListOf<String>()
        val messageTexts = mutableListOf<String>()
        parseMessages(extras.getParcelableArray(Notification.EXTRA_MESSAGES), senderNames, messageTexts)

        // Note: MessagingStyle.extractMessagingStyleFromNotification is a hidden
        // (non-SDK) API, so sender Persons are read from the EXTRA_MESSAGES bundles
        // in parseMessages below, handling every sender representation WhatsApp and
        // the framework have used across API levels.

        val identityCandidates = buildList {
            title?.let(::add)
            addAll(senderNames)
        }
        val rawNumber = identityCandidates.asSequence()
            .mapNotNull { PhoneNumberUtils.findPhoneNumber(it) }
            .firstOrNull()
            ?: messageTexts.asSequence().mapNotNull { PhoneNumberUtils.findPhoneNumber(it) }.firstOrNull()
            ?: return null

        val normalized = PhoneNumberUtils.normalize(rawNumber)
        if (normalized.count { it.isDigit() } < 7) return null

        val pushName = NotificationRules.extractPushName(title)
            ?: senderNames.asSequence()
                .map { it.trim().removePrefix("~").trim() }
                .firstOrNull { name ->
                    name.isNotBlank() &&
                        !name.equals("You", ignoreCase = true) &&
                        !name.equals("WhatsApp", ignoreCase = true) &&
                        !name.equals(normalized, ignoreCase = true) &&
                        PhoneNumberUtils.findPhoneNumber(name) == null &&
                        !TIME_LIKE.matches(name)
                }

        val messageText = (listOf(text) + messageTexts)
            .filter { it.isNotBlank() }
            .joinToString(" ")

        return ParsedNotification(
            packageName = sbn.packageName,
            rawPhoneNumber = rawNumber,
            normalizedPhoneNumber = normalized,
            pushName = pushName?.trim()?.takeIf { it.isNotEmpty() },
            messageText = messageText,
            isCall = NotificationRules.isCallCategory(notification.category),
            rawTitle = title,
            conversationTitle = conversationTitle,
            rawSubText = subText,
            bigText = bigText,
            senderNames = senderNames.distinct()
        )
    }

    private fun parseMessages(
        messages: Array<out Parcelable>?,
        names: MutableList<String>,
        texts: MutableList<String>
    ) {
        messages ?: return
        for (parcelable in messages) {
            val bundle = parcelable as? Bundle ?: continue
            bundle.getCharSequence("text")?.toString()?.takeIf { it.isNotBlank() }?.let(texts::add)

            // Sender representations vary by API level and sender app:
            //  - "sender_person": Person parcelable (MessagingStyle.Message, API 28+)
            //  - "sender": Person parcelable OR plain CharSequence name (older style)
            // Read the raw values and safe-cast so neither form throws or is missed.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val person = (bundle.get("sender_person") as? Person)
                    ?: (bundle.get("sender") as? Person)
                if (person != null) {
                    person.name?.toString()?.takeIf { it.isNotBlank() }?.let(names::add)
                    person.uri?.let { uri ->
                        if (uri.startsWith("tel:", ignoreCase = true) ||
                            uri.startsWith("sip:", ignoreCase = true)
                        ) {
                            names.add(uri.substringAfter(':').substringBefore('@'))
                        }
                    }
                }
            }
            (bundle.get("sender") as? CharSequence)?.toString()
                ?.takeIf { it.isNotBlank() }
                ?.let(names::add)
        }
    }
}
