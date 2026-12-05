package com.wa.contactsync.data

import android.content.ContentProviderOperation
import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.ContactsContract
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.provider.ContactsContract.CommonDataKinds.StructuredName
import android.provider.ContactsContract.RawContacts

class ContactsRepository(private val context: Context) {

    fun isContactExists(normalizedNumber: String): Boolean {
        val uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(normalizedNumber))
        val projection = arrayOf(ContactsContract.PhoneLookup._ID, ContactsContract.PhoneLookup.DISPLAY_NAME)
        context.contentResolver.query(uri, projection, null, null, null)?.use { cursor ->
            return cursor.count > 0
        }
        return false
    }

    fun saveContactToDevice(
        displayName: String,
        phoneNumber: String,
        prefix: String,
        usePrefix: Boolean,
        googleAccountEmail: String?,
        googleAccountType: String? = "com.google",
        note: String? = null
    ): Boolean {
        return try {
            val finalName = if (usePrefix && !displayName.startsWith(prefix)) {
                "$prefix$displayName"
            } else {
                displayName
            }

            val ops = ArrayList<ContentProviderOperation>()
            val rawContactInsertIndex = 0

            ops.add(
                ContentProviderOperation.newInsert(RawContacts.CONTENT_URI).apply {
                    if (!googleAccountEmail.isNullOrBlank() && !googleAccountType.isNullOrBlank()) {
                        withValue(RawContacts.ACCOUNT_NAME, googleAccountEmail)
                        withValue(RawContacts.ACCOUNT_TYPE, googleAccountType)
                    } else {
                        withValue(RawContacts.ACCOUNT_NAME, null)
                        withValue(RawContacts.ACCOUNT_TYPE, null)
                    }
                }.build()
            )

            ops.add(
                ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI).apply {
                    withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, rawContactInsertIndex)
                    withValue(ContactsContract.Data.MIMETYPE, StructuredName.CONTENT_ITEM_TYPE)
                    withValue(StructuredName.DISPLAY_NAME, finalName)
                }.build()
            )

            ops.add(
                ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI).apply {
                    withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, rawContactInsertIndex)
                    withValue(ContactsContract.Data.MIMETYPE, Phone.CONTENT_ITEM_TYPE)
                    withValue(Phone.NUMBER, phoneNumber)
                    withValue(Phone.TYPE, Phone.TYPE_MOBILE)
                }.build()
            )

            if (!note.isNullOrBlank()) {
                ops.add(
                    ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI).apply {
                        withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, rawContactInsertIndex)
                        withValue(ContactsContract.Data.MIMETYPE, ContactsContract.CommonDataKinds.Note.CONTENT_ITEM_TYPE)
                        withValue(ContactsContract.CommonDataKinds.Note.NOTE, note)
                    }.build()
                )
            }

            val results = context.contentResolver.applyBatch(ContactsContract.AUTHORITY, ops)
            results != null && results.isNotEmpty()
        } catch (e: Exception) {
            e.printStackTrace()
            false
        }
    }
}
