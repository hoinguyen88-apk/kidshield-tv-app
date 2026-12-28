package com.example.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.KidShieldApp
import com.example.data.model.DeviceRole
import com.example.data.model.GuardState
import com.example.data.model.WeeklyReportUiState
import com.example.remote.TvRemoteClient
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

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

    private val _selectedDayIndex = MutableStateFlow(6)
    val selectedDayIndex: StateFlow<Int> = _selectedDayIndex.asStateFlow()

    private val _statusBannerMessage = MutableStateFlow<String?>(null)
    val statusBannerMessage: StateFlow<String?> = _statusBannerMessage.asStateFlow()

    private val _requestDeviceAdminEnable = MutableStateFlow(false)
    val requestDeviceAdminEnable: StateFlow<Boolean> = _requestDeviceAdminEnable.asStateFlow()

    private val _launchSystemUninstall = MutableStateFlow(false)
    val launchSystemUninstall: StateFlow<Boolean> = _launchSystemUninstall.asStateFlow()

    private val phoneRemoteController = PhoneRemoteController(
        scope = viewModelScope,
        repository = repository,
        remoteClient = remoteClient,
        onBanner = { _statusBannerMessage.value = it }
    )

    private val pinModalController = PinModalController(
        app = application,
        scope = viewModelScope,
        repository = repository,
        remoteClient = remoteClient,
        phoneRemoteController = phoneRemoteController,
        onBanner = { _statusBannerMessage.value = it },
        onRequestDeviceAdmin = { _requestDeviceAdminEnable.value = true },
        onLaunchSystemUninstall = { _launchSystemUninstall.value = true }
    )

    val phoneRemoteState: StateFlow<PhoneRemoteUiState> = phoneRemoteController.state
    val pinModalState: StateFlow<PinModalState> = pinModalController.pinModalState

    fun selectReportDay(index: Int) { _selectedDayIndex.value = index.coerceIn(0, 6) }
    fun clearStatusBanner() { _statusBannerMessage.value = null }
    fun showBannerMessage(message: String) { _statusBannerMessage.value = message }
    fun refreshVpnPermission() = repository.refreshVpnPermissionState()
    fun refreshDeviceAdmin() = repository.refreshDeviceAdminState()
    fun refreshOverlayPermission() = repository.refreshOverlayPermissionState()
    fun refreshBatteryOptimization() = repository.refreshBatteryOptimizationState()
    fun consumeDeviceAdminEnableRequest() { _requestDeviceAdminEnable.value = false }
    fun consumeSystemUninstallLaunch() { _launchSystemUninstall.value = false }
    fun triggerImmediateTick() { viewModelScope.launch { repository.onTick() } }

    fun requestToggleUninstallProtection(enable: Boolean) {
        if (!guardState.value.isTvDevice || guardState.value.deviceRole != DeviceRole.TV_GUARD) {
            _statusBannerMessage.value = "Khóa mật khẩu chống gỡ chỉ áp dụng trên TV — trên điện thoại có thể gỡ bình thường."
            return
        }
        requestPinAction(if (enable) PinAction.VERIFY_ENABLE_UNINSTALL_LOCK else PinAction.VERIFY_DISABLE_UNINSTALL_LOCK)
    }

    fun requestPinVerifiedUninstall() {
        if (!guardState.value.isTvDevice || guardState.value.deviceRole != DeviceRole.TV_GUARD) {
            _launchSystemUninstall.value = true
            return
        }
        requestPinAction(PinAction.VERIFY_UNINSTALL_APP)
    }

    // Phone remote delegates
    fun startLanTvDiscovery(forceAutoConnect: Boolean = false) = phoneRemoteController.startDiscovery(forceAutoConnect)
    fun stopLanTvDiscovery() = phoneRemoteController.stopDiscovery()
    fun updateManualHost(host: String) = phoneRemoteController.updateManualHost(host)
    fun updateManualPort(port: String) = phoneRemoteController.updateManualPort(port)
    fun updatePairingCodeInput(code: String) = phoneRemoteController.updatePairingCodeInput(code)
    fun setRemoteConnectionError(message: String) = phoneRemoteController.setConnectionError(message)
    fun connectWithPairingCode(code: String = phoneRemoteState.value.pairingCodeInput) = phoneRemoteController.connectWithPairingCode(code)
    fun connectFromQrText(rawQr: String) = phoneRemoteController.connectFromQrText(rawQr)
    fun connectToTv(host: String, port: Int, silentOnFailure: Boolean = false) = phoneRemoteController.connect(host, port, silentOnFailure)
    fun disconnectRemoteTv() = phoneRemoteController.disconnect()
    fun powerOffRemoteTvDirectly() = phoneRemoteController.powerOffTvDirectly()
    fun sendParentMessageToTv(message: String, onSent: () -> Unit = {}) = phoneRemoteController.sendParentMessageToTv(message, onSent)
    fun setRemoteRequirePinForPairedPhone(enabled: Boolean) {
        phoneRemoteController.setRequirePinForPairedPhone(enabled) {
            requestPinAction(PinAction.REMOTE_DISABLE_PIN_REQUIREMENT, forcePinPrompt = true)
        }
    }

    // PIN modal delegates
    fun requestPinAction(action: PinAction, forcePinPrompt: Boolean = false) = pinModalController.requestAction(action, forcePinPrompt)
    fun dismissPinModal() = pinModalController.dismiss()
    fun retryRemotePinSubmit() = pinModalController.retryRemoteSubmit()
    fun onPinDigitPressed(digit: Int) = pinModalController.onDigitPressed(digit)
    fun onPinBackspace() = pinModalController.onBackspace()
    fun onPinClear() = pinModalController.onClear()

    // Local guard settings delegates
    fun regeneratePairingCode() {
        viewModelScope.launch {
            repository.regeneratePairingCode()
            _statusBannerMessage.value = "Đã tạo mã ghép nối 6 số mới"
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

    fun togglePaused() { viewModelScope.launch { repository.toggleKidsTimerPaused() } }
    fun setShuffledKeypadEnabled(enabled: Boolean) { viewModelScope.launch { repository.setShuffledKeypadEnabled(enabled) } }
    fun setLockToKidsOnBoot(enabled: Boolean) { viewModelScope.launch { repository.setLockToKidsOnBoot(enabled) } }
    fun setAutoSleepOnLockout(enabled: Boolean) { viewModelScope.launch { repository.setAutoSleepOnLockout(enabled) } }
    fun setRequirePinForPairedPhone(enabled: Boolean) { viewModelScope.launch { repository.setRequirePinForPairedPhone(enabled) } }
    fun setTvServerEnabled(enabled: Boolean) { viewModelScope.launch { repository.setTvServerEnabled(enabled) } }
    fun setParentOwnerName(name: String) {
        viewModelScope.launch {
            repository.setParentOwnerName(name)
            _statusBannerMessage.value = "Đã lưu tên Phụ huynh: ${name.trim().ifEmpty { "Hội Nguyễn" }}"
        }
    }
    fun lockParentPanel() { viewModelScope.launch { repository.lockParentPanel() } }

    override fun onCleared() {
        phoneRemoteController.clear()
        super.onCleared()
    }
}
