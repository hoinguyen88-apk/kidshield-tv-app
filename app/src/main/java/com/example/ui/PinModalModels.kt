package com.example.ui

import com.example.data.model.DeviceRole
import com.example.data.model.GuardState
import com.example.remote.DiscoveredTvDevice
import com.example.remote.RemoteCommandAction
import com.example.remote.RemoteTvStatus
import com.example.data.model.WeeklyReportUiState

enum class PinAction {
    SETUP_INITIAL,
    VERIFY_TO_FAMILY,
    VERIFY_GRANT_HOUR,
    VERIFY_OPEN_REPORTS,
    VERIFY_OPEN_SETTINGS,
    VERIFY_CHANGE_PIN,
    VERIFY_WAKE_LOCAL_TV,
    VERIFY_ENABLE_UNINSTALL_LOCK,
    VERIFY_DISABLE_UNINSTALL_LOCK,
    VERIFY_UNINSTALL_APP,
    VERIFY_UNINSTALL_ADMIN_GUARD,
    REMOTE_SWITCH_FAMILY,
    REMOTE_SWITCH_KIDS,
    REMOTE_GRANT_1H,
    REMOTE_TOGGLE_PAUSE,
    REMOTE_FETCH_REPORT,
    REMOTE_WAKE_TV,
    REMOTE_RESET_PIN,
    REMOTE_VERIFY_PIN,
    REMOTE_DISABLE_PIN_REQUIREMENT
}

enum class PinStep {
    ENTER_CURRENT,
    SETUP_NEW,
    CONFIRM_NEW
}

data class PinModalState(
    val isVisible: Boolean = false,
    val action: PinAction = PinAction.VERIFY_TO_FAMILY,
    val pendingPostSetupAction: PinAction? = null,
    val step: PinStep = PinStep.ENTER_CURRENT,
    val enteredInput: String = "",
    val pendingNewPin: String = "",
    val maskedDigestPreview: String = "AES/SHA256 • CHỜ NHẬP",
    val shuffledDigits: List<Int> = (0..9).toList(),
    val errorMessage: String? = null,
    val sessionNonce: String = "",
    val isRemoteVerification: Boolean = false,
    val isSubmitting: Boolean = false,
    val isKeypadShuffled: Boolean = true,
    val openedWhileLockedOut: Boolean = false
)

data class PhoneRemoteUiState(
    val discoveredTvs: List<DiscoveredTvDevice> = emptyList(),
    val isScanning: Boolean = false,
    val scanDiagnosticHint: String = "",
    val manualHost: String = "",
    val manualPort: String = "8745",
    val pairingCodeInput: String = "",
    val connectedHost: String? = null,
    val connectedPort: Int = 8745,
    val connectedPairToken: String = "",
    val remoteStatus: RemoteTvStatus? = null,
    val remoteWeeklyReport: WeeklyReportUiState? = null,
    val isConnecting: Boolean = false,
    val connectionError: String? = null
)

/**
 * Only auto-dismiss the TV PIN dialog if it was opened WHILE the TV was locked out
 * (or in remote standby blackout) AND the TV was just unlocked remotely.
 * Never auto-dismiss when opened while unlocked (e.g., switching to Family mode).
 */
internal fun shouldAutoDismissPinModal(modal: PinModalState, state: GuardState): Boolean {
    return state.isTvDevice &&
        state.deviceRole == DeviceRole.TV_GUARD &&
        modal.isVisible &&
        !modal.isRemoteVerification &&
        modal.openedWhileLockedOut &&
        (modal.action == PinAction.VERIFY_TO_FAMILY || modal.action == PinAction.VERIFY_WAKE_LOCAL_TV) &&
        !state.isKidsLockedOut &&
        !state.isTvStandbyBlackout
}

internal fun isRemotePinAction(action: PinAction): Boolean = action in setOf(
    PinAction.REMOTE_SWITCH_FAMILY,
    PinAction.REMOTE_SWITCH_KIDS,
    PinAction.REMOTE_GRANT_1H,
    PinAction.REMOTE_TOGGLE_PAUSE,
    PinAction.REMOTE_FETCH_REPORT,
    PinAction.REMOTE_WAKE_TV,
    PinAction.REMOTE_RESET_PIN,
    PinAction.REMOTE_VERIFY_PIN,
    PinAction.REMOTE_DISABLE_PIN_REQUIREMENT
)

internal fun mapPinActionToRemoteCommand(action: PinAction): RemoteCommandAction? = when (action) {
    PinAction.REMOTE_SWITCH_FAMILY -> RemoteCommandAction.SWITCH_FAMILY
    PinAction.REMOTE_SWITCH_KIDS -> RemoteCommandAction.SWITCH_KIDS
    PinAction.REMOTE_GRANT_1H -> RemoteCommandAction.GRANT_1H
    PinAction.REMOTE_TOGGLE_PAUSE -> RemoteCommandAction.TOGGLE_PAUSE
    PinAction.REMOTE_WAKE_TV -> RemoteCommandAction.WAKE_TV
    PinAction.REMOTE_VERIFY_PIN -> RemoteCommandAction.VERIFY_PIN_ONLY
    PinAction.REMOTE_DISABLE_PIN_REQUIREMENT -> RemoteCommandAction.SET_REQUIRE_PIN_FOR_PHONE
    else -> null
}
