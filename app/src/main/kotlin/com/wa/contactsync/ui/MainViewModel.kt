package com.wa.contactsync.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.asLiveData
import androidx.lifecycle.viewModelScope
import com.wa.contactsync.data.AppDatabase
import com.wa.contactsync.data.ContactsRepository
import com.wa.contactsync.data.entity.ActivityLogEntity
import com.wa.contactsync.data.entity.AppSettingsEntity
import com.wa.contactsync.data.entity.CapturedContactEntity
import com.wa.contactsync.domain.ExportBackupUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val database = AppDatabase.getDatabase(application)
    private val contactsRepo = ContactsRepository(application)

    val allContacts = database.contactDao().getAllContactsFlow().asLiveData()
    val totalCount = database.contactDao().getTotalCountFlow().asLiveData()
    val savedCount = database.contactDao().getSavedCountFlow().asLiveData()
    val pendingCount = database.contactDao().getPendingCountFlow().asLiveData()
    val failedCount = database.contactDao().getFailedCountFlow().asLiveData()
    val existingCount = database.contactDao().getExistingCountFlow().asLiveData()
    val lastSavedAt = database.contactDao().getLastSavedAtFlow().asLiveData()
    val settings = database.appSettingsDao().getSettingsFlow().asLiveData()
    val activityLogs = database.activityLogDao().getRecentLogsFlow().asLiveData()

    private val _events = androidx.lifecycle.MutableLiveData<Event<UiEvent>>()
    val events: androidx.lifecycle.LiveData<Event<UiEvent>> = _events

    fun saveContact(contact: CapturedContactEntity) {
        viewModelScope.launch(Dispatchers.IO) {
            val currentSettings = database.appSettingsDao().getSettings() ?: AppSettingsEntity()
            val alreadyOnDevice = contactsRepo.findExistingContact(contact.normalizedNumber)

            if (alreadyOnDevice != null) {
                // Already on the device: still upgrade a number-only device contact
                // when we hold a real name, instead of silently skipping it.
                val resolved = contact.displayName.takeIf { name -> name.any { it.isLetter() } }
                val upgraded = resolved != null && contactsRepo.updateContactNameIfBetter(
                    normalizedNumber = contact.normalizedNumber,
                    resolvedName = resolved,
                    prefix = currentSettings.contactPrefix,
                    usePrefix = currentSettings.usePrefix
                )
                val finalDisplay = if (upgraded && resolved != null) {
                    ExportBackupUtils.prefixedName(
                        resolved,
                        currentSettings.contactPrefix,
                        currentSettings.usePrefix
                    )
                } else {
                    alreadyOnDevice.displayName ?: contact.displayName
                }
                database.contactDao().updateContact(
                    contact.copy(
                        status = "EXISTING",
                        nativeContactId = null,
                        displayName = finalDisplay
                    )
                )
                postEvent(
                    UiEvent.Message(
                        "Already in device contacts: $finalDisplay"
                    )
                )
                return@launch
            }

            val rawContactId = contactsRepo.saveContactToDevice(
                displayName = contact.displayName,
                phoneNumber = contact.phoneNumber,
                normalizedNumber = contact.normalizedNumber,
                prefix = currentSettings.contactPrefix,
                usePrefix = currentSettings.usePrefix,
                googleAccountEmail = currentSettings.selectedGoogleAccount
            )

            if (rawContactId != null) {
                val saved = contact.copy(
                    status = "SAVED",
                    nativeContactId = rawContactId,
                    savedAt = System.currentTimeMillis(),
                    lastActivityTime = System.currentTimeMillis()
                )
                database.contactDao().updateContact(saved)
                contactsRepo.requestSync(currentSettings.selectedGoogleAccount)
                database.activityLogDao().insertLog(
                    ActivityLogEntity(
                        title = "Contact saved",
                        description = "Saved ${saved.displayName} (${saved.normalizedNumber}) to device contacts",
                        type = "SUCCESS"
                    )
                )
                postEvent(UiEvent.Saved(saved))
            } else {
                database.contactDao().updateContact(contact.copy(status = "FAILED"))
                database.activityLogDao().insertLog(
                    ActivityLogEntity(
                        title = "Capture failed",
                        description = "Could not save ${contact.displayName} (${contact.normalizedNumber})",
                        type = "ERROR"
                    )
                )
                postEvent(UiEvent.Message("Could not save contact. Check contacts permission and account selection."))
            }
        }
    }

    fun updateContactDetails(contact: CapturedContactEntity, newName: String, newTag: String, newNotes: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val cleanName = newName.trim().ifBlank { contact.normalizedNumber }
            val updated = contact.copy(
                displayName = cleanName,
                tag = newTag.ifBlank { "Unknown" },
                notes = newNotes.trim()
            )
            database.contactDao().updateContact(updated)

            if (contact.nativeContactId != null && cleanName != contact.displayName) {
                val currentSettings = database.appSettingsDao().getSettings() ?: AppSettingsEntity()
                val finalName = ExportBackupUtils.prefixedName(
                    cleanName,
                    currentSettings.contactPrefix,
                    currentSettings.usePrefix
                )
                contactsRepo.renameNativeContact(contact.nativeContactId, finalName)
            }

            database.activityLogDao().insertLog(
                ActivityLogEntity(
                    title = "Contact updated",
                    description = "Updated details for $cleanName (${contact.normalizedNumber})",
                    type = "INFO"
                )
            )
            postEvent(UiEvent.Message("Contact updated"))
        }
    }

    fun ignoreContact(contact: CapturedContactEntity) {
        viewModelScope.launch(Dispatchers.IO) {
            database.contactDao().updateContact(contact.copy(status = "IGNORED"))
            database.activityLogDao().insertLog(
                ActivityLogEntity(
                    title = "Contact ignored",
                    description = "Ignored ${contact.displayName} (${contact.normalizedNumber})",
                    type = "INFO"
                )
            )
            postEvent(UiEvent.Message("Contact ignored"))
        }
    }

    fun deleteContact(contact: CapturedContactEntity, deleteFromDevice: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            if (deleteFromDevice && contact.nativeContactId != null) {
                contactsRepo.deleteNativeContact(contact.nativeContactId)
            }
            database.contactDao().deleteContactById(contact.id)
            database.activityLogDao().insertLog(
                ActivityLogEntity(
                    title = "Contact removed",
                    description = "Removed ${contact.displayName} (${contact.normalizedNumber}) from the app" +
                        if (deleteFromDevice && contact.nativeContactId != null) " and device contacts" else "",
                    type = "INFO"
                )
            )
            postEvent(UiEvent.Deleted(contact))
        }
    }

    fun undoSave(contact: CapturedContactEntity) {
        viewModelScope.launch(Dispatchers.IO) {
            if (contact.nativeContactId != null) {
                contactsRepo.deleteNativeContact(contact.nativeContactId)
            }
            database.contactDao().updateContact(
                contact.copy(
                    status = "PENDING",
                    nativeContactId = null,
                    savedAt = null
                )
            )
            database.activityLogDao().insertLog(
                ActivityLogEntity(
                    title = "Save undone",
                    description = "Removed ${contact.displayName} (${contact.normalizedNumber}) from device contacts",
                    type = "WARNING"
                )
            )
            postEvent(UiEvent.Message("Save undone"))
        }
    }

    fun clearHistory() {
        viewModelScope.launch(Dispatchers.IO) {
            database.activityLogDao().clearLogs()
            postEvent(UiEvent.Message("Activity history cleared"))
        }
    }

    suspend fun createBackupJson(): String = withContext(Dispatchers.IO) {
        val contacts = database.contactDao().getAllContactsForBackup()
        val settings = database.appSettingsDao().getSettings()
        val logs = database.activityLogDao().getAllLogs()
        ExportBackupUtils.toBackupJson(contacts, settings, logs)
    }

    fun restoreBackup(payload: ExportBackupUtils.BackupPayload) {
        viewModelScope.launch(Dispatchers.IO) {
            payload.settings?.let { database.appSettingsDao().saveSettings(it.copy(id = 1)) }

            var inserted = 0
            var updated = 0
            for (contact in payload.contacts) {
                val existing = database.contactDao().getContactByNumber(contact.normalizedNumber)
                val safeNativeId = contact.nativeContactId?.takeIf {
                    contactsRepo.rawContactMatchesNumber(it, contact.normalizedNumber)
                }
                if (existing == null) {
                    database.contactDao().insertContact(
                        contact.copy(id = 0L, nativeContactId = safeNativeId)
                    )
                    inserted++
                } else {
                    database.contactDao().updateContact(
                        contact.copy(id = existing.id, nativeContactId = safeNativeId)
                    )
                    updated++
                }
            }

            payload.logs.forEach { database.activityLogDao().insertLog(it.copy(id = 0L)) }
            database.activityLogDao().insertLog(
                ActivityLogEntity(
                    title = "Backup restored",
                    description = "Restored $inserted new and updated $updated existing records",
                    type = "INFO"
                )
            )
            postEvent(UiEvent.Message("Restore complete: $inserted new, $updated updated"))
        }
    }

    private fun postEvent(event: UiEvent) {
        _events.postValue(Event(event))
    }
}
