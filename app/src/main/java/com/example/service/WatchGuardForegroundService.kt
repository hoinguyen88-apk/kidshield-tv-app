package com.example.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.KidShieldApp
import com.example.MainActivity
import com.example.R
import com.example.data.local.GuardPreferences
import com.example.data.model.DeviceRole
import com.example.data.model.GuardState
import com.example.data.model.LockReason
import com.example.data.model.WatchMode
import com.example.remote.TvRemoteServer
import com.example.ui.components.formatMinutesSeconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class WatchGuardForegroundService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val mainHandler = Handler(Looper.getMainLooper())
    private var tickerJob: Job? = null
    private var reportWarmJob: Job? = null
    private var lastBlockedState: Boolean? = null
    private var lastLockoutForegroundPushMs: Long = 0L
    private var tvRemoteServer: TvRemoteServer? = null
    private var lockOverlayController: TvLockOverlayController? = null
    private var screenStateReceiverRegistered = false

    private val screenStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val action = intent?.action ?: return
            val app = application as? KidShieldApp ?: return
            when (action) {
                Intent.ACTION_SCREEN_OFF -> {
                    scope.launch {
                        runCatching { app.repository.flushRemainingSecondsNow(resetElapsedAnchor = true) }
                    }
                }
                Intent.ACTION_SCREEN_ON, Intent.ACTION_USER_PRESENT -> {
                    scope.launch {
                        runCatching {
                            app.repository.onTvWakeFromStandby()
                            val state = app.repository.guardState.value
                            if (!state.isTvDevice || state.deviceRole != DeviceRole.TV_GUARD) return@runCatching
                            if (state.tvServerEnabled) {
                                tvRemoteServer?.refreshNetworkState()
                            }
                            syncVpnBlockState(state)
                            syncOverlayOnMainThread(state, forceImmediateBringToFront = true)
                        }
                    }
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
        lockOverlayController = TvLockOverlayController(this)
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        runCatching {
            ContextCompat.registerReceiver(
                this,
                screenStateReceiver,
                filter,
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
            screenStateReceiverRegistered = true
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val app = application as KidShieldApp
        val repo = app.repository
        val prefs = app.preferences
        if (intent?.action == ACTION_STOP_GUARD) {
            stopRequested = true
            isServiceRunning = false
            GuardWatchdogScheduler.cancelAll(this)
            mainHandler.post { lockOverlayController?.hide() }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                stopForeground(STOP_FOREGROUND_REMOVE)
            } else {
                @Suppress("DEPRECATION")
                stopForeground(true)
            }
            stopSelf()
            return START_NOT_STICKY
        }

        val initialState = repo.guardState.value
        startForeground(NOTIF_ID, buildNotification(initialState))

        if (!initialState.isTvDevice || initialState.deviceRole != DeviceRole.TV_GUARD) {
            stopRequested = true
            isServiceRunning = false
            GuardWatchdogScheduler.cancelAll(this)
            KidShieldVpnService.stopBlock(this)
            mainHandler.post { lockOverlayController?.hide() }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                stopForeground(STOP_FOREGROUND_REMOVE)
            } else {
                @Suppress("DEPRECATION")
                stopForeground(true)
            }
            stopSelf()
            return START_NOT_STICKY
        }

        stopRequested = false
        isServiceRunning = true
        if (!prefs.isUninstallAuthorizedNow()) {
            GuardWatchdogScheduler.ensureAllArmed(this)
        }

        if (intent?.action == ACTION_SYNC_OVERLAY_ONLY) {
            scope.launch {
                repo.onTick()
                val latestState = repo.guardState.value
                syncVpnBlockState(latestState)
                syncOverlayOnMainThread(latestState, forceImmediateBringToFront = true)
            }
        }

        if (tvRemoteServer == null) {
            tvRemoteServer = TvRemoteServer(this, repo)
        }

        if (reportWarmJob == null || reportWarmJob?.isActive != true) {
            reportWarmJob = scope.launch {
                repo.observeWeeklyReport().collect { }
            }
        }

        if (tickerJob == null || tickerJob?.isActive != true) {
            tickerJob = scope.launch {
                var tickCount = 0
                while (isActive) {
                    runCatching {
                        repo.onTick()
                        val state = repo.guardState.value
                        syncVpnBlockState(state)
                        syncOverlayOnMainThread(state)
                        syncRemoteServerState(state, repo, checkHealth = tickCount % 10 == 0)
                        if (tickCount % 5 == 0 || lastBlockedState != state.isNetworkBlocked) {
                            updateNotification(state)
                        }
                        if (tickCount % 20 == 0 && !prefs.isUninstallAuthorizedNow()) {
                            GuardWatchdogScheduler.ensureAllArmed(this@WatchGuardForegroundService)
                        }
                    }
                    tickCount += 1
                    delay(1000L)
                }
            }
        }
        return START_STICKY
    }

    private fun syncRemoteServerState(
        state: GuardState,
        repo: com.example.data.repository.WatchGuardRepository,
        checkHealth: Boolean = false
    ) {
        val server = tvRemoteServer ?: return
        if (state.deviceRole == DeviceRole.TV_GUARD && state.tvServerEnabled) {
            if (!server.isRunning) {
                server.start()
                repo.updateServerPort(server.listeningPort)
            } else if (checkHealth) {
                server.ensureHealthy()
            }
        } else if ((state.deviceRole != DeviceRole.TV_GUARD || !state.tvServerEnabled) && server.isRunning) {
            server.stop()
        }
    }

    private fun syncVpnBlockState(state: GuardState) {
        if (!state.isTvDevice || state.deviceRole == DeviceRole.PARENT_REMOTE) {
            if (lastBlockedState == null ||
                KidShieldVpnService.isBlockingActive ||
                KidShieldVpnService.hasOpenTunnel() ||
                lastBlockedState == true
            ) {
                KidShieldVpnService.stopBlock(this)
            }
            lastBlockedState = false
            return
        }

        val shouldBlock = state.isNetworkBlocked
        if (shouldBlock) {
            if (state.isVpnPermissionGranted && !KidShieldVpnService.isBlockingActive) {
                KidShieldVpnService.startBlock(this)
            }
        } else {
            if (lastBlockedState != false ||
                KidShieldVpnService.isBlockingActive ||
                KidShieldVpnService.hasOpenTunnel() ||
                KidShieldVpnService.hasActiveSystemVpn(this)
            ) {
                KidShieldVpnService.stopBlock(this)
            }
        }
        lastBlockedState = shouldBlock
    }

    private fun syncOverlayOnMainThread(
        state: GuardState,
        forceImmediateBringToFront: Boolean = false
    ) {
        val lockoutActive = state.isTvDevice &&
            state.deviceRole == DeviceRole.TV_GUARD &&
            (state.isTvStandbyBlackout || (state.isNetworkBlocked && (state.isKidsLockedOut || state.isTimerPaused)))
        val shouldShow = lockoutActive && !MainActivity.isForeground
        mainHandler.post {
            lockOverlayController?.syncOverlay(state, shouldShow)
        }
        if (lockoutActive && !MainActivity.isForeground && !state.isParentUnlockedInApp) {
            TvPowerController.muteForLockout(this)
            val now = System.currentTimeMillis()
            if ((forceImmediateBringToFront || now - lastLockoutForegroundPushMs >= 1_200L) &&
                TvLockOverlayController.canDrawOverlays(this)
            ) {
                lastLockoutForegroundPushMs = now
                bringLockoutToFront(this)
            }
        }
    }

    private fun updateNotification(state: GuardState) {
        runCatching {
            val nm = getSystemService(NotificationManager::class.java)
            nm?.notify(NOTIF_ID, buildNotification(state))
        }
    }

    private fun buildNotification(state: GuardState): Notification {
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val (title, body) = when {
            state.deviceRole == DeviceRole.PARENT_REMOTE -> {
                "Điều khiển Xiaomi TV (Phụ huynh)" to "Điện thoại luôn giữ mạng bình thường để điều khiển TV"
            }
            state.isTvStandbyBlackout -> {
                "TV đã tắt theo lệnh Phụ huynh" to getString(R.string.network_status_blocked)
            }
            state.activeMode == WatchMode.FAMILY -> {
                getString(R.string.mode_family) to getString(R.string.family_rule_summary)
            }
            state.lockReason == LockReason.BEDTIME_CURFEW -> {
                getString(R.string.lock_curfew_title) to getString(R.string.network_status_blocked)
            }
            state.isKidsLockedOut -> {
                val breakStr = if (state.breakRemainingSeconds > 0) {
                    "Tự mở mạng lại sau ${formatMinutesSeconds(state.breakRemainingSeconds)}"
                } else {
                    getString(R.string.network_status_blocked)
                }
                getString(R.string.lock_1h_title) to breakStr
            }
            state.isTimerPaused -> {
                getString(R.string.mode_kids) to getString(R.string.network_status_blocked)
            }
            else -> {
                val formatted = formatMinutesSeconds(state.effectiveRemainingSeconds)
                "${getString(R.string.mode_kids)} • Còn $formatted" to getString(R.string.kids_rule_summary)
            }
        }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(body)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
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
                    ).apply {
                        description = getString(R.string.notif_channel_desc)
                    }
                )
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onTaskRemoved(rootIntent: Intent?) {
        val app = application as? KidShieldApp
        val prefs = app?.preferences ?: GuardPreferences(this)
        if (app != null) {
            CoroutineScope(Dispatchers.IO).launch {
                runCatching { app.repository.flushRemainingSecondsNow() }
            }
        }
        if (!stopRequested &&
            prefs.isTvDevice &&
            prefs.deviceRole == DeviceRole.TV_GUARD &&
            !prefs.isUninstallAuthorizedNow()
        ) {
            GuardWatchdogScheduler.ensureJobScheduled(this)
            GuardWatchdogScheduler.scheduleRestartAlarm(this, GuardWatchdogScheduler.DEFAULT_RESTART_DELAY_MS)
        }
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        isServiceRunning = false
        val app = application as? KidShieldApp
        val prefs = app?.preferences ?: GuardPreferences(this)
        if (app != null) {
            CoroutineScope(Dispatchers.IO).launch {
                runCatching { app.repository.flushRemainingSecondsNow() }
            }
        }
        val shouldRestart = !stopRequested &&
            prefs.isTvDevice &&
            prefs.deviceRole == DeviceRole.TV_GUARD &&
            !prefs.isUninstallAuthorizedNow()

        if (shouldRestart) {
            GuardWatchdogScheduler.ensureJobScheduled(this)
            GuardWatchdogScheduler.scheduleRestartAlarm(this, GuardWatchdogScheduler.DEFAULT_RESTART_DELAY_MS)
        }

        if (screenStateReceiverRegistered) {
            runCatching { unregisterReceiver(screenStateReceiver) }
            screenStateReceiverRegistered = false
        }
        mainHandler.post { lockOverlayController?.hide() }
        tvRemoteServer?.stop()
        reportWarmJob?.cancel()
        tickerJob?.cancel()
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL_ID = "kidshield_guard_channel"
        private const val NOTIF_ID = 4201
        private const val ACTION_SYNC_OVERLAY_ONLY = "com.example.action.SYNC_OVERLAY_ONLY"
        private const val ACTION_STOP_GUARD = "com.example.action.STOP_GUARD"

        @Volatile
        var isServiceRunning: Boolean = false
            private set

        @Volatile
        private var stopRequested: Boolean = false

        private fun resolvePreferences(context: Context): GuardPreferences {
            return (context.applicationContext as? KidShieldApp)?.preferences ?: GuardPreferences(context)
        }

        fun ensureRunning(context: Context): Boolean {
            val prefs = resolvePreferences(context)
            if (!prefs.isTvDevice || prefs.deviceRole != DeviceRole.TV_GUARD) {
                KidShieldVpnService.stopBlock(context)
                GuardWatchdogScheduler.cancelAll(context)
                stop(context)
                return false
            }
            if (prefs.isUninstallAuthorizedNow()) {
                return false
            }
            stopRequested = false
            GuardWatchdogScheduler.ensureJobScheduled(context)
            val intent = Intent(context, WatchGuardForegroundService::class.java)
            return runCatching {
                ContextCompat.startForegroundService(context, intent)
                true
            }.getOrDefault(false)
        }

        fun syncOverlayImmediately(context: Context) {
            val prefs = resolvePreferences(context)
            if (!prefs.isTvDevice || prefs.deviceRole != DeviceRole.TV_GUARD) {
                KidShieldVpnService.stopBlock(context)
                GuardWatchdogScheduler.cancelAll(context)
                stop(context)
                return
            }
            if (prefs.isUninstallAuthorizedNow()) return
            stopRequested = false
            val intent = Intent(context, WatchGuardForegroundService::class.java).apply {
                action = ACTION_SYNC_OVERLAY_ONLY
            }
            runCatching { ContextCompat.startForegroundService(context, intent) }
        }

        fun bringLockoutToFront(context: Context) {
            val prefs = resolvePreferences(context)
            if (!prefs.isTvDevice || prefs.deviceRole != DeviceRole.TV_GUARD) return
            if (MainActivity.isForeground) return
            val intent = Intent(context, MainActivity::class.java).apply {
                addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP
                )
            }
            runCatching { context.startActivity(intent) }
        }

        fun stop(context: Context) {
            stopRequested = true
            isServiceRunning = false
            runCatching { context.stopService(Intent(context, WatchGuardForegroundService::class.java)) }
        }
    }
}
