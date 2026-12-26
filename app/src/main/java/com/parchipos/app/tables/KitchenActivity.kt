package com.parchipos.app.tables

import android.app.AlertDialog
import android.content.res.Configuration
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Space
import android.widget.TextView
import com.parchipos.app.R
import com.parchipos.app.stock.Bom
import com.parchipos.app.stock.Stock
import com.parchipos.app.sync.Cloud
import com.parchipos.app.sync.SyncEngine
import com.parchipos.app.ui.Fonts
import com.parchipos.app.ui.ParchiActivity
import com.parchipos.app.ui.Type
import com.parchipos.app.ui.Ui
import com.parchipos.app.ui.dp
import com.parchipos.app.ui.text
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

    private lateinit var root: LinearLayout
    private lateinit var list: LinearLayout
    /** Cards side by side: one on a phone, more on a tablet. */
    private var columns = 1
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
        root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(getColor(R.color.bg)) }
        val target = Ui.button(this, getString(R.string.kds_target, Kds.target(this)))
        target.setOnClickListener { askTarget(target) }
        root.addView(Ui.header(this, getString(R.string.title_kitchen), target))
        summary = TextView(this).apply { Type.size(this, Type.Role.META); setTextColor(getColor(R.color.ink_soft)); setPadding(0, dp(4), 0, dp(6)) }
        root.addView(summary)
        tabOpen = Ui.button(this, "") { showDone = false; render() }
        tabDone = Ui.button(this, "") { showDone = true; render() }
        root.addView(Ui.row(this, tabOpen, tabDone), Ui.fullWidth(this))
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, 0, 0, dp(24)) }
        root.addView(ScrollView(this).apply { addView(list) }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        layoutPage()
        setContentView(root)
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    /** A tablet on the kitchen wall is all cards: only a small margin, and as many columns as fit. */
    private fun layoutPage() {
        val w = resources.configuration.screenWidthDp
        val pad = if (w >= 600) dp(20) else resources.getDimensionPixelSize(R.dimen.side_padding)
        root.setPadding(pad, dp(12), pad, 0)
        columns = ((w - 40) / CARD_DP).coerceIn(1, 4)
    }

    /** Turned, or a fold opened: the manifest keeps the screen, so the cards are laid out again here. */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        layoutPage()
        render()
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
        val late = all.count { it.late(target, now) }
        summary.text = getString(R.string.kds_summary, open.size, done.size, avg?.let { Stock.qty(Math.round(it * 10) / 10.0) } ?: "–", late)
        fun styleTab(b: Button, on: Boolean, label: String) {
            b.text = (if (on) "✓ " else "") + label
            Ui.choose(b, on)
        }
        styleTab(tabOpen, !showDone, getString(R.string.kds_open, open.size))
        styleTab(tabDone, showDone, getString(R.string.kds_done, done.size))
        val shown = if (showDone) done.sortedByDescending { it.readyAt } else open
        if (shown.isEmpty()) list.addView(TextView(this).apply {
            text = getString(if (showDone) R.string.kds_none_done else R.string.kds_none_open)
            Type.size(this, Type.Role.TITLE); setTextColor(getColor(R.color.ink_soft)); setPadding(0, dp(24), 0, 0)
        })
        // Oldest first, read along each row.
        for (group in shown.chunked(columns)) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; isBaselineAligned = false }
            for (i in 0 until columns) {
                val lp = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { if (i > 0) marginStart = dp(10) }
                row.addView(group.getOrNull(i)?.let { card(it, now, target) } ?: Space(this), lp)
            }
            list.addView(row, Ui.fullWidth(this, top = 10))
        }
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
        }
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        top.addView(text(t.label, Type.Role.HEADING, R.color.ink, bold = true).apply { typeface = Fonts.display(this@KitchenActivity) },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        top.addView(text(clock(mins) + if (t.done) " ✓" else "", Type.Role.HEADING, colour, bold = true))
        box.addView(top)
        val hm = SimpleDateFormat("HH:mm", Locale.US)
        box.addView(text(listOfNotNull(t.how, getString(R.string.kds_sent, hm.format(Date(t.sentAt))),
            t.startedAt?.let { getString(R.string.kds_started, hm.format(Date(it))) }, t.readyAt?.let { getString(R.string.kds_ready_at,
                hm.format(Date(it))) }).joinToString("  ·  "), Type.Role.META, R.color.ink_soft))
        for ((name, qty) in t.lines) box.addView(text("$qty × $name", Type.Role.AMOUNT, R.color.ink, bold = true).apply { setPadding(0, dp(4), 0, 0) })
        if (t.remark.isNotBlank()) box.addView(text(getString(R.string.kds_remark, t.remark), Type.Role.TITLE, R.color.danger, bold = true).apply { setPadding(0, dp(4), 0, 0) })
        fun act(label: Int, primary: Boolean, to: String) =
            Ui.button(this, getString(label), primary, Type.Role.TITLE, minDp = 52) { Kds.setStatus(this, t, to); render() }
        val actions = when (t.status) {
            Kds.PENDING -> arrayOf(act(R.string.kds_start, false, Kds.PREPARING), act(R.string.kds_ready, true, Kds.READY))
            Kds.PREPARING -> arrayOf(act(R.string.kds_ready, true, Kds.READY))
            else -> arrayOf(act(R.string.kds_undo_ready, false, Kds.PREPARING))
        }
        box.addView(Ui.row(this, *actions), Ui.fullWidth(this, top = 10))
        return box
    }

    private fun askTarget(b: Button) {
        val f = EditText(this).apply { inputType = InputType.TYPE_CLASS_NUMBER; setText(Kds.target(this@KitchenActivity).toString()); selectAll() }
        AlertDialog.Builder(this).setTitle(R.string.kds_target_title).setView(LinearLayout(this).apply { setPadding(dp(24), dp(8), dp(24), 0)
            addView(f, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)) })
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

    companion object {
        /** The least width a card reads well at. */
        private const val CARD_DP = 280
    }
}
