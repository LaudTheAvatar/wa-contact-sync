package com.wa.contactsync.data.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import com.wa.contactsync.data.entity.CapturedContactEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface ContactDao {

    @Query("SELECT * FROM captured_contacts WHERE status != 'EXISTING' ORDER BY timestamp DESC")
    fun getAllContactsFlow(): Flow<List<CapturedContactEntity>>

    @Query("SELECT * FROM captured_contacts WHERE normalizedNumber = :normalizedNumber LIMIT 1")
    suspend fun getContactByNumber(normalizedNumber: String): CapturedContactEntity?

    @Query("SELECT * FROM captured_contacts ORDER BY timestamp DESC")
    suspend fun getAllContactsForBackup(): List<CapturedContactEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertContact(contact: CapturedContactEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertContact(contact: CapturedContactEntity): Long

    @Update
    suspend fun updateContact(contact: CapturedContactEntity)

    @Query("DELETE FROM captured_contacts WHERE id = :id")
    suspend fun deleteContactById(id: Long)

    @Query("SELECT COUNT(*) FROM captured_contacts WHERE status != 'EXISTING'")
    fun getTotalCountFlow(): Flow<Int>

    @Query("SELECT COUNT(*) FROM captured_contacts WHERE status = 'SAVED'")
    fun getSavedCountFlow(): Flow<Int>

    @Query("SELECT COUNT(*) FROM captured_contacts WHERE status = 'PENDING'")
    fun getPendingCountFlow(): Flow<Int>

    @Query("SELECT COUNT(*) FROM captured_contacts WHERE status = 'FAILED'")
    fun getFailedCountFlow(): Flow<Int>

    @Query("SELECT COUNT(*) FROM captured_contacts WHERE status = 'EXISTING'")
    fun getExistingCountFlow(): Flow<Int>

    @Query("SELECT MAX(savedAt) FROM captured_contacts WHERE status = 'SAVED'")
    fun getLastSavedAtFlow(): Flow<Long?>

    @Query("SELECT * FROM captured_contacts WHERE status = 'PENDING' ORDER BY timestamp ASC")
    suspend fun getPendingContacts(): List<CapturedContactEntity>
}
