package com.example.service

import android.app.AlarmManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import com.example.KidShieldApp
import com.example.data.local.GuardPreferences
import com.example.data.model.DeviceRole
import com.example.data.model.WatchMode

object GuardWatchdogScheduler {

    const val JOB_ID_WATCHDOG = 4299
    private const val REQUEST_CODE_RESTART = 7702
    private const val REQUEST_CODE_HEARTBEAT = 7703

    const val DEFAULT_RESTART_DELAY_MS = 1_500L
    const val KIDS_HEARTBEAT_INTERVAL_MS = 20_000L
    const val FAMILY_HEARTBEAT_INTERVAL_MS = 60_000L
    private const val JOB_PERIOD_MS = 15 * 60 * 1000L

    private fun resolvePreferences(context: Context): GuardPreferences {
        return (context.applicationContext as? KidShieldApp)?.preferences ?: GuardPreferences(context)
    }

    private fun shouldRunWatchdog(prefs: GuardPreferences): Boolean {
        return prefs.isTvDevice &&
            prefs.deviceRole == DeviceRole.TV_GUARD &&
            !prefs.isUninstallAuthorizedNow()
    }

    fun recommendedHeartbeatIntervalMs(prefs: GuardPreferences): Long {
        return if (prefs.activeMode == WatchMode.KIDS ||
            prefs.isKidsLockedOut ||
            prefs.isTvStandbyBlackout ||
            prefs.isTimerPaused
        ) {
            KIDS_HEARTBEAT_INTERVAL_MS
        } else {
            FAMILY_HEARTBEAT_INTERVAL_MS
        }
    }

    fun scheduleRestartAlarm(context: Context, delayMs: Long = DEFAULT_RESTART_DELAY_MS) {
        val prefs = resolvePreferences(context)
        if (!shouldRunWatchdog(prefs)) {
            cancelAll(context)
            return
        }
        val safeDelay = delayMs.coerceAtLeast(1_000L)
        scheduleAlarmInternal(
            context = context,
            requestCode = REQUEST_CODE_RESTART,
            action = WatchdogReceiver.ACTION_RESTART_GUARD,
            triggerAtMillis = System.currentTimeMillis() + safeDelay
        )
    }

    fun scheduleHeartbeat(context: Context, delayMs: Long? = null) {
        val prefs = resolvePreferences(context)
        if (!shouldRunWatchdog(prefs)) {
            cancelAll(context)
            return
        }
        val interval = (delayMs ?: recommendedHeartbeatIntervalMs(prefs)).coerceAtLeast(10_000L)
        scheduleAlarmInternal(
            context = context,
            requestCode = REQUEST_CODE_HEARTBEAT,
            action = WatchdogReceiver.ACTION_WATCHDOG_HEARTBEAT,
            triggerAtMillis = System.currentTimeMillis() + interval
        )
    }

    fun ensureJobScheduled(context: Context) {
        val prefs = resolvePreferences(context)
        if (!shouldRunWatchdog(prefs)) {
            cancelAll(context)
            return
        }
        val scheduler = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler ?: return
        val existing = runCatching { scheduler.allPendingJobs.any { it.id == JOB_ID_WATCHDOG } }.getOrDefault(false)
        if (existing) return

        val component = ComponentName(context, GuardWatchdogJobService::class.java)
        val jobInfo = JobInfo.Builder(JOB_ID_WATCHDOG, component)
            .setPeriodic(JOB_PERIOD_MS)
            .setPersisted(true)
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_NONE)
            .build()
        runCatching { scheduler.schedule(jobInfo) }
    }

    fun ensureAllArmed(context: Context) {
        val prefs = resolvePreferences(context)
        if (!shouldRunWatchdog(prefs)) {
            cancelAll(context)
            return
        }
        ensureJobScheduled(context)
        scheduleHeartbeat(context)
    }

    fun cancelAll(context: Context) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager
        if (alarmManager != null) {
            runCatching {
                alarmManager.cancel(buildPendingIntent(context, REQUEST_CODE_RESTART, WatchdogReceiver.ACTION_RESTART_GUARD))
            }
            runCatching {
                alarmManager.cancel(buildPendingIntent(context, REQUEST_CODE_HEARTBEAT, WatchdogReceiver.ACTION_WATCHDOG_HEARTBEAT))
            }
        }
        val scheduler = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler
        runCatching { scheduler?.cancel(JOB_ID_WATCHDOG) }
    }

    private fun scheduleAlarmInternal(
        context: Context,
        requestCode: Int,
        action: String,
        triggerAtMillis: Long
    ) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val pendingIntent = buildPendingIntent(context, requestCode, action)
        runCatching {
            val canExact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarmManager.canScheduleExactAlarms()
            if (canExact) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pendingIntent)
                } else {
                    alarmManager.setExact(AlarmManager.RTC_WAKEUP, triggerAtMillis, pendingIntent)
                }
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pendingIntent)
            } else {
                alarmManager.set(AlarmManager.RTC_WAKEUP, triggerAtMillis, pendingIntent)
            }
        }
    }

    private fun buildPendingIntent(context: Context, requestCode: Int, action: String): PendingIntent {
        val intent = Intent(context, WatchdogReceiver::class.java).apply {
            this.action = action
        }
        return PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }
}
