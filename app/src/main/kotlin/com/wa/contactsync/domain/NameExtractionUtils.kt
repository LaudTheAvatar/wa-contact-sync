package com.wa.contactsync.domain

import java.util.Locale

/**
 * Name extraction from WhatsApp message text.
 *
 * Confidence order:
 *   1. Self-introductions: "my name is X", "im X", "this is X", "call me X"
 *   2. "name is X", "name's X"
 *   3. Standalone capitalized names (1-3 title-cased words, no digits)
 *   4. Fallback to null -> caller uses push name or phone number
 *
 * Rejected: greetings, fillers, pronouns/aux verbs, business phrases,
 * month/day names, dates, prices, lowercase candidates.
 */
object NameExtractionUtils {

    private val introPattern = Regex(
        """(?i)\b(?:my name is|my name's|i am|i'm|im|this is|call me|you can call me|you may call me|they call me|it's|its)\s+([\p{L}][\p{L}'’.\-]*(?:\s+[\p{L}][\p{L}'’.\-]*){0,2})"""
    )

    private val nameIsPattern = Regex(
        """(?i)\b(?:name is|name's)\s+([\p{L}][\p{L}'’.\-]*(?:\s+[\p{L}][\p{L}'’.\-]*){0,2})"""
    )

    private val tokenRegex = Regex("""[\p{L}][\p{L}'’\-]*""")

    private val rejectedPrefixes = setOf(
        "whatsapp", "whatsapp business", "business", "support", "admin", "info",
        "customer service", "customer care", "sales team", "the team", "unknown",
        "hey", "hi", "hello", "yo", "good", "morning", "afternoon", "evening",
        "night", "sorry", "contact"
    )

    private val commonFillers = setOf(
        "a", "an", "the", "and", "or", "but", "if", "so", "to", "from", "with",
        "at", "in", "on", "for", "of", "about", "here", "there", "this", "that",
        "these", "those", "my", "your", "his", "her", "their", "our", "just",
        "really", "very", "still", "also", "not", "ok", "okay", "please", "thanks",
        "thank", "available", "interested", "looking", "trying", "using", "going",
        "coming", "doing", "sure", "fine", "well", "new", "old",
        "i", "me", "you", "we", "us", "they", "them", "he", "she", "it", "its",
        "him", "hers", "ours", "am", "is", "are", "was", "were", "be", "been",
        "being", "do", "does", "did", "can", "could", "will", "would", "shall",
        "should", "may", "might", "how", "what", "where", "when", "why", "help",
        "price", "cost", "value"
    )

    private val monthNames = setOf(
        "january", "february", "march", "april", "may", "june", "july", "august",
        "september", "october", "november", "december"
    )

    private val dayNames = setOf(
        "monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday"
    )

    private val blacklistedPhrases = setOf(
        "whatsapp", "whatsapp business", "business", "support", "admin", "info",
        "customer service", "customer care", "sales team", "the team", "unknown"
    )

    fun extractName(messageText: String): String? {
        if (messageText.isBlank()) return null

        extractFromPattern(introPattern, messageText)?.let { return it }
        extractFromPattern(nameIsPattern, messageText)?.let { return it }
        return extractStandaloneName(messageText)
    }

    /**
     * Self-introductions only ("im Sarah", "my name is ...", "call me ...") —
     * NO standalone whole-text guessing. For the accessibility scanner, where
     * every visible UI label (timestamps like "Yesterday", the "Back" button,
     * neighbouring row titles) is a candidate text: standalone extraction over
     * UI labels invented names in real use. Conversation bubbles are the only
     * texts this should run over, and even there only intro patterns count.
     */
    fun extractSelfIntroName(messageText: String): String? {
        if (messageText.isBlank()) return null

        extractFromPattern(introPattern, messageText)?.let { return it }
        return extractFromPattern(nameIsPattern, messageText)
    }

