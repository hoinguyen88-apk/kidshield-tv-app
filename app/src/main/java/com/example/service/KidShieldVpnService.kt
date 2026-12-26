package com.example.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.IpPrefix
import android.net.NetworkCapabilities
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.KidShieldApp
import com.example.MainActivity
import com.example.R
import com.example.data.local.GuardPreferences
import com.example.data.model.DeviceRole
import com.example.domain.LockPolicyEngine
import java.io.FileInputStream
import java.net.InetAddress
import java.nio.ByteBuffer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Local VPN network cutoff service for TV_GUARD only.
 * Rules enforced to prevent permanent offline lockouts across TV power cycles:
 * - Always returns START_NOT_STICKY.
 * - Never self-restarts in onTaskRemoved() or onDestroy().
 * - Never uses directBootAware / LOCKED_BOOT_COMPLETED.
 * - Delegates all lock & clock-trust decisions to [LockPolicyEngine].
 * - Closes TUN file descriptor synchronously and checks ConnectivityManager(TRANSPORT_VPN).
 */
class KidShieldVpnService : VpnService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var vpnInterface: ParcelFileDescriptor? = null
    private var drainJob: Job? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val prefs = (application as? KidShieldApp)?.preferences ?: GuardPreferences(this)
        if (!prefs.isTvDevice || prefs.deviceRole != DeviceRole.TV_GUARD) {
            stopRequested = true
            stopVpnBlockingSynchronously()
            return START_NOT_STICKY
        }

        when (intent?.action) {
            ACTION_STOP_BLOCK, null -> {
                stopRequested = true
                stopVpnBlockingSynchronously()
                return START_NOT_STICKY
            }
            ACTION_START_BLOCK -> {
                val intentEpoch = intent.getLongExtra(EXTRA_CONTROL_EPOCH, controlEpoch)
                startForeground(VPN_NOTIF_ID, buildBlockedNotification())
                if (intentEpoch < controlEpoch || stopRequested) {
                    stopVpnBlockingSynchronously()
                    return START_NOT_STICKY
                }
                if (shouldBlockNetworkNow(prefs) && prepare(this) == null) {
                    startVpnBlocking()
                } else {
                    stopRequested = true
                    stopVpnBlockingSynchronously()
                }
                return START_NOT_STICKY
            }
        }
        return START_NOT_STICKY
    }

    private fun shouldBlockNetworkNow(prefs: GuardPreferences): Boolean {
        val app = application as? KidShieldApp
        if (app != null) {
            return app.repository.shouldBlockNetworkNowFromPolicy()
        }
        return LockPolicyEngine.shouldBlockFromPrefs(
            isTvDevice = prefs.isTvDevice,
            deviceRole = prefs.deviceRole,
            activeMode = prefs.activeMode,
            kidsRemainingSeconds = prefs.kidsRemainingSeconds,
            watchLimitSeconds = prefs.watchLimitSeconds,
            breakDurationSeconds = prefs.breakDurationSeconds,
            isKidsLockedOut = prefs.isKidsLockedOut,
            lockReason = prefs.lockReason,
            isTimerPaused = prefs.isTimerPaused,
            isTvStandbyBlackout = prefs.isTvStandbyBlackout,
            breakUnlockAtMillis = prefs.breakUnlockAtMillis,
            nowMillis = System.currentTimeMillis(),
            buildTimeMillis = Build.TIME,
            lastTrustedClockMillis = prefs.lastTrustedClockMillis,
            nowElapsedMs = SystemClock.elapsedRealtime(),
            bootCurfewGraceUntilElapsedMs = 0L,
            isUninstallAuthorized = prefs.isUninstallAuthorizedNow()
        )
    }

    private fun startVpnBlocking() {
        val prefs = (application as? KidShieldApp)?.preferences ?: GuardPreferences(this)
        if (!prefs.isTvDevice || prefs.deviceRole != DeviceRole.TV_GUARD) {
            stopVpnBlockingSynchronously()
            return
        }
        if (vpnInterface != null) return
        try {
            val builder = Builder()
                .setSession("KidShield TV 2.0 Network Lock")
                .setMtu(1500)
                .addAddress("10.88.0.1", 32)
                .addAddress("fd00:88::1", 128)
                .addRoute("2000::", 3)
                .addDnsServer("10.88.0.2")
                .setBlocking(true)

            // Keep KidShield TV reachable on home Wi-Fi LAN so parents can always unlock remotely
            runCatching { builder.addDisallowedApplication(packageName) }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                builder.addRoute("0.0.0.0", 0)
                LAN_EXCLUDED_CIDRS.forEach { (addr, prefix) ->
                    runCatching {
                        builder.excludeRoute(IpPrefix(InetAddress.getByName(addr), prefix))
                    }
                }
            } else {
                PUBLIC_IPV4_ROUTES.forEach { (addr, prefix) ->
                    builder.addRoute(addr, prefix)
                }
            }

            val pfd = builder.establish() ?: return
            synchronized(tunnelLock) {
                vpnInterface = pfd
                activeVpnPfd = pfd
                isBlockingActive = true
            }
            drainJob?.cancel()
            drainJob = scope.launch {
                val input = FileInputStream(pfd.fileDescriptor)
                val buffer = ByteBuffer.allocate(32767)
                try {
                    while (isActive && vpnInterface != null) {
                        val read = input.read(buffer.array())
                        if (read < 0) break
                        buffer.clear()
                    }
                } catch (_: Exception) {
                    // Closed cleanly during unlock
                }
            }
        } catch (_: Exception) {
            synchronized(tunnelLock) {
                isBlockingActive = false
                activeVpnPfd = null
            }
            stopSelf()
        }
    }

    private fun stopVpnBlockingSynchronously() {
        closeTunnelHandlesSynchronously()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        } else {
            @Suppress("DEPRECATION")
            runCatching { stopForeground(true) }
        }
        stopSelf()
    }

    private fun closeTunnelHandlesSynchronously() {
        drainJob?.cancel()
        drainJob = null
        synchronized(tunnelLock) {
            isBlockingActive = false
            val local = vpnInterface
            vpnInterface = null
            val global = activeVpnPfd
            activeVpnPfd = null
            if (local != null) runCatching { local.close() }
            if (global != null && global !== local) runCatching { global.close() }
        }
    }

    override fun onRevoke() {
        stopVpnBlockingSynchronously()
        super.onRevoke()
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // NEVER self-restart VPN independently
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        closeTunnelHandlesSynchronously()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        } else {
            @Suppress("DEPRECATION")
            runCatching { stopForeground(true) }
        }
        scope.cancel()
        super.onDestroy()
    }

    private fun buildBlockedNotification(): Notification {
        ensureChannel()
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(getString(R.string.network_status_blocked))
            .setContentText(getString(R.string.lock_1h_subtitle))
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(pendingIntent)
            .build()
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                nm.createNotificationChannel(
                    NotificationChannel(
                        CHANNEL_ID,
                        getString(R.string.notif_channel_name),
                        NotificationManager.IMPORTANCE_LOW
                    ).apply { description = getString(R.string.notif_channel_desc) }
                )
            }
        }
    }

    companion object {
        const val ACTION_START_BLOCK = "com.example.action.START_VPN_BLOCK"
        const val ACTION_STOP_BLOCK = "com.example.action.STOP_VPN_BLOCK"
        private const val EXTRA_CONTROL_EPOCH = "extra_control_epoch"
        private const val CHANNEL_ID = "kidshield_vpn_channel"
        private const val VPN_NOTIF_ID = 4202

        private val tunnelLock = Any()

        @Volatile
        var isBlockingActive: Boolean = false
            private set

        @Volatile
        private var stopRequested: Boolean = false

        @Volatile
        private var controlEpoch: Long = 0L

        @Volatile
        private var activeVpnPfd: ParcelFileDescriptor? = null

        fun hasOpenTunnel(): Boolean = synchronized(tunnelLock) { activeVpnPfd != null }

        fun hasActiveSystemVpn(context: Context): Boolean {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return false
            return runCatching {
                @Suppress("DEPRECATION")
                cm.allNetworks.any { network ->
                    cm.getNetworkCapabilities(network)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
                }
            }.getOrDefault(false)
        }

        fun forceCloseActiveTunnel() {
            synchronized(tunnelLock) {
                isBlockingActive = false
                val pfd = activeVpnPfd
                activeVpnPfd = null
                if (pfd != null) runCatching { pfd.close() }
            }
        }

        private val LAN_EXCLUDED_CIDRS = listOf(
            "10.0.0.0" to 8,
            "127.0.0.0" to 8,
            "169.254.0.0" to 16,
            "172.16.0.0" to 12,
            "192.168.0.0" to 16,
            "224.0.0.0" to 4,
            "240.0.0.0" to 4
        )

        private val PUBLIC_IPV4_ROUTES = listOf(
            "1.0.0.0" to 8, "2.0.0.0" to 7, "4.0.0.0" to 6, "8.0.0.0" to 7,
            "11.0.0.0" to 8, "12.0.0.0" to 6, "16.0.0.0" to 4, "32.0.0.0" to 3,
            "64.0.0.0" to 3, "96.0.0.0" to 4, "112.0.0.0" to 5, "120.0.0.0" to 6,
            "124.0.0.0" to 7, "126.0.0.0" to 8, "128.0.0.0" to 3, "160.0.0.0" to 5,
            "168.0.0.0" to 8, "169.0.0.0" to 9, "169.128.0.0" to 10, "169.192.0.0" to 11,
            "169.224.0.0" to 12, "169.240.0.0" to 13, "169.248.0.0" to 14, "169.252.0.0" to 15,
            "169.255.0.0" to 16, "170.0.0.0" to 7, "172.0.0.0" to 12, "172.32.0.0" to 11,
            "172.64.0.0" to 10, "172.128.0.0" to 9, "173.0.0.0" to 8, "174.0.0.0" to 7,
            "176.0.0.0" to 4, "192.0.0.0" to 9, "192.128.0.0" to 11, "192.160.0.0" to 13,
            "192.169.0.0" to 16, "192.170.0.0" to 15, "192.172.0.0" to 14, "192.176.0.0" to 12,
            "192.192.0.0" to 10, "193.0.0.0" to 8, "194.0.0.0" to 7, "196.0.0.0" to 6,
            "200.0.0.0" to 5, "208.0.0.0" to 4
        )

        fun startBlock(context: Context) {
            val prefs = (context.applicationContext as? KidShieldApp)?.preferences ?: GuardPreferences(context)
            if (!prefs.isTvDevice || prefs.deviceRole != DeviceRole.TV_GUARD) {
                stopBlock(context)
                return
            }
            if (prepare(context) != null) return
            val epoch = ++controlEpoch
            stopRequested = false
            val intent = Intent(context, KidShieldVpnService::class.java).apply {
                action = ACTION_START_BLOCK
                putExtra(EXTRA_CONTROL_EPOCH, epoch)
            }
            runCatching { ContextCompat.startForegroundService(context, intent) }
        }

        fun stopBlock(context: Context) {
            val epoch = ++controlEpoch
            stopRequested = true
            forceCloseActiveTunnel()
            val stopIntent = Intent(context, KidShieldVpnService::class.java).apply {
                action = ACTION_STOP_BLOCK
                putExtra(EXTRA_CONTROL_EPOCH, epoch)
            }
            runCatching { context.startService(stopIntent) }
            runCatching { context.stopService(Intent(context, KidShieldVpnService::class.java)) }
        }
    }
}
