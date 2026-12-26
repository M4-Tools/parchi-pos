package com.parchipos.app.ui

import android.app.Activity
import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.TextView
import com.parchipos.app.R
import com.parchipos.app.settings.Prefs

/**
 * What the till tells the person at it, without a dialog in the way:
 * a bar at the bottom with an Undo where something was just removed, and a
 * short sound and buzz when a sale is saved (Settings can turn them off).
 */
object Feedback {
    private val ui = Handler(Looper.getMainLooper())
    private var showing: PopupWindow? = null
    private const val PREF_SOUND = "sound.sale"

    fun soundOn(c: Context): Boolean = Prefs.p(c).getBoolean(PREF_SOUND, true)
    fun setSound(c: Context, on: Boolean) = Prefs.p(c).edit().putBoolean(PREF_SOUND, on).apply()

    /**
     * A bar along the bottom for [ms]: [message], and an [action] (Undo) that runs [onAction].
     * One at a time: a new one replaces the last.
     */
    fun bar(a: Activity, message: String, action: String? = null, ms: Long = 5_000, onAction: (() -> Unit)? = null) {
        if (a.isFinishing) return
        showing?.dismiss()
        val d = a.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        val row = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(12), dp(8), dp(12))
            background = GradientDrawable().apply { cornerRadius = dp(6).toFloat(); setColor(a.getColor(R.color.ink)) }
            elevation = dp(6).toFloat()
        }
        row.addView(TextView(a).apply {
            text = message
            Type.size(this, Type.Role.TITLE)
            setTextColor(a.getColor(R.color.bg))
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val popup = PopupWindow(row, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, false)
        if (action != null && onAction != null) {
            row.addView(TextView(a).apply {
                text = action
                Type.size(this, Type.Role.TITLE)
                setTypeface(Fonts.sans(a), android.graphics.Typeface.BOLD)
                setTextColor(a.getColor(R.color.accent_soft))
                setPadding(dp(16), dp(8), dp(12), dp(8))
                setOnClickListener { popup.dismiss(); onAction() }
            })
        }
        val root = a.window.decorView
        try {
            popup.showAtLocation(root, Gravity.BOTTOM or Gravity.FILL_HORIZONTAL, 0, dp(24))
            popup.update(dp(12), dp(24), root.width - dp(24), -1)
        } catch (_: Exception) {
            return // the window is going away
        }
        showing = popup
        ui.postDelayed({ if (showing === popup) { popup.dismiss(); showing = null } }, ms)
    }

    /** A sale went through: a short buzz and a soft tone, so the counter knows without looking. */
    fun sale(view: View) {
        view.performHapticFeedback(if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.VIRTUAL_KEY)
        if (soundOn(view.context)) tone(ToneGenerator.TONE_PROP_ACK, 180)
    }

    /** Something didn't go through (a slip didn't print): a different, double tone. */
    fun failed(view: View) {
        view.performHapticFeedback(if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.REJECT else HapticFeedbackConstants.LONG_PRESS)
        if (soundOn(view.context)) tone(ToneGenerator.TONE_PROP_NACK, 300)
    }

    private fun tone(kind: Int, ms: Int) {
        try {
            val g = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 60)
            g.startTone(kind, ms)
            ui.postDelayed({ g.release() }, ms + 200L)
        } catch (_: Exception) {
            // No audio on this device right now: the buzz is enough.
        }
    }
}
