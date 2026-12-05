package com.wa.contactsync.domain

object NameExtractionUtils {
    private val namePatterns = listOf(
        Regex("(?i)\\b(?:my name is|i am|im|call me|this is)\\s+([A-Z][a-z]{1,15}(?:\\s+[A-Z][a-z]{1,15})?)\\b"),
        Regex("(?i)\\b(?:name's|its)\\s+([A-Z][a-z]{1,15})\\b")
    )

    private val blacklist = setOf(
        "WhatsApp", "Business", "Hello", "Hi", "Hey", "Please", "Thanks", "Thank", "Okay", "Ok",
        "Yes", "No", "Good", "Morning", "Afternoon", "Evening", "Support", "Admin", "Info"
    )

    fun extractName(messageText: String): String? {
        if (messageText.isBlank()) return null
        for (pattern in namePatterns) {
            val match = pattern.find(messageText)
            if (match != null && match.groupValues.size > 1) {
                val candidate = match.groupValues[1].trim()
                if (candidate.isNotEmpty() && !blacklist.contains(candidate)) {
                    return candidate
                }
            }
        }
        return null
    }
}
