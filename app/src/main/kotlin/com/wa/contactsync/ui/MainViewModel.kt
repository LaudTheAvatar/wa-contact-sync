package com.wa.contactsync.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.asLiveData
import androidx.lifecycle.viewModelScope
import com.wa.contactsync.data.AppDatabase
import com.wa.contactsync.data.ContactsRepository
import com.wa.contactsync.data.entity.AppSettingsEntity
import com.wa.contactsync.data.entity.CapturedContactEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val database = AppDatabase.getDatabase(application)
    private val contactsRepo = ContactsRepository(application)

    val allContacts = database.contactDao().getAllContactsFlow().asLiveData()
    val totalCount = database.contactDao().getTotalCountFlow().asLiveData()
    val savedCount = database.contactDao().getSavedCountFlow().asLiveData()
    val settings = database.appSettingsDao().getSettingsFlow().asLiveData()

    fun saveContactNow(contact: CapturedContactEntity) {
        viewModelScope.launch(Dispatchers.IO) {
            val currentSettings = database.appSettingsDao().getSettings()
            val success = contactsRepo.saveContactToDevice(
                displayName = contact.displayName,
                phoneNumber = contact.phoneNumber,
                prefix = currentSettings?.contactPrefix ?: "WA - ",
                usePrefix = currentSettings?.usePrefix == true,
                googleAccountEmail = currentSettings?.selectedGoogleAccount,
                note = contact.notes
            )
            if (success) {
                database.contactDao().updateContact(contact.copy(status = "SAVED"))
            }
        }
    }

    fun ignoreContact(contact: CapturedContactEntity) {
        viewModelScope.launch(Dispatchers.IO) {
            database.contactDao().updateContact(contact.copy(status = "IGNORED"))
        }
    }

    fun deleteContact(contact: CapturedContactEntity) {
        viewModelScope.launch(Dispatchers.IO) {
            database.contactDao().deleteContactById(contact.id)
        }
    }

    fun updateSettings(newSettings: AppSettingsEntity) {
        viewModelScope.launch(Dispatchers.IO) {
            database.appSettingsDao().saveSettings(newSettings)
        }
    }
}
