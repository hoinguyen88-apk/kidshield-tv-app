package com.example.remote

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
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
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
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
    private val context: Context,
    private val repository: WatchGuardRepository
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var serverSocket: ServerSocket? = null
    private var udpSocket: DatagramSocket? = null
    private var acceptJob: Job? = null
    private var udpJob: Job? = null
    private var nsdManager: NsdManager? = null
    private var registrationListener: NsdManager.RegistrationListener? = null
    private var multicastLock: WifiManager.MulticastLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var lastRegisteredIp: String? = null
    private var lastAnnouncedPort: Int = DEFAULT_PORT
    private val refreshLock = Any()

    @Volatile
    var listeningPort: Int = DEFAULT_PORT
        private set

    @Volatile
    var isRunning: Boolean = false
        private set

    fun start() {
        if (isRunning) return
        isRunning = true
        acquireMulticastLock()
        acquireWifiLock()
        registerWifiNetworkMonitor()
        acceptJob = scope.launch {
            try {
                val socket = bindHttpServerSocketWithRetry()
                serverSocket = socket
                listeningPort = socket.localPort
                lastAnnouncedPort = listeningPort
                lastRegisteredIp = getLocalIpv4Address()
                repository.updateServerPort(listeningPort)
                registerNsdService(listeningPort)
                startUdpDiscoveryResponder(listeningPort)

                while (isActive && !socket.isClosed) {
                    val client = socket.accept()
                    launch { handleClient(client) }
                }
            } catch (_: Exception) {
                // Socket closed cleanly on stop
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
        acquireMulticastLock()
        acquireWifiLock()
        val currentIp = getLocalIpv4Address()
        val ipChanged = !currentIp.isNullOrBlank() && currentIp != lastRegisteredIp
        if (udpJob?.isActive != true || udpSocket?.isClosed == true) {
            startUdpDiscoveryResponder(listeningPort)
        }
        if (ipChanged || registrationListener == null || lastAnnouncedPort != listeningPort) {
            lastRegisteredIp = currentIp
            lastAnnouncedPort = listeningPort
            repository.updateServerPort(listeningPort)
            reregisterNsdService(listeningPort)
        }
    }

    fun refreshNetworkState() {
        if (!isRunning) {
            start()
            return
        }
        synchronized(refreshLock) {
            acquireMulticastLock()
            acquireWifiLock()
            lastRegisteredIp = getLocalIpv4Address()
            lastAnnouncedPort = listeningPort
            repository.updateServerPort(listeningPort)
            reregisterNsdService(listeningPort)
            startUdpDiscoveryResponder(listeningPort)
        }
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
        lastRegisteredIp = null
        unregisterWifiNetworkMonitor()
        unregisterNsdService()
        releaseWifiLock()
        releaseMulticastLock()
        acceptJob?.cancel()
        acceptJob = null
        udpJob?.cancel()
        udpJob = null
        runCatching { serverSocket?.close() }
        serverSocket = null
        runCatching { udpSocket?.close() }
        udpSocket = null
    }

    private fun acquireMulticastLock() {
        runCatching {
            if (multicastLock == null) {
                val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
                multicastLock = wm?.createMulticastLock("kidshield_tv_server_multicast")?.apply {
                    setReferenceCounted(false)
                }
            }
            if (multicastLock?.isHeld != true) {
                multicastLock?.acquire()
            }
        }
    }

    private fun releaseMulticastLock() {
        runCatching {
            if (multicastLock?.isHeld == true) {
                multicastLock?.release()
            }
        }
    }

    private fun acquireWifiLock() {
        runCatching {
            if (wifiLock == null) {
                val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
                @Suppress("DEPRECATION")
                val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                } else {
                    WifiManager.WIFI_MODE_FULL_HIGH_PERF
                }
                wifiLock = wm?.createWifiLock(mode, "kidshield_tv_server_wifi")?.apply {
                    setReferenceCounted(false)
                }
            }
            if (wifiLock?.isHeld != true) {
                wifiLock?.acquire()
            }
        }
    }

    private fun releaseWifiLock() {
        runCatching {
            if (wifiLock?.isHeld == true) {
                wifiLock?.release()
            }
        }
    }

    private fun registerWifiNetworkMonitor() {
        if (networkCallback != null) return
        val cm = context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return
        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .addTransportType(NetworkCapabilities.TRANSPORT_ETHERNET)
            .build()
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                if (!isRunning) return
                refreshNetworkState()
            }

            override fun onLinkPropertiesChanged(network: Network, linkProperties: android.net.LinkProperties) {
                if (!isRunning) return
                val currentIp = getLocalIpv4Address()
                if (!currentIp.isNullOrBlank() && currentIp != lastRegisteredIp) {
                    refreshNetworkState()
                } else {
                    repository.updateServerPort(listeningPort)
                }
            }

            override fun onLost(network: Network) {
                if (!isRunning) return
                lastRegisteredIp = null
                unregisterNsdService()
            }
        }
        networkCallback = cb
        runCatching { cm.registerNetworkCallback(request, cb) }
    }

    private fun unregisterWifiNetworkMonitor() {
        val cb = networkCallback ?: return
        networkCallback = null
        val cm = context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        runCatching { cm?.unregisterNetworkCallback(cb) }
    }

    private fun startUdpDiscoveryResponder(httpPort: Int) {
        udpJob?.cancel()
        runCatching { udpSocket?.close() }
        udpSocket = null
        udpJob = scope.launch {
            while (isActive && isRunning) {
                try {
                    var sock: DatagramSocket? = null
                    repeat(5) { attempt ->
                        sock = runCatching {
                            DatagramSocket(null).apply {
                                reuseAddress = true
                                broadcast = true
                                bind(InetSocketAddress(DISCOVERY_PORT))
                            }
                        }.getOrNull()
                        if (sock != null) return@repeat
                        if (attempt < 4) delay(250L)
                    }
                    val boundSock = sock
                    if (boundSock == null) {
                        delay(1000L)
                        continue
                    }
                    udpSocket = boundSock
                    val buffer = ByteArray(256)
                    while (isActive && isRunning && !boundSock.isClosed) {
                        val packet = DatagramPacket(buffer, buffer.size)
                        boundSock.receive(packet)
                        val msg = String(packet.data, 0, packet.length, Charsets.UTF_8).trim()
                        val isDiscover = msg == DISCOVERY_MAGIC
                        val isPairLookup = msg.startsWith(PAIR_LOOKUP_PREFIX) &&
                            msg.removePrefix(PAIR_LOOKUP_PREFIX) == repository.getPairingCode()

                        if (isDiscover || isPairLookup) {
                            val replyPayload = JSONObject().apply {
                                put("app", "KidShieldTV")
                                put("deviceName", "${Build.MANUFACTURER} ${Build.MODEL}".trim())
                                put("port", httpPort)
                                put("mode", repository.guardState.value.activeMode.name)
                                if (isPairLookup) {
                                    put("paired", true)
                                }
                            }.toString().toByteArray(Charsets.UTF_8)
                            val replyPacket = DatagramPacket(
                                replyPayload,
                                replyPayload.size,
                                packet.address,
                                packet.port
                            )
                            runCatching { boundSock.send(replyPacket) }
                        }
                    }
                } catch (_: Exception) {
                    // Socket dropped during TV sleep or Wi-Fi transition -> retry if still running
                } finally {
                    runCatching { udpSocket?.close() }
                    udpSocket = null
                }
                if (isActive && isRunning) {
                    delay(1000L)
                }
            }
        }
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
                    val key = line!!.substring(0, colon).trim().lowercase()
                    val value = line!!.substring(colon + 1).trim()
                    headers[key] = value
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
            } else {
                ""
            }

            val (statusCode, jsonResponse) = when {
                method == "GET" && path == "/api/status" -> {
                    200 to buildStatusJson()
                }
                method == "GET" && path == "/api/report" -> {
                    val token = headers["x-kidshield-token"].orEmpty()
                    val pin = headers["x-kidshield-pin"].orEmpty()
                    val authorizedByToken = !repository.guardState.value.requirePinForPairedPhone &&
                        repository.isValidPairToken(token)
                    if (authorizedByToken) {
                        200 to buildReportJson()
                    } else {
                        when (val verify = repository.verifyPin(pin)) {
                            is PinVerifyResult.Success -> 200 to buildReportJson()
                            is PinVerifyResult.Cooldown -> 429 to errorJson("Đang tạm khóa ${verify.secondsRemaining}s do nhập sai nhiều lần")
                            PinVerifyResult.NotConfigured -> 400 to errorJson("TV chưa thiết lập mã PIN 8 số")
                            is PinVerifyResult.WrongPin -> 401 to errorJson("Sai mã PIN 8 số (còn ${verify.remainingAttemptsBeforeCooldown} lần)")
                        }
                    }
                }
                method == "POST" && path == "/api/pair" -> {
                    handlePair(bodyStr)
                }
                method == "POST" && path == "/api/command" -> {
                    handleCommand(bodyStr)
                }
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

    private fun handlePair(bodyStr: String): Pair<Int, JSONObject> {
        val json = runCatching { JSONObject(bodyStr) }.getOrNull()
            ?: return 400 to errorJson("Dữ liệu ghép nối không hợp lệ")
        val code = json.optString("code", "").trim()
        if (code.length != 6 || code != repository.getPairingCode()) {
            return 401 to errorJson("Mã ghép nối 6 số không đúng")
        }
        val token = repository.getOrEnsurePairToken()
        return 200 to JSONObject().apply {
            put("ok", true)
            put("pairToken", token)
            put("status", buildStatusJson())
        }
    }

    private suspend fun handleCommand(bodyStr: String): Pair<Int, JSONObject> {
        val json = runCatching { JSONObject(bodyStr) }.getOrNull()
            ?: return 400 to errorJson("Dữ liệu yêu cầu không hợp lệ")

        val pin = json.optString("pin", "")
        val pairToken = json.optString("pairToken", "")
        val actionName = json.optString("action", "")
        val action = runCatching { RemoteCommandAction.valueOf(actionName) }.getOrNull()
            ?: return 400 to errorJson("Lệnh điều khiển không hợp lệ")

        val isValidPairedCaller = repository.isValidPairToken(pairToken)
        val authorizedByPairToken = !repository.guardState.value.requirePinForPairedPhone && isValidPairedCaller

        val requiresPinCheck = when (action) {
            RemoteCommandAction.RESET_PIN -> false
            RemoteCommandAction.POWER_OFF_TV -> false
            RemoteCommandAction.VERIFY_PIN_ONLY -> true
            RemoteCommandAction.SET_REQUIRE_PIN_FOR_PHONE -> {
                val wantEnabled = json.optBoolean("enabled", true)
                !wantEnabled || !authorizedByPairToken || pin.isNotEmpty()
            }
            else -> !authorizedByPairToken || pin.isNotEmpty()
        }

        if (action == RemoteCommandAction.RESET_PIN) {
            if (!isValidPairedCaller) {
                return 401 to errorJson("Chỉ điện thoại đã ghép nối QR/6 số với TV mới được đặt lại mã PIN")
            }
            if (!PinCryptoHelper.isValidPinFormat(pin)) {
                return 400 to errorJson("Mã PIN mới phải gồm đúng 8 chữ số")
            }
        } else if (requiresPinCheck) {
            when (val verify = repository.verifyPin(pin)) {
                is PinVerifyResult.Success -> Unit
                is PinVerifyResult.Cooldown -> return 429 to errorJson("Đang tạm khóa ${verify.secondsRemaining}s do nhập sai PIN")
                PinVerifyResult.NotConfigured -> return 400 to errorJson("TV chưa thiết lập mã PIN 8 số")
                is PinVerifyResult.WrongPin -> return 401 to errorJson("Sai mã PIN 8 số (còn ${verify.remainingAttemptsBeforeCooldown} lần)")
            }
        }

        val message = when (action) {
            RemoteCommandAction.SWITCH_FAMILY -> {
                repository.switchToFamilyMode()
                "TV đã chuyển sang Chế độ Gia đình — Mở toàn bộ mạng"
            }
            RemoteCommandAction.SWITCH_KIDS -> {
                repository.switchToKidsMode(resetIfLocked = true)
                val updated = repository.guardState.value
                if (updated.lockReason == LockReason.BEDTIME_CURFEW) {
                    "Đã bật Chế độ Trẻ em nhưng hiện đang trong giờ giới nghiêm 21:00–06:00 (hãy chuyển Gia đình nếu muốn mở lúc này)"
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
                val hwSleep = repository.turnOffTvRemotely()
                if (hwSleep) {
                    "Đã tắt màn hình TV (chế độ ngủ), đè thông báo khóa, tắt tiếng và ngắt mạng"
                } else {
                    "Đã ngắt mạng, tắt tiếng và đè thông báo khóa trên TV (như khi hết giờ xem)"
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
                val ok = repository.setupPin(pin, source = "Đặt lại từ Điện thoại")
                if (!ok) {
                    return 400 to errorJson("Không thể lưu mã PIN mới lên TV")
                }
                "Đã đặt lại mã PIN 8 số mới cho TV thành công"
            }
            RemoteCommandAction.VERIFY_PIN_ONLY -> {
                "Mã PIN 8 số chính xác! Đã đối chiếu khớp với TV."
            }
            RemoteCommandAction.SET_REQUIRE_PIN_FOR_PHONE -> {
                val wantEnabled = json.optBoolean("enabled", true)
                repository.setRequirePinForPairedPhone(wantEnabled)
                if (wantEnabled) {
                    "Đã bật: Điện thoại phải nhập PIN 8 số khi đổi chế độ TV"
                } else {
                    "Đã tắt: Điện thoại đã ghép nối đổi chế độ 1 chạm"
                }
            }
        }

        return 200 to JSONObject().apply {
            put("ok", true)
            put("message", message)
            put("status", buildStatusJson())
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

    private fun reregisterNsdService(port: Int) {
        unregisterNsdService()
        registerNsdService(port)
    }

    private fun registerNsdService(port: Int) {
        try {
            val manager = context.getSystemService(Context.NSD_SERVICE) as? NsdManager ?: return
            nsdManager = manager
            val serviceInfo = NsdServiceInfo().apply {
                serviceName = "KidShieldTV-${Build.MODEL.take(18)}"
                serviceType = SERVICE_TYPE
                setPort(port)
            }
            val listener = object : NsdManager.RegistrationListener {
                override fun onServiceRegistered(info: NsdServiceInfo) = Unit
                override fun onRegistrationFailed(info: NsdServiceInfo, errorCode: Int) {
                    registrationListener = null
                }
                override fun onServiceUnregistered(info: NsdServiceInfo) {
                    registrationListener = null
                }
                override fun onUnregistrationFailed(info: NsdServiceInfo, errorCode: Int) {
                    registrationListener = null
                }
            }
            registrationListener = listener
            manager.registerService(serviceInfo, NsdManager.PROTOCOL_DNS_SD, listener)
        } catch (_: Exception) {
            registrationListener = null
        }
    }

    private fun unregisterNsdService() {
        try {
            registrationListener?.let { listener ->
                nsdManager?.unregisterService(listener)
            }
        } catch (_: Exception) {
        } finally {
            registrationListener = null
        }
    }

    companion object {
        const val DEFAULT_PORT = 8745
        const val DISCOVERY_PORT = 8746
        const val DISCOVERY_MAGIC = "KIDSHIELD_DISCOVER"
        const val PAIR_LOOKUP_PREFIX = "KIDSHIELD_PAIR_LOOKUP|"
        const val SERVICE_TYPE = "_kidshield._tcp."

        fun getLocalIpv4Address(): String? {
            return getLanIpv4Addresses().firstOrNull()
        }

        fun getLanIpv4Addresses(): List<String> {
            return try {
                val interfaces = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
                val candidates = mutableListOf<Pair<Int, String>>()
                for (iface in interfaces) {
                    val isUp = runCatching { iface.isUp && !iface.isLoopback && !iface.isPointToPoint }.getOrDefault(false)
                    if (!isUp) continue
                    val name = iface.name.orEmpty().lowercase()
                    if (name.startsWith("tun") ||
                        name.startsWith("tap") ||
                        name.startsWith("ppp") ||
                        name.startsWith("rmnet") ||
                        name.startsWith("ccmni") ||
                        name.startsWith("clat") ||
                        name.startsWith("v4-") ||
                        name.startsWith("wwan") ||
                        name.startsWith("epdg") ||
                        name.startsWith("ipsec") ||
                        name.startsWith("wg") ||
                        name.startsWith("p2p") ||
                        name.startsWith("dummy")
                    ) {
                        continue
                    }
                    val priority = when {
                        name.startsWith("wlan") || name.startsWith("eth") || name.startsWith("en") -> 0
                        name.startsWith("ap") || name.startsWith("swlan") -> 1
                        else -> 2
                    }
                    for (addr in iface.inetAddresses.toList()) {
                        if (addr is Inet4Address && !addr.isLoopbackAddress && !addr.isLinkLocalAddress) {
                            val ip = addr.hostAddress ?: continue
                            if (ip.startsWith("10.88.")) continue
                            val sitePriority = if (addr.isSiteLocalAddress) priority else priority + 10
                            candidates.add(sitePriority to ip)
                        }
                    }
                }
                candidates.sortedBy { it.first }.map { it.second }.distinct()
            } catch (_: Exception) {
                emptyList()
            }
        }
    }
}
