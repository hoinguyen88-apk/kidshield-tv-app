package com.example.ui

import android.app.Application
import com.example.R
import com.example.data.model.DeviceRole
import com.example.data.model.PinVerifyResult
import com.example.data.repository.WatchGuardRepository
import com.example.data.security.PinCryptoHelper
import com.example.remote.RemoteCommandAction
import com.example.remote.RemoteCommandResult
import com.example.remote.TvRemoteClient
import com.example.service.TvPowerController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal class PinModalController(
    private val app: Application,
    private val scope: CoroutineScope,
    private val repository: WatchGuardRepository,
    private val remoteClient: TvRemoteClient,
    private val phoneRemoteController: PhoneRemoteController,
    private val onBanner: (String) -> Unit,
    private val onRequestDeviceAdmin: () -> Unit,
    private val onLaunchSystemUninstall: () -> Unit
) {
    private val _pinModalState = MutableStateFlow(PinModalState())
    val pinModalState: StateFlow<PinModalState> = _pinModalState.asStateFlow()

    private var lastTvKeyAcceptedMs: Long = 0L

    init {
        scope.launch {
            repository.guardState.collect { state ->
                if (shouldAutoDismissPinModal(_pinModalState.value, state)) {
                    _pinModalState.value = PinModalState(isVisible = false)
                }
            }
        }
    }

    fun requestAction(action: PinAction, forcePinPrompt: Boolean = false) {
        val isRemote = isRemotePinAction(action)
        if (isRemote) {
            val remote = phoneRemoteController.state.value
            if (remote.connectedHost == null) {
                val msg = "Chưa kết nối tới Xiaomi TV — hãy quét mã QR hoặc nhập mã 6 số để ghép nối trước."
                phoneRemoteController.setConnectionError(msg)
                onBanner(msg)
                return
            }
            if (action == PinAction.REMOTE_RESET_PIN) {
                if (remote.connectedPairToken.isBlank()) {
                    val msg = "Cần ghép nối bằng mã QR hoặc mã 6 số để đặt lại mã PIN TV."
                    phoneRemoteController.setConnectionError(msg)
                    onBanner(msg)
                    return
                }
                openDialog(action, isRemoteAction = true)
                return
            }
            if (forcePinPrompt ||
                action == PinAction.REMOTE_VERIFY_PIN ||
                action == PinAction.REMOTE_DISABLE_PIN_REQUIREMENT
            ) {
                if (remote.remoteStatus?.isPinConfigured == false) {
                    val msg = "TV chưa thiết lập mã PIN 8 số — hãy bấm 'Tạo PIN 8 số' trước."
                    phoneRemoteController.setConnectionError(msg)
                    onBanner(msg)
                    return
                }
                openDialog(action, isRemoteAction = true)
                return
            }
            val requiresPin = remote.remoteStatus?.requirePinForPairedPhone ?: false
            if (!requiresPin && remote.connectedPairToken.isNotBlank()) {
                scope.launch {
                    val fallbackToPin = phoneRemoteController.executeWithTokenOrCheckFallback(action)
                    if (fallbackToPin) openDialog(action, isRemoteAction = true)
                }
                return
            }
        }
        openDialog(action, isRemoteAction = isRemote)
    }

    fun openDialog(action: PinAction, isRemoteAction: Boolean) {
        val currentGuard = repository.guardState.value
        val needsInitialSetup = !isRemoteAction && !currentGuard.isPinConfigured
        val actualAction = if (needsInitialSetup) PinAction.SETUP_INITIAL else action
        val followUpAction = if (needsInitialSetup && action != PinAction.SETUP_INITIAL) action else null
        val step = if (actualAction == PinAction.SETUP_INITIAL || actualAction == PinAction.REMOTE_RESET_PIN) {
            PinStep.SETUP_NEW
        } else {
            PinStep.ENTER_CURRENT
        }
        val nonce = PinCryptoHelper.generateSessionNonce()
        val shouldShuffle = currentGuard.shuffledKeypadEnabled && currentGuard.isTvDevice && !isRemoteAction
        _pinModalState.value = PinModalState(
            isVisible = true,
            action = actualAction,
            pendingPostSetupAction = followUpAction,
            step = step,
            enteredInput = "",
            pendingNewPin = "",
            maskedDigestPreview = PinCryptoHelper.computeMaskedVisualDigest("", nonce),
            shuffledDigits = nextKeypadDigits(shouldShuffle),
            errorMessage = null,
            sessionNonce = nonce,
            isRemoteVerification = isRemoteAction,
            isSubmitting = false,
            isKeypadShuffled = shouldShuffle,
            openedWhileLockedOut = currentGuard.isKidsLockedOut || currentGuard.isTvStandbyBlackout
        )
    }

    fun dismiss() {
        _pinModalState.value = PinModalState(isVisible = false)
    }

    fun retryRemoteSubmit() {
        val modal = _pinModalState.value
        if (!modal.isVisible || modal.isSubmitting) return
        if (modal.action == PinAction.REMOTE_RESET_PIN &&
            modal.step == PinStep.CONFIRM_NEW &&
            modal.enteredInput.length == PinCryptoHelper.PIN_LENGTH &&
            modal.enteredInput == modal.pendingNewPin
        ) {
            handleCompletePin(modal.enteredInput)
        }
    }

    fun onDigitPressed(digit: Int) {
        val state = _pinModalState.value
        if (!state.isVisible || state.isSubmitting) return
        if (!state.isRemoteVerification &&
            repository.guardState.value.pinCooldownRemainingSeconds > 0 &&
            state.step == PinStep.ENTER_CURRENT
        ) return
        if (state.enteredInput.length >= PinCryptoHelper.PIN_LENGTH) return
        if (!acceptTvKeyWithDebounce(state.isRemoteVerification)) return

        val nextInput = state.enteredInput + digit.toString()
        val digest = PinCryptoHelper.computeMaskedVisualDigest(nextInput, state.sessionNonce)
        _pinModalState.update { it.copy(enteredInput = nextInput, maskedDigestPreview = digest, errorMessage = null) }
        if (nextInput.length == PinCryptoHelper.PIN_LENGTH) {
            handleCompletePin(nextInput)
        }
    }

    fun onBackspace() {
        val state = _pinModalState.value
        if (!state.isVisible || state.isSubmitting || state.enteredInput.isEmpty()) return
        if (!acceptTvKeyWithDebounce(state.isRemoteVerification)) return
        val nextInput = state.enteredInput.dropLast(1)
        _pinModalState.update {
            it.copy(
                enteredInput = nextInput,
                maskedDigestPreview = PinCryptoHelper.computeMaskedVisualDigest(nextInput, state.sessionNonce),
                errorMessage = null
            )
        }
    }

    fun onClear() {
        val state = _pinModalState.value
        if (!state.isVisible || state.isSubmitting) return
        _pinModalState.update {
            it.copy(
                enteredInput = "",
                maskedDigestPreview = PinCryptoHelper.computeMaskedVisualDigest("", state.sessionNonce),
                errorMessage = null
            )
        }
    }

    private fun acceptTvKeyWithDebounce(isRemote: Boolean): Boolean {
        if (isRemote || !repository.guardState.value.isTvDevice) return true
        val nowMs = System.nanoTime() / 1_000_000L
        if (nowMs - lastTvKeyAcceptedMs < TV_KEY_DEBOUNCE_MS) return false
        lastTvKeyAcceptedMs = nowMs
        return true
    }

    private fun handleCompletePin(pin: String) {
        val modal = _pinModalState.value
        scope.launch {
            if (modal.isRemoteVerification && modal.action != PinAction.REMOTE_RESET_PIN) {
                handleRemotePinVerification(modal.action, pin)
                return@launch
            }
            when (modal.step) {
                PinStep.SETUP_NEW -> {
                    val nonce = PinCryptoHelper.generateSessionNonce()
                    _pinModalState.update {
                        it.copy(
                            step = PinStep.CONFIRM_NEW, pendingNewPin = pin, enteredInput = "",
                            maskedDigestPreview = PinCryptoHelper.computeMaskedVisualDigest("", nonce),
                            shuffledDigits = nextKeypadDigits(it.isKeypadShuffled),
                            errorMessage = null, sessionNonce = nonce, isSubmitting = false
                        )
                    }
                }
                PinStep.CONFIRM_NEW -> handleConfirmNewPin(modal, pin)
                PinStep.ENTER_CURRENT -> handleVerifyCurrentPin(modal, pin)
            }
        }
    }

    private suspend fun handleConfirmNewPin(modal: PinModalState, pin: String) {
        if (pin != modal.pendingNewPin) {
            resetEntryWithError(app.getString(R.string.pin_error_mismatch), resetToSetup = true)
            return
        }
        if (modal.action == PinAction.REMOTE_RESET_PIN) {
            val remote = phoneRemoteController.state.value
            val host = remote.connectedHost
            val token = remote.connectedPairToken
            if (host == null || token.isBlank()) {
                dismiss()
                onBanner("Mất kết nối ghép đôi với TV")
                return
            }
            _pinModalState.update { it.copy(isSubmitting = true, errorMessage = null) }
            when (val result = remoteClient.sendCommand(host, remote.connectedPort, pin, RemoteCommandAction.RESET_PIN, token)) {
                is RemoteCommandResult.Success -> {
                    dismiss()
                    result.updatedStatus?.let { phoneRemoteController.updateRemoteStatus(it) }
                    onBanner(result.message)
                }
                is RemoteCommandResult.Failure -> {
                    if (result.message.contains("ghép nối", ignoreCase = true)) {
                        phoneRemoteController.clearPairToken()
                    }
                    _pinModalState.update { it.copy(isSubmitting = false, errorMessage = result.message) }
                }
            }
            return
        }

        val currentGuard = repository.guardState.value
        val deviceLabel = if (currentGuard.isTvDevice) "trên TV" else "trên Điện thoại"
        val source = if (modal.action == PinAction.SETUP_INITIAL) "Thiết lập lần đầu $deviceLabel" else "Đổi PIN $deviceLabel"
        repository.setupPin(pin, source = source)
        dismiss()
        val targetAction = modal.pendingPostSetupAction ?: modal.action
        val isInitialTvSetup = modal.action == PinAction.SETUP_INITIAL &&
            currentGuard.isTvDevice &&
            currentGuard.deviceRole == DeviceRole.TV_GUARD &&
            targetAction != PinAction.VERIFY_UNINSTALL_APP
        if (isInitialTvSetup) {
            onBanner("Đã tạo PIN 8 số — dùng chung cho chuyển chế độ & khóa chống gỡ trên TV")
            if (!TvPowerController.isDeviceAdminActive(app)) onRequestDeviceAdmin()
        } else {
            onBanner("Đã thiết lập mã PIN 8 số mã hóa thành công")
        }
        executePostVerificationAction(targetAction)
    }

    private suspend fun handleVerifyCurrentPin(modal: PinModalState, pin: String) {
        when (val result = repository.verifyPin(pin)) {
            is PinVerifyResult.Success -> {
                if (modal.action == PinAction.VERIFY_CHANGE_PIN) {
                    val nonce = PinCryptoHelper.generateSessionNonce()
                    _pinModalState.update {
                        it.copy(
                            step = PinStep.SETUP_NEW, pendingNewPin = "", enteredInput = "",
                            maskedDigestPreview = PinCryptoHelper.computeMaskedVisualDigest("", nonce),
                            shuffledDigits = nextKeypadDigits(it.isKeypadShuffled),
                            errorMessage = null, sessionNonce = nonce
                        )
                    }
                } else {
                    dismiss()
                    executePostVerificationAction(modal.action)
                }
            }
            is PinVerifyResult.WrongPin -> resetEntryWithError("${app.getString(R.string.pin_error_wrong)} (Còn ${result.remainingAttemptsBeforeCooldown} lần)")
            is PinVerifyResult.Cooldown -> resetEntryWithError(app.getString(R.string.pin_error_cooldown, result.secondsRemaining))
            PinVerifyResult.NotConfigured -> {
                val nonce = PinCryptoHelper.generateSessionNonce()
                _pinModalState.update {
                    it.copy(
                        action = PinAction.SETUP_INITIAL, step = PinStep.SETUP_NEW, enteredInput = "",
                        maskedDigestPreview = PinCryptoHelper.computeMaskedVisualDigest("", nonce),
                        shuffledDigits = nextKeypadDigits(it.isKeypadShuffled), sessionNonce = nonce
                    )
                }
            }
        }
    }

    private suspend fun handleRemotePinVerification(action: PinAction, pin: String) {
        val remote = phoneRemoteController.state.value
        val host = remote.connectedHost ?: run {
            dismiss()
            onBanner("Chưa kết nối tới TV")
            return
        }
        if (action == PinAction.REMOTE_FETCH_REPORT) {
            remoteClient.fetchWeeklyReport(host, remote.connectedPort, pin, remote.connectedPairToken)
                .onSuccess { report ->
                    phoneRemoteController.updateWeeklyReport(report)
                    dismiss()
                    onBanner("Đã tải báo cáo tuần từ TV")
                }
                .onFailure { err -> resetEntryWithError(err.localizedMessage ?: "Sai mã PIN 8 số") }
            return
        }
        val cmdAction = mapPinActionToRemoteCommand(action) ?: return
        val enabledArg = if (action == PinAction.REMOTE_DISABLE_PIN_REQUIREMENT) false else null
        when (val result = remoteClient.sendCommand(host, remote.connectedPort, pin, cmdAction, remote.connectedPairToken, enabledArg)) {
            is RemoteCommandResult.Success -> {
                dismiss()
                result.updatedStatus?.let { phoneRemoteController.updateRemoteStatus(it) }
                onBanner(result.message)
            }
            is RemoteCommandResult.Failure -> resetEntryWithError(result.message)
        }
    }

    private suspend fun executePostVerificationAction(action: PinAction) {
        val guard = repository.guardState.value
        when (action) {
            PinAction.VERIFY_TO_FAMILY -> {
                repository.switchToFamilyMode()
                onBanner("Đã mở Chế độ Gia đình — Toàn quyền kết nối mạng")
            }
            PinAction.VERIFY_GRANT_HOUR -> {
                repository.grantNewKidsOneHourSession()
                onBanner("Đã cấp phiên ${guard.watchLimitMinutes} phút mới cho Chế độ Trẻ em")
            }
            PinAction.VERIFY_WAKE_LOCAL_TV -> {
                repository.wakeTvFromStandby()
                onBanner("Đã mở lại màn hình TV")
            }
            PinAction.VERIFY_ENABLE_UNINSTALL_LOCK -> {
                if (guard.isTvDevice && guard.deviceRole == DeviceRole.TV_GUARD) {
                    repository.setUninstallProtectionEnabled(true)
                    if (!TvPowerController.isDeviceAdminActive(app)) {
                        onRequestDeviceAdmin()
                        onBanner("Đã bật khóa PIN chống gỡ trên TV — hãy cấp thêm quyền Quản trị thiết bị")
                    } else {
                        onBanner("Đã bật Khóa chống gỡ ứng dụng trên TV bằng mật khẩu PIN 8 số")
                    }
                }
            }
            PinAction.VERIFY_DISABLE_UNINSTALL_LOCK -> {
                repository.setUninstallProtectionEnabled(false)
                onBanner("Đã tắt Khóa chống gỡ ứng dụng trên TV (có thể gỡ trong 2 phút)")
            }
            PinAction.VERIFY_UNINSTALL_APP -> {
                repository.preparePinVerifiedUninstall()
                onLaunchSystemUninstall()
            }
            PinAction.VERIFY_UNINSTALL_ADMIN_GUARD -> {
                onBanner("Đã xác nhận PIN 8 số — nếu muốn gỡ ứng dụng, hãy dùng nút 'Gỡ cài đặt' trong Cài đặt")
            }
            else -> Unit
        }
    }

    private fun resetEntryWithError(message: String, resetToSetup: Boolean = false) {
        val nonce = PinCryptoHelper.generateSessionNonce()
        _pinModalState.update {
            it.copy(
                step = if (resetToSetup) PinStep.SETUP_NEW else it.step,
                pendingNewPin = if (resetToSetup) "" else it.pendingNewPin,
                enteredInput = "",
                maskedDigestPreview = PinCryptoHelper.computeMaskedVisualDigest("", nonce),
                shuffledDigits = nextKeypadDigits(it.isKeypadShuffled),
                errorMessage = message,
                sessionNonce = nonce,
                isSubmitting = false
            )
        }
    }

    private fun nextKeypadDigits(allowShuffle: Boolean): List<Int> {
        return if (allowShuffle) PinCryptoHelper.generateShuffledDigits() else listOf(1, 2, 3, 4, 5, 6, 7, 8, 9, 0)
    }

    companion object {
        const val TV_KEY_DEBOUNCE_MS = 90L
    }
}
