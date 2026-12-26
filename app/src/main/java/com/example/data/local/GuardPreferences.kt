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
import com.example.domain.LockPolicyEngine
import java.io.File
import java.security.SecureRandom

class GuardPreferences @JvmOverloads constructor(
    context: Context,
    forceTvDeviceForTest: Boolean? = null
) {

    private val appContext: Context = context.applicationContext ?: context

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

    // Rarely-changed security & pairing preferences (never rewritten during ticks)
    private val securityPrefs: SharedPreferences =
        storageContext.getSharedPreferences(SECURITY_PREFS_NAME, Context.MODE_PRIVATE)

    val isTvDevice: Boolean = forceTvDeviceForTest ?: detectTvDevice(storageContext)

    private val vaultBackup = SecurityVaultBackup(
        appContext = appContext,
        storageContext = storageContext,
        securityPrefs = securityPrefs,
        isUserUnlockedProvider = { isUserUnlocked },
        defaultTvUninstallProtection = isTvDevice
    )

    init {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && isUserUnlocked) {
            if (!securityPrefs.getBoolean(KEY_CE_MIGRATED, false)) {
                securityPrefs.edit().putBoolean(KEY_CE_MIGRATED, true).commit()
            }
        }
        vaultBackup.restoreIfMissing()
        migrateLegacySecurityKeysFromRuntimePrefs()
    }

    private fun migrateCeToDeBeforeOpeningPrefs() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N || !isUserUnlocked) return
        val marker = File(storageContext.filesDir, ".ce_de_migrated_v14")
        if (marker.exists()) return
        val ceSharedPrefsDir = runCatching { File(appContext.dataDir, "shared_prefs") }.getOrNull()
        val deSharedPrefsDir = runCatching { File(storageContext.dataDir, "shared_prefs") }.getOrNull()
        if (ceSharedPrefsDir?.let { File(it, "$SECURITY_PREFS_NAME.xml").exists() } == true &&
            deSharedPrefsDir?.let { File(it, "$SECURITY_PREFS_NAME.xml").exists() } != true
        ) {
            runCatching { storageContext.moveSharedPreferencesFrom(appContext, SECURITY_PREFS_NAME) }
        }
        if (ceSharedPrefsDir?.let { File(it, "$PREFS_NAME.xml").exists() } == true &&
            deSharedPrefsDir?.let { File(it, "$PREFS_NAME.xml").exists() } != true
        ) {
            runCatching { storageContext.moveSharedPreferencesFrom(appContext, PREFS_NAME) }
        }
        runCatching {
            marker.parentFile?.mkdirs()
            marker.writeText("1")
        }
    }

    var deviceRole: DeviceRole
        get() = if (isTvDevice) DeviceRole.TV_GUARD else DeviceRole.PARENT_REMOTE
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
            vaultBackup.writeAtomicSnapshot()
        }

    var breakDurationMinutes: Int
        get() = securityPrefs.getInt(KEY_BREAK_DURATION_MINUTES, DEFAULT_BREAK_MINUTES).coerceIn(1, 240)
        set(value) {
            securityPrefs.edit().putInt(KEY_BREAK_DURATION_MINUTES, value.coerceIn(1, 240)).commit()
            vaultBackup.writeAtomicSnapshot()
        }

    val watchLimitSeconds: Int get() = watchLimitMinutes * 60
    val breakDurationSeconds: Int get() = breakDurationMinutes * 60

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
            vaultBackup.writeAtomicSnapshot()
        }

    var pinSaltBase64: String?
        get() = securityPrefs.getString(KEY_PIN_SALT, null)
        set(value) {
            securityPrefs.edit().putString(KEY_PIN_SALT, value).commit()
            vaultBackup.writeAtomicSnapshot()
        }

    val isPinConfigured: Boolean
        get() = !pinHashBase64.isNullOrBlank() && !pinSaltBase64.isNullOrBlank()

    var pinChangeCount: Int
        get() = securityPrefs.getInt(KEY_PIN_CHANGE_COUNT, 0).coerceAtLeast(0)
        set(value) {
            securityPrefs.edit().putInt(KEY_PIN_CHANGE_COUNT, value.coerceAtLeast(0)).commit()
            vaultBackup.writeAtomicSnapshot()
        }

    var lastPinChangedAtMillis: Long
        get() = securityPrefs.getLong(KEY_LAST_PIN_CHANGED_AT_MILLIS, 0L)
        set(value) {
            securityPrefs.edit().putLong(KEY_LAST_PIN_CHANGED_AT_MILLIS, value.coerceAtLeast(0L)).commit()
            vaultBackup.writeAtomicSnapshot()
        }

    var lastPinChangedSource: String
        get() = securityPrefs.getString(KEY_LAST_PIN_CHANGED_SOURCE, "").orEmpty()
        set(value) {
            securityPrefs.edit().putString(KEY_LAST_PIN_CHANGED_SOURCE, value).commit()
            vaultBackup.writeAtomicSnapshot()
        }

    fun savePinCredentialsAtomic(
        hashBase64: String,
        saltBase64: String,
        changeCount: Int,
        changedAtMillis: Long,
        source: String
    ) {
        securityPrefs.edit()
            .putString(KEY_PIN_HASH, hashBase64)
            .putString(KEY_PIN_SALT, saltBase64)
            .putInt(KEY_PIN_CHANGE_COUNT, changeCount.coerceAtLeast(0))
            .putLong(KEY_LAST_PIN_CHANGED_AT_MILLIS, changedAtMillis.coerceAtLeast(0L))
            .putString(KEY_LAST_PIN_CHANGED_SOURCE, source)
            .commit()
        runtimePrefs.edit()
            .remove(KEY_PIN_HASH)
            .remove(KEY_PIN_SALT)
            .commit()
        vaultBackup.writeAtomicSnapshot()
    }

    var uninstallProtectionEnabled: Boolean
        get() = securityPrefs.getBoolean(KEY_UNINSTALL_PROTECTION_ENABLED, isTvDevice)
        set(value) {
            securityPrefs.edit().putBoolean(KEY_UNINSTALL_PROTECTION_ENABLED, value).commit()
            vaultBackup.writeAtomicSnapshot()
        }

    var uninstallAuthorizedUntilMillis: Long
        get() = runtimePrefs.getLong(KEY_UNINSTALL_AUTHORIZED_UNTIL_MILLIS, 0L)
        set(value) {
            runtimePrefs.edit().putLong(KEY_UNINSTALL_AUTHORIZED_UNTIL_MILLIS, value.coerceAtLeast(0L)).commit()
        }

    fun isUninstallAuthorizedNow(nowMillis: Long = System.currentTimeMillis()): Boolean =
        nowMillis < uninstallAuthorizedUntilMillis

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
            vaultBackup.writeAtomicSnapshot()
        }

    var lastRemoteTvPort: Int
        get() = securityPrefs.getInt(KEY_LAST_REMOTE_PORT, 8745)
        set(value) {
            securityPrefs.edit().putInt(KEY_LAST_REMOTE_PORT, value).commit()
            vaultBackup.writeAtomicSnapshot()
        }

    var lastRemotePairToken: String
        get() = securityPrefs.getString(KEY_LAST_REMOTE_PAIR_TOKEN, "").orEmpty()
        set(value) {
            securityPrefs.edit().putString(KEY_LAST_REMOTE_PAIR_TOKEN, value.trim()).commit()
            vaultBackup.writeAtomicSnapshot()
        }

    fun saveLastRemoteConnection(host: String, port: Int, pairToken: String) {
        val editor = securityPrefs.edit()
            .putString(KEY_LAST_REMOTE_HOST, host.trim())
            .putInt(KEY_LAST_REMOTE_PORT, port)
        if (pairToken.isNotBlank()) {
            editor.putString(KEY_LAST_REMOTE_PAIR_TOKEN, pairToken.trim())
        }
        editor.commit()
        vaultBackup.writeAtomicSnapshot()
    }

    var pairingCode: String
        get() {
            val existing = securityPrefs.getString(KEY_PAIRING_CODE, null)
            if (!existing.isNullOrBlank() && existing.length == 6) return existing
            val generated = generatePairingCode()
            securityPrefs.edit().putString(KEY_PAIRING_CODE, generated).commit()
            vaultBackup.writeAtomicSnapshot()
            return generated
        }
        set(value) {
            securityPrefs.edit().putString(KEY_PAIRING_CODE, value).commit()
            vaultBackup.writeAtomicSnapshot()
        }

    var tvPairToken: String
        get() {
            val existing = securityPrefs.getString(KEY_TV_PAIR_TOKEN, null)
            if (!existing.isNullOrBlank()) return existing
            val fresh = generatePairToken()
            securityPrefs.edit().putString(KEY_TV_PAIR_TOKEN, fresh).commit()
            vaultBackup.writeAtomicSnapshot()
            return fresh
        }
        set(value) {
            securityPrefs.edit().putString(KEY_TV_PAIR_TOKEN, value).commit()
            vaultBackup.writeAtomicSnapshot()
        }

    fun regeneratePairingCode(): String {
        val freshCode = generatePairingCode()
        val freshToken = generatePairToken()
        securityPrefs.edit()
            .putString(KEY_PAIRING_CODE, freshCode)
            .putString(KEY_TV_PAIR_TOKEN, freshToken)
            .commit()
        vaultBackup.writeAtomicSnapshot()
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
            vaultBackup.writeAtomicSnapshot()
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

        fun copyStr(key: String) {
            if (!securityPrefs.contains(key) && runtimePrefs.contains(key)) {
                runtimePrefs.getString(key, null)?.let { editor.putString(key, it); changed = true }
            }
        }
        fun copyInt(key: String, def: Int) {
            if (!securityPrefs.contains(key) && runtimePrefs.contains(key)) {
                editor.putInt(key, runtimePrefs.getInt(key, def)); changed = true
            }
        }
        fun copyLong(key: String, def: Long) {
            if (!securityPrefs.contains(key) && runtimePrefs.contains(key)) {
                editor.putLong(key, runtimePrefs.getLong(key, def)); changed = true
            }
        }
        fun copyBool(key: String, def: Boolean) {
            if (!securityPrefs.contains(key) && runtimePrefs.contains(key)) {
                editor.putBoolean(key, runtimePrefs.getBoolean(key, def)); changed = true
            }
        }

        copyStr(KEY_PIN_HASH)
        copyStr(KEY_PIN_SALT)
        copyInt(KEY_PIN_CHANGE_COUNT, 0)
        copyLong(KEY_LAST_PIN_CHANGED_AT_MILLIS, 0L)
        copyStr(KEY_LAST_PIN_CHANGED_SOURCE)
        copyStr(KEY_PAIRING_CODE)
        copyStr(KEY_TV_PAIR_TOKEN)
        copyStr(KEY_LAST_REMOTE_HOST)
        copyInt(KEY_LAST_REMOTE_PORT, 8745)
        copyStr(KEY_LAST_REMOTE_PAIR_TOKEN)
        copyStr(KEY_PARENT_OWNER_NAME)
        copyInt(KEY_WATCH_LIMIT_MINUTES, DEFAULT_WATCH_MINUTES)
        copyInt(KEY_BREAK_DURATION_MINUTES, DEFAULT_BREAK_MINUTES)
        copyBool(KEY_SHUFFLED_KEYPAD, true)
        copyBool(KEY_LOCK_TO_KIDS_ON_BOOT, true)
        copyBool(KEY_AUTO_SLEEP_ON_LOCKOUT, false)
        copyBool(KEY_REQUIRE_PIN_FOR_PAIRED_PHONE, false)
        copyBool(KEY_TV_SERVER_ENABLED, isTvDevice)

        if (!securityPrefs.getBoolean(KEY_SECURITY_SPLIT_MIGRATED, false)) {
            editor.putBoolean(KEY_SECURITY_SPLIT_MIGRATED, true)
            changed = true
        }
        if (changed) {
            editor.commit()
            vaultBackup.writeAtomicSnapshot()
        }
        if (isPinConfigured && (runtimePrefs.contains(KEY_PIN_HASH) || runtimePrefs.contains(KEY_PIN_SALT))) {
            runtimePrefs.edit()
                .remove(KEY_PIN_HASH)
                .remove(KEY_PIN_SALT)
                .commit()
        }
    }

    companion object {
        private const val PREFS_NAME = "kidshield_guard_prefs"
        const val SECURITY_PREFS_NAME = "kidshield_security_prefs"
        private const val KEY_CE_MIGRATED = "ce_de_migrated_v13"
        private const val KEY_SECURITY_SPLIT_MIGRATED = "security_split_migrated_v13"

        const val DEFAULT_PARENT_OWNER_NAME = "Hội Nguyễn"
        const val DEFAULT_WATCH_MINUTES = 60
        const val DEFAULT_BREAK_MINUTES = 60
        const val DEFAULT_SESSION_LIMIT_SECONDS = DEFAULT_WATCH_MINUTES * 60
        const val CURFEW_START_HOUR = LockPolicyEngine.CURFEW_START_HOUR
        const val CURFEW_END_HOUR = LockPolicyEngine.CURFEW_END_HOUR

        private const val KEY_DEVICE_ROLE = "device_role"
        private const val KEY_ACTIVE_MODE = "active_mode"
        internal const val KEY_WATCH_LIMIT_MINUTES = "watch_limit_minutes"
        internal const val KEY_BREAK_DURATION_MINUTES = "break_duration_minutes"
        private const val KEY_KIDS_REMAINING_SECONDS = "kids_remaining_seconds"
        private const val KEY_IS_KIDS_LOCKED_OUT = "is_kids_locked_out"
        private const val KEY_BREAK_UNLOCK_AT_MILLIS = "break_unlock_at_millis"
        private const val KEY_LOCK_REASON = "lock_reason"
        private const val KEY_IS_TIMER_PAUSED = "is_timer_paused"
        private const val KEY_SHUFFLED_KEYPAD = "shuffled_keypad"
        private const val KEY_LOCK_TO_KIDS_ON_BOOT = "lock_to_kids_on_boot"
        private const val KEY_AUTO_SLEEP_ON_LOCKOUT = "auto_sleep_on_lockout"
        private const val KEY_REQUIRE_PIN_FOR_PAIRED_PHONE = "require_pin_for_paired_phone"
        internal const val KEY_PIN_HASH = "pin_hash"
        internal const val KEY_PIN_SALT = "pin_salt"
        internal const val KEY_PIN_CHANGE_COUNT = "pin_change_count"
        internal const val KEY_LAST_PIN_CHANGED_AT_MILLIS = "last_pin_changed_at_millis"
        internal const val KEY_LAST_PIN_CHANGED_SOURCE = "last_pin_changed_source"
        private const val KEY_ACTIVE_SESSION_ID = "active_session_id"
        private const val KEY_FAILED_ATTEMPTS = "failed_attempts"
        private const val KEY_PIN_COOLDOWN_UNTIL = "pin_cooldown_until"
        private const val KEY_TV_SERVER_ENABLED = "tv_server_enabled"
        internal const val KEY_LAST_REMOTE_HOST = "last_remote_host"
        internal const val KEY_LAST_REMOTE_PORT = "last_remote_port"
        internal const val KEY_LAST_REMOTE_PAIR_TOKEN = "last_remote_pair_token"
        internal const val KEY_PAIRING_CODE = "tv_pairing_code"
        internal const val KEY_TV_PAIR_TOKEN = "tv_pair_token"
        private const val KEY_TV_STANDBY_BLACKOUT = "tv_standby_blackout"
        private const val KEY_AUDIO_MUTED_BY_LOCKOUT = "audio_muted_by_lockout"
        internal const val KEY_PARENT_OWNER_NAME = "parent_owner_name"
        internal const val KEY_UNINSTALL_PROTECTION_ENABLED = "uninstall_protection_enabled"
        private const val KEY_UNINSTALL_AUTHORIZED_UNTIL_MILLIS = "uninstall_authorized_until_millis"
        private const val KEY_LAST_UNAUTHORIZED_DISABLE_ATTEMPT_MILLIS = "last_unauthorized_disable_attempt_millis"
        private const val KEY_LAST_TRUSTED_CLOCK_MILLIS = "last_trusted_clock_millis"

        private fun generatePairingCode(): String = (SecureRandom().nextInt(900_000) + 100_000).toString()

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