    private fun extractFromPattern(pattern: Regex, text: String): String? {
        val rawCandidate = pattern.find(text)?.groupValues?.getOrNull(1)?.trim().orEmpty()
        if (rawCandidate.isEmpty()) return null
        return confidentCandidate(cleanWords(rawCandidate))
    }

    /**
     * Splits a regex capture into cleaned words. Stops after the first word that
     * carries sentence punctuation (".", "!", "?", ",", ";", ":"), so a name never
     * swallows the next sentence, and strips punctuation/emojis from each word.
     */
    private fun cleanWords(raw: String): List<String> {
        val words = mutableListOf<String>()
        for (token in raw.split(Regex("""\s+"""))) {
            if (token.isBlank()) continue
            val hasSentencePunctuation = token.any { it in ".!?,;:" }
            val cleanWord = token.filter { it.isLetter() || it == '-' || it == '\'' || it == '’' }
            if (cleanWord.isNotBlank()) words.add(cleanWord)
            if (hasSentencePunctuation) break
        }
        return words
    }

    private fun confidentCandidate(words: List<String>): String? {
        for (count in minOf(words.size, 3) downTo 1) {
            val candidate = words.take(count).joinToString(" ")
            confidentName(candidate)?.let { return it }
        }
        return null
    }

    /**
     * Deliberately conservative: arbitrary capitalised phrases inside a message
     * ("God Romans" from a quoted verse, brand names, sentence starts) are NOT
     * names and must never be guessed from content — that produced wrong contact
     * names in real use. The only standalone case trusted is a message that is
     * nothing but a name ("Sarah Connor" sent on its own). When a sender does not
     * introduce themselves and their message is ordinary text, we return null
     * here and the caller falls back to the WhatsApp display/push name from the
     * notification extras or the on-screen "~Name" label (accessibility scanner).
     */
    private fun extractStandaloneName(text: String): String? {
        val words = tokenRegex.findAll(text).map { it.value }.toList()
        if (words.size !in 1..3) return null
        if (!words.all { it.first().isUpperCase() }) return null
        return confidentName(words.joinToString(" "))
    }

    private fun confidentName(candidateRaw: String): String? {
        // Strip any trailing sentence punctuation so "Support." cannot slip
        // past the exact-match blacklist below.
        val candidate = candidateRaw.trim().trimEnd('.', '!', '?', ',', ';', ':')
        if (candidate.isEmpty()) return null
        val words = candidate.split(Regex("""\s+""")).filter { it.isNotBlank() }
        if (words.size !in 1..3) return null
        if (candidate.length !in 2..40) return null
        if (candidate.any { it.isDigit() }) return null
        if (!candidate.any { it.isLetter() }) return null

        val lower = candidate.lowercase(Locale.ROOT)
        if (blacklistedPhrases.any { lower == it || lower.startsWith("$it ") }) return null
        if (rejectedPrefixes.any { lower == it || lower.startsWith("$it ") }) return null
        if (words.any { it.lowercase(Locale.ROOT) in commonFillers }) return null
        if (words.any { it.lowercase(Locale.ROOT) in monthNames }) return null
        if (words.any { it.lowercase(Locale.ROOT) in dayNames }) return null
        if (words.any { it.length < 2 }) return null

        // Lowercase self-introductions are real names too ("im tunde", "i'm sarah"):
        // title-case the result instead of rejecting it. Conversational filler is
        // already rejected above by the word lists, so casing alone is not a signal
        // we still need. ALL-CAPS words are normalised ("SARAH" -> "Sarah") while
        // mixed-case names keep their internal capitals ("McDonald" stays intact).
        return words.joinToString(" ") { word ->
            if (word.all { it.isUpperCase() } && word.length > 1) {
                word.first().uppercaseChar() + word.drop(1).lowercase(Locale.ROOT)
            } else {
                word.replaceFirstChar { it.uppercaseChar() }
            }
        }
    }
}
