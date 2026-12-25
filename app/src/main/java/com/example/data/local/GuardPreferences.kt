package com.example.data.local

import android.app.UiModeManager
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Build
import android.os.UserManager
import com.example.data.model.DeviceRole
import com.example.data.model.LockReason
import com.example.data.model.WatchMode
import java.io.File
import java.security.SecureRandom
import org.json.JSONObject

class GuardPreferences @JvmOverloads constructor(
    context: Context,
    forceTvDeviceForTest: Boolean? = null
) {

    private val appContext: Context = context.applicationContext ?: context
    private val backupLock = Any()

    internal val isUserUnlocked: Boolean
        get() {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return true
            val um = appContext.getSystemService(UserManager::class.java) ?: return true
            return runCatching { um.isUserUnlocked }.getOrDefault(true)
        }

    private val storageContext: Context = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
        appContext.createDeviceProtectedStorageContext()
    } else {
        appContext
    }

    init {
        migrateCeToDeBeforeOpeningPrefs()
    }

    // Volatile / high-frequency runtime flags (timer ticks, active lockout, cooldown)
    private val runtimePrefs: SharedPreferences =
        storageContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    // Rarely-changed security & pairing preferences (never rewritten during 1-second ticks)
    private val securityPrefs: SharedPreferences =
        storageContext.getSharedPreferences(SECURITY_PREFS_NAME, Context.MODE_PRIVATE)

    init {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && isUserUnlocked) {
            if (!securityPrefs.getBoolean(KEY_CE_MIGRATED, false)) {
                securityPrefs.edit().putBoolean(KEY_CE_MIGRATED, true).commit()
            }
        }
        synchronized(backupLock) {
            restoreSecurityPrefsFromAtomicBackupIfMissing()
            migrateLegacySecurityKeysFromRuntimePrefs()
        }
    }

    private fun migrateCeToDeBeforeOpeningPrefs() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N || !isUserUnlocked) return
        val marker = File(storageContext.filesDir, ".ce_de_migrated_v14")
        if (marker.exists()) return
        val ceSharedPrefsDir = runCatching { File(appContext.dataDir, "shared_prefs") }.getOrNull()
        val deSharedPrefsDir = runCatching { File(storageContext.dataDir, "shared_prefs") }.getOrNull()
        val ceHasSecurity = ceSharedPrefsDir?.let { File(it, "$SECURITY_PREFS_NAME.xml").exists() } == true
        val deHasSecurity = deSharedPrefsDir?.let { File(it, "$SECURITY_PREFS_NAME.xml").exists() } == true
        if (ceHasSecurity && !deHasSecurity) {
            runCatching { storageContext.moveSharedPreferencesFrom(appContext, SECURITY_PREFS_NAME) }
        }
        val ceHasRuntime = ceSharedPrefsDir?.let { File(it, "$PREFS_NAME.xml").exists() } == true
        val deHasRuntime = deSharedPrefsDir?.let { File(it, "$PREFS_NAME.xml").exists() } == true
        if (ceHasRuntime && !deHasRuntime) {
            runCatching { storageContext.moveSharedPreferencesFrom(appContext, PREFS_NAME) }
        }
        runCatching {
            marker.parentFile?.mkdirs()
            marker.writeText("1")
        }
    }

    val isTvDevice: Boolean = forceTvDeviceForTest ?: detectTvDevice(storageContext)

    var deviceRole: DeviceRole
        get() {
            // Phones/tablets must NEVER be locked or treated as a protected TV
            return if (isTvDevice) DeviceRole.TV_GUARD else DeviceRole.PARENT_REMOTE
        }
        set(value) {
            val effective = if (isTvDevice) value else DeviceRole.PARENT_REMOTE
            runtimePrefs.edit().putString(KEY_DEVICE_ROLE, effective.name).commit()
        }

    var activeMode: WatchMode
        get() = runCatching {
            WatchMode.valueOf(runtimePrefs.getString(KEY_ACTIVE_MODE, WatchMode.KIDS.name) ?: WatchMode.KIDS.name)
        }.getOrDefault(WatchMode.KIDS)
        set(value) {
            runtimePrefs.edit().putString(KEY_ACTIVE_MODE, value.name).commit()
        }

    var watchLimitMinutes: Int
        get() = securityPrefs.getInt(KEY_WATCH_LIMIT_MINUTES, DEFAULT_WATCH_MINUTES).coerceIn(1, 240)
        set(value) {
            securityPrefs.edit().putInt(KEY_WATCH_LIMIT_MINUTES, value.coerceIn(1, 240)).commit()
            writeAtomicBackupSnapshot()
        }

    var breakDurationMinutes: Int
        get() = securityPrefs.getInt(KEY_BREAK_DURATION_MINUTES, DEFAULT_BREAK_MINUTES).coerceIn(1, 240)
        set(value) {
            securityPrefs.edit().putInt(KEY_BREAK_DURATION_MINUTES, value.coerceIn(1, 240)).commit()
            writeAtomicBackupSnapshot()
        }

    val watchLimitSeconds: Int
        get() = watchLimitMinutes * 60

    val breakDurationSeconds: Int
        get() = breakDurationMinutes * 60

    var kidsRemainingSeconds: Int
        get() = runtimePrefs.getInt(KEY_KIDS_REMAINING_SECONDS, watchLimitSeconds)
        set(value) {
            runtimePrefs.edit().putInt(KEY_KIDS_REMAINING_SECONDS, value.coerceAtLeast(0)).commit()
        }

    var isKidsLockedOut: Boolean
        get() = runtimePrefs.getBoolean(KEY_IS_KIDS_LOCKED_OUT, false)
        set(value) {
            runtimePrefs.edit().putBoolean(KEY_IS_KIDS_LOCKED_OUT, value).commit()
        }

    var breakUnlockAtMillis: Long
        get() = runtimePrefs.getLong(KEY_BREAK_UNLOCK_AT_MILLIS, 0L)
        set(value) {
            runtimePrefs.edit().putLong(KEY_BREAK_UNLOCK_AT_MILLIS, value.coerceAtLeast(0L)).commit()
        }

    var lockReason: LockReason
        get() = runCatching {
            LockReason.valueOf(runtimePrefs.getString(KEY_LOCK_REASON, LockReason.NONE.name) ?: LockReason.NONE.name)
        }.getOrDefault(LockReason.NONE)
        set(value) {
            runtimePrefs.edit().putString(KEY_LOCK_REASON, value.name).commit()
        }

    var isTimerPaused: Boolean
        get() = runtimePrefs.getBoolean(KEY_IS_TIMER_PAUSED, false)
        set(value) {
            runtimePrefs.edit().putBoolean(KEY_IS_TIMER_PAUSED, value).commit()
        }

    var shuffledKeypadEnabled: Boolean
        get() = securityPrefs.getBoolean(KEY_SHUFFLED_KEYPAD, true)
        set(value) {
            securityPrefs.edit().putBoolean(KEY_SHUFFLED_KEYPAD, value).commit()
        }

    var lockToKidsOnBoot: Boolean
        get() = securityPrefs.getBoolean(KEY_LOCK_TO_KIDS_ON_BOOT, true)
        set(value) {
            securityPrefs.edit().putBoolean(KEY_LOCK_TO_KIDS_ON_BOOT, value).commit()
        }

    var autoSleepOnLockout: Boolean
        get() = securityPrefs.getBoolean(KEY_AUTO_SLEEP_ON_LOCKOUT, false)
        set(value) {
            securityPrefs.edit().putBoolean(KEY_AUTO_SLEEP_ON_LOCKOUT, value).commit()
        }

    var requirePinForPairedPhone: Boolean
        get() = securityPrefs.getBoolean(KEY_REQUIRE_PIN_FOR_PAIRED_PHONE, false)
        set(value) {
            securityPrefs.edit().putBoolean(KEY_REQUIRE_PIN_FOR_PAIRED_PHONE, value).commit()
        }

    var pinHashBase64: String?
        get() = securityPrefs.getString(KEY_PIN_HASH, null)
        set(value) {
            securityPrefs.edit().putString(KEY_PIN_HASH, value).commit()
            writeAtomicBackupSnapshot()
        }

    var pinSaltBase64: String?
        get() = securityPrefs.getString(KEY_PIN_SALT, null)
        set(value) {
            securityPrefs.edit().putString(KEY_PIN_SALT, value).commit()
            writeAtomicBackupSnapshot()
        }

    val isPinConfigured: Boolean
        get() = !pinHashBase64.isNullOrBlank() && !pinSaltBase64.isNullOrBlank()

    var pinChangeCount: Int
        get() = securityPrefs.getInt(KEY_PIN_CHANGE_COUNT, 0).coerceAtLeast(0)
        set(value) {
            securityPrefs.edit().putInt(KEY_PIN_CHANGE_COUNT, value.coerceAtLeast(0)).commit()
            writeAtomicBackupSnapshot()
        }

    var lastPinChangedAtMillis: Long
        get() = securityPrefs.getLong(KEY_LAST_PIN_CHANGED_AT_MILLIS, 0L)
        set(value) {
            securityPrefs.edit().putLong(KEY_LAST_PIN_CHANGED_AT_MILLIS, value.coerceAtLeast(0L)).commit()
            writeAtomicBackupSnapshot()
        }

    var lastPinChangedSource: String
        get() = securityPrefs.getString(KEY_LAST_PIN_CHANGED_SOURCE, "").orEmpty()
        set(value) {
            securityPrefs.edit().putString(KEY_LAST_PIN_CHANGED_SOURCE, value).commit()
            writeAtomicBackupSnapshot()
        }

    fun savePinCredentialsAtomic(
        hashBase64: String,
        saltBase64: String,
        changeCount: Int,
        changedAtMillis: Long,
        source: String
    ) {
        synchronized(backupLock) {
            securityPrefs.edit()
                .putString(KEY_PIN_HASH, hashBase64)
                .putString(KEY_PIN_SALT, saltBase64)
                .putInt(KEY_PIN_CHANGE_COUNT, changeCount.coerceAtLeast(0))
                .putLong(KEY_LAST_PIN_CHANGED_AT_MILLIS, changedAtMillis.coerceAtLeast(0L))
                .putString(KEY_LAST_PIN_CHANGED_SOURCE, source)
                .commit()
            // Never retain old legacy PIN hashes in high-frequency runtimePrefs
            runtimePrefs.edit()
                .remove(KEY_PIN_HASH)
                .remove(KEY_PIN_SALT)
                .commit()
            writeAtomicBackupSnapshot()
        }
    }

    var uninstallProtectionEnabled: Boolean
        get() = securityPrefs.getBoolean(KEY_UNINSTALL_PROTECTION_ENABLED, isTvDevice)
        set(value) {
            securityPrefs.edit().putBoolean(KEY_UNINSTALL_PROTECTION_ENABLED, value).commit()
            writeAtomicBackupSnapshot()
        }

    var uninstallAuthorizedUntilMillis: Long
        get() = runtimePrefs.getLong(KEY_UNINSTALL_AUTHORIZED_UNTIL_MILLIS, 0L)
        set(value) {
            runtimePrefs.edit().putLong(KEY_UNINSTALL_AUTHORIZED_UNTIL_MILLIS, value.coerceAtLeast(0L)).commit()
        }

    fun isUninstallAuthorizedNow(): Boolean = System.currentTimeMillis() < uninstallAuthorizedUntilMillis

    var lastUnauthorizedDisableAttemptMillis: Long
        get() = runtimePrefs.getLong(KEY_LAST_UNAUTHORIZED_DISABLE_ATTEMPT_MILLIS, 0L)
        set(value) {
            runtimePrefs.edit().putLong(KEY_LAST_UNAUTHORIZED_DISABLE_ATTEMPT_MILLIS, value.coerceAtLeast(0L)).commit()
        }

    var activeSessionId: Long
        get() = runtimePrefs.getLong(KEY_ACTIVE_SESSION_ID, -1L)
        set(value) {
            runtimePrefs.edit().putLong(KEY_ACTIVE_SESSION_ID, value).commit()
        }

    var failedPinAttempts: Int
        get() = runtimePrefs.getInt(KEY_FAILED_ATTEMPTS, 0)
        set(value) {
            runtimePrefs.edit().putInt(KEY_FAILED_ATTEMPTS, value).commit()
        }

    var pinCooldownUntilMillis: Long
        get() = runtimePrefs.getLong(KEY_PIN_COOLDOWN_UNTIL, 0L)
        set(value) {
            runtimePrefs.edit().putLong(KEY_PIN_COOLDOWN_UNTIL, value).commit()
        }

    var tvServerEnabled: Boolean
        get() = securityPrefs.getBoolean(KEY_TV_SERVER_ENABLED, deviceRole == DeviceRole.TV_GUARD)
        set(value) {
            securityPrefs.edit().putBoolean(KEY_TV_SERVER_ENABLED, value).commit()
        }

    var lastRemoteTvHost: String
        get() = securityPrefs.getString(KEY_LAST_REMOTE_HOST, "").orEmpty()
        set(value) {
            securityPrefs.edit().putString(KEY_LAST_REMOTE_HOST, value.trim()).commit()
            writeAtomicBackupSnapshot()
        }

    var lastRemoteTvPort: Int
        get() = securityPrefs.getInt(KEY_LAST_REMOTE_PORT, 8745)
        set(value) {
            securityPrefs.edit().putInt(KEY_LAST_REMOTE_PORT, value).commit()
            writeAtomicBackupSnapshot()
        }

    var lastRemotePairToken: String
        get() = securityPrefs.getString(KEY_LAST_REMOTE_PAIR_TOKEN, "").orEmpty()
        set(value) {
            securityPrefs.edit().putString(KEY_LAST_REMOTE_PAIR_TOKEN, value.trim()).commit()
            writeAtomicBackupSnapshot()
        }

    fun saveLastRemoteConnection(host: String, port: Int, pairToken: String) {
        val editor = securityPrefs.edit()
            .putString(KEY_LAST_REMOTE_HOST, host.trim())
            .putInt(KEY_LAST_REMOTE_PORT, port)
        if (pairToken.isNotBlank()) {
            editor.putString(KEY_LAST_REMOTE_PAIR_TOKEN, pairToken.trim())
        }
        editor.commit()
        writeAtomicBackupSnapshot()
    }

    var pairingCode: String
        get() {
            val existing = securityPrefs.getString(KEY_PAIRING_CODE, null)
            if (!existing.isNullOrBlank() && existing.length == 6) return existing
            val generated = generatePairingCode()
            securityPrefs.edit().putString(KEY_PAIRING_CODE, generated).commit()
            writeAtomicBackupSnapshot()
            return generated
        }
        set(value) {
            securityPrefs.edit().putString(KEY_PAIRING_CODE, value).commit()
            writeAtomicBackupSnapshot()
        }

    var tvPairToken: String
        get() {
            val existing = securityPrefs.getString(KEY_TV_PAIR_TOKEN, null)
            if (!existing.isNullOrBlank()) return existing
            val fresh = generatePairToken()
            securityPrefs.edit().putString(KEY_TV_PAIR_TOKEN, fresh).commit()
            writeAtomicBackupSnapshot()
            return fresh
        }
        set(value) {
            securityPrefs.edit().putString(KEY_TV_PAIR_TOKEN, value).commit()
            writeAtomicBackupSnapshot()
        }

    fun regeneratePairingCode(): String {
        val freshCode = generatePairingCode()
        val freshToken = generatePairToken()
        securityPrefs.edit()
            .putString(KEY_PAIRING_CODE, freshCode)
            .putString(KEY_TV_PAIR_TOKEN, freshToken)
            .commit()
        writeAtomicBackupSnapshot()
        return freshCode
    }

    var isTvStandbyBlackout: Boolean
        get() = runtimePrefs.getBoolean(KEY_TV_STANDBY_BLACKOUT, false)
        set(value) {
            runtimePrefs.edit().putBoolean(KEY_TV_STANDBY_BLACKOUT, value).commit()
        }

    var parentOwnerName: String
        get() = securityPrefs.getString(KEY_PARENT_OWNER_NAME, DEFAULT_PARENT_OWNER_NAME)
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: DEFAULT_PARENT_OWNER_NAME
        set(value) {
            val clean = value.trim().ifEmpty { DEFAULT_PARENT_OWNER_NAME }
            securityPrefs.edit().putString(KEY_PARENT_OWNER_NAME, clean).commit()
            writeAtomicBackupSnapshot()
        }

    var isAudioMutedByLockout: Boolean
        get() = runtimePrefs.getBoolean(KEY_AUDIO_MUTED_BY_LOCKOUT, false)
        set(value) {
            runtimePrefs.edit().putBoolean(KEY_AUDIO_MUTED_BY_LOCKOUT, value).commit()
        }

    var lastTrustedClockMillis: Long
        get() = runtimePrefs.getLong(KEY_LAST_TRUSTED_CLOCK_MILLIS, 0L)
        set(value) {
            runtimePrefs.edit().putLong(KEY_LAST_TRUSTED_CLOCK_MILLIS, value.coerceAtLeast(0L)).commit()
        }

    private fun migrateLegacySecurityKeysFromRuntimePrefs() {
        val editor = securityPrefs.edit()
        var changed = false

        fun copyStringIfMissing(key: String) {
            if (!securityPrefs.contains(key) && runtimePrefs.contains(key)) {
                val value = runtimePrefs.getString(key, null)
                if (value != null) {
                    editor.putString(key, value)
                    changed = true
                }
            }
        }

        fun copyIntIfMissing(key: String, defaultVal: Int) {
            if (!securityPrefs.contains(key) && runtimePrefs.contains(key)) {
                editor.putInt(key, runtimePrefs.getInt(key, defaultVal))
                changed = true
            }
        }

        fun copyLongIfMissing(key: String, defaultVal: Long) {
            if (!securityPrefs.contains(key) && runtimePrefs.contains(key)) {
                editor.putLong(key, runtimePrefs.getLong(key, defaultVal))
                changed = true
            }
        }

        fun copyBooleanIfMissing(key: String, defaultVal: Boolean) {
            if (!securityPrefs.contains(key) && runtimePrefs.contains(key)) {
                editor.putBoolean(key, runtimePrefs.getBoolean(key, defaultVal))
                changed = true
            }
        }

        copyStringIfMissing(KEY_PIN_HASH)
        copyStringIfMissing(KEY_PIN_SALT)
        copyIntIfMissing(KEY_PIN_CHANGE_COUNT, 0)
        copyLongIfMissing(KEY_LAST_PIN_CHANGED_AT_MILLIS, 0L)
        copyStringIfMissing(KEY_LAST_PIN_CHANGED_SOURCE)
        copyStringIfMissing(KEY_PAIRING_CODE)
        copyStringIfMissing(KEY_TV_PAIR_TOKEN)
        copyStringIfMissing(KEY_LAST_REMOTE_HOST)
        copyIntIfMissing(KEY_LAST_REMOTE_PORT, 8745)
        copyStringIfMissing(KEY_LAST_REMOTE_PAIR_TOKEN)
        copyStringIfMissing(KEY_PARENT_OWNER_NAME)
        copyIntIfMissing(KEY_WATCH_LIMIT_MINUTES, DEFAULT_WATCH_MINUTES)
        copyIntIfMissing(KEY_BREAK_DURATION_MINUTES, DEFAULT_BREAK_MINUTES)
        copyBooleanIfMissing(KEY_SHUFFLED_KEYPAD, true)
        copyBooleanIfMissing(KEY_LOCK_TO_KIDS_ON_BOOT, true)
        copyBooleanIfMissing(KEY_AUTO_SLEEP_ON_LOCKOUT, false)
        copyBooleanIfMissing(KEY_REQUIRE_PIN_FOR_PAIRED_PHONE, false)
        copyBooleanIfMissing(KEY_TV_SERVER_ENABLED, isTvDevice)

        if (!securityPrefs.getBoolean(KEY_SECURITY_SPLIT_MIGRATED, false)) {
            editor.putBoolean(KEY_SECURITY_SPLIT_MIGRATED, true)
            changed = true
        }
        if (changed) {
            editor.commit()
            writeAtomicBackupSnapshot()
        }
        // Scrub legacy PIN entries from runtimePrefs once securityPrefs holds a configured PIN
        if (isPinConfigured && (runtimePrefs.contains(KEY_PIN_HASH) || runtimePrefs.contains(KEY_PIN_SALT))) {
            runtimePrefs.edit()
                .remove(KEY_PIN_HASH)
                .remove(KEY_PIN_SALT)
                .commit()
        }
    }

    private fun backupFiles(): List<File> {
        val list = mutableListOf<File>()
        runCatching { File(storageContext.filesDir, BACKUP_FILE_NAME) }.getOrNull()?.let { list.add(it) }
        if (isUserUnlocked) {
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

    private fun writeAtomicBackupSnapshot() {
        synchronized(backupLock) {
            var pinHash = securityPrefs.getString(KEY_PIN_HASH, "") ?: ""
            var pinSalt = securityPrefs.getString(KEY_PIN_SALT, "") ?: ""
            var pinChangeCountVal = securityPrefs.getInt(KEY_PIN_CHANGE_COUNT, 0)
            var lastPinChangedAtVal = securityPrefs.getLong(KEY_LAST_PIN_CHANGED_AT_MILLIS, 0L)
            var lastPinChangedSourceVal = securityPrefs.getString(KEY_LAST_PIN_CHANGED_SOURCE, "") ?: ""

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
                put("pairingCode", securityPrefs.getString(KEY_PAIRING_CODE, "") ?: "")
                put("tvPairToken", securityPrefs.getString(KEY_TV_PAIR_TOKEN, "") ?: "")
                put("lastRemoteHost", securityPrefs.getString(KEY_LAST_REMOTE_HOST, "") ?: "")
                put("lastRemotePort", securityPrefs.getInt(KEY_LAST_REMOTE_PORT, 8745))
                put("lastRemotePairToken", securityPrefs.getString(KEY_LAST_REMOTE_PAIR_TOKEN, "") ?: "")
                put("parentOwnerName", securityPrefs.getString(KEY_PARENT_OWNER_NAME, DEFAULT_PARENT_OWNER_NAME) ?: DEFAULT_PARENT_OWNER_NAME)
                put("watchLimitMinutes", securityPrefs.getInt(KEY_WATCH_LIMIT_MINUTES, DEFAULT_WATCH_MINUTES))
                put("breakDurationMinutes", securityPrefs.getInt(KEY_BREAK_DURATION_MINUTES, DEFAULT_BREAK_MINUTES))
                put("uninstallProtectionEnabled", securityPrefs.getBoolean(KEY_UNINSTALL_PROTECTION_ENABLED, isTvDevice))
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

    private fun restoreSecurityPrefsFromAtomicBackupIfMissing() {
        val needsPinRestore = !securityPrefs.contains(KEY_PIN_HASH) ||
            securityPrefs.getString(KEY_PIN_HASH, null).isNullOrBlank() ||
            securityPrefs.getString(KEY_PIN_SALT, null).isNullOrBlank()
        val needsTokenRestore = securityPrefs.getString(KEY_TV_PAIR_TOKEN, null).isNullOrBlank() ||
            securityPrefs.getString(KEY_LAST_REMOTE_PAIR_TOKEN, null).isNullOrBlank()
        val needsUninstallRestore = !securityPrefs.contains(KEY_UNINSTALL_PROTECTION_ENABLED)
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
            editor.putString(KEY_PIN_HASH, pinSnapshot.optString("pinHash", ""))
            editor.putString(KEY_PIN_SALT, pinSnapshot.optString("pinSalt", ""))
            editor.putInt(KEY_PIN_CHANGE_COUNT, pinSnapshot.optInt("pinChangeCount", 0).coerceAtLeast(0))
            editor.putLong(KEY_LAST_PIN_CHANGED_AT_MILLIS, pinSnapshot.optLong("lastPinChangedAtMillis", 0L).coerceAtLeast(0L))
            editor.putString(KEY_LAST_PIN_CHANGED_SOURCE, pinSnapshot.optString("lastPinChangedSource", ""))
            restored = true
        }

        val backupPairCode = latestSnapshot.optString("pairingCode", "")
        if (securityPrefs.getString(KEY_PAIRING_CODE, null).isNullOrBlank() && backupPairCode.length == 6) {
            editor.putString(KEY_PAIRING_CODE, backupPairCode)
            restored = true
        }

        val backupTvToken = latestSnapshot.optString("tvPairToken", "")
        if (securityPrefs.getString(KEY_TV_PAIR_TOKEN, null).isNullOrBlank() && backupTvToken.isNotBlank()) {
            editor.putString(KEY_TV_PAIR_TOKEN, backupTvToken)
            restored = true
        }

        val backupRemoteHost = latestSnapshot.optString("lastRemoteHost", "")
        if (securityPrefs.getString(KEY_LAST_REMOTE_HOST, null).isNullOrBlank() && backupRemoteHost.isNotBlank()) {
            editor.putString(KEY_LAST_REMOTE_HOST, backupRemoteHost)
            editor.putInt(KEY_LAST_REMOTE_PORT, latestSnapshot.optInt("lastRemotePort", 8745))
            restored = true
        }

        val backupRemoteToken = latestSnapshot.optString("lastRemotePairToken", "")
        if (securityPrefs.getString(KEY_LAST_REMOTE_PAIR_TOKEN, null).isNullOrBlank() && backupRemoteToken.isNotBlank()) {
            editor.putString(KEY_LAST_REMOTE_PAIR_TOKEN, backupRemoteToken)
            restored = true
        }

        val backupOwner = latestSnapshot.optString("parentOwnerName", "")
        if (!securityPrefs.contains(KEY_PARENT_OWNER_NAME) && backupOwner.isNotBlank()) {
            editor.putString(KEY_PARENT_OWNER_NAME, backupOwner)
            restored = true
        }

        if (!securityPrefs.contains(KEY_UNINSTALL_PROTECTION_ENABLED) && latestSnapshot.has("uninstallProtectionEnabled")) {
            editor.putBoolean(
                KEY_UNINSTALL_PROTECTION_ENABLED,
                latestSnapshot.optBoolean("uninstallProtectionEnabled", isTvDevice)
            )
            restored = true
        }

        if (restored) {
            editor.commit()
        }
    }

    companion object {
        private const val PREFS_NAME = "kidshield_guard_prefs"
        private const val SECURITY_PREFS_NAME = "kidshield_security_prefs"
        private const val BACKUP_FILE_NAME = "kidshield_pin_vault.json"
        private const val KEY_CE_MIGRATED = "ce_de_migrated_v13"
        private const val KEY_SECURITY_SPLIT_MIGRATED = "security_split_migrated_v13"

        const val DEFAULT_PARENT_OWNER_NAME = "Hội Nguyễn"
        const val DEFAULT_WATCH_MINUTES = 60
        const val DEFAULT_BREAK_MINUTES = 60
        const val DEFAULT_SESSION_LIMIT_SECONDS = DEFAULT_WATCH_MINUTES * 60
        const val CURFEW_START_HOUR = 21
        const val CURFEW_END_HOUR = 6

        private const val KEY_DEVICE_ROLE = "device_role"
        private const val KEY_ACTIVE_MODE = "active_mode"
        private const val KEY_WATCH_LIMIT_MINUTES = "watch_limit_minutes"
        private const val KEY_BREAK_DURATION_MINUTES = "break_duration_minutes"
        private const val KEY_KIDS_REMAINING_SECONDS = "kids_remaining_seconds"
        private const val KEY_IS_KIDS_LOCKED_OUT = "is_kids_locked_out"
        private const val KEY_BREAK_UNLOCK_AT_MILLIS = "break_unlock_at_millis"
        private const val KEY_LOCK_REASON = "lock_reason"
        private const val KEY_IS_TIMER_PAUSED = "is_timer_paused"
        private const val KEY_SHUFFLED_KEYPAD = "shuffled_keypad"
        private const val KEY_LOCK_TO_KIDS_ON_BOOT = "lock_to_kids_on_boot"
        private const val KEY_AUTO_SLEEP_ON_LOCKOUT = "auto_sleep_on_lockout"
        private const val KEY_REQUIRE_PIN_FOR_PAIRED_PHONE = "require_pin_for_paired_phone"
        private const val KEY_PIN_HASH = "pin_hash"
        private const val KEY_PIN_SALT = "pin_salt"
        private const val KEY_PIN_CHANGE_COUNT = "pin_change_count"
        private const val KEY_LAST_PIN_CHANGED_AT_MILLIS = "last_pin_changed_at_millis"
        private const val KEY_LAST_PIN_CHANGED_SOURCE = "last_pin_changed_source"
        private const val KEY_ACTIVE_SESSION_ID = "active_session_id"
        private const val KEY_FAILED_ATTEMPTS = "failed_attempts"
        private const val KEY_PIN_COOLDOWN_UNTIL = "pin_cooldown_until"
        private const val KEY_TV_SERVER_ENABLED = "tv_server_enabled"
        private const val KEY_LAST_REMOTE_HOST = "last_remote_host"
        private const val KEY_LAST_REMOTE_PORT = "last_remote_port"
        private const val KEY_LAST_REMOTE_PAIR_TOKEN = "last_remote_pair_token"
        private const val KEY_PAIRING_CODE = "tv_pairing_code"
        private const val KEY_TV_PAIR_TOKEN = "tv_pair_token"
        private const val KEY_TV_STANDBY_BLACKOUT = "tv_standby_blackout"
        private const val KEY_AUDIO_MUTED_BY_LOCKOUT = "audio_muted_by_lockout"
        private const val KEY_PARENT_OWNER_NAME = "parent_owner_name"
        private const val KEY_UNINSTALL_PROTECTION_ENABLED = "uninstall_protection_enabled"
        private const val KEY_UNINSTALL_AUTHORIZED_UNTIL_MILLIS = "uninstall_authorized_until_millis"
        private const val KEY_LAST_UNAUTHORIZED_DISABLE_ATTEMPT_MILLIS = "last_unauthorized_disable_attempt_millis"
        private const val KEY_LAST_TRUSTED_CLOCK_MILLIS = "last_trusted_clock_millis"

        private fun generatePairingCode(): String {
            val num = SecureRandom().nextInt(900_000) + 100_000
            return num.toString()
        }

        private fun generatePairToken(): String {
            val bytes = ByteArray(16)
            SecureRandom().nextBytes(bytes)
            return bytes.joinToString("") { "%02x".format(it) }
        }

        private fun detectTvDevice(context: Context): Boolean {
            val uiMode = context.getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager
            val isTvUiMode = uiMode?.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION
            val pm = context.packageManager
            val hasLeanback = pm.hasSystemFeature(PackageManager.FEATURE_LEANBACK)
            @Suppress("DEPRECATION")
            val hasTelevision = pm.hasSystemFeature(PackageManager.FEATURE_TELEVISION)
            val hasTelephony = pm.hasSystemFeature(PackageManager.FEATURE_TELEPHONY)
            return isTvUiMode || ((hasLeanback || hasTelevision) && !hasTelephony)
        }
    }
}
