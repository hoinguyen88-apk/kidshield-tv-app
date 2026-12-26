package com.example.remote

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import com.example.data.repository.WatchGuardRepository
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * Keeps Xiaomi Google TV discoverable after remote sleep/wake cycles by holding
 * WifiLock + MulticastLock, monitoring ConnectivityManager.NetworkCallback,
 * auto-rebuilding the UDP responder socket on errors, and re-registering NSD on IP changes.
 */
internal class TvDiscoveryResponder(
    private val context: Context,
    private val repository: WatchGuardRepository,
    private val scope: CoroutineScope,
    private val isServerRunning: () -> Boolean,
    private val listeningPortProvider: () -> Int
) {
    private var udpSocket: DatagramSocket? = null
    private var udpJob: Job? = null
    private var nsdManager: NsdManager? = null
    private var registrationListener: NsdManager.RegistrationListener? = null
    private var multicastLock: WifiManager.MulticastLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var lastRegisteredIp: String? = null
    private var lastAnnouncedPort: Int = TvRemoteServer.DEFAULT_PORT
    private val refreshLock = Any()

    fun start(httpPort: Int) {
        acquireMulticastLock()
        acquireWifiLock()
        registerWifiNetworkMonitor()
        lastAnnouncedPort = httpPort
        lastRegisteredIp = LanNetworkResolver.getLocalIpv4Address()
        registerNsdService(httpPort)
        startUdpResponder(httpPort)
    }

    fun ensureHealthy() {
        acquireMulticastLock()
        acquireWifiLock()
        val currentIp = LanNetworkResolver.getLocalIpv4Address()
        val port = listeningPortProvider()
        val ipChanged = !currentIp.isNullOrBlank() && currentIp != lastRegisteredIp
        if (udpJob?.isActive != true || udpSocket?.isClosed == true) {
            startUdpResponder(port)
        }
        if (ipChanged || registrationListener == null || lastAnnouncedPort != port) {
            lastRegisteredIp = currentIp
            lastAnnouncedPort = port
            repository.updateServerPort(port)
            reregisterNsdService(port)
        }
    }

    fun refreshNetworkState() {
        synchronized(refreshLock) {
            val port = listeningPortProvider()
            acquireMulticastLock()
            acquireWifiLock()
            lastRegisteredIp = LanNetworkResolver.getLocalIpv4Address()
            lastAnnouncedPort = port
            repository.updateServerPort(port)
            reregisterNsdService(port)
            startUdpResponder(port)
        }
    }

    fun stop() {
        lastRegisteredIp = null
        unregisterWifiNetworkMonitor()
        unregisterNsdService()
        releaseWifiLock()
        releaseMulticastLock()
        udpJob?.cancel()
        udpJob = null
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
            if (multicastLock?.isHeld != true) multicastLock?.acquire()
        }
    }

    private fun releaseMulticastLock() {
        runCatching { if (multicastLock?.isHeld == true) multicastLock?.release() }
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
            if (wifiLock?.isHeld != true) wifiLock?.acquire()
        }
    }

    private fun releaseWifiLock() {
        runCatching { if (wifiLock?.isHeld == true) wifiLock?.release() }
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
                if (isServerRunning()) refreshNetworkState()
            }

            override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) {
                if (!isServerRunning()) return
                val currentIp = LanNetworkResolver.getLocalIpv4Address()
                if (!currentIp.isNullOrBlank() && currentIp != lastRegisteredIp) {
                    refreshNetworkState()
                } else {
                    repository.updateServerPort(listeningPortProvider())
                }
            }

            override fun onLost(network: Network) {
                if (!isServerRunning()) return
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

    private fun startUdpResponder(httpPort: Int) {
        udpJob?.cancel()
        runCatching { udpSocket?.close() }
        udpSocket = null
        udpJob = scope.launch {
            while (isActive && isServerRunning()) {
                try {
                    var sock: DatagramSocket? = null
                    repeat(5) { attempt ->
                        sock = runCatching {
                            DatagramSocket(null).apply {
                                reuseAddress = true
                                broadcast = true
                                bind(InetSocketAddress(TvRemoteServer.DISCOVERY_PORT))
                            }
                        }.getOrNull()
                        if (sock != null) return@repeat
                        if (attempt < 4) delay(250L)
                    }
                    val boundSock = sock ?: run {
                        delay(1000L)
                        return@launch
                    }
                    udpSocket = boundSock
                    val buffer = ByteArray(256)
                    while (isActive && isServerRunning() && !boundSock.isClosed) {
                        val packet = DatagramPacket(buffer, buffer.size)
                        boundSock.receive(packet)
                        val msg = String(packet.data, 0, packet.length, Charsets.UTF_8).trim()
                        val isDiscover = msg == TvRemoteServer.DISCOVERY_MAGIC
                        val isPairLookup = msg.startsWith(TvRemoteServer.PAIR_LOOKUP_PREFIX) &&
                            msg.removePrefix(TvRemoteServer.PAIR_LOOKUP_PREFIX) == repository.getPairingCode()

                        if (isDiscover || isPairLookup) {
                            val replyPayload = JSONObject().apply {
                                put("app", "KidShieldTV")
                                put("deviceName", "${Build.MANUFACTURER} ${Build.MODEL}".trim())
                                put("port", httpPort)
                                put("mode", repository.guardState.value.activeMode.name)
                                if (isPairLookup) put("paired", true)
                            }.toString().toByteArray(Charsets.UTF_8)
                            runCatching {
                                boundSock.send(
                                    DatagramPacket(replyPayload, replyPayload.size, packet.address, packet.port)
                                )
                            }
                        }
                    }
                } catch (_: Exception) {
                    // Auto-rebuild UDP socket after TV sleep / Wi-Fi hiccup
                } finally {
                    runCatching { udpSocket?.close() }
                    udpSocket = null
                }
                if (isActive && isServerRunning()) delay(1000L)
            }
        }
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
                serviceType = TvRemoteServer.SERVICE_TYPE
                setPort(port)
            }
            val listener = object : NsdManager.RegistrationListener {
                override fun onServiceRegistered(info: NsdServiceInfo) = Unit
                override fun onRegistrationFailed(info: NsdServiceInfo, errorCode: Int) { registrationListener = null }
                override fun onServiceUnregistered(info: NsdServiceInfo) { registrationListener = null }
                override fun onUnregistrationFailed(info: NsdServiceInfo, errorCode: Int) { registrationListener = null }
            }
            registrationListener = listener
            manager.registerService(serviceInfo, NsdManager.PROTOCOL_DNS_SD, listener)
        } catch (_: Exception) {
            registrationListener = null
        }
    }

    private fun unregisterNsdService() {
        try {
            registrationListener?.let { nsdManager?.unregisterService(it) }
        } catch (_: Exception) {
        } finally {
            registrationListener = null
        }
    }
}
