package com.example

import android.app.Application
import com.example.data.local.AppDatabase
import com.example.data.local.GuardPreferences
import com.example.data.model.DeviceRole
import com.example.data.repository.WatchGuardRepository
import com.example.service.GuardWatchdogScheduler
import com.example.service.WatchGuardForegroundService

class KidShieldApp : Application() {
    val database: AppDatabase by lazy { AppDatabase.getInstance(this) }
    val preferences: GuardPreferences by lazy { GuardPreferences(this) }
    val repository: WatchGuardRepository by lazy {
        WatchGuardRepository(
            context = this,
            prefs = preferences,
            watchDao = database.watchDao(),
            securityVaultDao = database.securityVaultDao()
        )
    }

    override fun onCreate() {
        super.onCreate()
        if (preferences.isUserUnlocked &&
            preferences.isTvDevice &&
            preferences.deviceRole == DeviceRole.TV_GUARD &&
            !preferences.isUninstallAuthorizedNow()
        ) {
            GuardWatchdogScheduler.ensureAllArmed(this)
            WatchGuardForegroundService.ensureRunning(this)
        }
    }
}
