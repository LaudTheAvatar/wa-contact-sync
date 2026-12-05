package com.wa.contactsync.domain

import com.google.i18n.phonenumbers.PhoneNumberUtil
import java.util.Locale

object PhoneNumberUtils {

    private val phoneUtil = PhoneNumberUtil.getInstance()

    /**
     * Matches an international-looking run of digits. It intentionally requires at least
     * seven digits so that times, prices and short codes are not treated as phone numbers.
     */
    private val phonePattern = Regex("(?<!\\d)(\\+?\\d[\\d\\s\\-().]{5,}\\d)(?!\\d)")
    private val datePattern = Regex("^\\d{4}[-/]\\d{1,2}[-/]\\d{1,2}$")
    private val pushNameSuffix = Regex("^\\(~[^)]{1,60}\\)$")

    fun normalize(rawNumber: String, defaultRegion: String = Locale.getDefault().country): String {
        return try {
            val cleaned = if (rawNumber.startsWith("+")) {
                "+" + rawNumber.filter { it.isDigit() }
            } else {
                rawNumber.filter { it.isDigit() }
            }

            val parsedNumber = phoneUtil.parse(cleaned, defaultRegion.uppercase(Locale.ROOT))
            if (phoneUtil.isValidNumber(parsedNumber)) {
                phoneUtil.format(parsedNumber, PhoneNumberUtil.PhoneNumberFormat.E164)
            } else {
                cleaned
            }
        } catch (e: Exception) {
            if (rawNumber.startsWith("+")) {
                "+" + rawNumber.filter { it.isDigit() }
            } else {
                rawNumber.filter { it.isDigit() }
            }
        }
    }

    /**
     * Finds the first plausible phone number inside a string. Use this for notification titles
     * such as "+44 7911 123456 (~Eleanor)".
     */
    fun findPhoneNumber(text: String?): String? {
        if (text.isNullOrBlank()) return null
        return phonePattern.findAll(text)
            .map { it.value.trim() }
            .firstOrNull { isPlausible(it) }
    }

    /**
     * Only accepts a string whose meaningful content is the phone number itself (optionally with
     * a trailing "(~Push Name)"). This prevents the accessibility scanner from treating a phone
     * number mentioned inside a message bubble as the sender's number.
     */
    fun extractPhoneOnly(text: String?): String? {
        if (text.isNullOrBlank()) return null
        val match = phonePattern.find(text) ?: return null
        if (!isPlausible(match.value)) return null
        val remainder = text.removeRange(match.range).trim()
        if (remainder.isNotEmpty() && !pushNameSuffix.matches(remainder)) return null
        return match.value.trim()
    }

    fun isPlausible(candidate: String): Boolean {
        val digits = candidate.count { it.isDigit() }
        if (digits !in 7..15) return false
        if (datePattern.matches(candidate.trim())) return false
        return true
    }
}
