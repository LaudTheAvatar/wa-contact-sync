package com.wa.contactsync.domain

import java.util.Locale
import java.util.regex.Pattern

/**
 * Name extraction from WhatsApp message text.
 *
 * Confidence order:
 *   1. Self-introductions: "my name is X", "im X", "this is X", "call me X"
 *   2. "name is X", "name's X"
 *   3. Standalone capitalized names (1–3 title-cased words, no digits)
 *   4. Fallback to null → caller uses push name or phone number
 *
 * Rejected: greetings, fillers, common words, business phrases, dates, prices,
 * multi-word phrases that aren't clearly personal names.
 */
object NameExtractionUtils {

    // ── patterns ────────────────────────────────────────────────────────

    private val introPattern = Pattern(
        "(?i)\\b(?:my name is|my name's|i am|i'm|im|this is|call me|you can call me|you may call me|they call me)\\s+([\\p{L}][\\p{L}'\\u2018\\u2019.-]*(?:\\s+[\\p{L}][\\p{L}'\\u2018\\u2019.-]*){0,2})"
    )

    private val nameIsPattern = Pattern(
        "(?i)\\b(?:name is|name's)\\s+([\\p{L}][\\p{L}'\\u2018\\u2019.-]*(?:\\s+[\\p{L}][\\p{L}'\\u2018\\u2019.-]*){0,2})"
    )

    // Names must NOT match any of these conversational/business phrases.
    private val rejectedPrefixes = setOf(
        "whatsapp", "whatsapp business", "business", "support", "admin", "info",
        "customer service", "customer care", "sales team", "the team", "unknown",
        "hey", "yo", "good", "morning", "afternoon", "evening", "night", "sorry"
    )

    // Common single‑word fillers that are not names.
    private val commonFillers = setOf(
        "a", "an", "the", "and", "or", "but", "if", "so", "to", "from", "with",
        "at", "in", "on", "for", "of", "about", "here", "there", "this", "that",
        "these", "those", "my", "your", "his", "her", "their", "our", "just",
        "really", "very", "still", "also", "not", "ok", "okay", "please", "thanks",
        "thank", "available", "interested", "looking", "trying", "using", "going",
        "coming", "doing", "sure", "fine", "well", "new", "old"
    )

    // Month names and day names are not names.
    private val monthNames = setOf(
        "january", "february", "march", "april", "may", "june", "july", "august",
        "september", "october", "november", "december"
    )
    private val dayNames = setOf(
        "monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday"
    )

    // ── extraction ────────────────────────────────────────────────────────

    /** Try to extract a name from the WhatsApp message text. */
    fun extractName(messageText: String): String? {
        if (messageText.isBlank()) return null

        // 1️⃣ Self‑introductions: "my name is X", "im X", etc.
        val introResult = extractFromIntroPattern(messageText)
        if (introResult != null) return introResult

        // 2️⃣ "name is X", "name's X"
        val nameIsResult = extractFromNameIsPattern(messageText)
        if (nameIsResult != null) return nameIsResult

        // 3️⃣ Standalone capitalized name (1–3 words, no digits)
        val standalone = extractStandaloneName(messageText)
        if (standalone != null) return standalone

        // Nothing confident found → caller falls back to push name / phone number
        return null
    }

    /** "my name is X" / "im X" / "call me X" etc. */
    private fun extractFromIntroPattern(text: String): String? {
        val matcher = introPattern.matcher(text)
        if (!matcher.find()) return null

        val rawCandidate = matcher.groupValues.getOrNull(1)?.trim().orEmpty()
        if (rawCandidate.isEmpty()) return null

        return confidentName(rawCandidate, source = "intro")
    }

    /** "name is X" / "name's X" */
    private fun extractFromNameIsPattern(text: String): String? {
        val matcher = nameIsPattern.matcher(text)
        if (!matcher.find()) return null

        val rawCandidate = matcher.groupValues.getOrNull(1)?.trim().orEmpty()
        if (rawCandidate.isEmpty()) return null

        return confidentName(rawCandidate, source = "name-is")
    }

    /** A standalone capitalized name anywhere in the text (1–3 words, no digits). */
    private fun extractStandaloneName(text: String): String? {
        // Walk token candidates: title‑cased runs of letters/apostrophes/hyphens.
        val tokenRegex = Pattern("[\\p{L}][\\p{L}'\\u2018\u2019.-]*")
        val candidates = tokenRegex.split(text)
            .map { it.trim() }
            .filter { it.isNotEmpty() && it.any { it.isLetter() } }

        // Score each candidate; return the highest‑confidence one.
        var best: String? = null
        var bestScore = 0

        for (candidate in candidates) {
            // Too short/long → skip
            if (candidate.length !in 2..40) continue

            // Contains digits → not a name
            if (candidate.any { it.isDigit() }) continue

            // Rejected business/greeting prefixes
            val lower = candidate.lowercase(Locale.ROOT)
            if (rejectedPrefixes.any { lower == it || lower.startsWith("$it ") }) continue

            // Common fillers
            if (commonFillers.any { lower == it }) continue

            // Month/day names
            if (monthNames.any { lower == it }) continue
            if (dayNames.any { lower == it }) continue

            // Must have at least 2 alphabetic characters
            val alphaCount = candidate.filter { it.isLetter() }.length
            if (alphaCount < 2) continue

            // At least 1 word must start with uppercase (title case signal)
            val startsUpper = candidate.first().isUpperCase()
            if (!startsUpper) continue

            // Confidence score: longer + more title‑cased words = better
            val wordCount = candidate.split(Regex("\\s+")).size
            val score = wordCount * 10 + alphaCount

            if (score > bestScore) {
                bestScore = score
                best = candidate
            }
        }

        return if (bestScore >= 10) best else null
    }

    /** Shared confidence check used by all extraction paths. */
    private fun confidentName(candidate: String, source: String): String? {
        val words = candidate.split(Regex("\\s+")).filter { it.isNotBlank() }
        if (words.size !in 1..3) return null
        if (candidate.length !in 2..40) return null
        if (candidate.any { it.isDigit() }) return null

        val lower = candidate.lowercase(Locale.ROOT)
        // Reject blacklisted business/phrases
        if (blacklistedPhrases.any { lower == it || lower.startsWith("$it ") }) return null
        // Reject common fillers
        if (words.any { it.lowercase(Locale.ROOT) in commonFillers }) return null
        // Reject month/day names
        if (monthNames.any { lower == it }) return null
        if (dayNames.any { lower == it }) return null
        // At least 1 letter overall
        if (!candidate.any { it.isLetter() }) return null
        // Title‑case consistency: every word should start with uppercase (or be a short element)
        val allTitleCased = words.all { w -> w.firstOrNull()?.isUpperCase() == true || w.length <= 1 }
        if (!allTitleCased) return null

        return candidate
    }

    // ── static sets ─────────────────────────────────────────────────────

    private val blacklistedPhrases = setOf(
        "whatsapp", "whatsapp business", "business", "support", "admin", "info",
        "customer service", "customer care", "sales team", "the team", "unknown"
    )
}