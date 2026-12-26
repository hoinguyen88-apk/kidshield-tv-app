package com.example.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.KidShieldApp
import com.example.R
import com.example.data.model.DeviceRole
import com.example.data.model.GuardState
import com.example.data.model.PinVerifyResult
import com.example.data.model.WeeklyReportUiState
import com.example.data.security.PinCryptoHelper
import com.example.remote.DiscoveredTvDevice
import com.example.remote.RemoteCommandAction
import com.example.remote.RemoteCommandResult
import com.example.remote.RemoteTvStatus
import com.example.remote.TvRemoteClient
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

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

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as KidShieldApp
    private val repository = app.repository
    private val remoteClient = TvRemoteClient(application)

    val guardState: StateFlow<GuardState> = repository.guardState

    val weeklyReport: StateFlow<WeeklyReportUiState> = repository.observeWeeklyReport()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = WeeklyReportUiState()
        )

    private val _pinModalState = MutableStateFlow(PinModalState())
    val pinModalState: StateFlow<PinModalState> = _pinModalState.asStateFlow()

    private val _selectedDayIndex = MutableStateFlow(6)
    val selectedDayIndex: StateFlow<Int> = _selectedDayIndex.asStateFlow()

    private val _statusBannerMessage = MutableStateFlow<String?>(null)
    val statusBannerMessage: StateFlow<String?> = _statusBannerMessage.asStateFlow()

    private val _requestDeviceAdminEnable = MutableStateFlow(false)
    val requestDeviceAdminEnable: StateFlow<Boolean> = _requestDeviceAdminEnable.asStateFlow()

    private val _launchSystemUninstall = MutableStateFlow(false)
    val launchSystemUninstall: StateFlow<Boolean> = _launchSystemUninstall.asStateFlow()

    private val _phoneRemoteState = MutableStateFlow(
        PhoneRemoteUiState(
            manualHost = repository.guardState.value.lastRemoteTvHost.ifBlank {
                remoteClient.getLocalSubnetPrefix()
            },
            manualPort = repository.guardState.value.lastRemoteTvPort.toString(),
            connectedPairToken = repository.guardState.value.lastRemotePairToken
        )
    )
    val phoneRemoteState: StateFlow<PhoneRemoteUiState> = _phoneRemoteState.asStateFlow()

    private var discoveryJob: Job? = null
    private var pollingJob: Job? = null
    private var autoConnectSuppressed: Boolean = false
    private var lastTvKeyAcceptedMs: Long = 0L

    init {
        viewModelScope.launch {
            guardState.collect { state ->
                val modal = _pinModalState.value
                if (shouldAutoDismissPinModal(modal, state)) {
                    _pinModalState.value = PinModalState(isVisible = false)
                }
            }
        }
    }

    fun selectReportDay(index: Int) {
        _selectedDayIndex.value = index.coerceIn(0, 6)
    }

    fun clearStatusBanner() {
        _statusBannerMessage.value = null
    }

    fun showBannerMessage(message: String) {
        _statusBannerMessage.value = message
    }

    fun refreshVpnPermission() {
        repository.refreshVpnPermissionState()
    }

    fun refreshDeviceAdmin() {
        repository.refreshDeviceAdminState()
    }

    fun consumeDeviceAdminEnableRequest() {
        _requestDeviceAdminEnable.value = false
    }

    fun consumeSystemUninstallLaunch() {
        _launchSystemUninstall.value = false
    }

    fun requestToggleUninstallProtection(enable: Boolean) {
        if (!guardState.value.isTvDevice || guardState.value.deviceRole != DeviceRole.TV_GUARD) {
            _statusBannerMessage.value = "Khóa mật khẩu chống gỡ chỉ áp dụng trên TV — trên điện thoại có thể gỡ bình thường."
            return
        }
        if (enable) {
            requestPinAction(PinAction.VERIFY_ENABLE_UNINSTALL_LOCK)
        } else {
            requestPinAction(PinAction.VERIFY_DISABLE_UNINSTALL_LOCK)
        }
    }

    fun requestPinVerifiedUninstall() {
        if (!guardState.value.isTvDevice || guardState.value.deviceRole != DeviceRole.TV_GUARD) {
            _launchSystemUninstall.value = true
            return
        }
        requestPinAction(PinAction.VERIFY_UNINSTALL_APP)
    }

    fun refreshOverlayPermission() {
        repository.refreshOverlayPermissionState()
    }

    fun refreshBatteryOptimization() {
        repository.refreshBatteryOptimizationState()
    }

    fun triggerImmediateTick() {
        viewModelScope.launch {
            repository.onTick()
        }
    }

    fun startLanTvDiscovery(forceAutoConnect: Boolean = false) {
        if (forceAutoConnect) {
            autoConnectSuppressed = false
        }
        discoveryJob?.cancel()
        val savedHost = repository.guardState.value.lastRemoteTvHost
        val savedPort = repository.guardState.value.lastRemoteTvPort
        _phoneRemoteState.update {
            it.copy(
                isScanning = true,
                connectionError = if (forceAutoConnect) null else it.connectionError
            )
        }

        var connectAttemptJob: Job? = null
        if (!autoConnectSuppressed &&
            savedHost.isNotBlank() &&
            _phoneRemoteState.value.connectedHost == null &&
            !_phoneRemoteState.value.isConnecting
        ) {
            connectAttemptJob = connectToTvJob(savedHost, savedPort, silentOnFailure = true)
        }

        discoveryJob = viewModelScope.launch {
            val subnetHint = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                remoteClient.getScannedSubnetSummary()
            }
            val suggestedPrefix = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                remoteClient.getLocalSubnetPrefix()
            }
            _phoneRemoteState.update { current ->
                current.copy(
                    scanDiagnosticHint = subnetHint,
                    manualHost = current.manualHost.ifBlank { suggestedPrefix }
                )
            }
            val timeoutGuard = launch {
                delay(20000L)
                _phoneRemoteState.update { it.copy(isScanning = false) }
            }
            remoteClient.discoverTvsCombined(
                preferredHost = savedHost,
                preferredPort = savedPort,
                onInitialSweepDone = {
                    timeoutGuard.cancel()
                    _phoneRemoteState.update { it.copy(isScanning = false) }
                }
            ).collect { devices ->
                _phoneRemoteState.update { it.copy(discoveredTvs = devices) }
                val currentRemote = _phoneRemoteState.value
                val shouldAutoConnect = !autoConnectSuppressed &&
                    devices.size == 1 &&
                    (currentRemote.connectedHost == null ||
                        (forceAutoConnect && currentRemote.connectionError != null))
                if (shouldAutoConnect) {
                    val onlyTv = devices.first()
                    if (!currentRemote.isConnecting || onlyTv.host != savedHost) {
                        connectAttemptJob?.cancel()
                        connectAttemptJob = connectToTvJob(onlyTv.host, onlyTv.port, silentOnFailure = true)
                    }
                }
            }
        }
    }

    fun stopLanTvDiscovery() {
        discoveryJob?.cancel()
        discoveryJob = null
        _phoneRemoteState.update { it.copy(isScanning = false) }
    }

    fun updateManualHost(host: String) {
        _phoneRemoteState.update { it.copy(manualHost = host, connectionError = null) }
    }

    fun updateManualPort(port: String) {
        val filtered = port.filter { it.isDigit() }.take(5)
        _phoneRemoteState.update { it.copy(manualPort = filtered, connectionError = null) }
    }

    fun updatePairingCodeInput(code: String) {
        val filtered = code.filter { it.isDigit() }.take(6)
        _phoneRemoteState.update { it.copy(pairingCodeInput = filtered, connectionError = null) }
    }

    fun setRemoteConnectionError(message: String) {
        _phoneRemoteState.update { it.copy(connectionError = message) }
    }

    fun connectWithPairingCode(code: String = _phoneRemoteState.value.pairingCodeInput) {
        val cleanCode = code.filter { it.isDigit() }.take(6)
        if (cleanCode.length != 6) {
            _phoneRemoteState.update { it.copy(connectionError = "Vui lòng nhập đủ 6 chữ số ghép nối trên màn hình TV") }
            return
        }
        autoConnectSuppressed = false
        viewModelScope.launch {
            _phoneRemoteState.update { it.copy(isConnecting = true, connectionError = null) }
            val result = remoteClient.connectWithPairingCode(cleanCode)
            result.onSuccess { status ->
                repository.saveLastRemoteTv(status.host, status.port, status.pairToken)
                _phoneRemoteState.update {
                    it.copy(
                        isConnecting = false,
                        connectedHost = status.host,
                        connectedPort = status.port,
                        connectedPairToken = status.pairToken,
                        manualHost = status.host,
                        manualPort = status.port.toString(),
                        pairingCodeInput = cleanCode,
                        remoteStatus = status,
                        connectionError = null
                    )
                }
                _statusBannerMessage.value = "Đã ghép nối thành công với ${status.deviceName}"
                startRemotePolling(status.host, status.port)
            }.onFailure { err ->
                _phoneRemoteState.update {
                    it.copy(
                        isConnecting = false,
                        connectionError = err.localizedMessage
                            ?: "Không tìm thấy TV có mã $cleanCode trên Wi-Fi hiện tại"
                    )
                }
            }
        }
    }

    fun connectFromQrText(rawQr: String) {
        val payload = remoteClient.parseQrPairingPayload(rawQr)
        if (payload == null) {
            _phoneRemoteState.update {
                it.copy(connectionError = "Mã QR không hợp lệ hoặc không phải mã của KidShield TV")
            }
            return
        }
        autoConnectSuppressed = false
        viewModelScope.launch {
            _phoneRemoteState.update {
                it.copy(
                    isConnecting = true,
                    pairingCodeInput = payload.code,
                    connectionError = null
                )
            }
            val directResult = if (payload.host.isNotBlank()) {
                remoteClient.pairWithHostAndCode(payload.host, payload.port, payload.code)
            } else {
                Result.failure(IllegalStateException("Thiếu IP trong QR"))
            }

            val finalResult = if (directResult.isSuccess) {
                directResult
            } else {
                remoteClient.connectWithPairingCode(payload.code)
            }

            finalResult.onSuccess { status ->
                repository.saveLastRemoteTv(status.host, status.port, status.pairToken)
                _phoneRemoteState.update {
                    it.copy(
                        isConnecting = false,
                        connectedHost = status.host,
                        connectedPort = status.port,
                        connectedPairToken = status.pairToken,
                        manualHost = status.host,
                        manualPort = status.port.toString(),
                        pairingCodeInput = payload.code,
                        remoteStatus = status,
                        connectionError = null
                    )
                }
                _statusBannerMessage.value = "Đã quét QR & kết nối với ${status.deviceName}"
                startRemotePolling(status.host, status.port)
            }.onFailure { err ->
                _phoneRemoteState.update {
                    it.copy(
                        isConnecting = false,
                        connectionError = err.localizedMessage
                            ?: "Không kết nối được tới TV qua mã QR. Đảm bảo ĐT và TV dùng chung Wi-Fi."
                    )
                }
            }
        }
    }

    fun regeneratePairingCode() {
        viewModelScope.launch {
            repository.regeneratePairingCode()
            _statusBannerMessage.value = "Đã tạo mã ghép nối 6 số mới"
        }
    }

    fun connectToTv(host: String, port: Int, silentOnFailure: Boolean = false) {
        connectToTvJob(host, port, silentOnFailure)
    }

    private fun connectToTvJob(host: String, port: Int, silentOnFailure: Boolean = false): Job? {
        val cleanHost = host.trim()
        if (cleanHost.isEmpty()) {
            if (!silentOnFailure) {
                _phoneRemoteState.update { it.copy(connectionError = "Vui lòng nhập địa chỉ IP của TV") }
            }
            return null
        }
        autoConnectSuppressed = false
        return viewModelScope.launch {
            _phoneRemoteState.update { it.copy(isConnecting = true, connectionError = null) }
            val result = remoteClient.fetchStatus(cleanHost, port)
            result.onSuccess { status ->
                val keptToken = repository.guardState.value.lastRemotePairToken
                repository.saveLastRemoteTv(cleanHost, port, keptToken)
                _phoneRemoteState.update {
                    it.copy(
                        isConnecting = false,
                        connectedHost = cleanHost,
                        connectedPort = port,
                        connectedPairToken = keptToken,
                        manualHost = cleanHost,
                        manualPort = port.toString(),
                        remoteStatus = status.copy(pairToken = keptToken),
                        connectionError = null
                    )
                }
                startRemotePolling(cleanHost, port)
            }.onFailure { err ->
                _phoneRemoteState.update {
                    it.copy(
                        isConnecting = false,
                        connectionError = if (silentOnFailure) {
                            null
                        } else {
                            "Không kết nối được tới $cleanHost:$port (${err.localizedMessage ?: "Kiểm tra cùng Wi-Fi"})"
                        }
                    )
                }
            }
        }
    }

    fun disconnectRemoteTv() {
        autoConnectSuppressed = true
        pollingJob?.cancel()
        pollingJob = null
        _phoneRemoteState.update {
            it.copy(
                connectedHost = null,
                remoteStatus = null,
                remoteWeeklyReport = null,
                connectionError = null
            )
        }
    }

    private fun startRemotePolling(host: String, port: Int) {
        pollingJob?.cancel()
        pollingJob = viewModelScope.launch {
            while (isActive) {
                delay(2000L)
                remoteClient.fetchStatus(host, port).onSuccess { status ->
                    _phoneRemoteState.update { current ->
                        current.copy(
                            remoteStatus = status.copy(pairToken = current.connectedPairToken),
                            connectionError = null
                        )
                    }
                }.onFailure {
                    _phoneRemoteState.update {
                        it.copy(connectionError = "Mất tín hiệu tạm thời từ TV ($host:$port)")
                    }
                }
            }
        }
    }

    fun requestPinAction(action: PinAction, forcePinPrompt: Boolean = false) {
        val isRemoteAction = action in setOf(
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
        if (isRemoteAction) {
            val remote = _phoneRemoteState.value
            if (remote.connectedHost == null) {
                val msg = "Chưa kết nối tới Xiaomi TV — hãy quét mã QR hoặc nhập mã 6 số để ghép nối trước."
                _phoneRemoteState.update { it.copy(connectionError = msg) }
                _statusBannerMessage.value = msg
                return
            }
            if (action == PinAction.REMOTE_RESET_PIN) {
                if (remote.connectedPairToken.isBlank()) {
                    val msg = "Cần ghép nối bằng mã QR hoặc mã 6 số để đặt lại mã PIN TV."
                    _phoneRemoteState.update { it.copy(connectionError = msg) }
                    _statusBannerMessage.value = msg
                    return
                }
                openPinDialog(action = action, isRemoteAction = true)
                return
            }
            if (forcePinPrompt ||
                action == PinAction.REMOTE_VERIFY_PIN ||
                action == PinAction.REMOTE_DISABLE_PIN_REQUIREMENT
            ) {
                if (remote.remoteStatus?.isPinConfigured == false) {
                    val msg = "TV chưa thiết lập mã PIN 8 số — hãy bấm 'Tạo PIN 8 số' trước."
                    _phoneRemoteState.update { it.copy(connectionError = msg) }
                    _statusBannerMessage.value = msg
                    return
                }
                openPinDialog(action = action, isRemoteAction = true)
                return
            }
            val requiresPin = remote.remoteStatus?.requirePinForPairedPhone ?: false
            if (!requiresPin && remote.connectedPairToken.isNotBlank()) {
                viewModelScope.launch {
                    executeRemoteWithTokenOrFallbackToPin(action)
                }
                return
            }
        }
        openPinDialog(action = action, isRemoteAction = isRemoteAction)
    }

    fun setRemoteRequirePinForPairedPhone(enabled: Boolean) {
        val remote = _phoneRemoteState.value
        val host = remote.connectedHost ?: run {
            _statusBannerMessage.value = "Chưa kết nối tới TV"
            return
        }
        if (!enabled) {
            // Disabling PIN requirement from Phone always verifies current 8-digit TV PIN
            requestPinAction(PinAction.REMOTE_DISABLE_PIN_REQUIREMENT, forcePinPrompt = true)
            return
        }
        val token = remote.connectedPairToken
        if (token.isNotBlank() && !(remote.remoteStatus?.requirePinForPairedPhone ?: false)) {
            viewModelScope.launch {
                _phoneRemoteState.update { it.copy(isConnecting = true, connectionError = null) }
                when (
                    val result = remoteClient.sendCommand(
                        host = host,
                        port = remote.connectedPort,
                        pin = "",
                        action = RemoteCommandAction.SET_REQUIRE_PIN_FOR_PHONE,
                        pairToken = token,
                        enabled = true
                    )
                ) {
                    is RemoteCommandResult.Success -> {
                        _phoneRemoteState.update { current ->
                            current.copy(
                                isConnecting = false,
                                remoteStatus = result.updatedStatus ?: current.remoteStatus,
                                connectionError = null
                            )
                        }
                        _statusBannerMessage.value = result.message
                    }
                    is RemoteCommandResult.Failure -> {
                        _phoneRemoteState.update { it.copy(isConnecting = false, connectionError = result.message) }
                    }
                }
            }
        } else {
            // Already ON or no pairToken
            _statusBannerMessage.value = "Đã bật yêu cầu PIN 8 số khi đổi chế độ từ Điện thoại"
        }
    }

    private suspend fun executeRemoteWithTokenOrFallbackToPin(action: PinAction) {
        val remote = _phoneRemoteState.value
        val host = remote.connectedHost ?: run {
            _statusBannerMessage.value = "Chưa kết nối tới TV"
            return
        }
        val port = remote.connectedPort
        val token = remote.connectedPairToken

        if (action == PinAction.REMOTE_FETCH_REPORT) {
            _phoneRemoteState.update { it.copy(isConnecting = true) }
            val result = remoteClient.fetchWeeklyReport(host, port, pin = "", pairToken = token)
            _phoneRemoteState.update { it.copy(isConnecting = false) }
            result.onSuccess { report ->
                _phoneRemoteState.update { it.copy(remoteWeeklyReport = report, connectionError = null) }
                _statusBannerMessage.value = "Đã tải báo cáo tuần từ TV"
            }.onFailure {
                openPinDialog(action = action, isRemoteAction = true)
            }
            return
        }

        val cmdAction = mapPinActionToRemoteCommand(action) ?: return
        _phoneRemoteState.update { it.copy(isConnecting = true, connectionError = null) }
        when (val result = remoteClient.sendCommand(host, port, pin = "", action = cmdAction, pairToken = token)) {
            is RemoteCommandResult.Success -> {
                _phoneRemoteState.update { current ->
                    current.copy(
                        isConnecting = false,
                        remoteStatus = result.updatedStatus ?: current.remoteStatus,
                        connectionError = null
                    )
                }
                _statusBannerMessage.value = result.message
            }
            is RemoteCommandResult.Failure -> {
                _phoneRemoteState.update { it.copy(isConnecting = false) }
                // If token was invalidated/reset on TV or TV requires PIN, prompt PIN dialog cleanly
                if (result.message.contains("PIN", ignoreCase = true) ||
                    result.message.contains("401", ignoreCase = true)
                ) {
                    openPinDialog(action = action, isRemoteAction = true)
                } else {
                    _phoneRemoteState.update { it.copy(connectionError = result.message) }
                }
            }
        }
    }

    private fun openPinDialog(action: PinAction, isRemoteAction: Boolean) {
        val currentGuard = guardState.value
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
        val digits = if (shouldShuffle) {
            PinCryptoHelper.generateShuffledDigits()
        } else {
            listOf(1, 2, 3, 4, 5, 6, 7, 8, 9, 0)
        }
        _pinModalState.value = PinModalState(
            isVisible = true,
            action = actualAction,
            pendingPostSetupAction = followUpAction,
            step = step,
            enteredInput = "",
            pendingNewPin = "",
            maskedDigestPreview = PinCryptoHelper.computeMaskedVisualDigest("", nonce),
            shuffledDigits = digits,
            errorMessage = null,
            sessionNonce = nonce,
            isRemoteVerification = isRemoteAction,
            isSubmitting = false,
            isKeypadShuffled = shouldShuffle,
            openedWhileLockedOut = currentGuard.isKidsLockedOut || currentGuard.isTvStandbyBlackout
        )
    }

    fun dismissPinModal() {
        _pinModalState.value = PinModalState(isVisible = false)
    }

    fun retryRemotePinSubmit() {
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

    fun onPinDigitPressed(digit: Int) {
        val state = _pinModalState.value
        if (!state.isVisible || state.isSubmitting) return
        if (!state.isRemoteVerification &&
            guardState.value.pinCooldownRemainingSeconds > 0 &&
            state.step == PinStep.ENTER_CURRENT
        ) return
        if (state.enteredInput.length >= PinCryptoHelper.PIN_LENGTH) return

        if (!state.isRemoteVerification && guardState.value.isTvDevice) {
            val nowMs = System.nanoTime() / 1_000_000L
            if (nowMs - lastTvKeyAcceptedMs < TV_KEY_DEBOUNCE_MS) return
            lastTvKeyAcceptedMs = nowMs
        }

        val nextInput = state.enteredInput + digit.toString()
        val digest = PinCryptoHelper.computeMaskedVisualDigest(nextInput, state.sessionNonce)
        // Keep keypad positions stable within a single 8-digit entry so TV D-Pad users don't mis-press
        _pinModalState.update {
            it.copy(
                enteredInput = nextInput,
                maskedDigestPreview = digest,
                errorMessage = null
            )
        }

        if (nextInput.length == PinCryptoHelper.PIN_LENGTH) {
            handleCompletePin(nextInput)
        }
    }

    fun onPinBackspace() {
        val state = _pinModalState.value
        if (!state.isVisible || state.isSubmitting || state.enteredInput.isEmpty()) return
        if (!state.isRemoteVerification && guardState.value.isTvDevice) {
            val nowMs = System.nanoTime() / 1_000_000L
            if (nowMs - lastTvKeyAcceptedMs < TV_KEY_DEBOUNCE_MS) return
            lastTvKeyAcceptedMs = nowMs
        }
        val nextInput = state.enteredInput.dropLast(1)
        _pinModalState.update {
            it.copy(
                enteredInput = nextInput,
                maskedDigestPreview = PinCryptoHelper.computeMaskedVisualDigest(nextInput, state.sessionNonce),
                errorMessage = null
            )
        }
    }

    fun onPinClear() {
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

    private fun handleCompletePin(pin: String) {
        val modal = _pinModalState.value
        viewModelScope.launch {
            if (modal.isRemoteVerification && modal.action != PinAction.REMOTE_RESET_PIN) {
                handleRemotePinVerification(modal.action, pin)
                return@launch
            }

            when (modal.step) {
                PinStep.SETUP_NEW -> {
                    val nonce = PinCryptoHelper.generateSessionNonce()
                    _pinModalState.update {
                        it.copy(
                            step = PinStep.CONFIRM_NEW,
                            pendingNewPin = pin,
                            enteredInput = "",
                            maskedDigestPreview = PinCryptoHelper.computeMaskedVisualDigest("", nonce),
                            shuffledDigits = nextKeypadDigits(it.isKeypadShuffled),
                            errorMessage = null,
                            sessionNonce = nonce,
                            isSubmitting = false
                        )
                    }
                }

                PinStep.CONFIRM_NEW -> {
                    if (pin == modal.pendingNewPin) {
                        if (modal.action == PinAction.REMOTE_RESET_PIN) {
                            val remote = _phoneRemoteState.value
                            val host = remote.connectedHost
                            val token = remote.connectedPairToken
                            if (host == null || token.isBlank()) {
                                _pinModalState.value = PinModalState(isVisible = false)
                                _statusBannerMessage.value = "Mất kết nối ghép đôi với TV"
                                return@launch
                            }
                            _pinModalState.update { it.copy(isSubmitting = true, errorMessage = null) }
                            when (
                                val result = remoteClient.sendCommand(
                                    host = host,
                                    port = remote.connectedPort,
                                    pin = pin,
                                    action = RemoteCommandAction.RESET_PIN,
                                    pairToken = token
                                )
                            ) {
                                is RemoteCommandResult.Success -> {
                                    _pinModalState.value = PinModalState(isVisible = false)
                                    result.updatedStatus?.let { updated ->
                                        _phoneRemoteState.update { it.copy(remoteStatus = updated) }
                                    }
                                    _statusBannerMessage.value = result.message
                                }
                                is RemoteCommandResult.Failure -> {
                                    if (result.message.contains("ghép nối", ignoreCase = true)) {
                                        repository.clearLastRemotePairToken()
                                        _phoneRemoteState.update {
                                            it.copy(connectedPairToken = "")
                                        }
                                    }
                                    _pinModalState.update {
                                        it.copy(
                                            isSubmitting = false,
                                            errorMessage = result.message
                                        )
                                    }
                                }
                            }
                        } else {
                            val deviceLabel = if (guardState.value.isTvDevice) "trên TV" else "trên Điện thoại"
                            val source = if (modal.action == PinAction.SETUP_INITIAL) {
                                "Thiết lập lần đầu $deviceLabel"
                            } else {
                                "Đổi PIN $deviceLabel"
                            }
                            repository.setupPin(pin, source = source)
                            _pinModalState.value = PinModalState(isVisible = false)
                            val targetAction = modal.pendingPostSetupAction ?: modal.action
                            val isInitialTvSetup = modal.action == PinAction.SETUP_INITIAL &&
                                guardState.value.isTvDevice &&
                                guardState.value.deviceRole == DeviceRole.TV_GUARD &&
                                targetAction != PinAction.VERIFY_UNINSTALL_APP
                            if (isInitialTvSetup) {
                                _statusBannerMessage.value =
                                    "Đã tạo PIN 8 số — dùng chung cho chuyển chế độ & khóa chống gỡ trên TV"
                                if (!com.example.service.TvPowerController.isDeviceAdminActive(app)) {
                                    _requestDeviceAdminEnable.value = true
                                }
                            } else {
                                _statusBannerMessage.value = "Đã thiết lập mã PIN 8 số mã hóa thành công"
                            }
                            executePostVerificationAction(targetAction)
                        }
                    } else {
                        val nonce = PinCryptoHelper.generateSessionNonce()
                        _pinModalState.update {
                            it.copy(
                                step = PinStep.SETUP_NEW,
                                pendingNewPin = "",
                                enteredInput = "",
                                maskedDigestPreview = PinCryptoHelper.computeMaskedVisualDigest("", nonce),
                                shuffledDigits = nextKeypadDigits(it.isKeypadShuffled),
                                errorMessage = app.getString(R.string.pin_error_mismatch),
                                sessionNonce = nonce,
                                isSubmitting = false
                            )
                        }
                    }
                }

                PinStep.ENTER_CURRENT -> {
                    when (val result = repository.verifyPin(pin)) {
                        is PinVerifyResult.Success -> {
                            if (modal.action == PinAction.VERIFY_CHANGE_PIN) {
                                val nonce = PinCryptoHelper.generateSessionNonce()
                                _pinModalState.update {
                                    it.copy(
                                        step = PinStep.SETUP_NEW,
                                        pendingNewPin = "",
                                        enteredInput = "",
                                        maskedDigestPreview = PinCryptoHelper.computeMaskedVisualDigest("", nonce),
                                        shuffledDigits = nextKeypadDigits(it.isKeypadShuffled),
                                        errorMessage = null,
                                        sessionNonce = nonce
                                    )
                                }
                            } else {
                                _pinModalState.value = PinModalState(isVisible = false)
                                executePostVerificationAction(modal.action)
                            }
                        }

                        is PinVerifyResult.WrongPin -> {
                            val nonce = PinCryptoHelper.generateSessionNonce()
                            _pinModalState.update {
                                it.copy(
                                    enteredInput = "",
                                    maskedDigestPreview = PinCryptoHelper.computeMaskedVisualDigest("", nonce),
                                    shuffledDigits = nextKeypadDigits(it.isKeypadShuffled),
                                    errorMessage = "${app.getString(R.string.pin_error_wrong)} (Còn ${result.remainingAttemptsBeforeCooldown} lần)",
                                    sessionNonce = nonce
                                )
                            }
                        }

                        is PinVerifyResult.Cooldown -> {
                            val nonce = PinCryptoHelper.generateSessionNonce()
                            _pinModalState.update {
                                it.copy(
                                    enteredInput = "",
                                    maskedDigestPreview = PinCryptoHelper.computeMaskedVisualDigest("", nonce),
                                    errorMessage = app.getString(R.string.pin_error_cooldown, result.secondsRemaining),
                                    sessionNonce = nonce
                                )
                            }
                        }

                        PinVerifyResult.NotConfigured -> {
                            val nonce = PinCryptoHelper.generateSessionNonce()
                            _pinModalState.update {
                                it.copy(
                                    action = PinAction.SETUP_INITIAL,
                                    step = PinStep.SETUP_NEW,
                                    enteredInput = "",
                                    maskedDigestPreview = PinCryptoHelper.computeMaskedVisualDigest("", nonce),
                                    shuffledDigits = nextKeypadDigits(it.isKeypadShuffled),
                                    sessionNonce = nonce
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    private suspend fun handleRemotePinVerification(action: PinAction, pin: String) {
        val remote = _phoneRemoteState.value
        val host = remote.connectedHost ?: run {
            _pinModalState.value = PinModalState(isVisible = false)
            _statusBannerMessage.value = "Chưa kết nối tới TV"
            return
        }
        val port = remote.connectedPort

        if (action == PinAction.REMOTE_FETCH_REPORT) {
            val reportResult = remoteClient.fetchWeeklyReport(host, port, pin, remote.connectedPairToken)
            reportResult.onSuccess { report ->
                _phoneRemoteState.update { it.copy(remoteWeeklyReport = report) }
                _pinModalState.value = PinModalState(isVisible = false)
                _statusBannerMessage.value = "Đã tải báo cáo tuần từ TV"
            }.onFailure { err ->
                val nonce = PinCryptoHelper.generateSessionNonce()
                _pinModalState.update {
                    it.copy(
                        enteredInput = "",
                        maskedDigestPreview = PinCryptoHelper.computeMaskedVisualDigest("", nonce),
                        shuffledDigits = nextKeypadDigits(it.isKeypadShuffled),
                        errorMessage = err.localizedMessage ?: "Sai mã PIN 8 số",
                        sessionNonce = nonce
                    )
                }
            }
            return
        }

        val cmdAction = mapPinActionToRemoteCommand(action) ?: return
        val enabledArg = if (action == PinAction.REMOTE_DISABLE_PIN_REQUIREMENT) false else null

        when (
            val result = remoteClient.sendCommand(
                host = host,
                port = port,
                pin = pin,
                action = cmdAction,
                pairToken = remote.connectedPairToken,
                enabled = enabledArg
            )
        ) {
            is RemoteCommandResult.Success -> {
                _pinModalState.value = PinModalState(isVisible = false)
                result.updatedStatus?.let { updated ->
                    _phoneRemoteState.update { it.copy(remoteStatus = updated) }
                }
                _statusBannerMessage.value = result.message
            }
            is RemoteCommandResult.Failure -> {
                val nonce = PinCryptoHelper.generateSessionNonce()
                _pinModalState.update {
                    it.copy(
                        enteredInput = "",
                        maskedDigestPreview = PinCryptoHelper.computeMaskedVisualDigest("", nonce),
                        shuffledDigits = nextKeypadDigits(it.isKeypadShuffled),
                        errorMessage = result.message,
                        sessionNonce = nonce
                    )
                }
            }
        }
    }

    private fun mapPinActionToRemoteCommand(action: PinAction): RemoteCommandAction? {
        return when (action) {
            PinAction.REMOTE_SWITCH_FAMILY -> RemoteCommandAction.SWITCH_FAMILY
            PinAction.REMOTE_SWITCH_KIDS -> RemoteCommandAction.SWITCH_KIDS
            PinAction.REMOTE_GRANT_1H -> RemoteCommandAction.GRANT_1H
            PinAction.REMOTE_TOGGLE_PAUSE -> RemoteCommandAction.TOGGLE_PAUSE
            PinAction.REMOTE_WAKE_TV -> RemoteCommandAction.WAKE_TV
            PinAction.REMOTE_VERIFY_PIN -> RemoteCommandAction.VERIFY_PIN_ONLY
            PinAction.REMOTE_DISABLE_PIN_REQUIREMENT -> RemoteCommandAction.SET_REQUIRE_PIN_FOR_PHONE
            else -> null
        }
    }

    fun powerOffRemoteTvDirectly() {
        val remote = _phoneRemoteState.value
        val host = remote.connectedHost ?: run {
            val msg = "Chưa kết nối tới Xiaomi TV — hãy quét mã QR hoặc nhập mã 6 số để ghép nối trước."
            _phoneRemoteState.update { it.copy(connectionError = msg) }
            _statusBannerMessage.value = msg
            return
        }
        val port = remote.connectedPort
        viewModelScope.launch {
            _phoneRemoteState.update { it.copy(isConnecting = true, connectionError = null) }
            when (
                val result = remoteClient.sendCommand(
                    host = host,
                    port = port,
                    pin = "",
                    action = RemoteCommandAction.POWER_OFF_TV,
                    pairToken = remote.connectedPairToken
                )
            ) {
                is RemoteCommandResult.Success -> {
                    _phoneRemoteState.update {
                        it.copy(
                            isConnecting = false,
                            remoteStatus = result.updatedStatus ?: it.remoteStatus,
                            connectionError = null
                        )
                    }
                    _statusBannerMessage.value = result.message
                }
                is RemoteCommandResult.Failure -> {
                    _phoneRemoteState.update {
                        it.copy(isConnecting = false, connectionError = result.message)
                    }
                }
            }
        }
    }

    private suspend fun executePostVerificationAction(action: PinAction) {
        when (action) {
            PinAction.VERIFY_TO_FAMILY -> {
                repository.switchToFamilyMode()
                _statusBannerMessage.value = "Đã mở Chế độ Gia đình — Toàn quyền kết nối mạng"
            }
            PinAction.VERIFY_GRANT_HOUR -> {
                repository.grantNewKidsOneHourSession()
                _statusBannerMessage.value = "Đã cấp phiên ${guardState.value.watchLimitMinutes} phút mới cho Chế độ Trẻ em"
            }
            PinAction.VERIFY_WAKE_LOCAL_TV -> {
                repository.wakeTvFromStandby()
                _statusBannerMessage.value = "Đã mở lại màn hình TV"
            }
            PinAction.VERIFY_ENABLE_UNINSTALL_LOCK -> {
                if (guardState.value.isTvDevice && guardState.value.deviceRole == DeviceRole.TV_GUARD) {
                    repository.setUninstallProtectionEnabled(true)
                    if (!com.example.service.TvPowerController.isDeviceAdminActive(app)) {
                        _requestDeviceAdminEnable.value = true
                        _statusBannerMessage.value = "Đã bật khóa PIN chống gỡ trên TV — hãy cấp thêm quyền Quản trị thiết bị để khóa nút Gỡ hệ thống"
                    } else {
                        _statusBannerMessage.value = "Đã bật Khóa chống gỡ ứng dụng trên TV bằng mật khẩu PIN 8 số"
                    }
                }
            }
            PinAction.VERIFY_DISABLE_UNINSTALL_LOCK -> {
                repository.setUninstallProtectionEnabled(false)
                _statusBannerMessage.value = "Đã tắt Khóa chống gỡ ứng dụng trên TV (có thể gỡ trong 2 phút)"
            }
            PinAction.VERIFY_UNINSTALL_APP -> {
                repository.preparePinVerifiedUninstall()
                _launchSystemUninstall.value = true
            }
            PinAction.VERIFY_UNINSTALL_ADMIN_GUARD -> {
                _statusBannerMessage.value = "Đã xác nhận PIN 8 số — nếu muốn gỡ ứng dụng, hãy dùng nút 'Gỡ cài đặt' trong Cài đặt"
            }
            else -> Unit
        }
    }

    private fun nextKeypadDigits(allowShuffle: Boolean = guardState.value.shuffledKeypadEnabled): List<Int> {
        return if (allowShuffle) {
            PinCryptoHelper.generateShuffledDigits()
        } else {
            listOf(1, 2, 3, 4, 5, 6, 7, 8, 9, 0)
        }
    }

    fun switchToKidsMode() {
        viewModelScope.launch {
            repository.switchToKidsMode(resetIfLocked = false)
            _statusBannerMessage.value = "Đã chuyển về Chế độ Trẻ em (Giới hạn ${guardState.value.watchLimitMinutes}p & khóa sau 21:00)"
        }
    }

    fun setDeviceRole(role: DeviceRole) {
        viewModelScope.launch {
            repository.setDeviceRole(role)
            _statusBannerMessage.value = if (role == DeviceRole.PARENT_REMOTE) {
                "Đã đặt máy này làm Điện thoại Điều khiển TV (không ngắt mạng)"
            } else {
                "Đã đặt máy này làm Thiết bị Trẻ em được bảo vệ"
            }
        }
    }

    fun setWatchAndBreakMinutes(watchMinutes: Int, breakMinutes: Int) {
        viewModelScope.launch {
            repository.setWatchAndBreakMinutes(watchMinutes, breakMinutes)
            _statusBannerMessage.value = "Đã lưu chu kỳ: xem ${watchMinutes}p • nghỉ ${breakMinutes}p"
        }
    }

    fun togglePaused() {
        viewModelScope.launch {
            repository.toggleKidsTimerPaused()
        }
    }

    fun setShuffledKeypadEnabled(enabled: Boolean) {
        viewModelScope.launch {
            repository.setShuffledKeypadEnabled(enabled)
        }
    }

    fun setLockToKidsOnBoot(enabled: Boolean) {
        viewModelScope.launch {
            repository.setLockToKidsOnBoot(enabled)
        }
    }

    fun setAutoSleepOnLockout(enabled: Boolean) {
        viewModelScope.launch {
            repository.setAutoSleepOnLockout(enabled)
        }
    }

    fun setRequirePinForPairedPhone(enabled: Boolean) {
        viewModelScope.launch {
            repository.setRequirePinForPairedPhone(enabled)
        }
    }

    fun setTvServerEnabled(enabled: Boolean) {
        viewModelScope.launch {
            repository.setTvServerEnabled(enabled)
        }
    }

    fun setParentOwnerName(name: String) {
        viewModelScope.launch {
            repository.setParentOwnerName(name)
            _statusBannerMessage.value = "Đã lưu tên Phụ huynh: ${name.trim().ifEmpty { "Hội Nguyễn" }}"
        }
    }

    fun lockParentPanel() {
        viewModelScope.launch {
            repository.lockParentPanel()
        }
    }

    override fun onCleared() {
        discoveryJob?.cancel()
        pollingJob?.cancel()
        super.onCleared()
    }

    companion object {
        const val TV_KEY_DEBOUNCE_MS = 90L
    }
}

internal fun shouldAutoDismissPinModal(modal: PinModalState, state: GuardState): Boolean {
    return state.isTvDevice &&
        modal.isVisible &&
        !modal.isRemoteVerification &&
        modal.openedWhileLockedOut &&
        (modal.action == PinAction.VERIFY_TO_FAMILY || modal.action == PinAction.VERIFY_WAKE_LOCAL_TV) &&
        !state.isKidsLockedOut &&
        !state.isTvStandbyBlackout
}

