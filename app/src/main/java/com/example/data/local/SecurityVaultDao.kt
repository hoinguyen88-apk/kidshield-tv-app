package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

@Dao
interface SecurityVaultDao {
    @Query("SELECT * FROM security_vault WHERE id = 1 LIMIT 1")
    suspend fun getVault(): SecurityVaultEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertVault(vault: SecurityVaultEntity)
}
