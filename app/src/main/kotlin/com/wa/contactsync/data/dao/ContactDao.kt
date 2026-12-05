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
    @Query("SELECT * FROM captured_contacts ORDER BY timestamp DESC")
    fun getAllContactsFlow(): Flow<List<CapturedContactEntity>>

    @Query("SELECT * FROM captured_contacts WHERE normalizedNumber = :normalizedNumber LIMIT 1")
    suspend fun getContactByNumber(normalizedNumber: String): CapturedContactEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertContact(contact: CapturedContactEntity): Long

    @Update
    suspend fun updateContact(contact: CapturedContactEntity)

    @Query("DELETE FROM captured_contacts WHERE id = :id")
    suspend fun deleteContactById(id: Long)

    @Query("SELECT COUNT(*) FROM captured_contacts")
    fun getTotalCountFlow(): Flow<Int>

    @Query("SELECT COUNT(*) FROM captured_contacts WHERE status = 'SAVED'")
    fun getSavedCountFlow(): Flow<Int>
}
