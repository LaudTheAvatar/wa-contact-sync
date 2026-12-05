package com.wa.contactsync.domain

import java.util.Locale

/**
 * Conservative self-introduction extraction. A candidate must look like a real name
 * (title-cased words, one to three words, no digits) and must not be a conversational
 * or business phrase. When confidence is low we return null and the caller falls back
 * to the WhatsApp push name or the phone number.
 */
object NameExtractionUtils {

    private val patterns = listOf(
        Regex(
            "(?i)\\b(?:my name is|my name's|i am|i'm|im|this is|call me|you can call me|you may call me|they call me)\\s+" +
                "([\\p{L}][\\p{L}'’.-]*(?:\\s+[\\p{L}][\\p{L}'’.-]*){0,2})"
        ),
        Regex(
            "(?i)\\b(?:name is|name's)\\s+" +
                "([\\p{L}][\\p{L}'’.-]*(?:\\s+[\\p{L}][\\p{L}'’.-]*){0,2})"
        )
    )

    private val blacklistedPhrases = setOf(
        "whatsapp", "whatsapp business", "business", "support", "admin", "info",
        "customer service", "customer care", "sales team", "the team", "unknown"
    )

    private val commonWords = setOf(
        "a", "an", "the", "and", "or", "but", "if", "so", "to", "from", "with", "at", "in", "on",
        "for", "of", "about", "here", "there", "this", "that", "these", "those", "my", "your",
        "his", "her", "their", "our", "just", "really", "very", "still", "also", "not", "no",
        "yes", "ok", "okay", "hi", "hey", "hello", "good", "morning", "afternoon", "evening",
        "night", "thanks", "thank", "please", "sorry", "available", "interested", "looking",
        "trying", "using", "going", "coming", "doing", "sure", "fine", "well", "new", "old",
        "monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday",
        "january", "february", "march", "april", "may", "june", "july", "august",
        "september", "october", "november", "december", "support", "admin", "info"
    )

    fun extractName(messageText: String): String? {
        if (messageText.isBlank()) return null

        for (pattern in patterns) {
            for (match in pattern.findAll(messageText)) {
                val rawCandidate = match.groupValues.getOrNull(1)?.trim().orEmpty()
                if (rawCandidate.isEmpty()) continue

                // Names do not cross sentence boundaries or punctuation.
                val segments = rawCandidate.split(Regex("(?<=[.!?,;:])|\\s+"))
                val words = mutableListOf<String>()
                for (segment in segments) {
                    val trimmed = segment.trim()
                    if (trimmed.isEmpty()) continue
                    
                    // If this segment contains sentence-ending punctuation, we take the word
                    // part and then stop looking for further words in this match.
                    val hasPunctuation = trimmed.any { it in ".!?,;:" }
                    val cleanWord = trimmed.filter { it.isLetter() || it == '-' || it == '\'' || it == '’' }
                    
                    if (cleanWord.isNotBlank()) {
                        words.add(cleanWord)
                    }
                    if (hasPunctuation) break
                }

                // Try progressively smaller word combinations (3, then 2, then 1 word).
                for (count in minOf(words.size, 3) downTo 1) {
                    val candidate = words.take(count).joinToString(" ")
                    if (isConfidentName(candidate)) return candidate
                }
            }
        }
        return null
    }

    private fun isConfidentName(candidate: String): Boolean {
        val words = candidate.split(Regex("\\s+")).filter { it.isNotBlank() }
        if (words.size !in 1..3) return false
        if (candidate.length !in 2..40) return false
        if (candidate.any { it.isDigit() }) return false

        val lower = candidate.lowercase(Locale.ROOT)
        if (blacklistedPhrases.any { lower == it || lower.startsWith("$it ") }) return false
        if (words.any { it.lowercase(Locale.ROOT) in commonWords }) return false
        if (words.any { it.length < 2 }) return false
        if (!candidate.any { it.isLetter() }) return false

        val hasCasing = candidate.any { it.isUpperCase() || it.isLowerCase() }
        if (hasCasing && !words.all { word -> word.firstOrNull()?.isUpperCase() == true }) {
            return false
        }
        return true
    }
}
