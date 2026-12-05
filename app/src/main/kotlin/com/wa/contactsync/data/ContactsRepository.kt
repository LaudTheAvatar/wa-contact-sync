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
                    withValue(StructuredName.DISPLAY_NAME, finalName)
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
                put(StructuredName.DISPLAY_NAME, newDisplayName)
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
        newDisplayName: String,
        newGivenName: String?,
    ): Boolean {
        if (!hasContactsPermission()) return false

        // Find the raw contact that matches this normalized number.
        val rawContactId = findByNormalizedNumberInner(normalizedNumber)
            ?: return false

        val dataCursor = context.contentResolver.query(
            ContactsContract.Data.CONTENT_URI,
            arrayOf(
                ContactsContract.Data._ID,
                StructuredName.DISPLAY_NAME,
                StructuredName.GIVEN_NAME
            ),
            "${ContactsContract.Data.RAW_CONTACT_ID} = ? AND " +
                "${ContactsContract.Data.MIMETYPE} = ?",
            arrayOf(rawContactId.toString(), StructuredName.CONTENT_ITEM_TYPE),
            null
        )?.use { cursor ->

            if (!cursor.moveToFirst()) return false

            val existingDisplay = cursor.getString(
                cursor.getColumnIndexOrThrow(StructuredName.DISPLAY_NAME)
            )
            val existingGiven = cursor.getString(
                cursor.getColumnIndexOrThrow(StructuredName.GIVEN_NAME)
            )

            // Decide if the new name is "better":
            // - No existing name → always update
            // - Existing name is number‑only → update
            // - New name is longer or more descriptive → update
            val existingIsNumberOnly =
                existingDisplay != null &&
                existingDisplay.all { it.isDigit() || it == ' ' || it == '-' || it == '.' }

            val newIsBetter = existingDisplay.isNullOrBlank() ||
                existingIsNumberOnly ||
                newDisplayName.length > existingDisplay.length

            if (newIsBetter) {
                val values = ContentValues().apply {
                    put(StructuredName.DISPLAY_NAME, newDisplayName)
                    if (newGivenName != null) {
                        put(StructuredName.GIVEN_NAME, newGivenName)
                    }
                }
                val updateSelection =
                    "${ContactsContract.Data.RAW_CONTACT_ID} = ? AND " +
                        "${ContactsContract.Data.MIMETYPE} = ?"
                val updateArgs = arrayOf(
                    rawContactId.toString(),
                    StructuredName.CONTENT_ITEM_TYPE
                )
                val updated = context.contentResolver.update(
                    ContactsContract.Data.CONTENT_URI,
                    values,
                    updateSelection,
                    updateArgs
                ) > 0

                if (updated) {
                    database?.activityLogDao()?.insertLog?(
                        android.util.Log.d(
                            "ContactsRepository",
                            "Updated contact name for $normalizedNumber: '$existingDisplay' → '$newDisplayName'"
                        )
                    )
                }
                return updated
            }
            return false
        }

        /** Internal helper: look up the raw‑contact id for a normalized number. */
        private fun findByNormalizedNumberInner(
            normalizedNumber: String
        ): Long? {
            if (!hasContactsPermission()) return null
            val uri = Uri.withAppendedPath(
                ContactsContract.PhoneLookup.CONTENT_FILTER_URI,
                Uri.encode(normalizedNumber)
            )
            val projection = arrayOf(ContactsContract.PhoneLookup._ID)
            return try {
                context.contentResolver.query(uri, projection, null, null, null)?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        cursor.getLong(cursor.getColumnIndexOrThrow(ContactsContract.PhoneLookup._ID))
                    } else {
                        null
                    }
                }
            } catch (e: Exception) {
                e.printStackTrace()
                null
            }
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
