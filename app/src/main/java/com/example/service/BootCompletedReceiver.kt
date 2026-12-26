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

/**
 * Handles standard boot, quickboot, app update, and time change broadcasts.
 * Deliberately excludes LOCKED_BOOT_COMPLETED / directBootAware to prevent pre-unlock VPN locks.
 * Cold boot applies a 60s curfew grace window (cleared immediately on TIME_SET);
 * app updates (MY_PACKAGE_REPLACED) skip the 60s grace window.
 */
class BootCompletedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        val isSupported = action == Intent.ACTION_BOOT_COMPLETED ||
            action == Intent.ACTION_MY_PACKAGE_REPLACED ||
            action == "android.intent.action.QUICKBOOT_POWERON" ||
            action == Intent.ACTION_TIME_CHANGED ||
            action == Intent.ACTION_TIMEZONE_CHANGED
        if (!isSupported) return

        val appContext = context.applicationContext
        val app = appContext as? KidShieldApp
        val prefs = app?.preferences ?: GuardPreferences(appContext)
        if (!prefs.isUserUnlocked) return

        if (!prefs.isTvDevice || prefs.deviceRole != DeviceRole.TV_GUARD) {
            KidShieldVpnService.stopBlock(appContext)
            BreakUnlockAlarmScheduler.cancel(appContext)
            GuardWatchdogScheduler.cancelAll(appContext)
            return
        }

        val pendingResult = goAsync()
        if (app == null) {
            pendingResult.finish()
            return
        }
        CoroutineScope(Dispatchers.IO).launch {
            try {
                when (action) {
                    Intent.ACTION_TIME_CHANGED,
                    Intent.ACTION_TIMEZONE_CHANGED -> app.repository.onSystemTimeChanged()
                    Intent.ACTION_MY_PACKAGE_REPLACED -> app.repository.onBootCompleted(applyCurfewGrace = false)
                    else -> app.repository.onBootCompleted(applyCurfewGrace = true)
                }
                GuardWatchdogScheduler.ensureAllArmed(appContext)
                WatchGuardForegroundService.ensureRunning(appContext)
            } finally {
                pendingResult.finish()
            }
        }
    }
}
