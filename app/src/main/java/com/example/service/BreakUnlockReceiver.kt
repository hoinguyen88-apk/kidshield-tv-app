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

class BreakUnlockReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_BREAK_UNLOCK) return
        val appContext = context.applicationContext
        val prefs = GuardPreferences(appContext)
        if (!prefs.isTvDevice || prefs.deviceRole != DeviceRole.TV_GUARD) {
            KidShieldVpnService.stopBlock(appContext)
            BreakUnlockAlarmScheduler.cancel(appContext)
            return
        }

        val pendingResult = goAsync()
        val app = appContext as? KidShieldApp
        if (app == null) {
            pendingResult.finish()
            return
        }

        CoroutineScope(Dispatchers.IO).launch {
            try {
                app.repository.onTick()
                val state = app.repository.guardState.value
                if (!state.isNetworkBlocked) {
                    KidShieldVpnService.stopBlock(appContext)
                    TvPowerController.restoreAudioAfterLockout(appContext, prefs)
                }
                WatchGuardForegroundService.ensureRunning(appContext)
                WatchGuardForegroundService.syncOverlayImmediately(appContext)
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        const val ACTION_BREAK_UNLOCK = "com.example.action.BREAK_UNLOCK_ALARM"
    }
}
