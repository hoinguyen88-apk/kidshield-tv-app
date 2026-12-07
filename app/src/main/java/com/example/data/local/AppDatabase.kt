package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [WatchSessionEntity::class, SecurityVaultEntity::class],
    version = 2,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun watchDao(): WatchDao
    abstract fun securityVaultDao(): SecurityVaultDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `security_vault` (
                        `id` INTEGER NOT NULL PRIMARY KEY,
                        `pinHashBase64` TEXT,
                        `pinSaltBase64` TEXT,
                        `pinChangeCount` INTEGER NOT NULL,
                        `lastPinChangedAtMillis` INTEGER NOT NULL,
                        `lastPinChangedSource` TEXT NOT NULL,
                        `pairingCode` TEXT NOT NULL,
                        `tvPairToken` TEXT NOT NULL,
                        `lastRemoteTvHost` TEXT NOT NULL,
                        `lastRemoteTvPort` INTEGER NOT NULL,
                        `lastRemotePairToken` TEXT NOT NULL,
                        `parentOwnerName` TEXT NOT NULL,
                        `updatedAtMillis` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
            }
        }

        fun getInstance(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "kidshield_tv.db"
                )
                    .addMigrations(MIGRATION_1_2)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
