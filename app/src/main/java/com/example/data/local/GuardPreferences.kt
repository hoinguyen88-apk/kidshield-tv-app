package com.example.data.local

import android.app.UiModeManager
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Build
import com.example.data.model.DeviceRole
import com.example.data.model.LockReason
import com.example.data.model.WatchMode
import java.security.SecureRandom

class GuardPreferences @JvmOverloads constructor(
    context: Context,
    forceTvDeviceForTest: Boolean? = null
) {

    private val storageContext: Context = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
        val deviceCtx = context.createDeviceProtectedStorageContext()
        runCatching { deviceCtx.moveSharedPreferencesFrom(context, PREFS_NAME) }
        deviceCtx
    } else {
        context.applicationContext
    }

    private val prefs: SharedPreferences =
        storageContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    val isTvDevice: Boolean = forceTvDeviceForTest ?: detectTvDevice(storageContext)

    var deviceRole: DeviceRole
        get() {
            // Phones/tablets must NEVER be locked or treated as a protected TV
            return if (isTvDevice) DeviceRole.TV_GUARD else DeviceRole.PARENT_REMOTE
        }
        set(value) {
            val effective = if (isTvDevice) value else DeviceRole.PARENT_REMOTE
            prefs.edit().putString(KEY_DEVICE_ROLE, effective.name).commit()
        }

    var activeMode: WatchMode
        get() = runCatching {
            WatchMode.valueOf(prefs.getString(KEY_ACTIVE_MODE, WatchMode.KIDS.name) ?: WatchMode.KIDS.name)
        }.getOrDefault(WatchMode.KIDS)
        set(value) {
            prefs.edit().putString(KEY_ACTIVE_MODE, value.name).commit()
        }

    var watchLimitMinutes: Int
        get() = prefs.getInt(KEY_WATCH_LIMIT_MINUTES, DEFAULT_WATCH_MINUTES).coerceIn(1, 240)
        set(value) {
            prefs.edit().putInt(KEY_WATCH_LIMIT_MINUTES, value.coerceIn(1, 240)).commit()
        }

    var breakDurationMinutes: Int
        get() = prefs.getInt(KEY_BREAK_DURATION_MINUTES, DEFAULT_BREAK_MINUTES).coerceIn(1, 240)
        set(value) {
            prefs.edit().putInt(KEY_BREAK_DURATION_MINUTES, value.coerceIn(1, 240)).commit()
        }

    val watchLimitSeconds: Int
        get() = watchLimitMinutes * 60

    val breakDurationSeconds: Int
        get() = breakDurationMinutes * 60

    var kidsRemainingSeconds: Int
        get() = prefs.getInt(KEY_KIDS_REMAINING_SECONDS, watchLimitSeconds)
        set(value) {
            prefs.edit().putInt(KEY_KIDS_REMAINING_SECONDS, value.coerceAtLeast(0)).commit()
        }

    var isKidsLockedOut: Boolean
        get() = prefs.getBoolean(KEY_IS_KIDS_LOCKED_OUT, false)
        set(value) {
            prefs.edit().putBoolean(KEY_IS_KIDS_LOCKED_OUT, value).commit()
        }

    var breakUnlockAtMillis: Long
        get() = prefs.getLong(KEY_BREAK_UNLOCK_AT_MILLIS, 0L)
        set(value) {
            prefs.edit().putLong(KEY_BREAK_UNLOCK_AT_MILLIS, value.coerceAtLeast(0L)).commit()
        }

    var lockReason: LockReason
        get() = runCatching {
            LockReason.valueOf(prefs.getString(KEY_LOCK_REASON, LockReason.NONE.name) ?: LockReason.NONE.name)
        }.getOrDefault(LockReason.NONE)
        set(value) {
            prefs.edit().putString(KEY_LOCK_REASON, value.name).commit()
        }

    var isTimerPaused: Boolean
        get() = prefs.getBoolean(KEY_IS_TIMER_PAUSED, false)
        set(value) {
            prefs.edit().putBoolean(KEY_IS_TIMER_PAUSED, value).commit()
        }

    var shuffledKeypadEnabled: Boolean
        get() = prefs.getBoolean(KEY_SHUFFLED_KEYPAD, true)
        set(value) {
            prefs.edit().putBoolean(KEY_SHUFFLED_KEYPAD, value).commit()
        }

    var lockToKidsOnBoot: Boolean
        get() = prefs.getBoolean(KEY_LOCK_TO_KIDS_ON_BOOT, true)
        set(value) {
            prefs.edit().putBoolean(KEY_LOCK_TO_KIDS_ON_BOOT, value).commit()
        }

    var autoSleepOnLockout: Boolean
        get() = prefs.getBoolean(KEY_AUTO_SLEEP_ON_LOCKOUT, false)
        set(value) {
            prefs.edit().putBoolean(KEY_AUTO_SLEEP_ON_LOCKOUT, value).commit()
        }

    var requirePinForPairedPhone: Boolean
        get() = prefs.getBoolean(KEY_REQUIRE_PIN_FOR_PAIRED_PHONE, false)
        set(value) {
            prefs.edit().putBoolean(KEY_REQUIRE_PIN_FOR_PAIRED_PHONE, value).commit()
        }

    var pinHashBase64: String?
        get() = prefs.getString(KEY_PIN_HASH, null)
        set(value) {
            prefs.edit().putString(KEY_PIN_HASH, value).commit()
        }

    var pinSaltBase64: String?
        get() = prefs.getString(KEY_PIN_SALT, null)
        set(value) {
            prefs.edit().putString(KEY_PIN_SALT, value).commit()
        }

    val isPinConfigured: Boolean
        get() = !pinHashBase64.isNullOrBlank() && !pinSaltBase64.isNullOrBlank()

    var pinChangeCount: Int
        get() = prefs.getInt(KEY_PIN_CHANGE_COUNT, 0).coerceAtLeast(0)
        set(value) {
            prefs.edit().putInt(KEY_PIN_CHANGE_COUNT, value.coerceAtLeast(0)).commit()
        }

    var lastPinChangedAtMillis: Long
        get() = prefs.getLong(KEY_LAST_PIN_CHANGED_AT_MILLIS, 0L)
        set(value) {
            prefs.edit().putLong(KEY_LAST_PIN_CHANGED_AT_MILLIS, value.coerceAtLeast(0L)).commit()
        }

    var lastPinChangedSource: String
        get() = prefs.getString(KEY_LAST_PIN_CHANGED_SOURCE, "").orEmpty()
        set(value) {
            prefs.edit().putString(KEY_LAST_PIN_CHANGED_SOURCE, value).commit()
        }

    var activeSessionId: Long
        get() = prefs.getLong(KEY_ACTIVE_SESSION_ID, -1L)
        set(value) {
            prefs.edit().putLong(KEY_ACTIVE_SESSION_ID, value).commit()
        }

    var failedPinAttempts: Int
        get() = prefs.getInt(KEY_FAILED_ATTEMPTS, 0)
        set(value) {
            prefs.edit().putInt(KEY_FAILED_ATTEMPTS, value).commit()
        }

    var pinCooldownUntilMillis: Long
        get() = prefs.getLong(KEY_PIN_COOLDOWN_UNTIL, 0L)
        set(value) {
            prefs.edit().putLong(KEY_PIN_COOLDOWN_UNTIL, value).commit()
        }

    var tvServerEnabled: Boolean
        get() = prefs.getBoolean(KEY_TV_SERVER_ENABLED, deviceRole == DeviceRole.TV_GUARD)
        set(value) {
            prefs.edit().putBoolean(KEY_TV_SERVER_ENABLED, value).commit()
        }

    var lastRemoteTvHost: String
        get() = prefs.getString(KEY_LAST_REMOTE_HOST, "").orEmpty()
        set(value) {
            prefs.edit().putString(KEY_LAST_REMOTE_HOST, value.trim()).commit()
        }

    var lastRemoteTvPort: Int
        get() = prefs.getInt(KEY_LAST_REMOTE_PORT, 8745)
        set(value) {
            prefs.edit().putInt(KEY_LAST_REMOTE_PORT, value).commit()
        }

    var lastRemotePairToken: String
        get() = prefs.getString(KEY_LAST_REMOTE_PAIR_TOKEN, "").orEmpty()
        set(value) {
            prefs.edit().putString(KEY_LAST_REMOTE_PAIR_TOKEN, value.trim()).commit()
        }

    var pairingCode: String
        get() {
            val existing = prefs.getString(KEY_PAIRING_CODE, null)
            if (!existing.isNullOrBlank() && existing.length == 6) return existing
            val generated = generatePairingCode()
            prefs.edit().putString(KEY_PAIRING_CODE, generated).commit()
            return generated
        }
        set(value) {
            prefs.edit().putString(KEY_PAIRING_CODE, value).commit()
        }

    var tvPairToken: String
        get() {
            val existing = prefs.getString(KEY_TV_PAIR_TOKEN, null)
            if (!existing.isNullOrBlank()) return existing
            val fresh = generatePairToken()
            prefs.edit().putString(KEY_TV_PAIR_TOKEN, fresh).commit()
            return fresh
        }
        set(value) {
            prefs.edit().putString(KEY_TV_PAIR_TOKEN, value).commit()
        }

    fun regeneratePairingCode(): String {
        val freshCode = generatePairingCode()
        val freshToken = generatePairToken()
        prefs.edit()
            .putString(KEY_PAIRING_CODE, freshCode)
            .putString(KEY_TV_PAIR_TOKEN, freshToken)
            .commit()
        return freshCode
    }

    var isTvStandbyBlackout: Boolean
        get() = prefs.getBoolean(KEY_TV_STANDBY_BLACKOUT, false)
        set(value) {
            prefs.edit().putBoolean(KEY_TV_STANDBY_BLACKOUT, value).commit()
        }

    var parentOwnerName: String
        get() = prefs.getString(KEY_PARENT_OWNER_NAME, DEFAULT_PARENT_OWNER_NAME)
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: DEFAULT_PARENT_OWNER_NAME
        set(value) {
            val clean = value.trim().ifEmpty { DEFAULT_PARENT_OWNER_NAME }
            prefs.edit().putString(KEY_PARENT_OWNER_NAME, clean).commit()
        }

    var isAudioMutedByLockout: Boolean
        get() = prefs.getBoolean(KEY_AUDIO_MUTED_BY_LOCKOUT, false)
        set(value) {
            prefs.edit().putBoolean(KEY_AUDIO_MUTED_BY_LOCKOUT, value).commit()
        }

    companion object {
        private const val PREFS_NAME = "kidshield_guard_prefs"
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
