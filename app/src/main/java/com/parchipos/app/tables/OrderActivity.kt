package com.parchipos.app.tables

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Paint
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.ArrayAdapter
import android.widget.AutoCompleteTextView
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.parchipos.app.MainActivity
import com.parchipos.app.R
import com.parchipos.app.access.Manager
import com.parchipos.app.access.Rules
import com.parchipos.app.customers.Ledger
import com.parchipos.app.data.Store
import com.parchipos.app.printing.Kot
import com.parchipos.app.printing.Printer
import com.parchipos.app.sales.CREDIT
import com.parchipos.app.sales.SPLIT
import com.parchipos.app.sales.Sale
import com.parchipos.app.sales.Sales
import com.parchipos.app.sync.Cloud
import com.parchipos.app.sync.Sync
import com.parchipos.app.sync.SyncEngine
import com.parchipos.app.till.SplitPay
import com.parchipos.app.ui.Dialogs
import com.parchipos.app.ui.Fonts
import com.parchipos.app.ui.ParchiActivity
import com.parchipos.app.ui.Type
import com.parchipos.app.ui.Ui
import com.parchipos.app.ui.dp
import com.parchipos.app.ui.heading
import com.parchipos.app.ui.text
import com.parchipos.app.ui.toast
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread

/**
 * One party's order: every round it sent to the kitchen (from any device),
 * what that adds up to, and what can be done with it: more items, the bill,
 * settling it, moving or combining tables, taking an item back, cancelling.
 * A party merged into another shows as part of the other's order.
 */
class OrderActivity : ParchiActivity() {

