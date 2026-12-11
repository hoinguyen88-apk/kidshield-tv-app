package com.example.remote

import android.content.Context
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
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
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

        suspend fun addOrUpdateDevice(device: DiscoveredTvDevice) {
            mapMutex.withLock {
                discovered["${device.host}:${device.port}"] = device
                trySend(discovered.values.toList())
            }
        }

        suspend fun resolveServiceSerialized(serviceInfo: NsdServiceInfo): DiscoveredTvDevice? {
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
                                    val resolvedInet = info.host
                                    val host = resolvedInet?.hostAddress
                                    val isIpv4 = resolvedInet is Inet4Address || (!host.isNullOrBlank() && !host.contains(':'))
                                    val resolved = if (isIpv4 && !host.isNullOrBlank()) {
                                        DiscoveredTvDevice(
                                            serviceName = info.serviceName,
                                            host = host,
                                            port = info.port,
                                            deviceLabel = info.serviceName
                                        )
                                    } else {
                                        null
                                    }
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

        // 1. NSD mDNS Listener
        val discoveryListener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String) = Unit

            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                if (!serviceInfo.serviceType.contains("_kidshield")) return
                launch(Dispatchers.IO) {
                    resolveServiceSerialized(serviceInfo)?.let { device ->
                        addOrUpdateDevice(device)
                    }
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
            runCatching {
                manager.discoverServices(
                    TvRemoteServer.SERVICE_TYPE,
                    NsdManager.PROTOCOL_DNS_SD,
                    discoveryListener
                )
            }
        }

        // 2. Active Discovery Sweep:
        //    (a) Saved/preferred TV IP probe
        //    (b) Fast UDP LAN broadcast across all LAN subnets
        //    (c) Gentle /24 LAN TCP port-8745 fallback (works even when routers block UDP/mDNS)
        val sweepJob = launch(Dispatchers.IO) {
            try {
                val cleanPreferred = preferredHost?.trim().orEmpty()
                if (cleanPreferred.isNotBlank()) {
                    launch {
                        fetchStatus(cleanPreferred, preferredPort, timeoutMs = 1200).onSuccess { status ->
                            addOrUpdateDevice(
                                DiscoveredTvDevice(
                                    serviceName = status.deviceName,
                                    host = cleanPreferred,
                                    port = preferredPort,
                                    deviceLabel = status.deviceName
                                )
                            )
                        }
                    }
                }

                // UDP Broadcast burst
                runCatching {
                    DatagramSocket().use { sock ->
                        sock.broadcast = true
                        sock.soTimeout = 500
                        val magicBytes = TvRemoteServer.DISCOVERY_MAGIC.toByteArray(Charsets.UTF_8)
                        val targets = buildBroadcastTargets()

                        repeat(2) { attempt ->
                            if (!isActive) return@repeat
                            if (attempt > 0) delay(300L)
                            targets.forEach { targetAddr ->
                                runCatching {
                                    sock.send(
                                        DatagramPacket(
                                            magicBytes,
                                            magicBytes.size,
                                            targetAddr,
                                            TvRemoteServer.DISCOVERY_PORT
                                        )
                                    )
                                }
                            }

                            val deadline = System.currentTimeMillis() + 450L
                            val recvBuf = ByteArray(512)
                            while (isActive && System.currentTimeMillis() < deadline) {
                                val pkt = DatagramPacket(recvBuf, recvBuf.size)
                                try {
                                    sock.receive(pkt)
                                    val text = String(pkt.data, 0, pkt.length, Charsets.UTF_8)
                                    val json = JSONObject(text)
                                    if (json.optString("app") == "KidShieldTV") {
                                        val host = pkt.address?.hostAddress ?: continue
                                        val port = json.optInt("port", TvRemoteServer.DEFAULT_PORT)
                                        val label = json.optString("deviceName", "Xiaomi Google TV")
                                        addOrUpdateDevice(
                                            DiscoveredTvDevice(
                                                serviceName = label,
                                                host = host,
                                                port = port,
                                                deviceLabel = label
                                            )
                                        )
                                    }
                                } catch (_: Exception) {
                                    break
                                }
                            }
                        }
                    }
                }

                // /24 LAN TCP Port-8745 fallback if UDP/mDNS didn't find any TV yet (or to find additional TVs)
                val lanIps = TvRemoteServer.getLanIpv4Addresses()
                val prefixes = lanIps.mapNotNull { ip ->
                    val prefix = ip.substringBeforeLast('.', "")
                    if (prefix.isNotEmpty()) "$prefix." else null
                }.distinct()

                for (prefix in prefixes) {
                    if (!isActive) break
                    val hasFoundOnPrefix = mapMutex.withLock {
                        discovered.values.any { it.host.startsWith(prefix) }
                    }
                    if (hasFoundOnPrefix) continue

                    val semaphore = Semaphore(20)
                    coroutineScope {
                        (1..254).map { octet ->
                            async {
                                if (!isActive) return@async
                                val candidateIp = "$prefix$octet"
                                if (candidateIp in lanIps) return@async
                                semaphore.withPermit {
                                    if (probePortOpen(candidateIp, TvRemoteServer.DEFAULT_PORT, timeoutMs = 320)) {
                                        fetchStatus(candidateIp, TvRemoteServer.DEFAULT_PORT, timeoutMs = 1500)
                                            .onSuccess { status ->
                                                addOrUpdateDevice(
                                                    DiscoveredTvDevice(
                                                        serviceName = status.deviceName,
                                                        host = candidateIp,
                                                        port = TvRemoteServer.DEFAULT_PORT,
                                                        deviceLabel = status.deviceName
                                                    )
                                                )
                                            }
                                    }
                                }
                            }
                        }.awaitAll()
                    }
                }
            } finally {
                onInitialSweepDone?.invoke()
            }
        }

        awaitClose {
            sweepJob.cancel()
            if (manager != null) {
                runCatching { manager.stopServiceDiscovery(discoveryListener) }
            }
            runCatching {
                if (multicastLock?.isHeld == true) {
                    multicastLock.release()
                }
            }
        }
    }

    private fun probePortOpen(ip: String, port: Int, timeoutMs: Int = 260): Boolean {
        return try {
            Socket().use { socket ->
                socket.connect(InetSocketAddress(ip, port), timeoutMs)
                true
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun buildBroadcastTargets(): List<InetAddress> {
        val list = mutableListOf<InetAddress>()
        runCatching { list.add(InetAddress.getByName("255.255.255.255")) }
        TvRemoteServer.getLanIpv4Addresses().forEach { localIp ->
            if (localIp.count { it == '.' } == 3) {
                val subnetBroadcast = localIp.substringBeforeLast('.') + ".255"
                runCatching { list.add(InetAddress.getByName(subnetBroadcast)) }
            }
        }
        return list.distinct()
    }

    fun getLocalSubnetPrefix(): String {
        val localIp = TvRemoteServer.getLocalIpv4Address() ?: return "192.168.1."
        val prefix = localIp.substringBeforeLast('.', "")
        return if (prefix.isNotEmpty()) "$prefix." else "192.168.1."
    }

    data class QrPairingPayload(
        val host: String,
        val port: Int,
        val code: String
    )

    fun parseQrPairingPayload(rawText: String): QrPairingPayload? {
        val trimmed = rawText.trim()
        if (trimmed.startsWith("kidshield://pair")) {
            val uri = runCatching { android.net.Uri.parse(trimmed) }.getOrNull() ?: return null
            val host = uri.getQueryParameter("host").orEmpty().trim()
            val port = uri.getQueryParameter("port")?.toIntOrNull() ?: TvRemoteServer.DEFAULT_PORT
            val code = uri.getQueryParameter("code").orEmpty().trim()
            if (code.length == 6 && code.all { it.isDigit() }) {
                return QrPairingPayload(host = host, port = port, code = code)
            }
        }
        return null
    }

    suspend fun pairWithHostAndCode(host: String, port: Int, code: String): Result<RemoteTvStatus> =
        withContext(Dispatchers.IO) {
            runCatching {
                val conn = (URL("http://$host:$port/api/pair").openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=utf-8")
                    connectTimeout = 2000
                    readTimeout = 2000
                }
                try {
                    val payload = JSONObject().apply { put("code", code) }.toString()
                    OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { writer ->
                        writer.write(payload)
                        writer.flush()
                    }
                    val respCode = conn.responseCode
                    val body = readResponseBody(conn, respCode >= 400)
                    val json = JSONObject(body)
                    if (respCode in 200..299 && json.optBoolean("ok", false)) {
                        val token = json.optString("pairToken", "")
                        parseStatusJson(json.getJSONObject("status"), host, port, pairToken = token)
                    } else {
                        throw IllegalStateException(json.optString("error", "Mã ghép nối không đúng"))
                    }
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

        // 1. Fast UDP broadcast lookup by 6-digit pairing code
        try {
            DatagramSocket().use { sock ->
                sock.broadcast = true
                sock.soTimeout = 900
                val msgBytes = "${TvRemoteServer.PAIR_LOOKUP_PREFIX}$cleanCode".toByteArray(Charsets.UTF_8)
                val targets = buildBroadcastTargets()
                repeat(2) {
                    targets.forEach { addr ->
                        runCatching {
                            sock.send(DatagramPacket(msgBytes, msgBytes.size, addr, TvRemoteServer.DISCOVERY_PORT))
                        }
                    }
                    val recvBuf = ByteArray(512)
                    val pkt = DatagramPacket(recvBuf, recvBuf.size)
                    val gotReply = runCatching {
                        sock.receive(pkt)
                        true
                    }.getOrDefault(false)
                    if (gotReply) {
                        val text = String(pkt.data, 0, pkt.length, Charsets.UTF_8)
                        val json = runCatching { JSONObject(text) }.getOrNull()
                        if (json?.optString("app") == "KidShieldTV" && json.optBoolean("paired", false)) {
                            val host = pkt.address?.hostAddress
                            val port = json.optInt("port", TvRemoteServer.DEFAULT_PORT)
                            if (!host.isNullOrBlank()) {
                                val paired = pairWithHostAndCode(host, port, cleanCode)
                                if (paired.isSuccess) return@withContext paired
                            }
                        }
                    }
                }
            }
        } catch (_: Exception) {
        }

        // 2. Throttled /24 LAN fallback probing /api/pair gently across LAN subnets
        val lanIps = TvRemoteServer.getLanIpv4Addresses()
        val prefixes = lanIps.mapNotNull { ip ->
            val p = ip.substringBeforeLast('.', "")
            if (p.isNotEmpty()) "$p." else null
        }.distinct()
        for (prefix in prefixes) {
            val semaphore = Semaphore(12)
            var matchedStatus: RemoteTvStatus? = null
            coroutineScope {
                (1..254).map { octet ->
                    async {
                        if (matchedStatus != null) return@async
                        val candidateIp = "$prefix$octet"
                        if (candidateIp in lanIps) return@async
                        semaphore.withPermit {
                            if (matchedStatus == null && probePortOpen(candidateIp, TvRemoteServer.DEFAULT_PORT, timeoutMs = 260)) {
                                pairWithHostAndCode(candidateIp, TvRemoteServer.DEFAULT_PORT, cleanCode)
                                    .onSuccess { status -> matchedStatus = status }
                            }
                        }
                    }
                }.awaitAll()
            }
            matchedStatus?.let { return@withContext Result.success(it) }
        }

        Result.failure(IllegalStateException("Không tìm thấy Xiaomi TV có mã $cleanCode trên Wi-Fi hiện tại"))
    }

    suspend fun fetchStatus(host: String, port: Int, timeoutMs: Int = 2500): Result<RemoteTvStatus> = withContext(Dispatchers.IO) {
        runCatching {
            val conn = (URL("http://$host:$port/api/status").openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
            }
            try {
                val code = conn.responseCode
                val body = readResponseBody(conn, code >= 400)
                if (code !in 200..299) {
                    throw IllegalStateException("TV trả về lỗi HTTP $code")
                }
                val json = JSONObject(body)
                if (json.optString("app") != "KidShieldTV") {
                    throw IllegalStateException("Thiết bị tại $host:$port không phải KidShield TV")
                }
                parseStatusJson(json, host, port)
            } finally {
                conn.disconnect()
            }
        }
    }

    suspend fun fetchWeeklyReport(
        host: String,
        port: Int,
        pin: String,
        pairToken: String = ""
    ): Result<WeeklyReportUiState> =
        withContext(Dispatchers.IO) {
            runCatching {
                val conn = (URL("http://$host:$port/api/report").openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    setRequestProperty("X-KidShield-Pin", pin)
                    if (pairToken.isNotBlank()) {
                        setRequestProperty("X-KidShield-Token", pairToken)
                    }
                    connectTimeout = 3000
                    readTimeout = 3000
                }
                try {
                    val code = conn.responseCode
                    val body = readResponseBody(conn, code >= 400)
                    val json = JSONObject(body)
                    if (code !in 200..299) {
                        throw IllegalStateException(json.optString("error", "Không đọc được báo cáo từ TV"))
                    }
                    val daysArr = json.optJSONArray("days")
                    val days = buildList {
                        if (daysArr != null) {
                            for (i in 0 until daysArr.length()) {
                                val d = daysArr.getJSONObject(i)
                                add(
                                    DailyUsagePoint(
                                        dateKey = d.optString("dateKey"),
                                        dayLabel = d.optString("dayLabel"),
                                        fullDateLabel = d.optString("fullDateLabel"),
                                        kidsMinutes = d.optInt("kidsMinutes"),
                                        familyMinutes = d.optInt("familyMinutes"),
                                        blockEventsCount = d.optInt("blockEventsCount"),
                                        sessions = emptyList()
                                    )
                                )
                            }
                        }
                    }
                    WeeklyReportUiState(
                        days = days,
                        totalKidsSeconds = json.optInt("totalKidsSeconds"),
                        totalFamilySeconds = json.optInt("totalFamilySeconds"),
                        totalBlockEvents = json.optInt("totalBlockEvents"),
                        avgDailyKidsMinutes = json.optInt("avgDailyKidsMinutes"),
                        recentSessions = emptyList()
                    )
                } finally {
                    conn.disconnect()
                }
            }
        }

    suspend fun sendCommand(
        host: String,
        port: Int,
        pin: String,
        action: RemoteCommandAction,
        pairToken: String = "",
        enabled: Boolean? = null
    ): RemoteCommandResult = withContext(Dispatchers.IO) {
        try {
            val conn = (URL("http://$host:$port/api/command").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                connectTimeout = 5000
                readTimeout = 10000
            }
            try {
                val payload = JSONObject().apply {
                    put("pin", pin)
                    if (pairToken.isNotBlank()) {
                        put("pairToken", pairToken)
                    }
                    if (enabled != null) {
                        put("enabled", enabled)
                    }
                    put("action", action.name)
                }.toString()
                OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { writer ->
                    writer.write(payload)
                    writer.flush()
                }
                val code = conn.responseCode
                val body = readResponseBody(conn, code >= 400)
                val json = JSONObject(body)
                if (code in 200..299 && json.optBoolean("ok", false)) {
                    val statusObj = json.optJSONObject("status")
                    val updated = statusObj?.let { parseStatusJson(it, host, port, pairToken) }
                    RemoteCommandResult.Success(
                        message = json.optString("message", "Đã thực hiện trên TV"),
                        updatedStatus = updated
                    )
                } else {
                    RemoteCommandResult.Failure(json.optString("error", "Không thể điều khiển TV"))
                }
            } finally {
                conn.disconnect()
            }
        } catch (e: Exception) {
            RemoteCommandResult.Failure("Không kết nối được tới TV ($host:$port): ${e.localizedMessage ?: "Kiểm tra cùng Wi-Fi"}")
        }
    }

    private fun parseStatusJson(
        json: JSONObject,
        host: String,
        port: Int,
        pairToken: String = ""
    ): RemoteTvStatus {
        return RemoteTvStatus(
            deviceName = json.optString("deviceName", "Xiaomi Google TV"),
            host = host,
            port = port,
            activeMode = runCatching {
                WatchMode.valueOf(json.optString("activeMode", WatchMode.KIDS.name))
            }.getOrDefault(WatchMode.KIDS),
            isPinConfigured = json.optBoolean("isPinConfigured", true),
            kidsRemainingSeconds = json.optInt("kidsRemainingSeconds", 0),
            effectiveRemainingSeconds = json.optInt("effectiveRemainingSeconds", 0),
            breakRemainingSeconds = json.optInt("breakRemainingSeconds", 0),
            watchLimitMinutes = json.optInt("watchLimitMinutes", 60),
            breakDurationMinutes = json.optInt("breakDurationMinutes", 60),
            isKidsLockedOut = json.optBoolean("isKidsLockedOut", false),
            lockReason = runCatching {
                LockReason.valueOf(json.optString("lockReason", LockReason.NONE.name))
            }.getOrDefault(LockReason.NONE),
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
    }

    private fun readResponseBody(conn: HttpURLConnection, isError: Boolean): String {
        val stream = if (isError) conn.errorStream ?: conn.inputStream else conn.inputStream
        if (stream == null) return "{}"
        return BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { it.readText() }
    }
}
