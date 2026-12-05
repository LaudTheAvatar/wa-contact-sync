package com.wa.contactsync.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.wa.contactsync.data.dao.ActivityLogDao
import com.wa.contactsync.data.dao.AppSettingsDao
import com.wa.contactsync.data.dao.ContactDao
import com.wa.contactsync.data.entity.ActivityLogEntity
import com.wa.contactsync.data.entity.AppSettingsEntity
import com.wa.contactsync.data.entity.CapturedContactEntity

@Database(
    entities = [CapturedContactEntity::class, ActivityLogEntity::class, AppSettingsEntity::class],
    version = 2,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun contactDao(): ContactDao
    abstract fun activityLogDao(): ActivityLogDao
    abstract fun appSettingsDao(): AppSettingsDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // Captured contacts gained push-name, native-contact and saved-at columns plus a
                // unique index on the normalized number.
                db.execSQL("ALTER TABLE captured_contacts ADD COLUMN pushName TEXT")
                db.execSQL("ALTER TABLE captured_contacts ADD COLUMN nativeContactId INTEGER")
                db.execSQL("ALTER TABLE captured_contacts ADD COLUMN savedAt INTEGER")
                db.execSQL(
                    "DELETE FROM captured_contacts WHERE id NOT IN " +
                        "(SELECT MIN(id) FROM captured_contacts GROUP BY normalizedNumber)"
                )
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS index_captured_contacts_normalizedNumber " +
                        "ON captured_contacts(normalizedNumber)"
                )

                // Version 1 called the scanner flag "accessibilityEnabled". Room validates the
                // exact column set, so the table is rebuilt instead of leaving a stale column.
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS app_settings_new (" +
                        "id INTEGER NOT NULL, " +
                        "contactPrefix TEXT NOT NULL, " +
                        "usePrefix INTEGER NOT NULL, " +
                        "smartNamingEnabled INTEGER NOT NULL, " +
                        "accessibilityScanEnabled INTEGER NOT NULL DEFAULT 0, " +
                        "autoCaptureEnabled INTEGER NOT NULL, " +
                        "reviewBeforeSaving INTEGER NOT NULL, " +
                        "selectedGoogleAccount TEXT, " +
                        "PRIMARY KEY(id))"
                )
                db.execSQL(
                    "INSERT OR REPLACE INTO app_settings_new (" +
                        "id, contactPrefix, usePrefix, smartNamingEnabled, accessibilityScanEnabled, " +
                        "autoCaptureEnabled, reviewBeforeSaving, selectedGoogleAccount) " +
                        "SELECT id, contactPrefix, usePrefix, smartNamingEnabled, accessibilityEnabled, " +
                        "autoCaptureEnabled, reviewBeforeSaving, selectedGoogleAccount FROM app_settings"
                )
                db.execSQL("DROP TABLE app_settings")
                db.execSQL("ALTER TABLE app_settings_new RENAME TO app_settings")
            }
        }

        fun getDatabase(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "wa_contact_sync.db"
                )
                    .addMigrations(MIGRATION_1_2)
                    .build()
                INSTANCE = instance
                instance
            }
        }
    }
}
