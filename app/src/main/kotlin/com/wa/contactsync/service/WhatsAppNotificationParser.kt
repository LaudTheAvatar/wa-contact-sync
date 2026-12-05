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
        val bigText: String? = null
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
                .map { it.trim() }
                .firstOrNull { name ->
                    name.isNotBlank() &&
                        !name.equals("You", ignoreCase = true) &&
                        !name.equals("WhatsApp", ignoreCase = true) &&
                        PhoneNumberUtils.findPhoneNumber(name) == null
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
            bigText = bigText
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

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val person = bundle.getParcelable<Person>("sender_person")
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
            bundle.getCharSequence("sender")?.toString()?.takeIf { it.isNotBlank() }?.let(names::add)
        }
    }
}
