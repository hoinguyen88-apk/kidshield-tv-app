package com.example.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.example.KidShieldApp
import com.example.data.local.GuardPreferences
import com.example.data.model.DeviceRole
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class WatchdogReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action != ACTION_RESTART_GUARD && action != ACTION_WATCHDOG_HEARTBEAT) return

        val appContext = context.applicationContext
        val app = appContext as? KidShieldApp
        val prefs = app?.preferences ?: GuardPreferences(appContext)
        if (!prefs.isTvDevice || prefs.deviceRole != DeviceRole.TV_GUARD || prefs.isUninstallAuthorizedNow()) {
            GuardWatchdogScheduler.cancelAll(appContext)
            if (!prefs.isTvDevice || prefs.deviceRole != DeviceRole.TV_GUARD) {
                KidShieldVpnService.stopBlock(appContext)
                WatchGuardForegroundService.stop(appContext)
            }
            return
        }

        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                if (app != null) {
                    app.repository.onTick()
                    val state = app.repository.guardState.value
                    if (state.isNetworkBlocked && state.isVpnPermissionGranted && !KidShieldVpnService.isBlockingActive) {
                        KidShieldVpnService.startBlock(appContext)
                    } else if (!state.isNetworkBlocked &&
                        (KidShieldVpnService.isBlockingActive ||
                            KidShieldVpnService.hasOpenTunnel() ||
                            KidShieldVpnService.hasActiveSystemVpn(appContext))
                    ) {
                        KidShieldVpnService.stopBlock(appContext)
                    }
                    if (state.isTvStandbyBlackout || (state.isNetworkBlocked && (state.isKidsLockedOut || state.isTimerPaused))) {
                        TvPowerController.muteForLockout(appContext, prefs)
                    }
                }
                val started = WatchGuardForegroundService.ensureRunning(appContext)
                if (!started && app != null) {
                    val state = app.repository.guardState.value
                    if (state.isTvStandbyBlackout || (state.isNetworkBlocked && (state.isKidsLockedOut || state.isTimerPaused))) {
                        WatchGuardForegroundService.bringLockoutToFront(appContext)
                    }
                }
                GuardWatchdogScheduler.ensureAllArmed(appContext)
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        const val ACTION_RESTART_GUARD = "com.example.action.WATCHDOG_RESTART_GUARD"
        const val ACTION_WATCHDOG_HEARTBEAT = "com.example.action.WATCHDOG_HEARTBEAT"
    }
}
