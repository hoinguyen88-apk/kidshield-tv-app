package com.example.service

import android.app.job.JobParameters
import android.app.job.JobService
import com.example.KidShieldApp
import com.example.data.local.GuardPreferences
import com.example.data.model.DeviceRole
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class GuardWatchdogJobService : JobService() {

    private val jobScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onStartJob(params: JobParameters?): Boolean {
        val appContext = applicationContext
        val app = appContext as? KidShieldApp
        val prefs = app?.preferences ?: GuardPreferences(appContext)
        if (!prefs.isTvDevice || prefs.deviceRole != DeviceRole.TV_GUARD || prefs.isUninstallAuthorizedNow()) {
            GuardWatchdogScheduler.cancelAll(appContext)
            return false
        }

        jobScope.launch {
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
                }
                WatchGuardForegroundService.ensureRunning(appContext)
                GuardWatchdogScheduler.scheduleHeartbeat(appContext)
            } finally {
                jobFinished(params, false)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters?): Boolean {
        return true
    }

    override fun onDestroy() {
        jobScope.cancel()
        super.onDestroy()
    }
}
