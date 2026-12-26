package com.example.remote

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import java.net.URL

data class LanNetworkInfo(
    val network: Network?,
    val localIps: List<String>,
    val subnetPrefixes: List<String>,
    val broadcastTargets: List<InetAddress>
)

object LanNetworkResolver {

    fun getLocalIpv4Address(): String? = getLanIpv4Addresses().firstOrNull()

    fun getLanIpv4Addresses(): List<String> {
        return try {
            val interfaces = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
            val candidates = mutableListOf<Pair<Int, String>>()
            for (iface in interfaces) {
                val isUp = runCatching { iface.isUp && !iface.isLoopback && !iface.isPointToPoint }.getOrDefault(false)
                if (!isUp) continue
                val name = iface.name.orEmpty().lowercase()
                if (EXCLUDED_IFACE_PREFIXES.any { name.startsWith(it) }) continue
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

    fun resolveActiveLanInfo(context: Context): LanNetworkInfo {
        val cm = context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        var wifiNetwork: Network? = null
        var wifiLinkProps: LinkProperties? = null

        if (cm != null) {
            @Suppress("DEPRECATION")
            val candidates = buildList {
                cm.activeNetwork?.let { add(it) }
                cm.allNetworks.forEach { if (it !in this) add(it) }
            }
            for (net in candidates) {
                val caps = runCatching { cm.getNetworkCapabilities(net) }.getOrNull() ?: continue
                val isLan = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
                if (!isLan) continue
                val lp = runCatching { cm.getLinkProperties(net) }.getOrNull() ?: continue
                val hasIpv4 = lp.linkAddresses.any { la ->
                    val addr = la.address
                    addr is Inet4Address && !addr.isLoopbackAddress && !addr.isLinkLocalAddress
                }
                if (hasIpv4) {
                    wifiNetwork = net
                    wifiLinkProps = lp
                    break
                }
            }
        }

        val localIps = mutableListOf<String>()
        val prefixes = mutableListOf<String>()
        val broadcasts = mutableListOf<InetAddress>()
        runCatching { broadcasts.add(InetAddress.getByName("255.255.255.255")) }

        wifiLinkProps?.linkAddresses?.forEach { la ->
            val addr = la.address
            if (addr is Inet4Address && !addr.isLoopbackAddress && !addr.isLinkLocalAddress) {
                val ip = addr.hostAddress ?: return@forEach
                if (ip.startsWith("10.88.")) return@forEach
                localIps.add(ip)

                val p = ip.substringBeforeLast('.', "")
                if (p.isNotEmpty()) {
                    prefixes.add("$p.")
                    runCatching { broadcasts.add(InetAddress.getByName("$p.255")) }
                }

                val prefixLen = la.prefixLength
                if (prefixLen in 21..30) {
                    val bytes = addr.address
                    val ipInt = ((bytes[0].toInt() and 0xFF) shl 24) or
                        ((bytes[1].toInt() and 0xFF) shl 16) or
                        ((bytes[2].toInt() and 0xFF) shl 8) or
                        (bytes[3].toInt() and 0xFF)
                    val mask = -1 shl (32 - prefixLen)
                    val bcastInt = ipInt or mask.inv()
                    val bcastBytes = byteArrayOf(
                        ((bcastInt ushr 24) and 0xFF).toByte(),
                        ((bcastInt ushr 16) and 0xFF).toByte(),
                        ((bcastInt ushr 8) and 0xFF).toByte(),
                        (bcastInt and 0xFF).toByte()
                    )
                    runCatching { broadcasts.add(InetAddress.getByAddress(bcastBytes)) }
                    if (prefixLen in 22..23) {
                        val netInt = ipInt and mask
                        val subnetCount = 1 shl (24 - prefixLen)
                        for (i in 0 until subnetCount.coerceAtMost(4)) {
                            val subInt = netInt + (i shl 8)
                            prefixes.add("${(subInt ushr 24) and 0xFF}.${(subInt ushr 16) and 0xFF}.${(subInt ushr 8) and 0xFF}.")
                        }
                    }
                }
            }
        }

        getLanIpv4Addresses().forEach { ip ->
            if (ip !in localIps) localIps.add(ip)
            val p = ip.substringBeforeLast('.', "")
            if (p.isNotEmpty()) {
                val prefix = "$p."
                if (prefix !in prefixes) prefixes.add(prefix)
                runCatching { broadcasts.add(InetAddress.getByName("$p.255")) }
            }
        }

        return LanNetworkInfo(
            network = wifiNetwork,
            localIps = localIps.distinct(),
            subnetPrefixes = prefixes.distinct(),
            broadcastTargets = broadcasts.distinct()
        )
    }

    fun openLanHttpConnection(context: Context, url: URL, network: Network? = resolveActiveLanInfo(context).network): HttpURLConnection {
        if (network != null) {
            runCatching { network.openConnection(url) as? HttpURLConnection }.getOrNull()?.let { return it }
        }
        return url.openConnection() as HttpURLConnection
    }

    fun bindUdpSocketToNetwork(sock: DatagramSocket, network: Network?) {
        if (network != null) runCatching { network.bindSocket(sock) }
    }

    fun probePortOpen(ip: String, port: Int, timeoutMs: Int = 700, network: Network? = null): Boolean {
        return try {
            val socket = if (network != null) {
                runCatching { network.socketFactory.createSocket() }.getOrNull() ?: Socket()
            } else {
                Socket()
            }
            socket.use { s ->
                s.connect(InetSocketAddress(ip, port), timeoutMs)
                true
            }
        } catch (_: Exception) {
            false
        }
    }

    private val EXCLUDED_IFACE_PREFIXES = listOf(
        "tun", "tap", "ppp", "rmnet", "ccmni", "clat",
        "v4-", "wwan", "epdg", "ipsec", "wg", "p2p", "dummy"
    )
}
