package com.wa.contactsync.domain

import com.wa.contactsync.data.entity.CapturedContactEntity
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object ExportBackupUtils {

    fun toVcf(contacts: List<CapturedContactEntity>, prefix: String, usePrefix: Boolean): String {
        val sb = StringBuilder()
        for (contact in contacts) {
            val name = if (usePrefix && !contact.displayName.startsWith(prefix)) {
                "$prefix${contact.displayName}"
            } else {
                contact.displayName
            }
            sb.append("BEGIN:VCARD\r\n")
            sb.append("VERSION:3.0\r\n")
            sb.append("FN:$name\r\n")
            sb.append("TEL;TYPE=CELL:${contact.phoneNumber}\r\n")
            if (contact.notes.isNotBlank()) {
                sb.append("NOTE:${contact.notes}\r\n")
            }
            sb.append("CATEGORIES:${contact.tag}\r\n")
            sb.append("END:VCARD\r\n")
        }
        return sb.toString()
    }

    fun toCsv(contacts: List<CapturedContactEntity>): String {
        val sb = StringBuilder()
        sb.append("Display Name,Phone Number,Normalized Number,Source,Status,Google Account,Tag,Notes,Date\n")
        val dateFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
        for (contact in contacts) {
            val dateStr = dateFormat.format(Date(contact.timestamp))
            sb.append("\"${escapeCsv(contact.displayName)}\",")
            sb.append("\"${escapeCsv(contact.phoneNumber)}\",")
            sb.append("\"${escapeCsv(contact.normalizedNumber)}\",")
            sb.append("\"${escapeCsv(contact.source)}\",")
            sb.append("\"${escapeCsv(contact.status)}\",")
            sb.append("\"${escapeCsv(contact.googleAccount ?: "")}\",")
            sb.append("\"${escapeCsv(contact.tag)}\",")
            sb.append("\"${escapeCsv(contact.notes)}\",")
            sb.append("\"$dateStr\"\n")
        }
        return sb.toString()
    }

    private fun escapeCsv(value: String): String {
        return value.replace("\"", "\"\"")
    }
}
