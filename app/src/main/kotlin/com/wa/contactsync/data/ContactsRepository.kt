package com.wa.contactsync.data

import android.Manifest
import android.accounts.AccountManager
import android.content.ContentProviderOperation
import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.ContactsContract
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.provider.ContactsContract.CommonDataKinds.StructuredName
import android.provider.ContactsContract.RawContacts
import androidx.core.content.ContextCompat
import com.wa.contactsync.domain.PhoneNumberUtils

class ContactsRepository(private val context: Context) {

    data class ExistingContact(
        val contactId: Long,
        val displayName: String?
    )

    fun hasContactsPermission(): Boolean {
        return ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) ==
            PackageManager.PERMISSION_GRANTED &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_CONTACTS) ==
            PackageManager.PERMISSION_GRANTED
    }

    fun findExistingContact(normalizedNumber: String): ExistingContact? {
        if (!hasContactsPermission()) return null
        val uri = Uri.withAppendedPath(
            ContactsContract.PhoneLookup.CONTENT_FILTER_URI,
            Uri.encode(normalizedNumber)
        )
        val projection = arrayOf(
            ContactsContract.PhoneLookup._ID,
            ContactsContract.PhoneLookup.DISPLAY_NAME
        )
        return try {
            context.contentResolver.query(uri, projection, null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    ExistingContact(
                        contactId = cursor.getLong(0),
                        displayName = cursor.getString(1)
                    )
                } else {
                    null
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
            null
        }
    }

    fun isContactExists(normalizedNumber: String): Boolean {
        return findExistingContact(normalizedNumber) != null
    }

    /**
     * Creates a raw contact on the selected account. Returns the new raw-contact id, or null
     * when the insert failed. If a Google account was selected but the insert fails, we retry
     * once against the local device account so the contact is never silently lost.
     */
    fun saveContactToDevice(
        displayName: String,
        phoneNumber: String,
        normalizedNumber: String,
        prefix: String,
        usePrefix: Boolean,
        googleAccountEmail: String?,
        googleAccountType: String? = "com.google"
    ): Long? {
        if (!hasContactsPermission()) return null

        val finalName = if (usePrefix && prefix.isNotBlank() && !displayName.startsWith(prefix)) {
            "$prefix$displayName"
        } else {
            displayName
        }

        val accountAttempt = if (!googleAccountEmail.isNullOrBlank() && !googleAccountType.isNullOrBlank()) {
            saveWithAccount(finalName, phoneNumber, normalizedNumber, googleAccountEmail, googleAccountType)
        } else {
            null
        }
        if (accountAttempt != null) return accountAttempt

        return saveWithAccount(finalName, phoneNumber, normalizedNumber, null, null)
    }

    private fun saveWithAccount(
        finalName: String,
        phoneNumber: String,
        normalizedNumber: String,
        accountName: String?,
        accountType: String?
    ): Long? {
        return try {
            val ops = ArrayList<ContentProviderOperation>()
            ops.add(
                ContentProviderOperation.newInsert(RawContacts.CONTENT_URI).apply {
                    withValue(RawContacts.ACCOUNT_NAME, accountName)
                    withValue(RawContacts.ACCOUNT_TYPE, accountType)
                    withValue(RawContacts.AGGREGATION_MODE, RawContacts.AGGREGATION_MODE_DEFAULT)
                }.build()
            )

            ops.add(
                ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI).apply {
                    withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, 0)
                    withValue(ContactsContract.Data.MIMETYPE, StructuredName.CONTENT_ITEM_TYPE)
                    // GIVEN_NAME is essential: Samsung (and AOSP) ContactsProvider derives
                    // the visible display name from the structured-name parts. A row with
                    // only DISPLAY_NAME set is recomputed to an empty given name and the
                    // contact falls back to showing the raw phone number (prefix included
                    // in finalName would be lost). Set both.
                    withValue(StructuredName.DISPLAY_NAME, finalName)
                    withValue(StructuredName.GIVEN_NAME, finalName)
                }.build()
            )

            ops.add(
                ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI).apply {
                    withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, 0)
                    withValue(ContactsContract.Data.MIMETYPE, Phone.CONTENT_ITEM_TYPE)
                    withValue(Phone.NUMBER, phoneNumber)
                    withValue(Phone.TYPE, Phone.TYPE_MOBILE)
                    if (normalizedNumber.startsWith("+")) {
                        withValue(Phone.NORMALIZED_NUMBER, normalizedNumber)
                    }
                }.build()
            )

            val results = context.contentResolver.applyBatch(ContactsContract.AUTHORITY, ops)
            results.firstOrNull()?.uri?.lastPathSegment?.toLongOrNull()
        } catch (e: Exception) {
            e.printStackTrace()
            null
        }
    }

    fun renameNativeContact(rawContactId: Long, newDisplayName: String): Boolean {
        return try {
            val values = ContentValues().apply {
                // Set GIVEN_NAME alongside DISPLAY_NAME (see saveWithAccount): providers
                // that recompute the display name from structured parts would otherwise
                // fall back to the phone number and drop this rename.
                put(StructuredName.DISPLAY_NAME, newDisplayName)
                put(StructuredName.GIVEN_NAME, newDisplayName)
            }
            val selection = "${ContactsContract.Data.RAW_CONTACT_ID} = ? AND " +
                "${ContactsContract.Data.MIMETYPE} = ?"
            val selectionArgs = arrayOf(
                rawContactId.toString(),
                StructuredName.CONTENT_ITEM_TYPE
            )
            context.contentResolver.update(
                ContactsContract.Data.CONTENT_URI,
                values,
                selection,
                selectionArgs
            ) > 0
        } catch (e: Exception) {
            e.printStackTrace()
            false
        }
    }

    fun deleteNativeContact(rawContactId: Long): Boolean {
        return try {
            context.contentResolver.delete(
                RawContacts.CONTENT_URI,
                "${RawContacts._ID} = ?",
                arrayOf(rawContactId.toString())
            ) > 0
        } catch (e: Exception) {
            e.printStackTrace()
            false
        }
    }

    /**
     * Verifies that a raw-contact id from a backup still belongs to the same phone number.
     * This prevents restoring a backup on another device and accidentally renaming or
     * deleting an unrelated contact.
     */
    fun rawContactMatchesNumber(rawContactId: Long, normalizedNumber: String): Boolean {
        if (!hasContactsPermission()) return false
        val projection = arrayOf(Phone.NUMBER, Phone.NORMALIZED_NUMBER)
        val selection = "${ContactsContract.Data.RAW_CONTACT_ID} = ? AND " +
            "${ContactsContract.Data.MIMETYPE} = ?"
        val selectionArgs = arrayOf(rawContactId.toString(), Phone.CONTENT_ITEM_TYPE)

        return try {
            context.contentResolver.query(
                ContactsContract.Data.CONTENT_URI,
                projection,
                selection,
                selectionArgs,
                null
            )?.use { cursor ->
                while (cursor.moveToNext()) {
                    val storedNormalized = cursor.getString(1)
                    if (!storedNormalized.isNullOrBlank() && storedNormalized == normalizedNumber) {
                        return true
                    }
                    val storedNumber = cursor.getString(0)
                    if (!storedNumber.isNullOrBlank() &&
                        PhoneNumberUtils.normalize(storedNumber) == normalizedNumber
                    ) {
                        return true
                    }
                }
                false
            } ?: false
        } catch (e: Exception) {
            e.printStackTrace()
            false
        }
    }

    /**
     * If a normalized phone number already exists in ContactsContract and a newly resolved
     * name is better than a number‑only or fallback name, update the existing contact's
     * StructuredName (DISPLAY_NAME, GIVEN_NAME) via a ContentProviderOperation.
     * Returns true if the contact was updated.
     */
    fun updateContactNameIfBetter(
        normalizedNumber: String,
        resolvedName: String,
        prefix: String,
        usePrefix: Boolean,
    ): Boolean {
        if (!hasContactsPermission()) return false
        // Only a real name (contains a letter) can upgrade a number-only contact.
        if (resolvedName.none { it.isLetter() }) return false

        val finalName = applyPrefix(resolvedName, prefix, usePrefix)
        if (finalName.none { it.isLetter() }) return false

        // Find a writable (non-WhatsApp-owned) raw contact holding this number.
        val rawContactId = findWritableRawContactIdForNumber(normalizedNumber)
            ?: return false

        context.contentResolver.query(
            ContactsContract.Data.CONTENT_URI,
            arrayOf(
                StructuredName.DISPLAY_NAME,
                StructuredName.GIVEN_NAME
            ),
            "${ContactsContract.Data.RAW_CONTACT_ID} = ? AND " +
                "${ContactsContract.Data.MIMETYPE} = ?",
            arrayOf(rawContactId.toString(), StructuredName.CONTENT_ITEM_TYPE),
            null
        )?.use { cursor ->

            if (!cursor.moveToFirst()) {
                // No StructuredName row exists for this raw contact yet: insert one
                // with DISPLAY_NAME + GIVEN_NAME so it stops showing as a bare number.
                val insertValues = ContentValues().apply {
                    put(ContactsContract.Data.RAW_CONTACT_ID, rawContactId)
                    put(ContactsContract.Data.MIMETYPE, StructuredName.CONTENT_ITEM_TYPE)
                    put(StructuredName.DISPLAY_NAME, finalName)
                    put(StructuredName.GIVEN_NAME, finalName)
                }
                return context.contentResolver.insert(
                    ContactsContract.Data.CONTENT_URI,
                    insertValues
                ) != null
            }

            val existingDisplay = cursor.getString(
                cursor.getColumnIndexOrThrow(StructuredName.DISPLAY_NAME)
            )

            // Only upgrade a weak current name (blank / the number itself /
            // prefix+number / digits only). A real name the user set in the
            // Contacts app is never overwritten.
            if (!isWeakCurrentName(existingDisplay, normalizedNumber, prefix, usePrefix)) {
                return false
            }
            if (existingDisplay == finalName) return false

            val ops = arrayListOf(
                ContentProviderOperation.newUpdate(ContactsContract.Data.CONTENT_URI)
                    .apply {
                        withSelection(
                            "${ContactsContract.Data.RAW_CONTACT_ID} = ? AND " +
                                "${ContactsContract.Data.MIMETYPE} = ?",
                            arrayOf(
                                rawContactId.toString(),
                                StructuredName.CONTENT_ITEM_TYPE
                            )
                        )
                        withValue(StructuredName.DISPLAY_NAME, finalName)
                        withValue(StructuredName.GIVEN_NAME, finalName)
                    }
                    .build()
            )
            val results = context.contentResolver.applyBatch(ContactsContract.AUTHORITY, ops)
            val updated = results.isNotEmpty()

            if (updated) {
                android.util.Log.d(
                    "ContactsRepository",
                    "Updated contact name for $normalizedNumber: '$existingDisplay' -> '$finalName'"
                )
            }
            return updated
        }
        return false
    }

    /** Applies the user's prefix exactly once (no double-prefixing). */
    private fun applyPrefix(name: String, prefix: String, usePrefix: Boolean): String {
        val base = name.trim()
        return if (usePrefix && prefix.isNotBlank() && !base.startsWith(prefix)) {
            "$prefix$base"
        } else {
            base
        }
    }

    /**
     * True when [current] carries no real name yet: blank, the number itself,
     * prefix+number, or digits/punctuation only.
     */
    private fun isWeakCurrentName(
        current: String?,
        normalizedNumber: String,
        prefix: String,
        usePrefix: Boolean
    ): Boolean {
        if (current.isNullOrBlank()) return true
        var name = current.trim()
        if (usePrefix && prefix.isNotBlank() && name.startsWith(prefix)) {
            name = name.removePrefix(prefix).trim()
        }
        if (name == normalizedNumber) return true
        return name.none { it.isLetter() }
    }

    /**
     * Finds the RAW_CONTACT_ID of a writable raw contact holding [normalizedNumber].
     *
     * Queries Phone data rows directly. (The previous lookup used
     * PhoneLookup._ID — a CONTACT id — as if it were a RAW_CONTACT_ID, so it
     * almost never matched the StructuredName row it meant to update.)
     * WhatsApp-owned raw contacts (account type com.whatsapp*) are skipped:
     * they are read-only mirrors we cannot rename.
     */
    private fun findWritableRawContactIdForNumber(normalizedNumber: String): Long? {
        if (!hasContactsPermission()) return null

        val candidateRawIds = mutableListOf<Long>()
        val projection = arrayOf(
            ContactsContract.Data.RAW_CONTACT_ID,
            Phone.NUMBER,
            Phone.NORMALIZED_NUMBER
        )

        fun collect(selection: String, args: Array<String>) {
            try {
                context.contentResolver.query(
                    ContactsContract.Data.CONTENT_URI,
                    projection,
                    selection,
                    args,
                    null
                )?.use { cursor ->
                    while (cursor.moveToNext()) {
                        val rawId = cursor.getLong(0)
                        val storedNormalized = cursor.getString(2)
                        val storedNumber = cursor.getString(1)
                        val matches =
                            (!storedNormalized.isNullOrBlank() && storedNormalized == normalizedNumber) ||
                                (!storedNumber.isNullOrBlank() &&
                                    PhoneNumberUtils.normalize(storedNumber) == normalizedNumber)
                        if (matches && rawId !in candidateRawIds) candidateRawIds.add(rawId)
                    }
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }

        // Fast path: rows carrying a NORMALIZED_NUMBER.
        collect(
            "${ContactsContract.Data.MIMETYPE} = ? AND ${Phone.NORMALIZED_NUMBER} = ?",
            arrayOf(Phone.CONTENT_ITEM_TYPE, normalizedNumber)
        )
        // Fallback: scan all phone rows (covers contacts saved without NORMALIZED_NUMBER).
        if (candidateRawIds.isEmpty()) {
            collect(
                "${ContactsContract.Data.MIMETYPE} = ?",
                arrayOf(Phone.CONTENT_ITEM_TYPE)
            )
        }
        if (candidateRawIds.isEmpty()) return null

        // Prefer the first candidate not owned by WhatsApp.
        for (rawId in candidateRawIds) {
            val accountType = queryRawAccountType(rawId)
            if (accountType != "com.whatsapp" && accountType != "com.whatsapp.w4b") {
                return rawId
            }
        }
        return null
    }

    private fun queryRawAccountType(rawContactId: Long): String? {
        return try {
            context.contentResolver.query(
                RawContacts.CONTENT_URI,
                arrayOf(RawContacts.ACCOUNT_TYPE),
                "${RawContacts._ID} = ?",
                arrayOf(rawContactId.toString()),
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        } catch (e: Exception) {
            e.printStackTrace()
            null
        }
    }

    fun requestSync(accountName: String?) {
        try {
            val accounts = AccountManager.get(context).getAccountsByType("com.google")
            val account = accounts.firstOrNull { it.name == accountName } ?: accounts.firstOrNull() ?: return
            val extras = Bundle().apply {
                putBoolean(ContentResolver.SYNC_EXTRAS_MANUAL, true)
                putBoolean(ContentResolver.SYNC_EXTRAS_EXPEDITED, true)
            }
            ContentResolver.requestSync(account, ContactsContract.AUTHORITY, extras)
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }
}
