package com.example.service

import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.example.BuildConfig
import com.example.MainActivity
import com.example.data.model.GuardState
import com.example.data.model.LockReason
import com.example.ui.components.formatMinutesSeconds

class TvLockOverlayController(private val context: Context) {

    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
    private var rootView: View? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var currentKeepScreenOn: Boolean? = null
    private var brandTagView: TextView? = null
    private var titleView: TextView? = null
    private var ownerView: TextView? = null
    private var subtitleView: TextView? = null
    private var countdownBadgeView: TextView? = null
    private var unlockButton: Button? = null

    fun syncOverlay(state: GuardState, shouldShow: Boolean) {
        if (!shouldShow || !canDrawOverlays(context)) {
            hide()
            return
        }

        val wantKeepScreenOn = !state.isTvStandbyBlackout
        if (rootView == null) {
            showInternal(state, wantKeepScreenOn)
        } else {
            if (currentKeepScreenOn != wantKeepScreenOn) {
                layoutParams?.let { params ->
                    params.flags = buildWindowFlags(wantKeepScreenOn)
                    runCatching { windowManager?.updateViewLayout(rootView, params) }
                    currentKeepScreenOn = wantKeepScreenOn
                }
            }
            updateContent(state)
        }
    }

    fun hide() {
        val view = rootView ?: return
        runCatching { windowManager?.removeViewImmediate(view) }
        rootView = null
        layoutParams = null
        currentKeepScreenOn = null
        brandTagView = null
        titleView = null
        ownerView = null
        subtitleView = null
        countdownBadgeView = null
        unlockButton = null
    }

    private fun buildWindowFlags(keepScreenOn: Boolean): Int {
        var flags = WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
        if (keepScreenOn) {
            flags = flags or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        }
        return flags
    }

    private fun showInternal(state: GuardState, keepScreenOn: Boolean) {
        val wm = windowManager ?: return
        val container = object : FrameLayout(context) {
            override fun dispatchKeyEvent(event: KeyEvent): Boolean {
                return when (event.keyCode) {
                    KeyEvent.KEYCODE_VOLUME_UP,
                    KeyEvent.KEYCODE_VOLUME_DOWN,
                    KeyEvent.KEYCODE_VOLUME_MUTE,
                    KeyEvent.KEYCODE_POWER -> super.dispatchKeyEvent(event)
                    KeyEvent.KEYCODE_DPAD_CENTER,
                    KeyEvent.KEYCODE_ENTER,
                    KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                        unlockButton?.requestFocus()
                        super.dispatchKeyEvent(event)
                    }
                    else -> true
                }
            }
        }.apply {
            setBackgroundColor(Color.parseColor("#FA050814"))
            isClickable = true
            isFocusable = true
            isFocusableInTouchMode = false
        }

