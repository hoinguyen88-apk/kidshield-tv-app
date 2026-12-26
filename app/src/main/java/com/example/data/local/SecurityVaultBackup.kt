package com.example.data.local

import android.content.Context
import android.content.SharedPreferences
import java.io.File
import org.json.JSONObject

/**
 * Atomic JSON backup snapshot for rarely-changed security credentials (PIN hash/salt,
 * pairing tokens, owner name, uninstall protection) across CE and DE app directories.
 */
internal class SecurityVaultBackup(
    private val appContext: Context,
    private val storageContext: Context,
    private val securityPrefs: SharedPreferences,
    private val isUserUnlockedProvider: () -> Boolean,
    private val defaultTvUninstallProtection: Boolean
) {
    private val backupLock = Any()

    private fun backupFiles(): List<File> {
        val list = mutableListOf<File>()
        runCatching { File(storageContext.filesDir, BACKUP_FILE_NAME) }.getOrNull()?.let { list.add(it) }
        if (isUserUnlockedProvider()) {
            runCatching { File(appContext.filesDir, BACKUP_FILE_NAME) }.getOrNull()?.let { ceFile ->
                if (list.none { it.absolutePath == ceFile.absolutePath }) {
                    list.add(ceFile)
                }
            }
        }
        return list
    }

    private fun readBackupSnapshots(): List<JSONObject> {
        return backupFiles()
            .asSequence()
            .filter { it.exists() && it.length() > 10L }
            .mapNotNull { file -> runCatching { JSONObject(file.readText(Charsets.UTF_8)) }.getOrNull() }
            .toList()
    }

    fun writeAtomicSnapshot() {
        synchronized(backupLock) {
            var pinHash = securityPrefs.getString(GuardPreferences.KEY_PIN_HASH, "") ?: ""
            var pinSalt = securityPrefs.getString(GuardPreferences.KEY_PIN_SALT, "") ?: ""
            var pinChangeCountVal = securityPrefs.getInt(GuardPreferences.KEY_PIN_CHANGE_COUNT, 0)
            var lastPinChangedAtVal = securityPrefs.getLong(GuardPreferences.KEY_LAST_PIN_CHANGED_AT_MILLIS, 0L)
            var lastPinChangedSourceVal = securityPrefs.getString(GuardPreferences.KEY_LAST_PIN_CHANGED_SOURCE, "") ?: ""

            // Never overwrite an existing backed-up PIN with blank values
            if (pinHash.isBlank() || pinSalt.isBlank()) {
                val existingPinSnap = readBackupSnapshots()
                    .filter { it.optString("pinHash", "").isNotBlank() && it.optString("pinSalt", "").isNotBlank() }
                    .maxByOrNull { it.optLong("updatedAt", 0L) }
                if (existingPinSnap != null) {
                    pinHash = existingPinSnap.optString("pinHash", "")
                    pinSalt = existingPinSnap.optString("pinSalt", "")
                    pinChangeCountVal = existingPinSnap.optInt("pinChangeCount", 0).coerceAtLeast(0)
                    lastPinChangedAtVal = existingPinSnap.optLong("lastPinChangedAtMillis", 0L).coerceAtLeast(0L)
                    lastPinChangedSourceVal = existingPinSnap.optString("lastPinChangedSource", "")
                }
            }

            val json = JSONObject().apply {
                put("pinHash", pinHash)
                put("pinSalt", pinSalt)
                put("pinChangeCount", pinChangeCountVal)
                put("lastPinChangedAtMillis", lastPinChangedAtVal)
                put("lastPinChangedSource", lastPinChangedSourceVal)
                put("pairingCode", securityPrefs.getString(GuardPreferences.KEY_PAIRING_CODE, "") ?: "")
                put("tvPairToken", securityPrefs.getString(GuardPreferences.KEY_TV_PAIR_TOKEN, "") ?: "")
                put("lastRemoteHost", securityPrefs.getString(GuardPreferences.KEY_LAST_REMOTE_HOST, "") ?: "")
                put("lastRemotePort", securityPrefs.getInt(GuardPreferences.KEY_LAST_REMOTE_PORT, 8745))
                put("lastRemotePairToken", securityPrefs.getString(GuardPreferences.KEY_LAST_REMOTE_PAIR_TOKEN, "") ?: "")
                put(
                    "parentOwnerName",
                    securityPrefs.getString(
                        GuardPreferences.KEY_PARENT_OWNER_NAME,
                        GuardPreferences.DEFAULT_PARENT_OWNER_NAME
                    ) ?: GuardPreferences.DEFAULT_PARENT_OWNER_NAME
                )
                put(
                    "watchLimitMinutes",
                    securityPrefs.getInt(
                        GuardPreferences.KEY_WATCH_LIMIT_MINUTES,
                        GuardPreferences.DEFAULT_WATCH_MINUTES
                    )
                )
                put(
                    "breakDurationMinutes",
                    securityPrefs.getInt(
                        GuardPreferences.KEY_BREAK_DURATION_MINUTES,
                        GuardPreferences.DEFAULT_BREAK_MINUTES
                    )
                )
                put(
                    "uninstallProtectionEnabled",
                    securityPrefs.getBoolean(
                        GuardPreferences.KEY_UNINSTALL_PROTECTION_ENABLED,
                        defaultTvUninstallProtection
                    )
                )
                put("updatedAt", System.currentTimeMillis())
            }.toString()

            backupFiles().forEach { target ->
                runCatching {
                    target.parentFile?.mkdirs()
                    val tmp = File(target.parentFile, "${target.name}.${Thread.currentThread().id}.tmp")
                    tmp.writeText(json, Charsets.UTF_8)
                    if (!tmp.renameTo(target)) {
                        target.writeText(json, Charsets.UTF_8)
                        tmp.delete()
                    }
                }
            }
        }
    }

    fun restoreIfMissing() {
        synchronized(backupLock) {
            val needsPinRestore = !securityPrefs.contains(GuardPreferences.KEY_PIN_HASH) ||
                securityPrefs.getString(GuardPreferences.KEY_PIN_HASH, null).isNullOrBlank() ||
                securityPrefs.getString(GuardPreferences.KEY_PIN_SALT, null).isNullOrBlank()
            val needsTokenRestore = securityPrefs.getString(GuardPreferences.KEY_TV_PAIR_TOKEN, null).isNullOrBlank() ||
                securityPrefs.getString(GuardPreferences.KEY_LAST_REMOTE_PAIR_TOKEN, null).isNullOrBlank()
            val needsUninstallRestore = !securityPrefs.contains(GuardPreferences.KEY_UNINSTALL_PROTECTION_ENABLED)
            if (!needsPinRestore && !needsTokenRestore && !needsUninstallRestore) return

            val snapshots = readBackupSnapshots()
            if (snapshots.isEmpty()) return

            val pinSnapshot = snapshots
                .filter { it.optString("pinHash", "").isNotBlank() && it.optString("pinSalt", "").isNotBlank() }
                .maxByOrNull { it.optLong("updatedAt", 0L) }
            val latestSnapshot = snapshots.maxByOrNull { it.optLong("updatedAt", 0L) } ?: return

            val editor = securityPrefs.edit()
            var restored = false

            if (needsPinRestore && pinSnapshot != null) {
                editor.putString(GuardPreferences.KEY_PIN_HASH, pinSnapshot.optString("pinHash", ""))
                editor.putString(GuardPreferences.KEY_PIN_SALT, pinSnapshot.optString("pinSalt", ""))
                editor.putInt(GuardPreferences.KEY_PIN_CHANGE_COUNT, pinSnapshot.optInt("pinChangeCount", 0).coerceAtLeast(0))
                editor.putLong(
                    GuardPreferences.KEY_LAST_PIN_CHANGED_AT_MILLIS,
                    pinSnapshot.optLong("lastPinChangedAtMillis", 0L).coerceAtLeast(0L)
                )
                editor.putString(
                    GuardPreferences.KEY_LAST_PIN_CHANGED_SOURCE,
                    pinSnapshot.optString("lastPinChangedSource", "")
                )
                restored = true
            }

            val backupPairCode = latestSnapshot.optString("pairingCode", "")
            if (securityPrefs.getString(GuardPreferences.KEY_PAIRING_CODE, null).isNullOrBlank() &&
                backupPairCode.length == 6
            ) {
                editor.putString(GuardPreferences.KEY_PAIRING_CODE, backupPairCode)
                restored = true
            }

            val backupTvToken = latestSnapshot.optString("tvPairToken", "")
            if (securityPrefs.getString(GuardPreferences.KEY_TV_PAIR_TOKEN, null).isNullOrBlank() &&
                backupTvToken.isNotBlank()
            ) {
                editor.putString(GuardPreferences.KEY_TV_PAIR_TOKEN, backupTvToken)
                restored = true
            }

            val backupRemoteHost = latestSnapshot.optString("lastRemoteHost", "")
            if (securityPrefs.getString(GuardPreferences.KEY_LAST_REMOTE_HOST, null).isNullOrBlank() &&
                backupRemoteHost.isNotBlank()
            ) {
                editor.putString(GuardPreferences.KEY_LAST_REMOTE_HOST, backupRemoteHost)
                editor.putInt(GuardPreferences.KEY_LAST_REMOTE_PORT, latestSnapshot.optInt("lastRemotePort", 8745))
                restored = true
            }

            val backupRemoteToken = latestSnapshot.optString("lastRemotePairToken", "")
            if (securityPrefs.getString(GuardPreferences.KEY_LAST_REMOTE_PAIR_TOKEN, null).isNullOrBlank() &&
                backupRemoteToken.isNotBlank()
            ) {
                editor.putString(GuardPreferences.KEY_LAST_REMOTE_PAIR_TOKEN, backupRemoteToken)
                restored = true
            }

            val backupOwner = latestSnapshot.optString("parentOwnerName", "")
            if (!securityPrefs.contains(GuardPreferences.KEY_PARENT_OWNER_NAME) && backupOwner.isNotBlank()) {
                editor.putString(GuardPreferences.KEY_PARENT_OWNER_NAME, backupOwner)
                restored = true
            }

            if (!securityPrefs.contains(GuardPreferences.KEY_UNINSTALL_PROTECTION_ENABLED) &&
                latestSnapshot.has("uninstallProtectionEnabled")
            ) {
                editor.putBoolean(
                    GuardPreferences.KEY_UNINSTALL_PROTECTION_ENABLED,
                    latestSnapshot.optBoolean("uninstallProtectionEnabled", defaultTvUninstallProtection)
                )
                restored = true
            }

            if (restored) {
                editor.commit()
            }
        }
    }

    companion object {
        const val BACKUP_FILE_NAME = "kidshield_pin_vault.json"
    }
}