    private lateinit var body: LinearLayout
    private lateinit var actions: LinearLayout
    private var orderId = ""
    /** The rounds as the kitchen got them: folded under "So far" until someone opens them. */
    private var showRounds: Boolean? = null
    private val refresh: () -> Unit = { if (!isFinishing) render() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        orderId = intent.getStringExtra(EXTRA_ORDER) ?: run { finish(); return }
        val pad = resources.getDimensionPixelSize(R.dimen.side_padding)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(getColor(R.color.bg))
        }
        body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, dp(12), pad, dp(16))
        }
        root.addView(ScrollView(this).apply { addView(body) }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(pad, dp(8), pad, dp(12))
            setBackgroundColor(getColor(R.color.card))
        }
        root.addView(actions)
        setContentView(root)
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    override fun onResume() {
        super.onResume()
        SyncEngine.listen(refresh)
        SyncEngine.kick(this)
        render()
    }

    override fun onPause() {
        super.onPause()
        SyncEngine.unlisten(refresh)
    }

    private class Party(val root: Tables.Order, val orders: List<Tables.Order>, val table: Tables.Table?, val rounds: List<Tables.Round>, val unbilled: List<Tables.Round>, val bills: List<Sale>)

    private fun party(): Party? {
        val all = Tables.orders(this).associateBy { it.id }
        val o = all[orderId] ?: return null
        val root = Tables.root(all, o)
        val orders = Tables.group(all, root).ifEmpty { listOf(root) }
        val ids = orders.map { it.id }.toSet()
        return Party(root, orders, Tables.tables(this, includeOff = true).find { it.id == root.tableId },
            Tables.rounds(this, ids), Tables.unbilled(this, orders), Tables.billsOf(this, ids).sortedBy { it.time })
    }

    private fun render() {
        body.removeAllViews()
        actions.removeAllViews()
        val p = party() ?: run { finish(); return }
        val name = p.table?.name ?: "?"
        orderId = p.root.id

        val unsettled = p.bills.filter { it.unsettled && !it.voided }
        val waiting = if (p.root.status == Tables.CANCELLED) emptyList() else Kot.pending(this, p.rounds)
        val (net, over) = Tables.net(p.unbilled)
        addHead(p, name)
        addNotices(p, unsettled)
        if (waiting.isNotEmpty()) addWaiting(name, waiting)
        if (net.isNotEmpty()) addSoFar(net)
        addRounds(p, name, waiting, folded = net.isNotEmpty())
        if (over) body.addView(text(getString(R.string.order_overcancelled), Type.Role.META, R.color.danger).apply { setPadding(0, dp(8), 0, 0) })
        addActions(p, name, unsettled, anything = net.isNotEmpty())
    }

    private fun addHead(p: Party, name: String) {
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        top.addView(smallButton(this, getString(R.string.btn_back_tables)) { finish() })
        top.addView(text(name, Type.Role.SCREEN).apply { typeface = Fonts.display(this@OrderActivity)
            setPadding(dp(12), 0, 0, 0) }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        body.addView(top)
        val covers = p.orders.sumOf { it.covers ?: 0 }
        body.addView(text(getString(R.string.order_opened, time(p.root.openedAt), deviceName(p.root.deviceId)) + "   ·   " +
            (if (covers > 0) resources.getQuantityString(R.plurals.order_guests, covers, covers) else getString(R.string.order_guests_none)), Type.Role.BODY, R.color.ink_soft).apply {
            setPadding(0, dp(4), 0, dp(8))
            setOnClickListener { if (p.root.open) askGuests(p) }
        })
        p.orders.filter { it.id != p.root.id }.forEach { m ->
            val from = Tables.tables(this, includeOff = true).find { it.id == m.tableId }?.name
            body.addView(text(getString(R.string.order_merged_in, from ?: "?"), Type.Role.META, R.color.ink_soft))
        }
    }

    private fun addNotices(p: Party, unsettled: List<Sale>) {
        for (b in unsettled) body.addView(banner(getString(R.string.order_billed, b.label, MainActivity.rs(b.total)), R.color.warn))
        if (p.root.status == Tables.BILLED && p.unbilled.isNotEmpty()) body.addView(banner(resources.getQuantityString(R.plurals.order_late_rounds, p.unbilled.size, p.unbilled.size), R.color.danger))
        if (p.root.status == Tables.CANCELLED) body.addView(banner(p.root.cancelReason, R.color.ink_soft))
    }

    /** Rounds saved with KOT off, or a QR order that failed to print: the kitchen hasn't been told yet. One tap sends them all on one slip. */
    private fun addWaiting(name: String, waiting: List<Tables.Round>) {
        val n = waiting.sumOf { r -> r.lines.filter { it.qty > 0 }.sumOf { it.qty } }
        body.addView(banner(resources.getQuantityString(R.plurals.kot_waiting, n, n), R.color.warn))
        body.addView(Button(this).apply {
            text = getString(R.string.btn_print_kot)
            isAllCaps = false
            Type.size(this, Type.Role.TITLE)
            setTextColor(getColor(R.color.on_accent))
            setBackgroundResource(R.drawable.btn_primary)
            setOnClickListener { printKot(name) }
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(52)).apply { topMargin = dp(8) })
    }

    /** What the next bill comes to, first: the question at a busy table. */
    private fun addSoFar(net: List<Tables.Net>) {
        body.addView(heading(getString(R.string.order_so_far)))
        net.forEach { body.addView(lineRow(it.line.copy(qty = it.qty), struck = false)) }
        body.addView(text(net.sumOf { it.qty }.let { n -> resources.getQuantityString(R.plurals.order_total, n, n, MainActivity.rs(net.sumOf { it.amount })) }, Type.Role.HEADING).apply {
            typeface = Fonts.display(this@OrderActivity)
            gravity = Gravity.END; setPadding(0, dp(10), 0, 0)
        })
    }

    /** Every round, oldest first, each as the kitchen got it; [folded] until asked for while there is a "So far". */
    private fun addRounds(p: Party, name: String, waiting: List<Tables.Round>, folded: Boolean) {
        if (p.rounds.isEmpty()) body.addView(text(getString(R.string.order_empty), Type.Role.TITLE, R.color.ink_soft).apply { setPadding(0, dp(16), 0, 0) })
        else {
            val open = showRounds ?: !folded
            body.addView(text(getString(if (open) R.string.rounds_hide else R.string.rounds_show, p.rounds.size), Type.Role.BODY, R.color.accent, bold = true).apply {
                setPadding(0, dp(22), 0, dp(6))
                setOnClickListener { showRounds = !open; render() }
            })
            if (open) {
                if (p.root.open && p.rounds.any { r -> r !in p.unbilled || r.lines.any { it.qty > 0 } }) body.addView(text(getString(R.string.rounds_takeback_hint), Type.Role.META, R.color.ink_faint))
                var no = 0
                for (r in p.rounds) {
                    if (r.lines.any { it.qty >= 0 }) no++
                    addRound(p, name, r, no, waiting = waiting.any { it.id == r.id })
                }
            }
        }
    }

    private fun addRound(p: Party, name: String, r: Tables.Round, no: Int, waiting: Boolean) {
        val back = r.lines.all { it.qty < 0 }
        val head = if (back) getString(R.string.round_takeback, time(r.time), r.origin) else getString(R.string.round_header, no, time(r.time), r.origin)
        body.addView(heading(head + (if (!r.synced) "   " + getString(R.string.round_unsynced) else "") +
            (if (waiting) "   " + getString(R.string.round_no_kot) else "")))
        val onBill = r !in p.unbilled
        r.lines.forEachIndexed { i, l ->
            val row = lineRow(l, struck = l.qty < 0)
            if (l.qty > 0 && p.root.open && !onBill) row.setOnClickListener { takeBack(p, name, r, i) }
            body.addView(row)
        }
    }

    /** What can be done now. */
    private fun addActions(p: Party, name: String, unsettled: List<Sale>, anything: Boolean) {
        when {
            p.root.open -> {
                action(getString(R.string.btn_order_add_items), primary = false) { startActivity(p.table?.let { MainActivity.forTable(this, it, p.root.id, null) }) }
                if (anything) action(getString(R.string.btn_print_bill), primary = true) { printBill(name) }
                action(getString(R.string.btn_more), primary = false) { more(p, name) }
            }
            unsettled.isNotEmpty() -> {
                action(getString(R.string.btn_reopen), primary = false) { reopen(name, unsettled.last()) }
                if (p.unbilled.isNotEmpty()) action(getString(R.string.btn_bill_rest), primary = false) { printBill(name) }
                action(getString(R.string.btn_settle), primary = true) { TableUi.settle(this, unsettled.first(), name) { render() } }
            }
            p.root.status == Tables.BILLED && p.unbilled.isNotEmpty() -> {
                p.bills.lastOrNull { !it.voided }?.let { b -> action(getString(R.string.btn_reopen), primary = false) { reopen(name, b) } }
                action(getString(R.string.btn_bill_rest), primary = true) { printBill(name) }
            }
        }
    }

    // ── actions ─────────────────────────────────────────────────────────

    /** Every round still waiting for its KOT, on one kitchen slip. */
    private fun printKot(name: String) {
        // Read again: another phone may have printed them, or a dish been taken back, since the screen was drawn.
        val p = party() ?: return
        val waiting = Kot.pending(this, p.rounds)
        val slip = Kot.combined(waiting) ?: return render()
        val no = p.rounds.count { r -> r.lines.any { it.qty > 0 } }
        Printer.round(this, name, slip, no, p.orders.sumOf { it.covers ?: 0 }.takeIf { it > 0 }) { err ->
            // On paper is on paper, even if the screen has been left meanwhile.
            if (err == null) {
                Kot.markPrinted(this, waiting.map { it.id })
                Sync.kick(this)
            }
            if (isFinishing) return@round
            if (err == null) {
                Toast.makeText(this, getString(R.string.kot_printed, name), Toast.LENGTH_SHORT).show()
                render()
            } else Toast.makeText(this, getString(R.string.kitchen_print_failed, name, err), Toast.LENGTH_LONG).show()
        }
    }

    /**
     * The bill: sync first so every device's rounds are in, then a preview with the
     * discount and the outlet's service charge (which the guest may refuse), then print.
     */
    private fun printBill(name: String) {
        Toast.makeText(this, R.string.syncing_first, Toast.LENGTH_SHORT).show()
        thread {
            val err = SyncEngine.runOnce(this)
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                if (err.isEmpty()) preview(name) else AlertDialog.Builder(this)
                    .setTitle(R.string.bill_offline_title)
                    .setMessage(getString(R.string.bill_offline_body) + "\n\n" + err)
                    .setPositiveButton(R.string.btn_print_anyway) { _, _ -> preview(name) }
                    .setNegativeButton(android.R.string.cancel, null)
                    .show()
            }
        }
    }

    private fun preview(name: String) {
        val p = party() ?: return
        val net = Tables.net(p.unbilled).first
        if (net.isEmpty()) { render(); return }
        BillPreview(this, name, net) { bill ->
            val sale = Tables.bill(this, p.root, name, net, p.unbilled.map { it.id }, bill.discount, bill.reason, bill.servicePct, bill.approvals,
                customer = bill.guestName, customerPhone = bill.guestPhone)
            Printer.sale(this, sale, true, false) { failed ->
                if (failed.isNotEmpty() && !isFinishing) toast(getString(R.string.reprint_failed, failed.joinToString("; ") { "${it.printer}: ${it.reason}" }))
            }
            toast(getString(R.string.bill_printed, name))
            Sync.kick(this)
            render()
        }.show()
    }

    /** One dish back from the kitchen: how many, and why (the kitchen's CANCEL slip says). */
    private fun takeBack(p: Party, name: String, r: Tables.Round, idx: Int) {
        val l = r.lines[idx]
        Manager.approve(this, Rules.CANCEL_SENT) { approval ->
            val qty = EditText(this).apply { inputType = InputType.TYPE_CLASS_NUMBER; setText(if (l.qty == 1) "1" else "") }
            val why = EditText(this)
            val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(24), dp(8), dp(24), 0)
                Ui.addField(this, getString(R.string.takeback_qty, l.qty), qty); Ui.addField(this, getString(R.string.takeback_reason), why) }
            val d = AlertDialog.Builder(this).setTitle(getString(R.string.takeback_title, l.name)).setView(box)
                .setPositiveButton(R.string.btn_takeback, null).setNegativeButton(android.R.string.cancel, null).create()
            d.show()
            d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val n = qty.text.toString().trim().toIntOrNull()
                val reason = why.text.toString().trim()
                when {
                    n == null || n < 1 || n > l.qty -> qty.error = getString(R.string.takeback_qty, l.qty)
                    reason.isEmpty() -> why.error = getString(R.string.takeback_reason)
                    else -> {
                        d.dismiss()
                        // Never sent to the kitchen: it just won't be on the KOT, so there is nothing to cancel there.
                        val unsent = Kot.pending(this, party()?.rounds ?: p.rounds).any { it.id == r.id }
                        val round = Tables.takeBack(this, p.root.id, r, idx, n, reason, approval)
                        if (!unsent) Printer.round(this, name, round, 0,
                            null) { err -> if (err != null) Toast.makeText(this, getString(R.string.kitchen_print_failed, name, err), Toast.LENGTH_LONG).show() }
                        Toast.makeText(this, getString(R.string.taken_back, l.name), Toast.LENGTH_SHORT).show()
                        Sync.kick(this)
                        render()
                    }
                }
            }
        }
    }

    private fun more(p: Party, name: String) {
        val items = listOf(
            getString(R.string.order_more_move) to { move(p, name) },
            getString(R.string.order_more_merge) to { merge(p, name) },
            getString(R.string.order_more_guests) to { askGuests(p) },
            getString(R.string.order_more_reprint_round) to { reprintRound(p, name) },
            getString(R.string.order_more_cancel) to { cancel(p, name) },
        )
        AlertDialog.Builder(this).setTitle(name).setItems(items.map { it.first }.toTypedArray()) { _, i -> items[i].second() }.show()
    }

    private fun move(p: Party, name: String) {
        val free = Tables.states(this).filter { it.free && it.table.active && it.table.id != p.root.tableId }.map { it.table }
        if (free.isEmpty()) { Toast.makeText(this, R.string.no_free_tables, Toast.LENGTH_SHORT).show(); return }
        AlertDialog.Builder(this).setTitle(getString(R.string.pick_table_move, name)).setItems(free.map { it.name }.toTypedArray()) { _, i ->
            Store.tx(this) { p.orders.forEach { Tables.move(this, it, free[i]) } }
            Toast.makeText(this, getString(R.string.moved_to, free[i].name), Toast.LENGTH_SHORT).show()
            Sync.kick(this)
            render()
        }.show()
    }

    /** This party bills with another table's: it points at that order, and its rounds go on that bill. */
    private fun merge(p: Party, name: String) {
        val others = Tables.states(this).flatMap { s -> s.running.map { s.table to it } }.filter { it.second.id != p.root.id }
        if (others.isEmpty()) { Toast.makeText(this, R.string.no_other_orders, Toast.LENGTH_SHORT).show(); return }
        AlertDialog.Builder(this).setTitle(getString(R.string.pick_table_merge, name)).setItems(others.map { it.first.name }.toTypedArray()) { _, i ->
            val (table, into) = others[i]
            Tables.merge(this, p.root, into)
            Toast.makeText(this, getString(R.string.merged_with, name, table.name), Toast.LENGTH_SHORT).show()
            Sync.kick(this)
            orderId = into.id
            render()
        }.show()
    }

    private fun askGuests(p: Party) {
        val input = EditText(this).apply { inputType = InputType.TYPE_CLASS_NUMBER; setText(p.root.covers?.toString() ?: ""); selectAll() }
        val box = LinearLayout(this).apply { setPadding(dp(24), dp(8), dp(24), 0)
            addView(input, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)) }
        AlertDialog.Builder(this).setTitle(getString(R.string.covers_title, p.table?.name ?: "")).setView(box)
            .setPositiveButton(R.string.btn_ok) { _, _ ->
                Tables.setCovers(this, p.root, input.text.toString().trim().toIntOrNull()?.takeIf { it in 1..999 })
                Sync.kick(this)
                render()
            }
            .setNegativeButton(android.R.string.cancel, null).show()
    }

    private fun reprintRound(p: Party, name: String) {
        if (p.rounds.isEmpty()) return
        var n = 0
        val labels = p.rounds.map { r -> if (r.lines.all { it.qty < 0 }) getString(R.string.round_takeback, time(r.time), r.origin) else getString(R.string.round_header, ++n, time(r.time), r.origin) }
        AlertDialog.Builder(this).setTitle(R.string.order_more_reprint_round).setItems(labels.toTypedArray()) { _, i ->
            val r = p.rounds[i]
            val no = p.rounds.take(i + 1).count { x -> x.lines.any { it.qty > 0 } }
            Printer.round(this, name, r, no, p.orders.sumOf { it.covers ?: 0 }.takeIf { it > 0 }) { err ->
                Toast.makeText(this, err?.let { getString(R.string.kitchen_print_failed, name, it) } ?: getString(R.string.reprint_ok, name), Toast.LENGTH_SHORT).show()
            }
        }.show()
    }

    private fun cancel(p: Party, name: String) {
        val go = { approval: Manager.Approval? ->
            Dialogs.askReason(this, getString(R.string.cancel_order_title, name) + "\n" + getString(R.string.cancel_order_body), getString(R.string.order_more_cancel)) { reason ->
                Store.tx(this) { p.orders.forEach { Tables.cancel(this, it, reason, approval) } }
                Toast.makeText(this, getString(R.string.order_cancelled, name), Toast.LENGTH_SHORT).show()
                Sync.kick(this)
                finish()
            }
        }
        // Nothing sent yet costs the kitchen nothing; otherwise it is a take-back of everything.
        if (p.rounds.isEmpty()) go(null) else Manager.approve(this, Rules.CANCEL_SENT) { go(it) }
    }

    private fun reopen(name: String, bill: Sale) {
        Manager.approve(this, Rules.REOPEN_BILL) { approval ->
            AlertDialog.Builder(this)
                .setTitle(getString(R.string.reopen_title, name))
                .setMessage(getString(R.string.reopen_body, bill.invoiceNo ?: bill.label))
                .setPositiveButton(R.string.btn_reopen) { _, _ ->
                    Tables.reopen(this, bill, approval)
                    Toast.makeText(this, getString(R.string.reopened, name), Toast.LENGTH_SHORT).show()
                    Sync.kick(this)
                    render()
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }
    }

    // ── views ───────────────────────────────────────────────────────────

    private fun lineRow(l: Tables.Line, struck: Boolean): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(40)
            setBackgroundResource(R.drawable.row_bg_plain)
        }
        val label = "${Math.abs(l.qty)} × ${l.name}" + (if (l.note.isNotBlank()) "  ·  ${l.note}" else "") + (if (l.reason.isNotBlank()) "  ·  ${l.reason}" else "")
        row.addView(text(label, Type.Role.TITLE, if (struck) R.color.danger else R.color.ink), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(text((if (l.qty < 0) "−" else "") + MainActivity.rs(Math.abs(l.price * l.qty)), Type.Role.TITLE, if (struck) R.color.danger else R.color.ink))
        if (struck) for (i in 0 until row.childCount) (row.getChildAt(i) as TextView).paintFlags = Paint.STRIKE_THRU_TEXT_FLAG
        return row
    }

    /** A slip-style heading: small mono capitals. */
    private fun banner(t: String, colour: Int) = text(t, Type.Role.BODY, colour, bold = true).apply {
        setPadding(dp(12), dp(10), dp(12), dp(10))
        setBackgroundResource(R.drawable.card)
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) }
    }

    /**
     * The bar along the bottom. On a small phone or with large text a label
     * can need two lines ("Move or / merge"): the button grows to fit it
     * instead of cutting the second line off.
     */
    private fun action(label: String, primary: Boolean, onClick: () -> Unit) {
        actions.addView(Button(this).apply {
            text = label
            isAllCaps = false
            Type.size(this, Type.Role.TITLE)
            maxLines = 2
            setLineSpacing(0f, 0.95f)
            minHeight = dp(52); minimumHeight = dp(52)
            setPadding(dp(8), dp(6), dp(8), dp(6))
            setTextColor(getColor(if (primary) R.color.on_accent else R.color.ink))
            setBackgroundResource(if (primary) R.drawable.btn_primary else R.drawable.btn_secondary)
            setOnClickListener { onClick() }
        // MATCH_PARENT in the wrap-content bar: all as tall as the tallest, so a two-line label doesn't leave the row ragged.
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, if (primary) 1.4f else 1f).apply { if (actions.childCount > 0) marginStart = dp(8) })
    }

    private fun deviceName(id: String?) = Cloud.phones(this).find { it.id == id }?.name ?: ""

    private fun time(t: Long) = SimpleDateFormat("HH:mm", Locale.US).format(Date(t))

    companion object {
        const val EXTRA_ORDER = "order"

        fun smallButton(a: ParchiActivity, label: String, onClick: () -> Unit) = Ui.button(a, label, onClick = onClick).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginEnd = a.dp(8) }
        }
    }
}

