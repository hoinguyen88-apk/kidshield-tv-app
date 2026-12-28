package com.example.remote

import android.content.Context
import android.os.Build
import com.example.BuildConfig
import com.example.data.model.LockReason
import com.example.data.model.PinVerifyResult
import com.example.data.model.WatchMode
import com.example.data.repository.WatchGuardRepository
import com.example.data.security.PinCryptoHelper
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

class TvRemoteServer(
    context: Context,
    private val repository: WatchGuardRepository
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var serverSocket: ServerSocket? = null
    private var acceptJob: Job? = null

    @Volatile
    var listeningPort: Int = DEFAULT_PORT
        private set

    @Volatile
    var isRunning: Boolean = false
        private set

    private val discoveryResponder = TvDiscoveryResponder(
        context = context,
        repository = repository,
        scope = scope,
        isServerRunning = { isRunning },
        listeningPortProvider = { listeningPort }
    )

    fun start() {
        if (isRunning) return
        isRunning = true
        acceptJob = scope.launch {
            try {
                val socket = bindHttpServerSocketWithRetry()
                serverSocket = socket
                listeningPort = socket.localPort
                repository.updateServerPort(listeningPort)
                discoveryResponder.start(listeningPort)

                while (isActive && !socket.isClosed) {
                    val client = socket.accept()
                    launch { runCatching { handleClient(client) } }
                }
            } catch (_: Exception) {
                // Closed cleanly on stop
            } finally {
                isRunning = false
            }
        }
    }

    fun ensureHealthy() {
        if (!isRunning) {
            start()
            return
        }
        discoveryResponder.ensureHealthy()
    }

    fun refreshNetworkState() {
        if (!isRunning) {
            start()
            return
        }
        discoveryResponder.refreshNetworkState()
    }

    private suspend fun bindHttpServerSocketWithRetry(): ServerSocket {
        repeat(10) { attempt ->
            val bound = runCatching {
                ServerSocket().apply {
                    reuseAddress = true
                    bind(InetSocketAddress(DEFAULT_PORT))
                }
            }.getOrNull()
            if (bound != null) return bound
            if (attempt < 9) delay(300L)
        }
        return ServerSocket(0)
    }

    fun stop() {
        isRunning = false
        discoveryResponder.stop()
        acceptJob?.cancel()
        acceptJob = null
        runCatching { serverSocket?.close() }
        serverSocket = null
    }

    private suspend fun handleClient(socket: Socket) {
        socket.use { client ->
            client.soTimeout = 5000
            val reader = BufferedReader(InputStreamReader(client.getInputStream(), Charsets.UTF_8))
            val writer = OutputStreamWriter(client.getOutputStream(), Charsets.UTF_8)

            val requestLine = reader.readLine() ?: return
            val parts = requestLine.split(" ")
            if (parts.size < 2) return
            val method = parts[0].uppercase()
            val path = parts[1]

            val headers = mutableMapOf<String, String>()
            var line: String?
            while (reader.readLine().also { line = it } != null) {
                if (line.isNullOrEmpty()) break
                val colon = line!!.indexOf(':')
                if (colon > 0) {
                    headers[line!!.substring(0, colon).trim().lowercase()] = line!!.substring(colon + 1).trim()
                }
            }

            val contentLength = headers["content-length"]?.toIntOrNull()?.coerceIn(0, 16_384) ?: 0
            val bodyStr = if (contentLength > 0) {
                val buf = CharArray(contentLength)
                var readTotal = 0
                while (readTotal < contentLength) {
                    val r = reader.read(buf, readTotal, contentLength - readTotal)
                    if (r <= 0) break
                    readTotal += r
                }
                String(buf, 0, readTotal)
            } else ""

            val (statusCode, jsonResponse) = when {
                method == "GET" && path == "/api/status" -> 200 to buildStatusJson()
                method == "GET" && path == "/api/report" -> handleReport(headers)
                method == "POST" && path == "/api/pair" -> handlePair(bodyStr)
                method == "POST" && path == "/api/command" -> handleCommand(bodyStr)
                else -> 404 to errorJson("Không tìm thấy endpoint")
            }

            val payload = jsonResponse.toString()
            val statusText = when (statusCode) {
                200 -> "OK"
                400 -> "Bad Request"
                401 -> "Unauthorized"
                429 -> "Too Many Requests"
                else -> "Not Found"
            }
            writer.write("HTTP/1.1 $statusCode $statusText\r\n")
            writer.write("Content-Type: application/json; charset=utf-8\r\n")
            writer.write("Content-Length: ${payload.toByteArray(Charsets.UTF_8).size}\r\n")
            writer.write("Connection: close\r\n\r\n")
            writer.write(payload)
            writer.flush()
        }
    }

    private suspend fun handleReport(headers: Map<String, String>): Pair<Int, JSONObject> {
        val token = headers["x-kidshield-token"].orEmpty()
        val pin = headers["x-kidshield-pin"].orEmpty()
        val authorizedByToken = !repository.guardState.value.requirePinForPairedPhone &&
            repository.isValidPairToken(token)
        if (authorizedByToken) return 200 to buildReportJson()
        return when (val verify = repository.verifyPin(pin)) {
            is PinVerifyResult.Success -> 200 to buildReportJson()
            is PinVerifyResult.Cooldown -> 429 to errorJson("Đang tạm khóa ${verify.secondsRemaining}s do nhập sai nhiều lần")
            PinVerifyResult.NotConfigured -> 400 to errorJson("TV chưa thiết lập mã PIN 8 số")
            is PinVerifyResult.WrongPin -> 401 to errorJson("Sai mã PIN 8 số (còn ${verify.remainingAttemptsBeforeCooldown} lần)")
        }
    }

    private fun handlePair(bodyStr: String): Pair<Int, JSONObject> {
        val json = runCatching { JSONObject(bodyStr) }.getOrNull()
            ?: return 400 to errorJson("Dữ liệu ghép nối không hợp lệ")
        val code = json.optString("code", "").trim()
        if (code.length != 6 || code != repository.getPairingCode()) {
            return 401 to errorJson("Mã ghép nối 6 số không đúng")
        }
        return 200 to JSONObject().apply {
            put("ok", true)
            put("pairToken", repository.getOrEnsurePairToken())
            put("status", buildStatusJson())
        }
    }

    private suspend fun handleCommand(bodyStr: String): Pair<Int, JSONObject> {
        val json = runCatching { JSONObject(bodyStr) }.getOrNull()
            ?: return 400 to errorJson("Dữ liệu yêu cầu không hợp lệ")
        val pin = json.optString("pin", "")
        val pairToken = json.optString("pairToken", "")
        val action = runCatching { RemoteCommandAction.valueOf(json.optString("action", "")) }.getOrNull()
            ?: return 400 to errorJson("Lệnh điều khiển không hợp lệ")

        val isValidPairedCaller = repository.isValidPairToken(pairToken)
        val authorizedByPairToken = !repository.guardState.value.requirePinForPairedPhone && isValidPairedCaller
        val requiresPinCheck = when (action) {
            RemoteCommandAction.RESET_PIN, RemoteCommandAction.POWER_OFF_TV -> false
            RemoteCommandAction.SEND_MESSAGE -> !isValidPairedCaller || pin.isNotEmpty()
            RemoteCommandAction.VERIFY_PIN_ONLY -> true
            RemoteCommandAction.SET_REQUIRE_PIN_FOR_PHONE -> !json.optBoolean("enabled", true) || !authorizedByPairToken || pin.isNotEmpty()
            else -> !authorizedByPairToken || pin.isNotEmpty()
        }

        if (action == RemoteCommandAction.RESET_PIN) {
            if (!isValidPairedCaller) return 401 to errorJson("Chỉ điện thoại đã ghép nối QR/6 số với TV mới được đặt lại mã PIN")
            if (!PinCryptoHelper.isValidPinFormat(pin)) return 400 to errorJson("Mã PIN mới phải gồm đúng 8 chữ số")
        } else if (requiresPinCheck) {
            when (val verify = repository.verifyPin(pin)) {
                is PinVerifyResult.Success -> Unit
                is PinVerifyResult.Cooldown -> return 429 to errorJson("Đang tạm khóa ${verify.secondsRemaining}s do nhập sai PIN")
                PinVerifyResult.NotConfigured -> return 400 to errorJson("TV chưa thiết lập mã PIN 8 số")
                is PinVerifyResult.WrongPin -> return 401 to errorJson("Sai mã PIN 8 số (còn ${verify.remainingAttemptsBeforeCooldown} lần)")
            }
        }

        val message = executeCommandAction(action, pin, json)
            ?: return 400 to errorJson(
                if (action == RemoteCommandAction.SEND_MESSAGE) {
                    "Nội dung lời nhắn trống hoặc thiết bị không phải TV Trẻ em"
                } else {
                    "Không thể lưu mã PIN mới lên TV"
                }
            )
        return 200 to JSONObject().apply {
            put("ok", true)
            put("message", message)
            put("status", buildStatusJson())
        }
    }

    private suspend fun executeCommandAction(action: RemoteCommandAction, pin: String, json: JSONObject): String? {
        return when (action) {
            RemoteCommandAction.SWITCH_FAMILY -> {
                repository.switchToFamilyMode()
                "TV đã chuyển sang Chế độ Gia đình — Mở toàn bộ mạng"
            }
            RemoteCommandAction.SWITCH_KIDS -> {
                repository.switchToKidsMode(resetIfLocked = true)
                val updated = repository.guardState.value
                if (updated.lockReason == LockReason.BEDTIME_CURFEW) {
                    "Đã bật Chế độ Trẻ em nhưng hiện đang trong giờ giới nghiêm 21:00–06:00"
                } else {
                    "TV đã bật Chế độ Trẻ em & mở lại mạng (${updated.watchLimitMinutes} phút)"
                }
            }
            RemoteCommandAction.GRANT_1H -> {
                repository.grantNewKidsOneHourSession()
                val updated = repository.guardState.value
                if (updated.lockReason == LockReason.BEDTIME_CURFEW) {
                    "Hiện đang trong khung giờ ngủ 21:00–06:00 — hãy chọn Chế độ Gia đình nếu cần mở TV ngay"
                } else {
                    "Đã mở lại mạng & cấp phiên ${updated.watchLimitMinutes} phút mới cho Trẻ em trên TV"
                }
            }
            RemoteCommandAction.TOGGLE_PAUSE -> {
                repository.toggleKidsTimerPaused()
                "Đã cập nhật trạng thái tạm dừng trên TV"
            }
            RemoteCommandAction.POWER_OFF_TV -> {
                if (repository.turnOffTvRemotely()) {
                    "Đã tắt màn hình TV (chế độ ngủ), đè thông báo khóa, tắt tiếng và ngắt mạng"
                } else {
                    "Đã ngắt mạng, tắt tiếng và đè thông báo khóa trên TV"
                }
            }
            RemoteCommandAction.WAKE_TV -> {
                repository.wakeTvFromStandby()
                val updated = repository.guardState.value
                if (updated.activeMode == WatchMode.KIDS && updated.lockReason == LockReason.BEDTIME_CURFEW) {
                    "Đã mở lại từ trạng thái tắt (TV vẫn khóa đêm 21:00–06:00)"
                } else {
                    "Đã mở lại TV và kết nối mạng"
                }
            }
            RemoteCommandAction.RESET_PIN -> {
                if (!repository.setupPin(pin, source = "Đặt lại từ Điện thoại")) return null
                "Đã đặt lại mã PIN 8 số mới cho TV thành công"
            }
            RemoteCommandAction.VERIFY_PIN_ONLY -> "Mã PIN 8 số chính xác! Đã đối chiếu khớp với TV."
            RemoteCommandAction.SET_REQUIRE_PIN_FOR_PHONE -> {
                val wantEnabled = json.optBoolean("enabled", true)
                repository.setRequirePinForPairedPhone(wantEnabled)
                if (wantEnabled) "Đã bật: Điện thoại phải nhập PIN 8 số khi đổi chế độ TV"
                else "Đã tắt: Điện thoại đã ghép nối đổi chế độ 1 chạm"
            }
            RemoteCommandAction.SEND_MESSAGE -> {
                val cleaned = WatchGuardRepository.sanitizeParentMessage(json.optString("message", ""))
                if (cleaned.isEmpty() || !repository.showParentMessage(cleaned)) return null
                "Đã gửi lời nhắn lên màn hình TV (hiển thị 20 giây)"
            }
        }
    }

    private fun buildStatusJson(): JSONObject {
        val state = repository.guardState.value
        val report = repository.getWeeklyReportSnapshot()
        return JSONObject().apply {
            put("app", "KidShieldTV")
            put("deviceName", "${Build.MANUFACTURER} ${Build.MODEL}".trim())
            put("activeMode", state.activeMode.name)
            put("isPinConfigured", state.isPinConfigured)
            put("kidsRemainingSeconds", state.kidsRemainingSeconds)
            put("effectiveRemainingSeconds", state.effectiveRemainingSeconds)
            put("breakRemainingSeconds", state.breakRemainingSeconds)
            put("watchLimitMinutes", state.watchLimitMinutes)
            put("breakDurationMinutes", state.breakDurationMinutes)
            put("isKidsLockedOut", state.isKidsLockedOut)
            put("lockReason", state.lockReason.name)
            put("isTimerPaused", state.isTimerPaused)
            put("isNetworkBlocked", state.isNetworkBlocked)
            put("currentClockFormatted", state.currentClockFormatted)
            put("secondsUntilCurfew", state.secondsUntilCurfew)
            put("weeklyKidsMinutes", report.totalKidsSeconds / 60)
            put("weeklyFamilyMinutes", report.totalFamilySeconds / 60)
            put("weeklyBlockEvents", report.totalBlockEvents)
            put("isDeviceAdminActive", state.isDeviceAdminActive)
            put("isOverlayPermissionGranted", state.isOverlayPermissionGranted)
            put("isTvStandbyBlackout", state.isTvStandbyBlackout)
            put("requirePinForPairedPhone", state.requirePinForPairedPhone)
            put("pinChangeCount", state.pinChangeCount)
            put("lastPinChangedAtMillis", state.lastPinChangedAtMillis)
            put("lastPinChangedSource", state.lastPinChangedSource)
            put("appVersion", BuildConfig.VERSION_NAME)
            put("parentOwnerName", state.parentOwnerName)
        }
    }

    private fun buildReportJson(): JSONObject {
        val report = repository.getWeeklyReportSnapshot()
        val daysArr = JSONArray()
        report.days.forEach { d ->
            daysArr.put(
                JSONObject().apply {
                    put("dateKey", d.dateKey)
                    put("dayLabel", d.dayLabel)
                    put("fullDateLabel", d.fullDateLabel)
                    put("kidsMinutes", d.kidsMinutes)
                    put("familyMinutes", d.familyMinutes)
                    put("blockEventsCount", d.blockEventsCount)
                }
            )
        }
        return JSONObject().apply {
            put("totalKidsSeconds", report.totalKidsSeconds)
            put("totalFamilySeconds", report.totalFamilySeconds)
            put("totalBlockEvents", report.totalBlockEvents)
            put("avgDailyKidsMinutes", report.avgDailyKidsMinutes)
            put("days", daysArr)
        }
    }

    private fun errorJson(msg: String): JSONObject = JSONObject().apply {
        put("ok", false)
        put("error", msg)
    }

    companion object {
        const val DEFAULT_PORT = 8745
        const val DISCOVERY_PORT = 8746
        const val DISCOVERY_MAGIC = "KIDSHIELD_DISCOVER"
        const val PAIR_LOOKUP_PREFIX = "KIDSHIELD_PAIR_LOOKUP|"
        const val SERVICE_TYPE = "_kidshield._tcp."

        fun getLocalIpv4Address(): String? = LanNetworkResolver.getLocalIpv4Address()
        fun getLanIpv4Addresses(): List<String> = LanNetworkResolver.getLanIpv4Addresses()
    }
}
