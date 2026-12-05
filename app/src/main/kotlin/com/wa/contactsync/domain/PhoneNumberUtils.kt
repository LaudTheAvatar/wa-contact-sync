package com.wa.contactsync.domain

import com.google.i18n.phonenumbers.PhoneNumberUtil
import java.util.Locale

object PhoneNumberUtils {
    private val phoneUtil = PhoneNumberUtil.getInstance()

    fun normalize(rawNumber: String, defaultRegion: String = Locale.getDefault().country): String {
        return try {
            // Clean non-digit characters except leading plus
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
            // Fallback to basic digit filtering with leading plus
            if (rawNumber.startsWith("+")) {
                "+" + rawNumber.filter { it.isDigit() }
            } else {
                rawNumber.filter { it.isDigit() }
            }
        }
    }
}
