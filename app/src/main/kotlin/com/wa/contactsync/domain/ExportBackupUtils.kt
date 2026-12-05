package com.wa.contactsync.domain

import com.wa.contactsync.data.entity.ActivityLogEntity
import com.wa.contactsync.data.entity.AppSettingsEntity
import com.wa.contactsync.data.entity.CapturedContactEntity
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object ExportBackupUtils {

    private const val BACKUP_FORMAT = "wa-contact-sync-backup"
    private const val BACKUP_VERSION = 1

    data class BackupPayload(
        val version: Int,
        val exportedAt: Long,
        val settings: AppSettingsEntity?,
        val contacts: List<CapturedContactEntity>,
        val logs: List<ActivityLogEntity>
    )

    fun toVcf(contacts: List<CapturedContactEntity>, prefix: String, usePrefix: Boolean): String {
        val sb = StringBuilder()
        for (contact in contacts) {
            val name = prefixedName(contact.displayName, prefix, usePrefix)
            sb.append("BEGIN:VCARD\r\n")
            sb.append("VERSION:3.0\r\n")
            sb.append("FN:${vcfEscape(name)}\r\n")

            val parts = name.trim().split(Regex("\\s+"))
            if (parts.size >= 2) {
                val family = parts.last()
                val given = parts.dropLast(1).joinToString(" ")
                sb.append("N:${vcfEscape(family)};${vcfEscape(given)};;;\r\n")
            }

            sb.append("TEL;TYPE=CELL:${vcfEscape(contact.phoneNumber)}\r\n")
            if (contact.tag.isNotBlank() && contact.tag != "Unknown") {
                sb.append("CATEGORIES:${vcfEscape(contact.tag)}\r\n")
            }

            val noteParts = buildList {
                if (contact.notes.isNotBlank()) add(contact.notes)
                add("Source: ${contact.source}")
                if (contact.tag.isNotBlank()) add("Tag: ${contact.tag}")
                add("Discovered: ${formatTimestamp(contact.timestamp)}")
            }
            sb.append("NOTE:${vcfEscape(noteParts.joinToString(" | "))}\r\n")
            sb.append("END:VCARD\r\n")
        }
        return sb.toString()
    }

    fun toCsv(contacts: List<CapturedContactEntity>): String {
        val sb = StringBuilder()
        sb.append("Display Name,Phone Number,Normalized Number,Source,Status,Google Account,Tag,Notes,Date,Last Activity\n")
        for (contact in contacts) {
            sb.append("\"${escapeCsv(contact.displayName)}\",")
            sb.append("\"${escapeCsv(contact.phoneNumber)}\",")
            sb.append("\"${escapeCsv(contact.normalizedNumber)}\",")
            sb.append("\"${escapeCsv(contact.source)}\",")
            sb.append("\"${escapeCsv(contact.status)}\",")
            sb.append("\"${escapeCsv(contact.googleAccount.orEmpty())}\",")
            sb.append("\"${escapeCsv(contact.tag)}\",")
            sb.append("\"${escapeCsv(contact.notes)}\",")
            sb.append("\"${formatTimestamp(contact.timestamp)}\",")
            sb.append("\"${formatTimestamp(contact.lastActivityTime)}\"\n")
        }
        return sb.toString()
    }

    fun toBackupJson(
        contacts: List<CapturedContactEntity>,
        settings: AppSettingsEntity?,
        logs: List<ActivityLogEntity>
    ): String {
        val root = JSONObject()
        root.put("format", BACKUP_FORMAT)
        root.put("version", BACKUP_VERSION)
        root.put("exportedAt", System.currentTimeMillis())

        if (settings != null) {
            root.put("settings", JSONObject().apply {
                put("contactPrefix", settings.contactPrefix)
                put("usePrefix", settings.usePrefix)
                put("smartNamingEnabled", settings.smartNamingEnabled)
                put("accessibilityScanEnabled", settings.accessibilityScanEnabled)
                put("autoCaptureEnabled", settings.autoCaptureEnabled)
                put("reviewBeforeSaving", settings.reviewBeforeSaving)
                put("selectedGoogleAccount", settings.selectedGoogleAccount ?: JSONObject.NULL)
            })
        }

        val contactsArray = JSONArray()
        contacts.forEach { contact ->
            contactsArray.put(JSONObject().apply {
                put("id", contact.id)
                put("phoneNumber", contact.phoneNumber)
                put("normalizedNumber", contact.normalizedNumber)
                put("displayName", contact.displayName)
                put("extractedName", contact.extractedName ?: JSONObject.NULL)
                put("pushName", contact.pushName ?: JSONObject.NULL)
                put("source", contact.source)
                put("status", contact.status)
                put("googleAccount", contact.googleAccount ?: JSONObject.NULL)
                put("tag", contact.tag)
                put("notes", contact.notes)
                put("nativeContactId", contact.nativeContactId ?: JSONObject.NULL)
                put("timestamp", contact.timestamp)
                put("lastActivityTime", contact.lastActivityTime)
                put("savedAt", contact.savedAt ?: JSONObject.NULL)
            })
        }
        root.put("contacts", contactsArray)

        val logsArray = JSONArray()
        logs.forEach { log ->
            logsArray.put(JSONObject().apply {
                put("title", log.title)
                put("description", log.description)
                put("type", log.type)
                put("timestamp", log.timestamp)
            })
        }
        root.put("logs", logsArray)

        return root.toString(2)
    }

    fun parseBackup(json: String): BackupPayload {
        val root = JSONObject(json)
        if (root.optString("format") != BACKUP_FORMAT) {
            throw IllegalArgumentException("This file is not a WA Contact Sync backup.")
        }
        val version = root.optInt("version", 0)
        if (version > BACKUP_VERSION) {
            throw IllegalArgumentException("This backup was created by a newer app version.")
        }

        val settings = root.optJSONObject("settings")?.let { obj ->
            AppSettingsEntity(
                contactPrefix = obj.optString("contactPrefix", "WA - "),
                usePrefix = obj.optBoolean("usePrefix", true),
                smartNamingEnabled = obj.optBoolean("smartNamingEnabled", true),
                accessibilityScanEnabled = obj.optBoolean("accessibilityScanEnabled", false),
                autoCaptureEnabled = obj.optBoolean("autoCaptureEnabled", true),
                reviewBeforeSaving = obj.optBoolean("reviewBeforeSaving", false),
                selectedGoogleAccount = nullableString(obj, "selectedGoogleAccount")
            )
        }

        val contacts = mutableListOf<CapturedContactEntity>()
        val contactsArray = root.optJSONArray("contacts") ?: JSONArray()
        for (i in 0 until contactsArray.length()) {
            val obj = contactsArray.optJSONObject(i) ?: continue
            val phoneNumber = obj.optString("phoneNumber").trim()
            val normalizedNumber = obj.optString("normalizedNumber").trim()
            if (phoneNumber.isBlank() || normalizedNumber.isBlank()) continue

            contacts.add(
                CapturedContactEntity(
                    id = obj.optLong("id", 0L),
                    phoneNumber = phoneNumber,
                    normalizedNumber = normalizedNumber,
                    displayName = obj.optString("displayName", normalizedNumber),
                    extractedName = nullableString(obj, "extractedName"),
                    pushName = nullableString(obj, "pushName"),
                    source = obj.optString("source", "Manual"),
                    status = obj.optString("status", "PENDING"),
                    googleAccount = nullableString(obj, "googleAccount"),
                    tag = obj.optString("tag", "Unknown"),
                    notes = obj.optString("notes", ""),
                    nativeContactId = nullableLong(obj, "nativeContactId"),
                    timestamp = obj.optLong("timestamp", System.currentTimeMillis()),
                    lastActivityTime = obj.optLong("lastActivityTime", System.currentTimeMillis()),
                    savedAt = nullableLong(obj, "savedAt")
                )
            )
        }

        val logs = mutableListOf<ActivityLogEntity>()
        val logsArray = root.optJSONArray("logs") ?: JSONArray()
        for (i in 0 until logsArray.length()) {
            val obj = logsArray.optJSONObject(i) ?: continue
            logs.add(
                ActivityLogEntity(
                    id = 0L,
                    title = obj.optString("title", "Activity"),
                    description = obj.optString("description", ""),
                    type = obj.optString("type", "INFO"),
                    timestamp = obj.optLong("timestamp", System.currentTimeMillis())
                )
            )
        }

        return BackupPayload(
            version = version,
            exportedAt = root.optLong("exportedAt", System.currentTimeMillis()),
            settings = settings,
            contacts = contacts,
            logs = logs
        )
    }

    fun prefixedName(displayName: String, prefix: String, usePrefix: Boolean): String {
        return if (usePrefix && prefix.isNotBlank() && !displayName.startsWith(prefix)) {
            "$prefix$displayName"
        } else {
            displayName
        }
    }

    private fun vcfEscape(value: String): String {
        return value
            .replace("\\", "\\\\")
            .replace("\r\n", "\\n")
            .replace("\n", "\\n")
            .replace("\r", "\\n")
            .replace(",", "\\,")
            .replace(";", "\\;")
    }

    private fun escapeCsv(value: String): String {
        return value
            .replace("\r\n", " ")
            .replace("\n", " ")
            .replace("\r", " ")
            .replace("\"", "\"\"")
    }

    private fun nullableString(obj: JSONObject, key: String): String? {
        if (!obj.has(key) || obj.isNull(key)) return null
        return obj.optString(key).takeIf { it.isNotEmpty() }
    }

    private fun nullableLong(obj: JSONObject, key: String): Long? {
        if (!obj.has(key) || obj.isNull(key)) return null
        return obj.optLong(key)
    }

    fun formatTimestamp(timestamp: Long): String {
        return SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(timestamp))
    }
}
