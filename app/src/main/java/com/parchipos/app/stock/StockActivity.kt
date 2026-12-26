package com.parchipos.app.stock

import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.parchipos.app.MainActivity
import com.parchipos.app.R
import com.parchipos.app.data.Store
import com.parchipos.app.sales.ReportsActivity
import com.parchipos.app.ui.Dialogs
import com.parchipos.app.ui.ParchiActivity
import com.parchipos.app.ui.Type
import com.parchipos.app.ui.Ui
import com.parchipos.app.ui.dp
import com.parchipos.app.ui.heading
import com.parchipos.app.ui.text
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * Stock for one day: each stock item's opening, purchases, sales and wastage,
 * the closing that leaves, the closing counted, and the difference, marked
 * for looking into. Counting (start and end of day), purchase entries and the
 * list of stock items are all from here. See [Stock].
 */
class StockActivity : ParchiActivity() {

    private lateinit var body: LinearLayout
    private lateinit var dayLabel: TextView
    private val day: Calendar = Calendar.getInstance()
    private val dayKey: String get() = KEY.format(day.time)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        intent.getStringExtra(EXTRA_DAY)?.let { k -> runCatching { KEY.parse(k) }.getOrNull()?.let { day.time = it } }
        val pad = resources.getDimensionPixelSize(R.dimen.side_padding)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(getColor(R.color.bg)) }
        // The day keeps its arrows either side, in its own row if the title leaves too little room.
        val days = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        days.addView(dayButton("‹", R.string.day_before) { day.add(Calendar.DAY_OF_YEAR, -1); render() })
        dayLabel = TextView(this).apply { Type.size(this, Type.Role.TITLE); setTextColor(getColor(R.color.ink)); setPadding(dp(8), 0, dp(8), 0); gravity = Gravity.CENTER; maxLines = 1 }
        days.addView(dayLabel, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        days.addView(dayButton("›", R.string.day_after) { if (!isToday()) { day.add(Calendar.DAY_OF_YEAR, 1); render() } })
        root.addView(Ui.header(this, getString(R.string.title_stock), days).apply { setPadding(pad, dp(12), pad, dp(4)) })
        body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(pad, 0, pad, dp(24)) }
        root.addView(ScrollView(this).apply { addView(body) }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
        render()
    }

    private fun render() {
        body.removeAllViews()
        dayLabel.text = SimpleDateFormat("EEE d MMM", Locale.getDefault()).format(day.time)
        val items = Stock.items(this)
        val rows = Stock.reconcile(this, dayKey)

        addActions(rows)
        if (items.isEmpty()) {
            body.addView(text(getString(R.string.stock_empty), Type.Role.TITLE, R.color.ink_soft).apply { setPadding(0, dp(20), 0, 0) })
            return
        }

        addDayLine(rows)
        if (isToday()) addStockNow()
        body.addView(heading(getString(R.string.stock_reconcile_heading)))
        // Differences first: they are what the page is for.
        for (r in rows.sortedByDescending { if (it.flagged) Math.abs(it.variance ?: 0.0) else -1.0 }) body.addView(rowView(r))

        addEntries()

        body.addView(Ui.button(this, getString(R.string.btn_export_stock)) {
            saveCsv(Stock.toCsv(dayKey, rows), "stock-${SimpleDateFormat("yyyy-MM-dd", Locale.US).format(day.time)}.csv")
        }, Ui.fullWidth(this, top = 18))
    }

    /** What to do, at the top: count, enter a purchase, set up the items. */
    private fun addActions(rows: List<Stock.Row>) {
        body.addView(buttonRow(
            getString(R.string.btn_count_opening) to { count(Stock.OPEN, rows) },
            getString(R.string.btn_count_closing) to { count(Stock.CLOSE, rows) },
        ))
        body.addView(buttonRow(
            getString(R.string.btn_purchase) to { addPurchase(null) },
            getString(R.string.btn_stock_items) to { manageItems() },
        ))
        body.addView(buttonRow(
            getString(R.string.btn_suppliers) to { startActivity(Intent(this, SuppliersActivity::class.java)) },
            getString(R.string.btn_reports) to { startActivity(Intent(this, ReportsActivity::class.java)) },
        ))
        body.addView(buttonRow(
            getString(R.string.btn_recipes) to { startActivity(Intent(this, RecipesActivity::class.java)) },
            getString(R.string.btn_production) to { produce() },
        ))
    }

    /** The day in one line: how many were counted, and what differs. */
    private fun addDayLine(rows: List<Stock.Row>) {
        val counted = rows.count { it.counted != null }
        val flagged = rows.filter { it.flagged }
        val short = flagged.mapNotNull { it.varianceValue }.filter { it < 0 }.sum()
        body.addView(text(
            if (counted == 0) resources.getQuantityString(R.plurals.stock_not_counted, rows.size, rows.size)
            else resources.getQuantityString(R.plurals.stock_summary, flagged.size, flagged.size, counted, rows.size) +
                (if (short < 0) "  ·  " + getString(R.string.stock_short_value, MainActivity.rs(-Math.round(short * 100) / 100.0)) else ""),
            Type.Role.BODY, if (flagged.isEmpty()) R.color.ink_soft else R.color.danger, bold = flagged.isNotEmpty(),
        ).apply { setPadding(0, dp(14), 0, dp(4)) })
    }

    /** Stock as it stands, every bill already taken off by its recipe; low and negative first. */
    private fun addStockNow() {
        val levels = Stock.levels(this).sortedWith(compareByDescending<Stock.Level> { it.qty < 0 }.thenByDescending { it.low }.thenBy { it.item.name.lowercase(Locale.ROOT) })
        body.addView(heading(getString(R.string.stock_now_heading)))
        val low = levels.count { it.low || it.qty < 0 }
        if (low > 0) body.addView(text(resources.getQuantityString(R.plurals.stock_low, low, low), Type.Role.BODY, R.color.danger, bold = true))
        for (l in levels) body.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(4), dp(6), dp(4), dp(6))
            if (l.low || l.qty < 0) setBackgroundResource(R.drawable.tile_danger)
            addView(text(l.item.name + if (l.item.kind == Stock.SEMI) "  · " + getString(R.string.stock_kind_semi_short) else "", Type.Role.BODY, R.color.ink),
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(text("${Stock.qty(l.qty)} ${l.item.unit}" + when {
                l.qty < 0 -> "  " + getString(R.string.stock_negative)
                l.low -> "  " + getString(R.string.stock_reorder, Stock.qty(l.item.reorder))
                else -> ""
            }, Type.Role.BODY, if (l.low || l.qty < 0) R.color.danger else R.color.ink, bold = true))
        })
    }

    /** The day's purchases and batches. */
    private fun addEntries() {
        val names = Stock.items(this, includeOff = true).associateBy { it.id }
        val buys = Stock.purchases(this).filter { it.day == dayKey }
        if (buys.isNotEmpty()) {
            body.addView(heading(getString(R.string.stock_purchases_heading)))
            for (p in buys.sortedByDescending { it.time }) body.addView(purchaseRow(p, names[p.stockId]))
        }
        val made = Bom.batches(this).filter { it.day == dayKey }
        if (made.isNotEmpty()) {
            body.addView(heading(getString(R.string.stock_batches_heading)))
            for (b in made.sortedByDescending { it.time }) body.addView(batchRow(b, names))
        }
    }

    /**
     * One stock item: its name and the difference on the first line, the sum under it.
     * A difference is red for short (less on the shelf than there should be), amber
     * for more, and the whole row is tinted so it can't be missed.
     */
    private fun rowView(r: Stock.Row): View {
        val v = r.variance
        val tint = when { !r.flagged -> 0; (v ?: 0.0) < 0 -> R.drawable.tile_danger; else -> R.drawable.tile_settle }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(10))
            setBackgroundResource(if (tint != 0) tint else R.drawable.card)
            setOnClickListener { rowActions(r) }
        }
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        top.addView(text("${r.item.name}  (${r.item.unit})", Type.Role.TITLE, R.color.ink, bold = true), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        val (label, colour) = when {
            r.counted == null -> getString(R.string.stock_not_counted_short) to R.color.ink_faint
            !r.flagged -> getString(R.string.stock_ok) to R.color.ok
            v!! < 0 -> ("⚠ " + getString(R.string.stock_short, Stock.qty(-v)) + (r.varianceValue?.let { "  " + MainActivity.rs(Math.round(it * 100) / 100.0) } ?: "")) to R.color.danger
            else -> ("⚠ " + getString(R.string.stock_excess, Stock.qty(v)) + (r.varianceValue?.let { "  +" + MainActivity.rs(Math.round(it * 100) / 100.0) } ?: "")) to R.color.warn
        }
        top.addView(text(label, Type.Role.BODY, colour, bold = true))
        box.addView(top)
        val from = when (r.openingFrom) {
            null -> getString(R.string.stock_opening_none)
            "" -> getString(R.string.stock_opening_counted)
            else -> getString(R.string.stock_opening_from, shortDay(r.openingFrom))
        }
        box.addView(text((if (r.produced != 0.0 || r.usedInProduction != 0.0) getString(R.string.stock_sum_production, Stock.qty(r.opening), Stock.qty(r.purchased),
            Stock.qty(r.produced), Stock.qty(r.sold), Stock.qty(r.wasted), Stock.qty(r.usedInProduction), Stock.qty(r.expected))
            else getString(R.string.stock_sum, Stock.qty(r.opening), Stock.qty(r.purchased), Stock.qty(r.sold), Stock.qty(r.wasted), Stock.qty(r.expected))) +
            (r.counted?.let { "   ·   " + getString(R.string.stock_counted, Stock.qty(it)) } ?: ""), Type.Role.META, R.color.ink_soft).apply { setPadding(0, dp(4), 0, 0) })
        val linked = r.item.uses.isNotEmpty() || Bom.current(this).any { rc -> rc.lines.any { it.stockId == r.item.id } }
        box.addView(text(from + if (!linked && r.item.kind == Stock.RAW) "   ·   " + getString(R.string.stock_no_uses) else "", Type.Role.LABEL, R.color.ink_faint))
        return box.apply { layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) } }
    }

    private fun rowActions(r: Stock.Row) {
        val items = listOf(
            getString(R.string.btn_count_closing) to { countOne(r, Stock.CLOSE) },
            getString(R.string.btn_count_opening) to { countOne(r, Stock.OPEN) },
            getString(R.string.btn_purchase) to { addPurchase(r.item) },
            getString(R.string.stock_edit_item) to { editItem(r.item) },
        )
        AlertDialog.Builder(this).setTitle(r.item.name).setItems(items.map { it.first }.toTypedArray()) { _, i -> items[i].second() }.show()
    }

    private fun purchaseRow(p: Stock.Purchase, item: Stock.Item?): View {
        val unit = item?.unit ?: ""
        val line = listOf("+${Stock.qty(p.qty)} $unit ${item?.name ?: "?"}" + (p.packText.takeIf { it.isNotBlank() }?.let { " ($it)" } ?: ""),
            if (p.cost > 0) MainActivity.rs(p.cost) else "", p.supplier, p.billNo.takeIf { it.isNotBlank() }?.let { "bill $it" } ?: "").filter { it.isNotBlank() }.joinToString("  ·  ")
        val t = text(line + (if (p.voided) "   " + getString(R.string.voided_because, p.voidReason) else ""), Type.Role.BODY, if (p.voided) R.color.ink_faint else R.color.ink).apply {
            setPadding(0, dp(8), 0, dp(8))
            setBackgroundResource(R.drawable.row_bg_plain)
            if (p.voided) paintFlags = paintFlags or android.graphics.Paint.STRIKE_THRU_TEXT_FLAG
        }
        if (!p.voided) t.setOnClickListener {
            Dialogs.askReason(this, getString(R.string.void_purchase_title, item?.name ?: ""), getString(R.string.void_bill)) { why ->
                Suppliers.voidPurchase(this, p.id, why)
                render()
            }
        }
        return t
    }

    private fun batchRow(b: Bom.Batch, names: Map<String, Stock.Item>): View {
        val i = names[b.stockId]
        val line = "${b.number}  +${Stock.qty(b.produced)} ${i?.unit ?: ""} ${i?.name ?: "?"}" +
            (if (b.produced != b.expected) "  (" + getString(R.string.batch_of_expected, Stock.qty(b.expected)) + ")" else "") +
            (if (b.wastage > 0) "  · " + getString(R.string.batch_spoiled, Stock.qty(b.wastage)) else "") +
            (if (b.cost > 0) "  · " + MainActivity.rs(b.cost) else "")
        return text(line + (if (b.voided) "   " + getString(R.string.voided_because, b.voidReason) else ""), Type.Role.BODY, if (b.voided) R.color.ink_faint else R.color.ink).apply {
            setPadding(0, dp(8), 0, dp(8))
            setBackgroundResource(R.drawable.row_bg_plain)
            if (b.voided) paintFlags = paintFlags or android.graphics.Paint.STRIKE_THRU_TEXT_FLAG
            else setOnClickListener {
                val used = b.components.entries.joinToString("\n") { (id, q) -> "−${Stock.qty(q)} ${names[id]?.unit ?: ""} ${names[id]?.name ?: "?"}" }
                AlertDialog.Builder(this@StockActivity).setTitle(b.number).setMessage(used)
                    .setPositiveButton(R.string.btn_ok, null)
                    .setNegativeButton(R.string.void_batch) { _, _ ->
                        Dialogs.askReason(this@StockActivity, getString(R.string.void_batch_title, b.number),
                            getString(R.string.void_batch)) { why -> Bom.voidBatch(this@StockActivity, b.id, why); render() }
                    }.show()
            }
        }
    }

    // ── counting ────────────────────────────────────────────────────────

    /** Every stock item on one screen with a box for what is there; blank boxes are left as they were. */
    private fun count(type: String, rows: List<Stock.Row>) {
        if (rows.isEmpty()) { manageItems(); return }
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(8), dp(20), dp(8)) }
        val existing = Stock.counts(this).filter { it.day == dayKey && it.type == type }.associateBy { it.stockId }
        val fields = rows.map { r ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(4), 0, dp(4)) }
            row.addView(text("${r.item.name} (${r.item.unit})", Type.Role.BODY, R.color.ink), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            val f = EditText(this).apply {
                inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
                existing[r.item.id]?.let { setText(Stock.qty(it.qty)) }
                // At closing, what the shelf should hold, as a guide: the count is what is actually there.
                hint = if (type == Stock.CLOSE) Stock.qty(r.expected) else Stock.qty(r.opening)
                gravity = Gravity.END
            }
            row.addView(f, LinearLayout.LayoutParams(dp(96), LinearLayout.LayoutParams.WRAP_CONTENT))
            box.addView(row)
            r to f
        }
        box.addView(text(getString(if (type == Stock.CLOSE) R.string.count_closing_hint else R.string.count_opening_hint), Type.Role.LABEL, R.color.ink_faint).apply { setPadding(0, dp(8), 0, 0) })
        AlertDialog.Builder(this)
            .setTitle(getString(if (type == Stock.CLOSE) R.string.count_closing_title else R.string.count_opening_title, dayLabel.text))
            .setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton(R.string.btn_save) { _, _ ->
                var n = 0
                Store.tx(this) {
                    for ((r, f) in fields) {
                        val t = f.text.toString().trim()
                        if (t.isEmpty()) continue
                        val q = t.toDoubleOrNull() ?: continue
                        if (q < 0) continue
                        Stock.setCount(this, dayKey, r.item.id, type, q)
                        n++
                    }
                }
                Toast.makeText(this, resources.getQuantityString(R.plurals.counts_saved, n, n), Toast.LENGTH_SHORT).show()
                render()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun countOne(r: Stock.Row, type: String) {
        val f = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            hint = if (type == Stock.CLOSE) Stock.qty(r.expected) else Stock.qty(r.opening)
            Stock.counts(this@StockActivity).firstOrNull { it.day == dayKey && it.type == type && it.stockId == r.item.id }?.let { setText(Stock.qty(it.qty)) }
        }
        AlertDialog.Builder(this)
            .setTitle(getString(if (type == Stock.CLOSE) R.string.count_closing_title else R.string.count_opening_title, r.item.name))
            .setView(pad(f))
            .setPositiveButton(R.string.btn_save) { _, _ ->
                val t = f.text.toString().trim()
                Stock.setCount(this, dayKey, r.item.id, type, if (t.isEmpty()) null else t.toDoubleOrNull()?.takeIf { it >= 0 } ?: return@setPositiveButton)
                render()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun addPurchase(preset: Stock.Item?) = PurchaseForm(this, dayKey, dayLabel.text, preset) { render() }.show()

    private fun produce() = BatchForm(this, dayKey, dayLabel.text, openRecipes = { startActivity(Intent(this, RecipesActivity::class.java)) }) { render() }.pick()

    // ── materials ───────────────────────────────────────────────────────

    private fun manageItems() = startActivity(Intent(this, MaterialsActivity::class.java))

    private fun editItem(item: Stock.Item) = startActivity(Intent(this, MaterialsActivity::class.java).putExtra(MaterialsActivity.EXTRA_ID, item.id))

    // ── export ──────────────────────────────────────────────────────────

    // ── views ───────────────────────────────────────────────────────────

    private fun buttonRow(vararg buttons: Pair<String, () -> Unit>): View {
        return Ui.row(this, *buttons.map { (label, go) -> Ui.button(this, label, minDp = 52, onClick = go) }.toTypedArray())
            .apply { layoutParams = Ui.fullWidth(this@StockActivity, top = 8) }
    }

    private fun pad(v: View) = LinearLayout(this).apply { setPadding(dp(24), dp(8), dp(24), 0)
        addView(v, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)) }

    private fun dayButton(label: String, says: Int, onClick: () -> Unit) = Ui.button(this, label, role = Type.Role.TITLE, onClick = onClick).apply {
        contentDescription = getString(says)
        layoutParams = LinearLayout.LayoutParams(dp(48), dp(48))
    }

    private fun isToday(): Boolean = dayKey == KEY.format(Date())

    private fun shortDay(key: String): String = runCatching { SimpleDateFormat("d MMM", Locale.getDefault()).format(KEY.parse(key)!!) }.getOrDefault(key)

    companion object {
        const val EXTRA_DAY = "day"
        private val KEY = SimpleDateFormat("yyyyMMdd", Locale.US)
    }
}
