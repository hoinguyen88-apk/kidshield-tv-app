package com.example.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "security_vault")
data class SecurityVaultEntity(
    @PrimaryKey val id: Int = 1,
    val pinHashBase64: String?,
    val pinSaltBase64: String?,
    val pinChangeCount: Int,
    val lastPinChangedAtMillis: Long,
    val lastPinChangedSource: String,
    val pairingCode: String,
    val tvPairToken: String,
    val lastRemoteTvHost: String,
    val lastRemoteTvPort: Int,
    val lastRemotePairToken: String,
    val parentOwnerName: String,
    val updatedAtMillis: Long
)
