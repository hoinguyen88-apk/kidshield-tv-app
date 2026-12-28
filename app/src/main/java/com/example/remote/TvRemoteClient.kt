package com.example.remote

import android.content.Context
import android.net.Network
import android.net.Uri
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import com.example.data.model.DailyUsagePoint
import com.example.data.model.LockReason
import com.example.data.model.WatchMode
import com.example.data.model.WeeklyReportUiState
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.URL
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject

class TvRemoteClient(private val context: Context) {

    data class QrPairingPayload(val host: String, val port: Int, val code: String)

    fun discoverTvsCombined(
        preferredHost: String? = null,
        preferredPort: Int = TvRemoteServer.DEFAULT_PORT,
        onInitialSweepDone: (() -> Unit)? = null
    ): Flow<List<DiscoveredTvDevice>> = callbackFlow {
        val manager = context.getSystemService(Context.NSD_SERVICE) as? NsdManager
        val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        val multicastLock = runCatching {
            wifiManager?.createMulticastLock("kidshield_tv_discovery")?.apply {
                setReferenceCounted(false)
                acquire()
            }
        }.getOrNull()

        val discovered = linkedMapOf<String, DiscoveredTvDevice>()
        val mapMutex = Mutex()
        val resolveMutex = Mutex()

        suspend fun addOrUpdate(device: DiscoveredTvDevice) {
            mapMutex.withLock {
                discovered["${device.host}:${device.port}"] = device
                trySend(discovered.values.toList())
            }
        }

        suspend fun resolveService(serviceInfo: NsdServiceInfo): DiscoveredTvDevice? {
            if (manager == null) return null
            return resolveMutex.withLock {
                withTimeoutOrNull(2000L) {
                    suspendCancellableCoroutine { cont ->
                        try {
                            @Suppress("DEPRECATION")
                            manager.resolveService(serviceInfo, object : NsdManager.ResolveListener {
                                override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) {
                                    if (cont.isActive) cont.resume(null)
                                }

                                override fun onServiceResolved(info: NsdServiceInfo) {
                                    val inet = info.host
                                    val host = inet?.hostAddress
                                    val isIpv4 = inet is Inet4Address || (!host.isNullOrBlank() && !host.contains(':'))
                                    val resolved = if (isIpv4 && !host.isNullOrBlank()) {
                                        DiscoveredTvDevice(info.serviceName, host, info.port, info.serviceName)
                                    } else null
                                    if (cont.isActive) cont.resume(resolved)
                                }
                            })
                        } catch (_: Exception) {
                            if (cont.isActive) cont.resume(null)
                        }
                    }
                }
            }
        }