        val cardBg = GradientDrawable().apply {
            setColor(Color.parseColor("#FF0F172A"))
            cornerRadius = dp(24).toFloat()
            setStroke(dp(2), Color.parseColor("#FF334155"))
        }

        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = cardBg
            setPadding(dp(32), dp(28), dp(32), dp(28))
        }

        val brandTag = TextView(context).apply {
            text = "KIDSHIELD TV v${BuildConfig.VERSION_NAME} • ĐANG KHÓA BẢO VỆ"
            setTextColor(Color.parseColor("#38BDF8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
        }

        val title = TextView(context).apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 24f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(0, dp(12), 0, dp(6))
        }

        val ownerBadgeBg = GradientDrawable().apply {
            setColor(Color.parseColor("#2238BDF8"))
            cornerRadius = dp(999).toFloat()
            setStroke(dp(1), Color.parseColor("#6638BDF8"))
        }

        val owner = TextView(context).apply {
            background = ownerBadgeBg
            setTextColor(Color.parseColor("#BAE6FD"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(dp(16), dp(6), dp(16), dp(6))
        }

        val subtitle = TextView(context).apply {
            setTextColor(Color.parseColor("#CBD5E1"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            gravity = Gravity.CENTER
            setPadding(0, dp(10), 0, dp(16))
        }

        val badgeBg = GradientDrawable().apply {
            setColor(Color.parseColor("#33F59E0B"))
            cornerRadius = dp(999).toFloat()
            setStroke(dp(1), Color.parseColor("#FFF59E0B"))
        }

        val countdown = TextView(context).apply {
            background = badgeBg
            setTextColor(Color.parseColor("#FFFBBF24"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(dp(20), dp(10), dp(20), dp(10))
        }

        val normalBtnBg = GradientDrawable().apply {
            setColor(Color.parseColor("#FF1E293B"))
            cornerRadius = dp(26).toFloat()
            setStroke(dp(2), Color.parseColor("#FF64748B"))
        }
        val focusedBtnBg = GradientDrawable().apply {
            setColor(Color.parseColor("#FF0EA5E9"))
            cornerRadius = dp(26).toFloat()
            setStroke(dp(3), Color.WHITE)
        }
        val btnStates = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), focusedBtnBg)
            addState(intArrayOf(android.R.attr.state_pressed), focusedBtnBg)
            addState(intArrayOf(), normalBtnBg)
        }

        val btn = Button(context).apply {
            text = "Phụ huynh mở khóa (PIN 8 số)"
            setTextColor(
                ColorStateList(
                    arrayOf(
                        intArrayOf(android.R.attr.state_focused),
                        intArrayOf()
                    ),
                    intArrayOf(Color.parseColor("#081020"), Color.WHITE)
                )
            )
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.DEFAULT_BOLD
            isAllCaps = false
            background = btnStates
            isFocusable = true
            isFocusableInTouchMode = true
            setPadding(dp(24), dp(12), dp(24), dp(12))
            setOnClickListener {
                val launchIntent = Intent(context, MainActivity::class.java).apply {
                    addFlags(
                        Intent.FLAG_ACTIVITY_NEW_TASK or
                            Intent.FLAG_ACTIVITY_SINGLE_TOP or
                            Intent.FLAG_ACTIVITY_CLEAR_TOP
                    )
                    putExtra(MainActivity.EXTRA_OPEN_PIN_UNLOCK, true)
                }
                runCatching { context.startActivity(launchIntent) }
            }
        }

        card.addView(brandTag)
        card.addView(title)
        val ownerLp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            topMargin = dp(2)
        }
        card.addView(owner, ownerLp)
        card.addView(subtitle)
        card.addView(countdown)

        val btnLp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            dp(52)
        ).apply {
            topMargin = dp(20)
        }
        card.addView(btn, btnLp)

        val cardLp = FrameLayout.LayoutParams(
            dp(500),
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.CENTER
        ).apply {
            val margin = dp(24)
            setMargins(margin, margin, margin, margin)
        }
        container.addView(card, cardLp)

        val windowType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_SYSTEM_ALERT
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            windowType,
            buildWindowFlags(keepScreenOn),
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.CENTER
        }

        val added = runCatching {
            wm.addView(container, params)
            true
        }.getOrDefault(false)

        if (added) {
            rootView = container
            layoutParams = params
            currentKeepScreenOn = keepScreenOn
            brandTagView = brandTag
            titleView = title
            ownerView = owner
            subtitleView = subtitle
            countdownBadgeView = countdown
            unlockButton = btn
            updateContent(state)
            btn.post { runCatching { btn.requestFocus() } }
        }
    }

    private fun updateContent(state: GuardState) {
        brandTagView?.text = if (state.isTvStandbyBlackout) {
            "KIDSHIELD TV v${BuildConfig.VERSION_NAME} • PHỤ HUYNH ĐÃ TẮT TV TỪ XA"
        } else {
            "KIDSHIELD TV v${BuildConfig.VERSION_NAME} • ĐANG KHÓA BẢO VỆ"
        }
        val (titleText, subtitleText, badgeText) = when {
            state.isTvStandbyBlackout -> Triple(
                "TV đã được Phụ huynh tắt từ xa",
                "Mạng TV đã ngắt, âm thanh đã tắt và toàn bộ ứng dụng/trò chơi đang bị khóa như khi hết giờ xem.",
                "Chờ Phụ huynh mở lại từ điện thoại hoặc bấm bên dưới để nhập PIN 8 số"
            )
            state.lockReason == LockReason.BEDTIME_CURFEW -> Triple(
                "Đã đến 21:00 – Giờ đi ngủ!",
                "Chế độ Trẻ em đã ngắt mạng và khóa trò chơi ngoại tuyến trên TV.",
                "Tự mở lại lúc 06:00 sáng (Giờ TV: ${state.currentClockFormatted})"
            )
            state.isKidsLockedOut -> Triple(
                "Đã hết ${state.watchLimitMinutes} phút xem TV!",
                "Mạng TV đã ngắt và khóa tạm các trò chơi để bé nghỉ ngơi. Nhập PIN 8 số trên TV hoặc trên Điện thoại Phụ huynh để mở khóa.",
                if (state.breakRemainingSeconds > 0) {
                    "Tự mở mạng lại sau ${formatMinutesSeconds(state.breakRemainingSeconds)}"
                } else {
                    "Đang chuẩn bị mở lại mạng cho phiên mới..."
                }
            )
            else -> Triple(
                "TV đang tạm dừng",
                "Mạng TV và các ứng dụng giải trí đang tạm khóa theo lệnh Phụ huynh.",
                "Mở lại từ điện thoại hoặc nhập PIN 8 số"
            )
        }

        titleView?.text = titleText
        ownerView?.text = "Phụ huynh quản lý: ${state.parentOwnerName}"
        subtitleView?.text = subtitleText
        countdownBadgeView?.text = badgeText
    }

    private fun dp(value: Int): Int {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            context.resources.displayMetrics
        ).toInt()
    }

    companion object {
        fun canDrawOverlays(context: Context): Boolean {
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                Settings.canDrawOverlays(context)
            } else {
                true
            }
        }

        fun buildOverlayPermissionIntent(context: Context): Intent {
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:${context.packageName}")
                )
            } else {
                Intent(Settings.ACTION_SETTINGS)
            }
        }
    }
}
