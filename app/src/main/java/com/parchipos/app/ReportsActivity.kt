package com.parchipos.app

import android.app.DatePickerDialog
import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import kotlin.concurrent.thread

/**
 * The reports dashboard: pick the days (today, yesterday, this week, this
 * month, or any two dates), see the figures, and download any report as a
 * CSV: sales register, item-wise sales, GST summary, payments, consumption,
 * stock register, stock now, purchases, production, wastage, KOT times and
 * customers ([Reports]).
 */
class ReportsActivity : ParchiActivity() {

    private lateinit var body: LinearLayout
    private lateinit var rangeLabel: TextView
    private lateinit var quick: FlowRow
    private var picked = 0
    private val from: Calendar = Calendar.getInstance()
    private val to: Calendar = Calendar.getInstance()
    private var pending: String? = null

    private val fromKey get() = Reports.range(from)
    private val toKey get() = Reports.range(to)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pad = resources.getDimensionPixelSize(R.dimen.side_padding)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(getColor(R.color.bg)); setPadding(pad, dp(12), pad, 0) }
        root.addView(Ui.header(this, getString(R.string.title_reports)))
        quick = FlowRow(this, dp(6)).apply { setPadding(0, dp(8), 0, 0) }
        root.addView(quick)
        val pick = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(6), 0, 0) }
        rangeLabel = TextView(this).apply { Type.size(this, Type.Role.TITLE); setTextColor(getColor(R.color.ink)); setTypeface(typeface, Typeface.BOLD) }
        pick.addView(rangeLabel, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        val wrap = LinearLayout.LayoutParams.WRAP_CONTENT
        pick.addView(Ui.button(this, getString(R.string.range_from)) { pickDate(from) }, LinearLayout.LayoutParams(wrap, wrap))
        pick.addView(Ui.button(this, getString(R.string.range_to)) { pickDate(to) }, LinearLayout.LayoutParams(wrap, wrap).apply { marginStart = dp(6) })
        root.addView(pick)
        body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, 0, 0, dp(24)) }
        root.addView(ScrollView(this).apply { addView(body) }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
        render()
    }

    /** Today, yesterday, this week or this month: its first and last day. */
    private fun quickRange(which: Int): Pair<Calendar, Calendar> {
        val now = Calendar.getInstance()
        val a = Calendar.getInstance().apply { time = now.time }
        val b = Calendar.getInstance().apply { time = now.time }
        when (which) {
            1 -> { a.add(Calendar.DAY_OF_YEAR, -1); b.add(Calendar.DAY_OF_YEAR, -1) }
            2 -> a.set(Calendar.DAY_OF_WEEK, a.firstDayOfWeek).also { if (a.after(now)) a.add(Calendar.WEEK_OF_YEAR, -1) }
            3 -> a.set(Calendar.DAY_OF_MONTH, 1)
        }
        return a to b
    }

    /** The quick ranges, the one showing ticked; on the 1st, today and this month are the same, so the one tapped keeps the tick. */
    private fun renderQuick() {
        val same = (0..3).filter { which -> quickRange(which).let { (a, b) -> Reports.range(a) == fromKey && Reports.range(b) == toKey } }
        val on = picked.takeIf { it in same } ?: same.firstOrNull()
        quick.removeAllViews()
        listOf(R.string.range_today, R.string.range_yesterday, R.string.range_week, R.string.range_month).forEachIndexed { which, label ->
            quick.addView(Ui.button(this, (if (which == on) "✓ " else "") + getString(label), primary = which == on, minDp = 44) {
                val (a, b) = quickRange(which)
                picked = which
                from.time = a.time
                to.time = b.time
                render()
            }, FlowRow.Params(grow = true))
        }
    }

    private fun pickDate(cal: Calendar) {
        DatePickerDialog(this, { _, y, m, d ->
            cal.set(y, m, d)
            if (from.after(to)) { if (cal === from) to.time = from.time else from.time = to.time }
            render()
        }, cal.get(Calendar.YEAR), cal.get(Calendar.MONTH), cal.get(Calendar.DAY_OF_MONTH)).apply { datePicker.maxDate = System.currentTimeMillis() }.show()
    }

    private fun render() {
        val fmt = SimpleDateFormat("d MMM yy", Locale.getDefault())
        renderQuick()
        rangeLabel.text = if (fromKey == toKey) fmt.format(from.time) else fmt.format(from.time) + " – " + fmt.format(to.time)
        body.removeAllViews()
        if (Manager.totalsHidden(this)) { body.addView(Manager.lockedPanel(this) { render() }); return }
        body.addView(text(getString(R.string.reports_working), Type.Role.META, R.color.ink_faint).apply { setPadding(0, dp(12), 0, 0) })
        val f = fromKey; val t = toKey
        thread {
            val s = runCatching { Reports.summary(this, f, t) }.getOrNull()
            runOnUiThread { if (!isFinishing && f == fromKey && t == toKey) show(s) }
        }
    }

    private fun show(s: Reports.Summary?) {
        body.removeAllViews()
        val rs = { n: Double -> MainActivity.rs(Math.round(n * 100) / 100.0) }
        if (s != null) {
            // The figures, as tiles: two across.
            val tiles = listOf(
                getString(R.string.rep_sales) to rs(s.sales), getString(R.string.rep_bills) to s.bills.toString(),
                getString(R.string.rep_avg_bill) to rs(s.average), getString(R.string.rep_gst) to rs(s.gst),
                getString(R.string.rep_cash) to rs(s.cash), getString(R.string.rep_upi) to rs(s.upi),
                getString(R.string.rep_credit) to rs(s.credit), getString(R.string.rep_online) to rs(s.online),
                getString(R.string.rep_kot_avg) to (s.avgKotMin?.let { getString(R.string.rep_minutes, Stock.qty(Math.round(it * 10) / 10.0)) } ?: "–"),
                getString(R.string.rep_kot_late) to "${s.lateKots} / ${s.kots}",
                getString(R.string.rep_purchases) to rs(s.purchases), getString(R.string.rep_consumed) to rs(s.consumedValue),
            )
            tiles.chunked(2).forEach { pair ->
                val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(8), 0, 0) }
                pair.forEachIndexed { i, (label, value) ->
                    row.addView(LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        setPadding(dp(12), dp(10), dp(12), dp(10))
                        setBackgroundResource(R.drawable.card)
                        addView(text(label, Type.Role.LABEL, R.color.ink_soft))
                        addView(text(value, Type.Role.AMOUNT, R.color.ink, bold = true))
                    }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { if (i > 0) marginStart = dp(8) })
                }
                body.addView(row)
            }
            if (s.unsettled > 0 || s.voided > 0 || s.discount > 0) body.addView(text(listOfNotNull(
                if (s.discount > 0) getString(R.string.rep_discounts, rs(s.discount)) else null,
                if (s.unsettled > 0) getString(R.string.rep_unsettled, rs(s.unsettled)) else null,
                if (s.voided > 0) getString(R.string.rep_voided, s.voided) else null,
                getString(R.string.rep_taxable, rs(s.taxable)),
            ).joinToString("  ·  "), Type.Role.META, R.color.ink_soft).apply { setPadding(0, dp(8), 0, 0) })
            if (s.topItems.isNotEmpty()) {
                body.addView(heading(getString(R.string.rep_top_items)))
                s.topItems.forEach { (name, qty, amount) ->
                    body.addView(LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(4), 0, dp(4))
                        addView(text("$qty × $name", Type.Role.BODY, R.color.ink), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                        addView(text(rs(amount), Type.Role.BODY, R.color.ink, bold = true))
                    })
                }
            }
        }

        val f = fromKey; val t = toKey
        val stamp = if (f == t) f else "$f-$t"
        body.addView(heading(getString(R.string.rep_downloads_sales)))
        download(R.string.rep_dl_register, R.string.rep_dl_register_hint, "sales-register-$stamp.csv") { Reports.salesRegister(this, f, t) }
        download(R.string.rep_dl_items, R.string.rep_dl_items_hint, "item-sales-$stamp.csv") { Reports.itemSales(this, f, t) }
        download(R.string.rep_dl_gst, R.string.rep_dl_gst_hint, "gst-summary-$stamp.csv") { Reports.gstSummary(this, f, t) }
        download(R.string.rep_dl_payments, R.string.rep_dl_payments_hint, "payments-$stamp.csv") { Reports.payments(this, f, t) }
        download(R.string.rep_dl_bill_lines, R.string.rep_dl_bill_lines_hint, "sales-lines-$stamp.csv") { Sales.toCsv(Sales.between(this, f, t)) }
        body.addView(heading(getString(R.string.rep_downloads_stock)))
        download(R.string.rep_dl_consumption, R.string.rep_dl_consumption_hint, "consumption-$stamp.csv") { Reports.consumptionCsv(this, f, t) }
        download(R.string.rep_dl_stock, R.string.rep_dl_stock_hint, "stock-register-$stamp.csv") { Reports.stockRegister(this, f, t) }
        download(R.string.rep_dl_levels, R.string.rep_dl_levels_hint, "stock-now.csv") { Reports.stockLevels(this) }
        download(R.string.rep_dl_purchases, R.string.rep_dl_purchases_hint, "purchases-$stamp.csv") { Reports.purchasesCsv(this, f, t) }
        download(R.string.rep_dl_production, R.string.rep_dl_production_hint, "production-$stamp.csv") { Reports.productionCsv(this, f, t) }
        download(R.string.rep_dl_wastage, R.string.rep_dl_wastage_hint, "wastage-$stamp.csv") { Reports.wastageCsv(this, f, t) }
        download(R.string.rep_dl_suppliers, R.string.rep_dl_suppliers_hint, "supplier-balances.csv") { Suppliers.balancesCsv(this) }
        body.addView(heading(getString(R.string.rep_downloads_other)))
        download(R.string.rep_dl_till, R.string.rep_dl_till_hint, "till-$stamp.csv") { Till.toCsv(this, f, t) }
        download(R.string.rep_dl_kot, R.string.rep_dl_kot_hint, "kot-times-$stamp.csv") { Kds.toCsv(this, f, t) }
        download(R.string.rep_dl_expenses, R.string.rep_dl_expenses_hint, "expenses-$stamp.csv") { expensesCsv(f, t) }
        download(R.string.rep_dl_customers, R.string.rep_dl_customers_hint, "customers.csv", contacts = true) { Contacts.toCsv(Contacts.all(this)) }
    }

    private fun expensesCsv(f: String, t: String): String {
        val sb = StringBuilder("date,category,amount,paid_from,note,status,void_reason\n")
        for (d in Reports.days(f, t)) for (e in Expenses.forDay(this, d).sortedBy { it.time }) sb.append(listOf(
            "${d.take(4)}-${d.substring(4, 6)}-${d.takeLast(2)}", e.category, Sales.money(e.amount), e.paidFrom, e.note, if (e.voided) "VOID" else "OK", e.voidReason,
        ).joinToString(",") { Sales.csvCell(it) }).append('\n')
        return sb.toString()
    }

    private fun download(label: Int, hint: Int, file: String, contacts: Boolean = false, make: () -> String) {
        body.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(10))
            setBackgroundResource(R.drawable.card)
            addView(text("⤓  " + getString(label), Type.Role.TITLE, R.color.accent, bold = true))
            addView(text(getString(hint), Type.Role.META, R.color.ink_soft))
            setOnClickListener {
                // The unlock may have run out while the screen was open.
                if (Manager.totalsHidden(this@ReportsActivity)) render()
                else if (contacts) Manager.forContacts(this@ReportsActivity) { makeAndSave(file, make) }
                else makeAndSave(file, make)
            }
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) }
        })
    }

    private fun makeAndSave(file: String, make: () -> String) {
        Toast.makeText(this, R.string.reports_working, Toast.LENGTH_SHORT).show()
        thread {
            val csv = runCatching(make).getOrElse { e -> runOnUiThread { Toast.makeText(this, getString(R.string.export_failed, e.message ?: ""), Toast.LENGTH_LONG).show() }; return@thread }
            runOnUiThread { save(csv, file) }
        }
    }

    private fun save(csv: String, name: String) {
        pending = csv
        try { startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("text/csv").putExtra(Intent.EXTRA_TITLE, name), REQ_EXPORT) }
        catch (_: Exception) { Toast.makeText(this, R.string.export_no_picker, Toast.LENGTH_LONG).show() }
    }

    @Deprecated("Uses the platform's result callback, like Sales")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION") super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_EXPORT) return
        val csv = pending
        pending = null
        val uri = data?.data
        if (resultCode != RESULT_OK || uri == null || csv == null) return
        try {
            contentResolver.openOutputStream(uri)!!.use { it.write(csv.toByteArray()) }
            Toast.makeText(this, R.string.export_ok, Toast.LENGTH_LONG).show()
        } catch (e: Exception) {
            Toast.makeText(this, getString(R.string.export_failed, e.message ?: ""), Toast.LENGTH_LONG).show()
        }
    }

    private fun heading(t: String) = TextView(this, null, 0, R.style.GridHeading).apply { text = t; setPadding(0, dp(20), 0, dp(2)) }

    private fun text(t: String, role: Type.Role, colour: Int, bold: Boolean = false) = TextView(this).apply {
        text = t; Type.size(this, role); setTextColor(getColor(colour)); if (bold) setTypeface(typeface, Typeface.BOLD)
    }

    private fun small(label: String, onClick: () -> Unit) = Button(this).apply {
        text = label; isAllCaps = false; Type.size(this, Type.Role.BODY); minHeight = 0; minimumHeight = 0
        setPadding(dp(10), 0, dp(10), 0)
        setTextColor(getColor(R.color.ink)); setBackgroundResource(R.drawable.btn_secondary); setOnClickListener { onClick() }
    }

    private fun dp(v: Int): Int = Ui.dp(this, v)

    companion object {
        private const val REQ_EXPORT = 61
    }
}
