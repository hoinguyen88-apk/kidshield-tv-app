package com.example.service

import android.app.admin.DeviceAdminReceiver
import android.content.Context
import android.content.Intent
import com.example.KidShieldApp
import com.example.MainActivity
import com.example.data.local.GuardPreferences

class KidShieldDeviceAdminReceiver : DeviceAdminReceiver() {
    override fun onEnabled(context: Context, intent: Intent) {
        super.onEnabled(context, intent)
        (context.applicationContext as? KidShieldApp)?.repository?.refreshDeviceAdminState()
    }

    override fun onDisableRequested(context: Context, intent: Intent): CharSequence {
        val app = context.applicationContext as? KidShieldApp
        val prefs = app?.preferences ?: GuardPreferences(context)
        val isTvGuard = prefs.isTvDevice && prefs.deviceRole == com.example.data.model.DeviceRole.TV_GUARD
        if (isTvGuard && (prefs.uninstallProtectionEnabled || prefs.isPinConfigured) && !prefs.isUninstallAuthorizedNow()) {
            app?.repository?.recordUnauthorizedDisableAttempt()
                ?: run { prefs.lastUnauthorizedDisableAttemptMillis = System.currentTimeMillis() }

            val guardIntent = Intent(context, MainActivity::class.java).apply {
                addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP or
                        Intent.FLAG_ACTIVITY_CLEAR_TOP
                )
                putExtra(MainActivity.EXTRA_OPEN_UNINSTALL_GUARD_PIN, true)
            }
            runCatching { context.startActivity(guardIntent) }

            return "KidShield TV trên TV đang bật Khóa chống gỡ bằng mật khẩu PIN 8 số. Vui lòng mở KidShield TV -> Cài đặt trên TV và nhập đúng PIN 8 số để xác nhận trước khi gỡ ứng dụng."
        }
        return "Đã xác nhận. Bạn có thể tắt quyền quản trị và gỡ ứng dụng."
    }

    override fun onDisabled(context: Context, intent: Intent) {
        super.onDisabled(context, intent)
        (context.applicationContext as? KidShieldApp)?.repository?.refreshDeviceAdminState()
    }
}
