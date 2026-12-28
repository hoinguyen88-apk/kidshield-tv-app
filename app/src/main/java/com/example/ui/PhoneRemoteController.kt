package com.example.ui

import com.example.data.model.WeeklyReportUiState
import com.example.data.repository.WatchGuardRepository
import com.example.remote.RemoteCommandAction
import com.example.remote.RemoteCommandResult
import com.example.remote.RemoteTvStatus
import com.example.remote.TvRemoteClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class PhoneRemoteController(
    private val scope: CoroutineScope,
    private val repository: WatchGuardRepository,
    private val remoteClient: TvRemoteClient,
    private val onBanner: (String) -> Unit
) {
    private val _state = MutableStateFlow(
        PhoneRemoteUiState(
            manualHost = repository.guardState.value.lastRemoteTvHost.ifBlank { remoteClient.getLocalSubnetPrefix() },
            manualPort = repository.guardState.value.lastRemoteTvPort.toString(),
            connectedPairToken = repository.guardState.value.lastRemotePairToken
        )
    )
    val state: StateFlow<PhoneRemoteUiState> = _state.asStateFlow()

    private var discoveryJob: Job? = null
    private var pollingJob: Job? = null
    private var autoConnectSuppressed: Boolean = false

    fun startDiscovery(forceAutoConnect: Boolean = false) {
        if (forceAutoConnect) autoConnectSuppressed = false
        discoveryJob?.cancel()
        val savedHost = repository.guardState.value.lastRemoteTvHost
        val savedPort = repository.guardState.value.lastRemoteTvPort
        _state.update { it.copy(isScanning = true, connectionError = if (forceAutoConnect) null else it.connectionError) }

        var connectAttemptJob: Job? = null
        if (!autoConnectSuppressed && savedHost.isNotBlank() && _state.value.connectedHost == null && !_state.value.isConnecting) {
            connectAttemptJob = connectJob(savedHost, savedPort, silentOnFailure = true)
        }

        discoveryJob = scope.launch {
            val subnetHint = withContext(Dispatchers.IO) { remoteClient.getScannedSubnetSummary() }
            val suggestedPrefix = withContext(Dispatchers.IO) { remoteClient.getLocalSubnetPrefix() }
            _state.update { cur -> cur.copy(scanDiagnosticHint = subnetHint, manualHost = cur.manualHost.ifBlank { suggestedPrefix }) }
            val timeoutGuard = launch {
                delay(20_000L)
                _state.update { it.copy(isScanning = false) }
            }
            remoteClient.discoverTvsCombined(savedHost, savedPort) {
                timeoutGuard.cancel()
                _state.update { it.copy(isScanning = false) }
            }.collect { devices ->
                _state.update { it.copy(discoveredTvs = devices) }
                val cur = _state.value
                val shouldAuto = !autoConnectSuppressed && devices.size == 1 &&
                    (cur.connectedHost == null || (forceAutoConnect && cur.connectionError != null))
                if (shouldAuto) {
                    val onlyTv = devices.first()
                    if (!cur.isConnecting || onlyTv.host != savedHost) {
                        connectAttemptJob?.cancel()
                        connectAttemptJob = connectJob(onlyTv.host, onlyTv.port, silentOnFailure = true)
                    }
                }
            }
        }
    }

    fun stopDiscovery() {
        discoveryJob?.cancel()
        discoveryJob = null
        _state.update { it.copy(isScanning = false) }
    }

    fun updateManualHost(host: String) = _state.update { it.copy(manualHost = host, connectionError = null) }
    fun updateManualPort(port: String) = _state.update { it.copy(manualPort = port.filter(Char::isDigit).take(5), connectionError = null) }
    fun updatePairingCodeInput(code: String) = _state.update { it.copy(pairingCodeInput = code.filter(Char::isDigit).take(6), connectionError = null) }
    fun setConnectionError(message: String) = _state.update { it.copy(connectionError = message) }
    fun updateRemoteStatus(status: RemoteTvStatus) = _state.update { it.copy(remoteStatus = status) }
    fun updateWeeklyReport(report: WeeklyReportUiState) = _state.update { it.copy(remoteWeeklyReport = report) }

    fun clearPairToken() {
        repository.clearLastRemotePairToken()
        _state.update { it.copy(connectedPairToken = "") }
    }

    fun connectWithPairingCode(code: String = _state.value.pairingCodeInput) {
        val cleanCode = code.filter(Char::isDigit).take(6)
        if (cleanCode.length != 6) {
            setConnectionError("Vui lòng nhập đủ 6 chữ số ghép nối trên màn hình TV")
            return
        }
        autoConnectSuppressed = false
        scope.launch {
            _state.update { it.copy(isConnecting = true, connectionError = null) }
            remoteClient.connectWithPairingCode(cleanCode).onSuccess { status ->
                onPairedConnected(status, cleanCode, "Đã ghép nối thành công với ${status.deviceName}")
            }.onFailure { err ->
                _state.update {
                    it.copy(
                        isConnecting = false,
                        connectionError = err.localizedMessage ?: "Không tìm thấy TV có mã $cleanCode trên Wi-Fi hiện tại"
                    )
                }
            }
        }
    }

    fun connectFromQrText(rawQr: String) {
        val payload = remoteClient.parseQrPairingPayload(rawQr) ?: run {
            setConnectionError("Mã QR không hợp lệ hoặc không phải mã của KidShield TV")
            return
        }
        autoConnectSuppressed = false
        scope.launch {
            _state.update { it.copy(isConnecting = true, pairingCodeInput = payload.code, connectionError = null) }
            val direct = if (payload.host.isNotBlank()) {
                remoteClient.pairWithHostAndCode(payload.host, payload.port, payload.code)
            } else {
                Result.failure(IllegalStateException("Thiếu IP trong QR"))
            }
            val finalResult = if (direct.isSuccess) direct else remoteClient.connectWithPairingCode(payload.code)
            finalResult.onSuccess { status ->
                onPairedConnected(status, payload.code, "Đã quét QR & kết nối với ${status.deviceName}")
            }.onFailure { err ->
                _state.update {
                    it.copy(
                        isConnecting = false,
                        connectionError = err.localizedMessage ?: "Không kết nối được tới TV qua mã QR. Đảm bảo ĐT và TV dùng chung Wi-Fi."
                    )
                }
            }
        }
    }

    fun connect(host: String, port: Int, silentOnFailure: Boolean = false) {
        connectJob(host, port, silentOnFailure)
    }

    private fun connectJob(host: String, port: Int, silentOnFailure: Boolean): Job? {
        val cleanHost = host.trim()
        if (cleanHost.isEmpty()) {
            if (!silentOnFailure) setConnectionError("Vui lòng nhập địa chỉ IP của TV")
            return null
        }
        autoConnectSuppressed = false
        return scope.launch {
            _state.update { it.copy(isConnecting = true, connectionError = null) }
            remoteClient.fetchStatus(cleanHost, port).onSuccess { status ->
                val keptToken = repository.guardState.value.lastRemotePairToken
                repository.saveLastRemoteTv(cleanHost, port, keptToken)
                _state.update {
                    it.copy(
                        isConnecting = false, connectedHost = cleanHost, connectedPort = port,
                        connectedPairToken = keptToken, manualHost = cleanHost, manualPort = port.toString(),
                        remoteStatus = status.copy(pairToken = keptToken), connectionError = null
                    )
                }
                startPolling(cleanHost, port)
            }.onFailure { err ->
                _state.update {
                    it.copy(
                        isConnecting = false,
                        connectionError = if (silentOnFailure) null
                        else "Không kết nối được tới $cleanHost:$port (${err.localizedMessage ?: "Kiểm tra cùng Wi-Fi"})"
                    )
                }
            }
        }
    }

    fun disconnect() {
        autoConnectSuppressed = true
        pollingJob?.cancel()
        pollingJob = null
        _state.update { it.copy(connectedHost = null, remoteStatus = null, remoteWeeklyReport = null, connectionError = null) }
    }

    fun powerOffTvDirectly() {
        val remote = _state.value
        val host = remote.connectedHost ?: run {
            val msg = "Chưa kết nối tới Xiaomi TV — hãy quét mã QR hoặc nhập mã 6 số để ghép nối trước."
            setConnectionError(msg)
            onBanner(msg)
            return
        }
        scope.launch {
            _state.update { it.copy(isConnecting = true, connectionError = null) }
            when (val res = remoteClient.sendCommand(host, remote.connectedPort, "", RemoteCommandAction.POWER_OFF_TV, remote.connectedPairToken)) {
                is RemoteCommandResult.Success -> {
                    _state.update { it.copy(isConnecting = false, remoteStatus = res.updatedStatus ?: it.remoteStatus, connectionError = null) }
                    onBanner(res.message)
                }
                is RemoteCommandResult.Failure -> _state.update { it.copy(isConnecting = false, connectionError = res.message) }
            }
        }
    }

    fun sendParentMessageToTv(rawMessage: String, onSent: () -> Unit = {}) {
        val remote = _state.value
        val host = remote.connectedHost ?: run {
            val msg = "Chưa kết nối tới TV — hãy ghép nối trước khi gửi lời nhắn."
            setConnectionError(msg)
            onBanner(msg)
            return
        }
        val cleaned = WatchGuardRepository.sanitizeParentMessage(rawMessage)
        if (cleaned.isEmpty()) {
            onBanner("Vui lòng nhập nội dung lời nhắn cho bé")
            return
        }
        if (remote.connectedPairToken.isBlank()) {
            onBanner("Hãy quét QR hoặc nhập mã 6 số để ghép nối TV trước khi gửi lời nhắn")
            return
        }
        scope.launch {
            _state.update { it.copy(isConnecting = true, connectionError = null) }
            when (
                val res = remoteClient.sendCommand(
                    host = host,
                    port = remote.connectedPort,
                    pin = "",
                    action = RemoteCommandAction.SEND_MESSAGE,
                    pairToken = remote.connectedPairToken,
                    message = cleaned
                )
            ) {
                is RemoteCommandResult.Success -> {
                    _state.update { it.copy(isConnecting = false, remoteStatus = res.updatedStatus ?: it.remoteStatus, connectionError = null) }
                    onBanner(res.message)
                    onSent()
                }
                is RemoteCommandResult.Failure -> {
                    _state.update { it.copy(isConnecting = false, connectionError = res.message) }
                    onBanner(res.message)
                }
            }
        }
    }

    fun setRequirePinForPairedPhone(enabled: Boolean, onRequirePinPrompt: () -> Unit) {
        val remote = _state.value
        val host = remote.connectedHost ?: run {
            onBanner("Chưa kết nối tới TV")
            return
        }
        if (!enabled) {
            onRequirePinPrompt()
            return
        }
        if (remote.connectedPairToken.isNotBlank() && !(remote.remoteStatus?.requirePinForPairedPhone ?: false)) {
            scope.launch {
                _state.update { it.copy(isConnecting = true, connectionError = null) }
                when (val res = remoteClient.sendCommand(host, remote.connectedPort, "", RemoteCommandAction.SET_REQUIRE_PIN_FOR_PHONE, remote.connectedPairToken, true)) {
                    is RemoteCommandResult.Success -> {
                        _state.update { it.copy(isConnecting = false, remoteStatus = res.updatedStatus ?: it.remoteStatus, connectionError = null) }
                        onBanner(res.message)
                    }
                    is RemoteCommandResult.Failure -> _state.update { it.copy(isConnecting = false, connectionError = res.message) }
                }
            }
        } else {
            onBanner("Đã bật yêu cầu PIN 8 số khi đổi chế độ từ Điện thoại")
        }
    }

    suspend fun executeWithTokenOrCheckFallback(action: PinAction): Boolean {
        val remote = _state.value
        val host = remote.connectedHost ?: run {
            onBanner("Chưa kết nối tới TV")
            return false
        }
        if (action == PinAction.REMOTE_FETCH_REPORT) {
            _state.update { it.copy(isConnecting = true) }
            val result = remoteClient.fetchWeeklyReport(host, remote.connectedPort, "", remote.connectedPairToken)
            _state.update { it.copy(isConnecting = false) }
            return result.fold(
                onSuccess = { report ->
                    _state.update { it.copy(remoteWeeklyReport = report, connectionError = null) }
                    onBanner("Đã tải báo cáo tuần từ TV")
                    false
                },
                onFailure = { true }
            )
        }
        val cmdAction = mapPinActionToRemoteCommand(action) ?: return false
        _state.update { it.copy(isConnecting = true, connectionError = null) }
        return when (val res = remoteClient.sendCommand(host, remote.connectedPort, "", cmdAction, remote.connectedPairToken)) {
            is RemoteCommandResult.Success -> {
                _state.update { it.copy(isConnecting = false, remoteStatus = res.updatedStatus ?: it.remoteStatus, connectionError = null) }
                onBanner(res.message)
                false
            }
            is RemoteCommandResult.Failure -> {
                _state.update { it.copy(isConnecting = false) }
                if (res.message.contains("PIN", ignoreCase = true) || res.message.contains("401", ignoreCase = true)) {
                    true
                } else {
                    setConnectionError(res.message)
                    false
                }
            }
        }
    }

    private fun onPairedConnected(status: RemoteTvStatus, code: String, banner: String) {
        repository.saveLastRemoteTv(status.host, status.port, status.pairToken)
        _state.update {
            it.copy(
                isConnecting = false, connectedHost = status.host, connectedPort = status.port,
                connectedPairToken = status.pairToken, manualHost = status.host, manualPort = status.port.toString(),
                pairingCodeInput = code, remoteStatus = status, connectionError = null
            )
        }
        onBanner(banner)
        startPolling(status.host, status.port)
    }

    private fun startPolling(host: String, port: Int) {
        pollingJob?.cancel()
        pollingJob = scope.launch {
            while (isActive) {
                delay(2000L)
                remoteClient.fetchStatus(host, port).onSuccess { status ->
                    _state.update { cur -> cur.copy(remoteStatus = status.copy(pairToken = cur.connectedPairToken), connectionError = null) }
                }.onFailure {
                    setConnectionError("Mất tín hiệu tạm thời từ TV ($host:$port)")
                }
            }
        }
    }

    fun clear() {
        discoveryJob?.cancel()
        pollingJob?.cancel()
    }
}
