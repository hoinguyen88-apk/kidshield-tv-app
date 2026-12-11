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

class BootCompletedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action == Intent.ACTION_BOOT_COMPLETED ||
            action == Intent.ACTION_LOCKED_BOOT_COMPLETED ||
            action == Intent.ACTION_MY_PACKAGE_REPLACED
        ) {
            val appContext = context.applicationContext
            val app = appContext as? KidShieldApp
            val prefs = app?.preferences ?: GuardPreferences(appContext)
            if (!prefs.isTvDevice || prefs.deviceRole != DeviceRole.TV_GUARD) {
                KidShieldVpnService.stopBlock(appContext)
                BreakUnlockAlarmScheduler.cancel(appContext)
                return
            }
            val pendingResult = goAsync()
            if (app == null) {
                pendingResult.finish()
                return
            }
            CoroutineScope(Dispatchers.IO).launch {
                try {
                    app.repository.onBootCompleted()
                    WatchGuardForegroundService.ensureRunning(appContext)
                } finally {
                    pendingResult.finish()
                }
            }
        }
    }
}
