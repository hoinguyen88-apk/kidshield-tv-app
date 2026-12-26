package com.example.service

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import com.example.KidShieldApp
import com.example.data.local.GuardPreferences
import com.example.data.model.DeviceRole
import com.example.domain.LockPolicyEngine

object BreakUnlockAlarmScheduler {

    private const val REQUEST_CODE_BREAK_UNLOCK = 7701

    fun scheduleBreakEnd(context: Context, triggerAtMillis: Long) {
        val prefs = (context.applicationContext as? KidShieldApp)?.preferences ?: GuardPreferences(context)
        if (!prefs.isTvDevice || prefs.deviceRole != DeviceRole.TV_GUARD) {
            cancel(context)
            return
        }
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val safeTrigger = maxOf(triggerAtMillis, System.currentTimeMillis() + 1_000L)
        val pendingIntent = buildPendingIntent(context)

        runCatching {
            val canExact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarmManager.canScheduleExactAlarms()
            if (canExact) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, safeTrigger, pendingIntent)
                } else {
                    alarmManager.setExact(AlarmManager.RTC_WAKEUP, safeTrigger, pendingIntent)
                }
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, safeTrigger, pendingIntent)
            } else {
                alarmManager.set(AlarmManager.RTC_WAKEUP, safeTrigger, pendingIntent)
            }
        }
    }

    fun computeNextCurfewEndMillis(nowMillis: Long): Long = LockPolicyEngine.computeNextCurfewEndMillis(nowMillis)

    fun cancel(context: Context) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        runCatching { alarmManager.cancel(buildPendingIntent(context)) }
    }

    private fun buildPendingIntent(context: Context): PendingIntent {
        val intent = Intent(context, BreakUnlockReceiver::class.java).apply {
            action = BreakUnlockReceiver.ACTION_BREAK_UNLOCK
        }
        return PendingIntent.getBroadcast(
            context,
            REQUEST_CODE_BREAK_UNLOCK,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }
}
