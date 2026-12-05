package com.wa.contactsync.domain

/**
 * Pure notification rules so they can be unit tested without Android.
 * Android-specific bundle parsing lives in WhatsAppNotificationParser.
 */
object NotificationRules {

    const val FLAG_GROUP_SUMMARY = 0x00000200

    val supportedPackages = setOf("com.whatsapp", "com.whatsapp.w4b")

    private val pushNamePattern = Regex("\\(~([^)]{1,60})\\)")

    fun isSupportedPackage(packageName: String?): Boolean {
        return packageName != null && supportedPackages.contains(packageName)
    }

    fun isEligible(packageName: String?, flags: Int, isGroupConversation: Boolean): Boolean {
        if (!isSupportedPackage(packageName)) return false
        if ((flags and FLAG_GROUP_SUMMARY) != 0) return false
        if (isGroupConversation) return false
        return true
    }

    fun extractPushName(title: String?): String? {
        if (title.isNullOrBlank()) return null
        val match = pushNamePattern.find(title) ?: return null
        return match.groupValues.getOrNull(1)?.trim()?.takeIf { it.isNotEmpty() }
    }

    fun isCallCategory(category: String?): Boolean = category == "call"
}
