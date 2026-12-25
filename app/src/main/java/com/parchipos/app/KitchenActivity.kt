package com.parchipos.app

import android.app.AlertDialog
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The kitchen's screen ([Kds]): today's open KOTs, oldest first, each with how
 * long it has waited, green, then amber at two thirds of the target time,
 * red past it. Start marks it being made, Ready marks it done. Done shows the
 * finished ones with their times, and the day's average.
 */
class KitchenActivity : ParchiActivity() {

    private lateinit var list: LinearLayout
    private lateinit var summary: TextView
    private lateinit var tabOpen: Button
    private lateinit var tabDone: Button
    private var showDone = false
    private val ui = Handler(Looper.getMainLooper())
    /** The clocks move every 5 seconds; other phones' orders come in with a sync every 30. */
    private var ticks = 0
    private val tick = object : Runnable {
        override fun run() {
            if (ticks++ % 6 == 0) SyncEngine.kick(this@KitchenActivity)
            render()
            ui.postDelayed(this, 5_000)
        }
    }
    private val refresh: () -> Unit = { if (!isFinishing) render() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pad = resources.getDimensionPixelSize(R.dimen.side_padding)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(getColor(R.color.bg)); setPadding(pad, dp(12), pad, 0) }
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        head.addView(TextView(this).apply { text = getString(R.string.title_kitchen); textSize = 26f; typeface = Fonts.display(this@KitchenActivity); setTextColor(getColor(R.color.ink)) },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        head.addView(Button(this).apply {
            isAllCaps = false; setBackgroundResource(R.drawable.btn_secondary); setTextColor(getColor(R.color.ink)); Type.size(this, Type.Role.BODY)
            text = getString(R.string.kds_target, Kds.target(this@KitchenActivity))
            setOnClickListener { askTarget(this) }
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(40)))
        root.addView(head)
        summary = TextView(this).apply { Type.size(this, Type.Role.META); setTextColor(getColor(R.color.ink_soft)); setPadding(0, dp(4), 0, dp(6)) }
        root.addView(summary)
        val tabs = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        tabOpen = tab { showDone = false; render() }
        tabDone = tab { showDone = true; render() }
        tabs.addView(tabOpen, LinearLayout.LayoutParams(0, dp(44), 1f))
        tabs.addView(tabDone, LinearLayout.LayoutParams(0, dp(44), 1f).apply { marginStart = dp(8) })
        root.addView(tabs)
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, 0, 0, dp(24)) }
        root.addView(ScrollView(this).apply { addView(list) }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    override fun onResume() {
        super.onResume()
        SyncEngine.listen(refresh)
        ui.removeCallbacks(tick)
        tick.run()
    }

    override fun onPause() {
        super.onPause()
        SyncEngine.unlisten(refresh)
        ui.removeCallbacks(tick)
    }

    private fun render() {
        list.removeAllViews()
        val now = Cloud.now(this)
        val target = Kds.target(this)
        val all = Kds.tickets(this, Bom.dayOf(now))
        val open = all.filter { !it.done }
        val done = all.filter { it.done }
        val avg = done.takeIf { it.isNotEmpty() }?.map { it.minutes(it.readyAt!!) }?.average()
        val late = done.count { it.minutes(it.readyAt!!) > target } + open.count { it.minutes(now) > target }
        summary.text = getString(R.string.kds_summary, open.size, done.size, avg?.let { Stock.qty(Math.round(it * 10) / 10.0) } ?: "–", late)
        fun styleTab(b: Button, on: Boolean, label: String) {
            b.text = (if (on) "✓ " else "") + label
            b.setBackgroundResource(if (on) R.drawable.btn_primary else R.drawable.btn_secondary)
            b.setTextColor(getColor(if (on) R.color.on_accent else R.color.ink))
        }
        styleTab(tabOpen, !showDone, getString(R.string.kds_open, open.size))
        styleTab(tabDone, showDone, getString(R.string.kds_done, done.size))
        val shown = if (showDone) done.sortedByDescending { it.readyAt } else open
        if (shown.isEmpty()) list.addView(TextView(this).apply {
            text = getString(if (showDone) R.string.kds_none_done else R.string.kds_none_open)
            Type.size(this, Type.Role.TITLE); setTextColor(getColor(R.color.ink_soft)); setPadding(0, dp(24), 0, 0)
        })
        for (t in shown) list.addView(card(t, now, target))
    }

    private fun card(t: Kds.Ticket, now: Long, target: Int): LinearLayout {
        val mins = t.minutes(now)
        val (bg, colour) = when {
            t.done && mins > target -> R.drawable.card to R.color.danger
            t.done -> R.drawable.card to R.color.ok
            mins > target -> R.drawable.tile_danger to R.color.danger
            mins > target * 2.0 / 3 -> R.drawable.tile_settle to R.color.warn
            else -> R.drawable.card to R.color.ok
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            setBackgroundResource(bg)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) }
        }
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        top.addView(text(t.label, 20f, R.color.ink, bold = true).apply { typeface = Fonts.display(this@KitchenActivity) }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        top.addView(text(clock(mins) + if (t.done) " ✓" else "", 20f, colour, bold = true))
        box.addView(top)
        val hm = SimpleDateFormat("HH:mm", Locale.US)
        box.addView(text(listOfNotNull(t.how, getString(R.string.kds_sent, hm.format(Date(t.sentAt))),
            t.startedAt?.let { getString(R.string.kds_started, hm.format(Date(it))) }, t.readyAt?.let { getString(R.string.kds_ready_at, hm.format(Date(it))) }).joinToString("  ·  "), 13f, R.color.ink_soft))
        for ((name, qty) in t.lines) box.addView(text("$qty × $name", 17f, R.color.ink, bold = true).apply { setPadding(0, dp(4), 0, 0) })
        if (t.remark.isNotBlank()) box.addView(text(getString(R.string.kds_remark, t.remark), 15f, R.color.danger, bold = true).apply { setPadding(0, dp(4), 0, 0) })
        val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(10), 0, 0) }
        fun act(label: String, primary: Boolean, to: String) = actions.addView(Button(this).apply {
            text = label; isAllCaps = false; Type.size(this, Type.Role.TITLE)
            setBackgroundResource(if (primary) R.drawable.btn_primary else R.drawable.btn_secondary)
            setTextColor(getColor(if (primary) R.color.on_accent else R.color.ink))
            setOnClickListener { Kds.setStatus(this@KitchenActivity, t, to); render() }
        }, LinearLayout.LayoutParams(0, dp(52), 1f).apply { if (actions.childCount > 0) marginStart = dp(8) })
        when (t.status) {
            Kds.PENDING -> { act(getString(R.string.kds_start), false, Kds.PREPARING); act(getString(R.string.kds_ready), true, Kds.READY) }
            Kds.PREPARING -> act(getString(R.string.kds_ready), true, Kds.READY)
            else -> act(getString(R.string.kds_undo_ready), false, Kds.PREPARING)
        }
        box.addView(actions)
        return box
    }

    private fun askTarget(b: Button) {
        val f = EditText(this).apply { inputType = InputType.TYPE_CLASS_NUMBER; setText(Kds.target(this@KitchenActivity).toString()); selectAll() }
        AlertDialog.Builder(this).setTitle(R.string.kds_target_title).setView(LinearLayout(this).apply { setPadding(dp(24), dp(8), dp(24), 0); addView(f, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)) })
            .setPositiveButton(R.string.btn_ok) { _, _ ->
                f.text.toString().trim().toIntOrNull()?.let { Kds.setTarget(this, it) }
                b.text = getString(R.string.kds_target, Kds.target(this))
                render()
            }.setNegativeButton(android.R.string.cancel, null).show()
    }

    /** 7:05 for seven minutes five seconds; 1:12:00 past an hour. */
    private fun clock(mins: Double): String {
        val s = (mins * 60).toLong().coerceAtLeast(0)
        return if (s >= 3600) String.format(Locale.US, "%d:%02d:%02d", s / 3600, s % 3600 / 60, s % 60) else String.format(Locale.US, "%d:%02d", s / 60, s % 60)
    }

    private fun tab(onClick: () -> Unit) = Button(this).apply { isAllCaps = false; Type.size(this, Type.Role.BODY); setOnClickListener { onClick() } }

    private fun text(t: String, size: Float, colour: Int, bold: Boolean = false) = TextView(this).apply {
        text = t; Type.scaled(this, size); setTextColor(getColor(colour)); if (bold) setTypeface(typeface, Typeface.BOLD)
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
}
