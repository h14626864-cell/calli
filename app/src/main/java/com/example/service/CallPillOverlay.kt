package com.example.service

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.provider.Settings
import android.telecom.Call
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import com.example.InCallActivity
import com.example.model.RiskLevel

/** Counts visible Aman activities so the floating pill only shows when the app is in the background. */
object AppVisibility {
    @Volatile
    var visibleActivities: Int = 0
}

/**
 * Small "island" pill at the top-center of the screen while a call is running and Aman is not on screen.
 * Shows the caller name, call timer and a risk-colored dot. Tapping it returns to the call screen.
 * Requires the "display over other apps" permission; without it nothing is drawn.
 */
class CallPillOverlay(private val context: Context) {
    private val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private var root: LinearLayout? = null
    private var dot: View? = null
    private var nameView: TextView? = null
    private var timeView: TextView? = null

    private fun dp(v: Int): Int = (v * context.resources.displayMetrics.density).toInt()

    fun update(state: SystemCallUiState, risk: RiskLevel?) {
        val inCall = state.hasCall && (
            state.callState == Call.STATE_ACTIVE ||
                state.callState == Call.STATE_HOLDING ||
                state.callState == Call.STATE_DIALING ||
                state.callState == Call.STATE_CONNECTING
            )
        val shouldShow = inCall && AppVisibility.visibleActivities <= 0 && Settings.canDrawOverlays(context)
        if (!shouldShow) {
            hide()
            return
        }
        if (root == null) show()
        nameView?.text = state.callerDisplayName.ifBlank { state.phoneNumber }
        timeView?.text = if (state.connectedAtMs > 0L) {
            val sec = ((System.currentTimeMillis() - state.connectedAtMs) / 1000L).toInt().coerceAtLeast(0)
            "%02d:%02d".format(sec / 60, sec % 60)
        } else {
            "..."
        }
        val color = when (risk) {
            RiskLevel.SAFE -> Color.parseColor("#2ECC71")
            RiskLevel.SUSPICIOUS -> Color.parseColor("#F5A623")
            RiskLevel.DANGER -> Color.parseColor("#E74C3C")
            else -> Color.parseColor("#9AA0A6")
        }
        (dot?.background as? GradientDrawable)?.setColor(color)
    }

    private fun show() {
        val pill = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(8), dp(16), dp(8))
            background = GradientDrawable().apply {
                setColor(Color.BLACK)
                cornerRadius = dp(100).toFloat()
            }
        }
        val dotView = View(context).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#9AA0A6"))
            }
        }
        pill.addView(dotView, LinearLayout.LayoutParams(dp(10), dp(10)).apply { marginEnd = dp(8) })

        val name = TextView(context).apply {
            setTextColor(Color.WHITE)
            textSize = 14f
            setTypeface(typeface, Typeface.BOLD)
            maxWidth = dp(150)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        pill.addView(name)

        val time = TextView(context).apply {
            setTextColor(Color.parseColor("#B0B0B0"))
            textSize = 13f
            setPadding(dp(10), 0, 0, 0)
        }
        pill.addView(time)

        pill.setOnClickListener {
            try {
                context.startActivity(
                    Intent(context, InCallActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
                )
            } catch (_: Exception) {
            }
        }

        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = dp(6)
        }
        try {
            wm.addView(pill, lp)
            root = pill
            dot = dotView
            nameView = name
            timeView = time
        } catch (_: Exception) {
            root = null
        }
    }

    fun hide() {
        val r = root ?: return
        try {
            wm.removeView(r)
        } catch (_: Exception) {
        }
        root = null
        dot = null
        nameView = null
        timeView = null
    }
}
