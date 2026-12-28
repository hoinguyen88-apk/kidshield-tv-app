package com.example.remote

import com.example.data.model.LockReason
import com.example.data.model.WatchMode

enum class RemoteCommandAction {
    SWITCH_FAMILY,
    SWITCH_KIDS,
    GRANT_1H,
    TOGGLE_PAUSE,
    POWER_OFF_TV,
    WAKE_TV,
    RESET_PIN,
    VERIFY_PIN_ONLY,
    SET_REQUIRE_PIN_FOR_PHONE,
    SEND_MESSAGE
}

data class DiscoveredTvDevice(
    val serviceName: String,
    val host: String,
    val port: Int,
    val deviceLabel: String = serviceName
)

data class RemoteTvStatus(
    val deviceName: String,
    val host: String,
    val port: Int,
    val activeMode: WatchMode,
    val isPinConfigured: Boolean,
    val kidsRemainingSeconds: Int,
    val effectiveRemainingSeconds: Int,
    val breakRemainingSeconds: Int = 0,
    val watchLimitMinutes: Int = 60,
    val breakDurationMinutes: Int = 60,
    val isKidsLockedOut: Boolean,
    val lockReason: LockReason,
    val isTimerPaused: Boolean,
    val isNetworkBlocked: Boolean,
    val currentClockFormatted: String,
    val secondsUntilCurfew: Int,
    val weeklyKidsMinutes: Int,
    val weeklyFamilyMinutes: Int,
    val weeklyBlockEvents: Int,
    val isDeviceAdminActive: Boolean = false,
    val isOverlayPermissionGranted: Boolean = false,
    val isTvStandbyBlackout: Boolean = false,
    val requirePinForPairedPhone: Boolean = false,
    val pairToken: String = "",
    val pinChangeCount: Int = 0,
    val lastPinChangedAtMillis: Long = 0L,
    val lastPinChangedSource: String = "",
    val tvAppVersion: String = ""
)

sealed class RemoteCommandResult {
    data class Success(val message: String, val updatedStatus: RemoteTvStatus?) : RemoteCommandResult()
    data class Failure(val message: String) : RemoteCommandResult()
}
