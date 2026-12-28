package com.example.service

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import com.example.data.model.GuardState
import com.example.ui.components.TvBannerContent
import com.example.ui.components.buildTvBannerContent

/**
 * Lightweight, non-focusable floating banner drawn over active TV apps for:
 * 1) Automatic 1-minute pre-lockout warning (before watch limit or 21:00 curfew)
 * 2) Custom parent messages sent from the Parent Phone over local Wi-Fi.
 *
 * Uses FLAG_NOT_FOCUSABLE | FLAG_NOT_TOUCH_MODAL so kids' playback and D-pad controls
 * are never interrupted until actual lockout begins.
 */
class TvWarningBannerController(private val context: Context) {

    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
    private var rootView: LinearLayout? = null
    private var badgeView: TextView? = null
    private var messageView: TextView? = null
    private var countdownView: TextView? = null
    private var currentIsParentMessage: Boolean? = null

    fun syncBanner(state: GuardState, shouldShow: Boolean) {
        if (!shouldShow || !TvLockOverlayController.canDrawOverlays(context)) {
            hide()
            return
        }
        val content = buildTvBannerContent(state)
        if (content == null) {
            hide()
            return
        }
        if (rootView == null) {
            showInternal(content)
        } else {
            updateContent(content)
        }
    }

    fun hide() {
        val view = rootView ?: return
        runCatching { windowManager?.removeViewImmediate(view) }
        rootView = null
        badgeView = null
        messageView = null
        countdownView = null
        currentIsParentMessage = null
    }

    private fun showInternal(content: TvBannerContent) {
        val wm = windowManager ?: return
        val maxBannerWidth = (context.resources.displayMetrics.widthPixels * 0.72f)
            .toInt()
            .coerceIn(dp(280), dp(720))

        val container = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(20), dp(14), dp(20), dp(14))
            elevation = dp(10).toFloat()
            isFocusable = false
            isFocusableInTouchMode = false
            isClickable = false
        }

        val textColumn = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(16)
            }
        }

        val badge = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
            letterSpacing = 0.08f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }

        val message = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 3
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(4)
            }
        }

        textColumn.addView(badge)
        textColumn.addView(message)

        val countdown = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(dp(14), dp(8), dp(14), dp(8))
            maxLines = 1
        }

        container.addView(textColumn)
        container.addView(countdown)

        val params = WindowManager.LayoutParams(
            maxBannerWidth,
            WindowManager.LayoutParams.WRAP_CONTENT,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            } else {
                @Suppress("DEPRECATION")
                WindowManager.LayoutParams.TYPE_PHONE
            },
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = dp(24)
        }

        rootView = container
        badgeView = badge
        messageView = message
        countdownView = countdown
        updateContent(content)
        runCatching { wm.addView(container, params) }.onFailure {
            rootView = null
            badgeView = null
            messageView = null
            countdownView = null
            currentIsParentMessage = null
        }
    }

    private fun updateContent(content: TvBannerContent) {
        val root = rootView ?: return
        if (currentIsParentMessage != content.isParentMessage) {
            currentIsParentMessage = content.isParentMessage
            val accentColor = if (content.isParentMessage) {
                Color.parseColor("#FF38BDF8")
            } else {
                Color.parseColor("#FFF59E0B")
            }
            val pillBgColor = if (content.isParentMessage) {
                Color.parseColor("#3338BDF8")
            } else {
                Color.parseColor("#33F59E0B")
            }
            root.background = GradientDrawable().apply {
                setColor(Color.parseColor("#EC0F172A"))
                cornerRadius = dp(18).toFloat()
                setStroke(dp(2), accentColor)
            }
            badgeView?.setTextColor(accentColor)
            countdownView?.setTextColor(accentColor)
            countdownView?.background = GradientDrawable().apply {
                setColor(pillBgColor)
                cornerRadius = dp(50).toFloat()
            }
        }
        badgeView?.text = content.badgeLabel
        messageView?.text = content.message
        if (content.countdownBadge != null) {
            countdownView?.visibility = View.VISIBLE
            countdownView?.text = content.countdownBadge
        } else {
            countdownView?.visibility = View.GONE
        }
    }

    private fun dp(value: Int): Int {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            context.resources.displayMetrics
        ).toInt()
    }
}