        val discoveryListener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String) = Unit
            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                if (!serviceInfo.serviceType.contains("_kidshield")) return
                launch(Dispatchers.IO) {
                    val resolved = resolveService(serviceInfo) ?: run {
                        delay(250L)
                        resolveService(serviceInfo)
                    }
                    resolved?.let { addOrUpdate(it) }
                }
            }
            override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                launch {
                    mapMutex.withLock {
                        discovered.entries.removeAll { it.value.serviceName == serviceInfo.serviceName }
                        trySend(discovered.values.toList())
                    }
                }
            }
            override fun onDiscoveryStopped(serviceType: String) = Unit
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
        }

        if (manager != null) {
            runCatching { manager.discoverServices(TvRemoteServer.SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, discoveryListener) }
        }

        val sweepJob = launch(Dispatchers.IO) {
            try {
                val lanInfo = LanNetworkResolver.resolveActiveLanInfo(context)
                val cleanPreferred = preferredHost?.trim().orEmpty()
                coroutineScope {
                    if (cleanPreferred.isNotBlank()) {
                        launch {
                            fetchStatus(cleanPreferred, preferredPort, 1800, lanInfo.network).onSuccess { status ->
                                addOrUpdate(DiscoveredTvDevice(status.deviceName, cleanPreferred, preferredPort, status.deviceName))
                            }
                        }
                    }
                    launch { runUdpDiscoverySweep(lanInfo) { addOrUpdate(it) } }
                    launch {
                        delay(300L)
                        val selfIps = lanInfo.localIps.toSet()
                        for (prefix in lanInfo.subnetPrefixes.take(4)) {
                            if (!isActive || mapMutex.withLock { discovered.isNotEmpty() }) break
                            val sem = Semaphore(28)
                            coroutineScope {
                                (1..254).map { octet ->
                                    async {
                                        val ip = "$prefix$octet"
                                        if (!isActive || ip in selfIps) return@async
                                        sem.withPermit {
                                            if (LanNetworkResolver.probePortOpen(ip, TvRemoteServer.DEFAULT_PORT, 850, lanInfo.network)) {
                                                fetchStatus(ip, TvRemoteServer.DEFAULT_PORT, 2200, lanInfo.network).onSuccess { status ->
                                                    addOrUpdate(DiscoveredTvDevice(status.deviceName, ip, TvRemoteServer.DEFAULT_PORT, status.deviceName))
                                                }
                                            }
                                        }
                                    }
                                }.awaitAll()
                            }
                        }
                    }
                }
            } finally {
                onInitialSweepDone?.invoke()
            }
        }

        awaitClose {
            sweepJob.cancel()
            if (manager != null) runCatching { manager.stopServiceDiscovery(discoveryListener) }
            runCatching { if (multicastLock?.isHeld == true) multicastLock.release() }
        }
    }

    private suspend fun runUdpDiscoverySweep(lanInfo: LanNetworkInfo, onFound: suspend (DiscoveredTvDevice) -> Unit) {
        runCatching {
            DatagramSocket().use { sock ->
                sock.broadcast = true
                sock.soTimeout = 650
                LanNetworkResolver.bindUdpSocketToNetwork(sock, lanInfo.network)
                val magicBytes = TvRemoteServer.DISCOVERY_MAGIC.toByteArray(Charsets.UTF_8)
                repeat(3) { attempt ->
                    if (attempt > 0) delay(250L)
                    val sendSock = if (attempt == 2 && lanInfo.network != null) {
                        DatagramSocket().apply { broadcast = true; soTimeout = 650 }
                    } else sock
                    try {
                        lanInfo.broadcastTargets.forEach { target ->
                            runCatching { sendSock.send(DatagramPacket(magicBytes, magicBytes.size, target, TvRemoteServer.DISCOVERY_PORT)) }
                        }
                        val deadline = System.currentTimeMillis() + 650L
                        val buf = ByteArray(512)
                        while (System.currentTimeMillis() < deadline) {
                            val pkt = DatagramPacket(buf, buf.size)
                            try {
                                sendSock.receive(pkt)
                                val json = JSONObject(String(pkt.data, 0, pkt.length, Charsets.UTF_8))
                                if (json.optString("app") == "KidShieldTV") {
                                    val host = pkt.address?.hostAddress ?: continue
                                    val port = json.optInt("port", TvRemoteServer.DEFAULT_PORT)
                                    val label = json.optString("deviceName", "Xiaomi Google TV")
                                    onFound(DiscoveredTvDevice(label, host, port, label))
                                }
                            } catch (_: Exception) {
                                break
                            }
                        }
                    } finally {
                        if (sendSock !== sock) runCatching { sendSock.close() }
                    }
                }
            }
        }
    }

    fun getScannedSubnetSummary(): String {
        val info = LanNetworkResolver.resolveActiveLanInfo(context)
        val prefix = info.subnetPrefixes.firstOrNull()
        return when {
            info.network != null && prefix != null -> "Wi-Fi hiện tại: ${prefix}x"
            prefix != null -> "Mạng nội bộ: ${prefix}x"
            else -> "Chưa nhận diện được Wi-Fi nội bộ (hãy kiểm tra kết nối Wi-Fi)"
        }
    }

    fun getLocalSubnetPrefix(): String {
        val localIp = LanNetworkResolver.resolveActiveLanInfo(context).localIps.firstOrNull() ?: return "192.168.1."
        val prefix = localIp.substringBeforeLast('.', "")
        return if (prefix.isNotEmpty()) "$prefix." else "192.168.1."
    }

    fun parseQrPairingPayload(rawText: String): QrPairingPayload? {
        val trimmed = rawText.trim()
        if (!trimmed.startsWith("kidshield://pair")) return null
        val uri = runCatching { Uri.parse(trimmed) }.getOrNull() ?: return null
        val host = uri.getQueryParameter("host").orEmpty().trim()
        val port = uri.getQueryParameter("port")?.toIntOrNull() ?: TvRemoteServer.DEFAULT_PORT
        val code = uri.getQueryParameter("code").orEmpty().trim()
        return if (code.length == 6 && code.all { it.isDigit() }) QrPairingPayload(host, port, code) else null
    }

    suspend fun pairWithHostAndCode(host: String, port: Int, code: String, network: Network? = null): Result<RemoteTvStatus> =
        withContext(Dispatchers.IO) {
            runCatching {
                val conn = LanNetworkResolver.openLanHttpConnection(context, URL("http://$host:$port/api/pair"), network).apply {
                    requestMethod = "POST"; doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=utf-8")
                    connectTimeout = 2500; readTimeout = 2500
                }
                try {
                    OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use {
                        it.write(JSONObject().put("code", code).toString()); it.flush()
                    }
                    val respCode = conn.responseCode
                    val json = JSONObject(readResponseBody(conn, respCode >= 400))
                    if (respCode in 200..299 && json.optBoolean("ok", false)) {
                        parseStatusJson(json.getJSONObject("status"), host, port, json.optString("pairToken", ""))
                    } else throw IllegalStateException(json.optString("error", "Mã ghép nối không đúng"))
                } finally {
                    conn.disconnect()
                }
            }
        }

    suspend fun connectWithPairingCode(code: String): Result<RemoteTvStatus> = withContext(Dispatchers.IO) {
        val cleanCode = code.trim()
        if (cleanCode.length != 6 || !cleanCode.all { it.isDigit() }) {
            return@withContext Result.failure(IllegalArgumentException("Mã ghép nối phải gồm đúng 6 chữ số"))
        }
        val lanInfo = LanNetworkResolver.resolveActiveLanInfo(context)
        runCatching {
            DatagramSocket().use { sock ->
                sock.broadcast = true; sock.soTimeout = 900
                LanNetworkResolver.bindUdpSocketToNetwork(sock, lanInfo.network)
                val msgBytes = "${TvRemoteServer.PAIR_LOOKUP_PREFIX}$cleanCode".toByteArray(Charsets.UTF_8)
                repeat(2) {
                    lanInfo.broadcastTargets.forEach { addr ->
                        runCatching { sock.send(DatagramPacket(msgBytes, msgBytes.size, addr, TvRemoteServer.DISCOVERY_PORT)) }
                    }
                    val pkt = DatagramPacket(ByteArray(512), 512)
                    if (runCatching { sock.receive(pkt); true }.getOrDefault(false)) {
                        val json = runCatching { JSONObject(String(pkt.data, 0, pkt.length, Charsets.UTF_8)) }.getOrNull()
                        if (json?.optString("app") == "KidShieldTV" && json.optBoolean("paired", false)) {
                            val host = pkt.address?.hostAddress
                            val port = json.optInt("port", TvRemoteServer.DEFAULT_PORT)
                            if (!host.isNullOrBlank()) {
                                val paired = pairWithHostAndCode(host, port, cleanCode, lanInfo.network)
                                if (paired.isSuccess) return@withContext paired
                            }
                        }
                    }
                }
            }
        }
        val selfIps = lanInfo.localIps.toSet()
        for (prefix in lanInfo.subnetPrefixes.take(4)) {
            val sem = Semaphore(32)
            var matched: RemoteTvStatus? = null
            coroutineScope {
                (1..254).map { octet ->
                    async {
                        val ip = "$prefix$octet"
                        if (matched != null || ip in selfIps) return@async
                        sem.withPermit {
                            if (matched == null && LanNetworkResolver.probePortOpen(ip, TvRemoteServer.DEFAULT_PORT, 650, lanInfo.network)) {
                                pairWithHostAndCode(ip, TvRemoteServer.DEFAULT_PORT, cleanCode, lanInfo.network)
                                    .onSuccess { matched = it }
                            }
                        }
                    }
                }.awaitAll()
            }
            matched?.let { return@withContext Result.success(it) }
        }
        Result.failure(IllegalStateException("Không tìm thấy Xiaomi TV có mã $cleanCode trên Wi-Fi hiện tại"))
    }

    suspend fun fetchStatus(host: String, port: Int, timeoutMs: Int = 2500, network: Network? = null): Result<RemoteTvStatus> =
        withContext(Dispatchers.IO) {
            runCatching {
                val conn = LanNetworkResolver.openLanHttpConnection(context, URL("http://$host:$port/api/status"), network).apply {
                    requestMethod = "GET"; connectTimeout = timeoutMs; readTimeout = timeoutMs
                }
                try {
                    val code = conn.responseCode
                    val body = readResponseBody(conn, code >= 400)
                    if (code !in 200..299) throw IllegalStateException("TV trả về lỗi HTTP $code")
                    val json = JSONObject(body)
                    if (json.optString("app") != "KidShieldTV") throw IllegalStateException("Thiết bị tại $host:$port không phải KidShield TV")
                    parseStatusJson(json, host, port)
                } finally {
                    conn.disconnect()
                }
            }
        }

    suspend fun fetchWeeklyReport(host: String, port: Int, pin: String, pairToken: String = ""): Result<WeeklyReportUiState> =
        withContext(Dispatchers.IO) {
            runCatching {
                val conn = LanNetworkResolver.openLanHttpConnection(context, URL("http://$host:$port/api/report")).apply {
                    requestMethod = "GET"
                    setRequestProperty("X-KidShield-Pin", pin)
                    if (pairToken.isNotBlank()) setRequestProperty("X-KidShield-Token", pairToken)
                    connectTimeout = 3000; readTimeout = 3000
                }
                try {
                    val code = conn.responseCode
                    val json = JSONObject(readResponseBody(conn, code >= 400))
                    if (code !in 200..299) throw IllegalStateException(json.optString("error", "Không đọc được báo cáo từ TV"))
                    val arr = json.optJSONArray("days")
                    val days = buildList {
                        if (arr != null) for (i in 0 until arr.length()) {
                            val d = arr.getJSONObject(i)
                            add(DailyUsagePoint(d.optString("dateKey"), d.optString("dayLabel"), d.optString("fullDateLabel"), d.optInt("kidsMinutes"), d.optInt("familyMinutes"), d.optInt("blockEventsCount"), emptyList()))
                        }
                    }
                    WeeklyReportUiState(days, json.optInt("totalKidsSeconds"), json.optInt("totalFamilySeconds"), json.optInt("totalBlockEvents"), json.optInt("avgDailyKidsMinutes"), emptyList())
                } finally {
                    conn.disconnect()
                }
            }
        }

    suspend fun sendCommand(
        host: String, port: Int, pin: String, action: RemoteCommandAction,
        pairToken: String = "", enabled: Boolean? = null, message: String? = null
    ): RemoteCommandResult = withContext(Dispatchers.IO) {
        try {
            val conn = LanNetworkResolver.openLanHttpConnection(context, URL("http://$host:$port/api/command")).apply {
                requestMethod = "POST"; doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                connectTimeout = 5000; readTimeout = 10000
            }
            try {
                val payload = JSONObject().apply {
                    put("pin", pin)
                    if (pairToken.isNotBlank()) put("pairToken", pairToken)
                    if (enabled != null) put("enabled", enabled)
                    if (message != null) put("message", message)
                    put("action", action.name)
                }.toString()
                OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(payload); it.flush() }
                val code = conn.responseCode
                val json = JSONObject(readResponseBody(conn, code >= 400))
                if (code in 200..299 && json.optBoolean("ok", false)) {
                    val updated = json.optJSONObject("status")?.let { parseStatusJson(it, host, port, pairToken) }
                    RemoteCommandResult.Success(json.optString("message", "Đã thực hiện trên TV"), updated)
                } else RemoteCommandResult.Failure(json.optString("error", "Không thể điều khiển TV"))
            } finally {
                conn.disconnect()
            }
        } catch (e: Exception) {
            RemoteCommandResult.Failure("Không kết nối được tới TV ($host:$port): ${e.localizedMessage ?: "Kiểm tra cùng Wi-Fi"}")
        }
    }

    private fun parseStatusJson(json: JSONObject, host: String, port: Int, pairToken: String = "") = RemoteTvStatus(
        deviceName = json.optString("deviceName", "Xiaomi Google TV"),
        host = host, port = port,
        activeMode = runCatching { WatchMode.valueOf(json.optString("activeMode", WatchMode.KIDS.name)) }.getOrDefault(WatchMode.KIDS),
        isPinConfigured = json.optBoolean("isPinConfigured", true),
        kidsRemainingSeconds = json.optInt("kidsRemainingSeconds", 0),
        effectiveRemainingSeconds = json.optInt("effectiveRemainingSeconds", 0),
        breakRemainingSeconds = json.optInt("breakRemainingSeconds", 0),
        watchLimitMinutes = json.optInt("watchLimitMinutes", 60),
        breakDurationMinutes = json.optInt("breakDurationMinutes", 60),
        isKidsLockedOut = json.optBoolean("isKidsLockedOut", false),
        lockReason = runCatching { LockReason.valueOf(json.optString("lockReason", LockReason.NONE.name)) }.getOrDefault(LockReason.NONE),
        isTimerPaused = json.optBoolean("isTimerPaused", false),
        isNetworkBlocked = json.optBoolean("isNetworkBlocked", false),
        currentClockFormatted = json.optString("currentClockFormatted", "--:--"),
        secondsUntilCurfew = json.optInt("secondsUntilCurfew", 0),
        weeklyKidsMinutes = json.optInt("weeklyKidsMinutes", 0),
        weeklyFamilyMinutes = json.optInt("weeklyFamilyMinutes", 0),
        weeklyBlockEvents = json.optInt("weeklyBlockEvents", 0),
        isDeviceAdminActive = json.optBoolean("isDeviceAdminActive", false),
        isOverlayPermissionGranted = json.optBoolean("isOverlayPermissionGranted", false),
        isTvStandbyBlackout = json.optBoolean("isTvStandbyBlackout", false),
        requirePinForPairedPhone = json.optBoolean("requirePinForPairedPhone", false),
        pairToken = pairToken,
        pinChangeCount = json.optInt("pinChangeCount", 0).coerceAtLeast(0),
        lastPinChangedAtMillis = json.optLong("lastPinChangedAtMillis", 0L).coerceAtLeast(0L),
        lastPinChangedSource = json.optString("lastPinChangedSource", ""),
        tvAppVersion = json.optString("appVersion", "")
    )

    private fun readResponseBody(conn: HttpURLConnection, isError: Boolean): String {
        val stream = (if (isError) conn.errorStream ?: conn.inputStream else conn.inputStream) ?: return "{}"
        return BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { it.readText() }
    }
}