/** Dialogs shared by the order screen and Sales. */
object TableUi {
    /** Settles a printed table bill: Cash, UPI, or on a customer's dues. */
    fun settle(a: Activity, sale: Sale, name: String, done: () -> Unit) {
        val modes = listOf("CASH" to R.string.pay_cash, "UPI" to R.string.pay_upi, SPLIT to R.string.pay_split_long, CREDIT to R.string.pay_credit)
        AlertDialog.Builder(a)
            .setTitle(a.getString(R.string.settle_title, name, MainActivity.rs(sale.total)))
            .setItems(modes.map { a.getString(it.second) }.toTypedArray()) { _, i ->
                val mode = modes[i].first
                if (mode == SPLIT) {
                    SplitPay.ask(a, sale.total) { parts ->
                        Sales.settle(a, sale.uid, SPLIT, split = parts)
                        Toast.makeText(a, a.getString(R.string.table_settled, name, sale.copy(payment = SPLIT, split = parts).splitText(MainActivity::rs)), Toast.LENGTH_SHORT).show()
                        Sync.kick(a)
                        done()
                    }
                    return@setItems
                }
                if (mode != CREDIT) {
                    Sales.settle(a, sale.uid, mode)
                    Toast.makeText(a, a.getString(R.string.table_settled, name, a.getString(modes[i].second)), Toast.LENGTH_SHORT).show()
                    Sync.kick(a)
                    done()
                    return@setItems
                }
                val who = AutoCompleteTextView(a).apply {
                    setAdapter(ArrayAdapter(a, android.R.layout.simple_dropdown_item_1line, Ledger.names(a)))
                    threshold = 1
                    hint = a.getString(R.string.settle_customer)
                    inputType = InputType.TYPE_TEXT_FLAG_CAP_WORDS
                }
                val pad = a.dp(24)
                val box = LinearLayout(a).apply { setPadding(pad, pad / 3, pad, 0)
                    addView(who, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)) }
                val d = AlertDialog.Builder(a).setTitle(R.string.settle_customer).setView(box)
                    .setPositiveButton(R.string.btn_settle, null).setNegativeButton(android.R.string.cancel, null).create()
                d.show()
                d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                    val n = who.text.toString().trim()
                    if (n.isEmpty()) { who.error = a.getString(R.string.err_credit_name); return@setOnClickListener }
                    d.dismiss()
                    Sales.settle(a, sale.uid, CREDIT, n)
                    Toast.makeText(a, a.getString(R.string.table_settled, name, a.getString(R.string.pay_credit)), Toast.LENGTH_SHORT).show()
                    Sync.kick(a)
                    done()
                }
            }
            .show()
    }
}
