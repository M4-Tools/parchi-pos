package com.parchipos.app

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Typeface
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
    private var pendingCsv: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        intent.getStringExtra(EXTRA_DAY)?.let { k -> runCatching { KEY.parse(k) }.getOrNull()?.let { day.time = it } }
        val pad = resources.getDimensionPixelSize(R.dimen.side_padding)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(getColor(R.color.bg)) }
        val header = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(pad, dp(12), pad, dp(4)) }
        header.addView(TextView(this).apply {
            text = getString(R.string.title_stock)
            textSize = 26f
            typeface = Fonts.display(this@StockActivity)
            setTextColor(getColor(R.color.ink))
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        header.addView(topButton("‹") { day.add(Calendar.DAY_OF_YEAR, -1); render() })
        dayLabel = TextView(this).apply { Type.size(this, Type.Role.TITLE); setTextColor(getColor(R.color.ink)); setPadding(dp(8), 0, dp(8), 0) }
        header.addView(dayLabel)
        header.addView(topButton("›") { if (!isToday()) { day.add(Calendar.DAY_OF_YEAR, 1); render() } })
        root.addView(header)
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

        // What to do, at the top: count, enter a purchase, set up the items.
        body.addView(buttonRow(
            getString(R.string.btn_count_opening) to { count(Stock.OPEN, rows) },
            getString(R.string.btn_count_closing) to { count(Stock.CLOSE, rows) },
        ))
        body.addView(buttonRow(
            getString(R.string.btn_purchase) to { addPurchase(null) },
            getString(R.string.btn_stock_items) to { manageItems() },
        ))
        body.addView(buttonRow(
            getString(R.string.btn_recipes) to { startActivity(Intent(this, RecipesActivity::class.java)) },
            getString(R.string.btn_production) to { produce() },
        ))

        if (items.isEmpty()) {
            body.addView(text(getString(R.string.stock_empty), Type.Role.TITLE, R.color.ink_soft).apply { setPadding(0, dp(20), 0, 0) })
            return
        }

        // The day in one line: how many were counted, and what differs.
        val counted = rows.count { it.counted != null }
        val flagged = rows.filter { it.flagged }
        val short = flagged.mapNotNull { it.varianceValue }.filter { it < 0 }.sum()
        body.addView(text(
            if (counted == 0) getString(R.string.stock_not_counted, rows.size)
            else resources.getQuantityString(R.plurals.stock_summary, flagged.size, flagged.size, counted, rows.size) +
                (if (short < 0) "  ·  " + getString(R.string.stock_short_value, MainActivity.rs(-Math.round(short * 100) / 100.0)) else ""),
            Type.Role.BODY, if (flagged.isEmpty()) R.color.ink_soft else R.color.danger, bold = flagged.isNotEmpty(),
        ).apply { setPadding(0, dp(14), 0, dp(4)) })

        // Stock as it stands, every bill already taken off by its recipe; low and negative first.
        if (isToday()) {
            val levels = Stock.levels(this).sortedWith(compareByDescending<Stock.Level> { it.qty < 0 }.thenByDescending { it.low }.thenBy { it.item.name.lowercase(Locale.ROOT) })
            body.addView(heading(getString(R.string.stock_now_heading)))
            val low = levels.count { it.low || it.qty < 0 }
            if (low > 0) body.addView(text(resources.getQuantityString(R.plurals.stock_low, low, low), Type.Role.BODY, R.color.danger, bold = true))
            for (l in levels) body.addView(LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(dp(4), dp(6), dp(4), dp(6))
                if (l.low || l.qty < 0) setBackgroundResource(R.drawable.tile_danger)
                addView(text(l.item.name + if (l.item.kind == Stock.SEMI) "  · " + getString(R.string.stock_kind_semi_short) else "", Type.Role.BODY, R.color.ink), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                addView(text("${Stock.qty(l.qty)} ${l.item.unit}" + when {
                    l.qty < 0 -> "  " + getString(R.string.stock_negative)
                    l.low -> "  " + getString(R.string.stock_reorder, Stock.qty(l.item.reorder))
                    else -> ""
                }, Type.Role.BODY, if (l.low || l.qty < 0) R.color.danger else R.color.ink, bold = true))
            })
        }

        body.addView(heading(getString(R.string.stock_reconcile_heading)))
        // Differences first: they are what the page is for.
        for (r in rows.sortedByDescending { if (it.flagged) Math.abs(it.variance ?: 0.0) else -1.0 }) body.addView(rowView(r))

        val buys = Stock.purchases(this).filter { it.day == dayKey }
        if (buys.isNotEmpty()) {
            body.addView(heading(getString(R.string.stock_purchases_heading)))
            val names = Stock.items(this, includeOff = true).associateBy { it.id }
            for (p in buys.sortedByDescending { it.time }) body.addView(purchaseRow(p, names[p.stockId]))
        }
        val made = Bom.batches(this).filter { it.day == dayKey }
        if (made.isNotEmpty()) {
            body.addView(heading(getString(R.string.stock_batches_heading)))
            val names = Stock.items(this, includeOff = true).associateBy { it.id }
            for (b in made.sortedByDescending { it.time }) body.addView(batchRow(b, names))
        }

        body.addView(Button(this).apply {
            text = getString(R.string.btn_export_stock)
            isAllCaps = false
            Type.size(this, Type.Role.BODY)
            setTextColor(getColor(R.color.ink))
            setBackgroundResource(R.drawable.btn_secondary)
            setOnClickListener { export(Stock.toCsv(dayKey, rows), "stock-${SimpleDateFormat("yyyy-MM-dd", Locale.US).format(day.time)}.csv") }
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(48)).apply { topMargin = dp(18) })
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
        box.addView(text((if (r.produced != 0.0 || r.usedInProduction != 0.0) getString(R.string.stock_sum_production, Stock.qty(r.opening), Stock.qty(r.purchased), Stock.qty(r.produced), Stock.qty(r.sold), Stock.qty(r.wasted), Stock.qty(r.usedInProduction), Stock.qty(r.expected))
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
        val line = listOf("+${Stock.qty(p.qty)} $unit ${item?.name ?: "?"}", if (p.cost > 0) MainActivity.rs(p.cost) else "", p.supplier).filter { it.isNotBlank() }.joinToString("  ·  ")
        val t = text(line + (if (p.voided) "   " + getString(R.string.voided_because, p.voidReason) else ""), Type.Role.BODY, if (p.voided) R.color.ink_faint else R.color.ink).apply {
            setPadding(0, dp(8), 0, dp(8))
            setBackgroundResource(R.drawable.row_bg_plain)
            if (p.voided) paintFlags = paintFlags or android.graphics.Paint.STRIKE_THRU_TEXT_FLAG
        }
        if (!p.voided) t.setOnClickListener {
            Dialogs.askReason(this, getString(R.string.void_purchase_title, item?.name ?: ""), getString(R.string.void_bill)) { why ->
                Stock.voidPurchase(this, p.id, why)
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
                        Dialogs.askReason(this@StockActivity, getString(R.string.void_batch_title, b.number), getString(R.string.void_batch)) { why -> Bom.voidBatch(this@StockActivity, b.id, why); render() }
                    }.show()
            }
        }
    }

    /**
     * A production batch (OmniPOS's ProductionBatch): pick what was made, how many
     * batches, and how much good output came out; spoiled output is noted, never stocked.
     */
    private fun produce() {
        val recipes = Bom.activeOn(Bom.recipes(this), dayKey).filter { it.target == Bom.STOCK }
        val items = Stock.items(this, includeOff = true).associateBy { it.id }
        val ready = recipes.filter { it.lines.isNotEmpty() && items[it.stockId]?.active == true }
        if (ready.isEmpty()) {
            AlertDialog.Builder(this).setTitle(R.string.btn_production).setMessage(R.string.production_none)
                .setPositiveButton(R.string.btn_recipes) { _, _ -> startActivity(Intent(this, RecipesActivity::class.java)) }
                .setNegativeButton(android.R.string.cancel, null).show()
            return
        }
        AlertDialog.Builder(this).setTitle(R.string.production_pick).setItems(ready.map { it.name + "  (" + getString(R.string.recipe_yield, Stock.qty(it.yieldQty), items[it.stockId]?.unit ?: "") + ")" }.toTypedArray()) { _, i ->
            val r = ready[i]
            val unit = items[r.stockId]?.unit ?: ""
            val count = EditText(this).apply { hint = getString(R.string.hint_batches); inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL; setText("1") }
            val made = EditText(this).apply { hint = getString(R.string.hint_produced, unit); inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL; setText(Stock.qty(r.yieldQty)) }
            val spoiled = EditText(this).apply { hint = getString(R.string.hint_spoiled, unit); inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL }
            val why = EditText(this).apply { hint = getString(R.string.hint_spoiled_reason) }
            val needs = text("", Type.Role.META, R.color.ink_soft)
            fun showNeeds() {
                val n = count.text.toString().trim().toDoubleOrNull() ?: 0.0
                needs.text = getString(R.string.production_takes) + "\n" + Bom.explode(r, n * r.yieldQty, items).entries.joinToString("\n") { (id, q) -> "−${Stock.qty(q)} ${items[id]?.unit ?: ""} ${items[id]?.name ?: "?"}" }
            }
            count.addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, c: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, c: Int) {}
                override fun afterTextChanged(e: android.text.Editable?) {
                    showNeeds()
                    (e?.toString()?.trim()?.toDoubleOrNull())?.let { made.setText(Stock.qty(it * r.yieldQty)) }
                }
            })
            showNeeds()
            // Each box keeps its label above it, so the form still reads once numbers are in.
            val box = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; setPadding(dp(24), dp(8), dp(24), 0)
                listOf(getString(R.string.label_batches) to count, getString(R.string.label_produced, unit) to made,
                    getString(R.string.label_spoiled, unit) to spoiled, getString(R.string.label_spoiled_reason) to why).forEach { (label, field) ->
                    addView(text(label, Type.Role.LABEL, R.color.ink_soft).apply { setPadding(0, dp(8), 0, 0) })
                    addView(field)
                }
                addView(needs.apply { setPadding(0, dp(10), 0, 0) })
            }
            val d = AlertDialog.Builder(this).setTitle(getString(R.string.production_title, r.name, dayLabel.text)).setView(ScrollView(this).apply { addView(box) })
                .setPositiveButton(R.string.btn_save, null).setNegativeButton(android.R.string.cancel, null).create()
            d.show()
            d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val n = count.text.toString().trim().toDoubleOrNull()
                val out = made.text.toString().trim().toDoubleOrNull()
                val bad = spoiled.text.toString().trim().ifEmpty { "0" }.toDoubleOrNull()
                when {
                    n == null || n <= 0 -> count.error = getString(R.string.hint_batches)
                    out == null || out < 0 -> made.error = getString(R.string.hint_produced, unit)
                    bad == null || bad < 0 -> spoiled.error = getString(R.string.hint_spoiled, unit)
                    else -> {
                        val b = Bom.produce(this, dayKey, r, n, out, bad, why.text.toString())
                        Toast.makeText(this, getString(R.string.production_saved, b.number, Stock.qty(b.produced), unit, r.name), Toast.LENGTH_LONG).show()
                        d.dismiss()
                        render()
                    }
                }
            }
        }.show()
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

    // ── purchases ───────────────────────────────────────────────────────

    /** What came in: the stock item (a new name makes one), how much, what it cost, from whom. */
    private fun addPurchase(preset: Stock.Item?) {
        val items = Stock.items(this)
        val name = AutoCompleteTextView(this).apply {
            hint = getString(R.string.hint_stock_item)
            threshold = 1
            setAdapter(ArrayAdapter(this@StockActivity, android.R.layout.simple_dropdown_item_1line, items.map { it.name }))
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
            preset?.let { setText(it.name) }
        }
        var unit = preset?.unit ?: "pcs"
        val unitBtn = Button(this).apply { isAllCaps = false; setBackgroundResource(R.drawable.btn_secondary) }
        fun showUnit() { unitBtn.text = getString(R.string.stock_unit, unit) }
        showUnit()
        unitBtn.setOnClickListener {
            AlertDialog.Builder(this).setItems(Stock.UNITS.toTypedArray()) { _, i -> unit = Stock.UNITS[i]; showUnit() }.show()
        }
        name.setOnItemClickListener { _, _, _, _ -> items.firstOrNull { it.name == name.text.toString() }?.let { unit = it.unit; showUnit() } }
        val qty = EditText(this).apply { hint = getString(R.string.hint_purchase_qty); inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL }
        val cost = EditText(this).apply { hint = getString(R.string.hint_purchase_cost); inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL }
        val supplier = AutoCompleteTextView(this).apply {
            hint = getString(R.string.hint_supplier); threshold = 1
            setAdapter(ArrayAdapter(this@StockActivity, android.R.layout.simple_dropdown_item_1line, Stock.suppliers(this@StockActivity)))
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
        }
        val note = EditText(this).apply { hint = getString(R.string.hint_note_optional) }
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(24), dp(8), dp(24), 0) }
        listOf<View>(name, unitBtn, qty, cost, supplier, note).forEach { box.addView(it) }
        val d = AlertDialog.Builder(this).setTitle(getString(R.string.purchase_title, dayLabel.text)).setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton(R.string.btn_save, null).setNegativeButton(android.R.string.cancel, null).create()
        d.show()
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val n = name.text.toString().trim()
            val q = qty.text.toString().trim().toDoubleOrNull()
            val rupees = cost.text.toString().trim().ifEmpty { "0" }.toDoubleOrNull()
            when {
                n.isEmpty() -> name.error = getString(R.string.hint_stock_item)
                q == null || q <= 0 -> qty.error = getString(R.string.hint_purchase_qty)
                rupees == null || rupees < 0 -> cost.error = getString(R.string.hint_purchase_cost)
                else -> {
                    val item = Stock.ensureItem(this, n, unit)
                    Stock.addPurchase(this, dayKey, item.id, q, rupees, supplier.text.toString(), note.text.toString())
                    Toast.makeText(this, getString(R.string.purchase_saved, Stock.qty(q), item.unit, item.name), Toast.LENGTH_SHORT).show()
                    d.dismiss()
                    render()
                }
            }
        }
    }

    // ── stock items ─────────────────────────────────────────────────────

    private fun manageItems() {
        val items = Stock.items(this, includeOff = true)
        val labels = items.map { (if (it.active) "" else "(off) ") + "${it.name} · ${it.unit}" + if (it.uses.isNotEmpty()) " · " + resources.getQuantityString(R.plurals.n_uses, it.uses.size, it.uses.size) else "" } +
            listOf("+ " + getString(R.string.stock_new_item))
        AlertDialog.Builder(this).setTitle(R.string.btn_stock_items).setItems(labels.toTypedArray()) { _, i ->
            editItem(items.getOrNull(i))
        }.show()
    }

    /**
     * A stock item: its name and unit, and the menu items that use it with how much a
     * sale takes ("Veg Momos · Full · 8"), which is what "sold" counts.
     */
    private fun editItem(item: Stock.Item?) {
        val uses = ArrayList(item?.uses ?: emptyList())
        var unit = item?.unit ?: "pcs"
        var active = item?.active ?: true
        var kind = item?.kind ?: Stock.RAW
        val kindBtn = Button(this).apply { isAllCaps = false; setBackgroundResource(R.drawable.btn_secondary) }
        val reorder = EditText(this).apply {
            hint = getString(R.string.hint_reorder); inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            item?.reorder?.takeIf { it > 0 }?.let { setText(Stock.qty(it)) }
        }
        val name = EditText(this).apply { hint = getString(R.string.hint_stock_item); setText(item?.name ?: ""); inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS }
        val unitBtn = Button(this).apply { isAllCaps = false; setBackgroundResource(R.drawable.btn_secondary) }
        val useList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun showAll() {
            unitBtn.text = getString(R.string.stock_unit, unit)
            kindBtn.text = getString(if (kind == Stock.SEMI) R.string.stock_kind_semi else R.string.stock_kind_raw)
            useList.removeAllViews()
            useList.addView(text(getString(R.string.stock_uses_heading), Type.Role.LABEL, R.color.ink_soft).apply { setPadding(0, dp(12), 0, dp(2)) })
            if (uses.isEmpty()) useList.addView(text(getString(R.string.stock_uses_none), Type.Role.META, R.color.ink_faint))
            uses.forEachIndexed { i, u ->
                useList.addView(text("${u.label}  →  ${Stock.qty(u.qty)} $unit   ✕", Type.Role.BODY, R.color.ink).apply {
                    setPadding(0, dp(6), 0, dp(6))
                    setBackgroundResource(R.drawable.row_bg_plain)
                    setOnClickListener { uses.removeAt(i); showAll() }
                })
            }
        }
        unitBtn.setOnClickListener { AlertDialog.Builder(this).setItems(Stock.UNITS.toTypedArray()) { _, i -> unit = Stock.UNITS[i]; showAll() }.show() }
        kindBtn.setOnClickListener { kind = if (kind == Stock.SEMI) Stock.RAW else Stock.SEMI; showAll() }
        val addUse = Button(this).apply {
            text = getString(R.string.stock_add_use); isAllCaps = false; setBackgroundResource(R.drawable.btn_secondary)
            setOnClickListener { pickUse(unit) { uses.add(it); showAll() } }
        }
        showAll()
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(24), dp(8), dp(24), 0) }
        listOf<View>(name, unitBtn, kindBtn, reorder, useList, addUse).forEach { box.addView(it) }
        val b = AlertDialog.Builder(this).setTitle(if (item == null) getString(R.string.stock_new_item) else item.name)
            .setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton(R.string.btn_save, null).setNegativeButton(android.R.string.cancel, null)
        if (item != null) b.setNeutralButton(if (active) R.string.stock_item_off else R.string.stock_item_on) { _, _ ->
            active = !active
            Stock.saveItem(this, item.id, item.name, item.unit, item.uses, active)
            render()
        }
        val d = b.create()
        d.show()
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val n = name.text.toString().trim()
            if (n.isEmpty()) { name.error = getString(R.string.hint_stock_item); return@setOnClickListener }
            if (Stock.items(this, includeOff = true).any { it.id != item?.id && it.name.equals(n, ignoreCase = true) }) { name.error = getString(R.string.stock_name_taken); return@setOnClickListener }
            Stock.saveItem(this, item?.id, n, unit, uses, active, kind, reorder.text.toString().trim().toDoubleOrNull()?.coerceAtLeast(0.0) ?: 0.0)
            d.dismiss()
            render()
        }
    }

    /** A menu item, which of its sizes (or any), and how much of the stock item one sale takes. */
    private fun pickUse(unit: String, done: (Stock.Use) -> Unit) {
        val menu = Menu.all(this).sortedBy { it.name.lowercase(Locale.ROOT) }
        if (menu.isEmpty()) return
        AlertDialog.Builder(this).setTitle(R.string.stock_pick_menu_item).setItems(menu.map { it.name }.toTypedArray()) { _, i ->
            val m = menu[i]
            val sizes = listOf<String?>(null) + m.variants.map { it.label }
            fun askQty(variant: String?) {
                val f = EditText(this).apply { inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL; setText("1"); selectAll() }
                val label = m.name + (variant?.let { " ($it)" } ?: "")
                AlertDialog.Builder(this).setTitle(getString(R.string.stock_use_qty, label, unit)).setView(pad(f))
                    .setPositiveButton(R.string.btn_ok) { _, _ -> f.text.toString().trim().toDoubleOrNull()?.takeIf { it > 0 }?.let { done(Stock.Use(m.id, variant, it, label)) } }
                    .setNegativeButton(android.R.string.cancel, null).show()
            }
            if (m.variants.isEmpty()) askQty(null)
            else AlertDialog.Builder(this).setTitle(m.name).setItems(sizes.map { it ?: getString(R.string.stock_any_size) }.toTypedArray()) { _, k -> askQty(sizes[k]) }.show()
        }.show()
    }

    // ── export ──────────────────────────────────────────────────────────

    private fun export(csv: String, name: String) {
        pendingCsv = csv
        try {
            startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("text/csv").putExtra(Intent.EXTRA_TITLE, name), REQ_EXPORT)
        } catch (_: Exception) {
            Toast.makeText(this, R.string.export_no_picker, Toast.LENGTH_LONG).show()
        }
    }

    @Deprecated("Uses the platform's result callback, like Sales")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION") super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_EXPORT) return
        val csv = pendingCsv
        pendingCsv = null
        val uri = data?.data
        if (resultCode != RESULT_OK || uri == null || csv == null) return
        try {
            contentResolver.openOutputStream(uri)!!.use { it.write(csv.toByteArray()) }
            Toast.makeText(this, R.string.export_ok, Toast.LENGTH_LONG).show()
        } catch (e: Exception) {
            Toast.makeText(this, getString(R.string.export_failed, e.message ?: ""), Toast.LENGTH_LONG).show()
        }
    }

    // ── views ───────────────────────────────────────────────────────────

    private fun buttonRow(vararg buttons: Pair<String, () -> Unit>): View {
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(8), 0, 0) }
        buttons.forEachIndexed { i, (label, go) ->
            row.addView(Button(this).apply {
                text = label
                isAllCaps = false
                Type.size(this, Type.Role.BODY)
                maxLines = 2
                setTextColor(getColor(R.color.ink))
                setBackgroundResource(R.drawable.btn_secondary)
                setOnClickListener { go() }
            }, LinearLayout.LayoutParams(0, dp(52), 1f).apply { if (i > 0) marginStart = dp(8) })
        }
        return row
    }

    private fun heading(t: String) = TextView(this, null, 0, R.style.GridHeading).apply { text = t; setPadding(0, dp(18), 0, dp(2)) }

    private fun text(t: String, role: Type.Role, colour: Int, bold: Boolean = false) = TextView(this).apply {
        text = t
        Type.size(this, role)
        setTextColor(getColor(colour))
        if (bold) setTypeface(typeface, Typeface.BOLD)
    }

    private fun pad(v: View) = LinearLayout(this).apply { setPadding(dp(24), dp(8), dp(24), 0); addView(v, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)) }

    private fun topButton(label: String, onClick: () -> Unit) = Button(this).apply {
        text = label
        isAllCaps = false
        Type.size(this, Type.Role.TITLE)
        minWidth = 0; minimumWidth = 0; minHeight = 0; minimumHeight = 0
        setTextColor(getColor(R.color.ink))
        setBackgroundResource(R.drawable.btn_secondary)
        setOnClickListener { onClick() }
        layoutParams = LinearLayout.LayoutParams(dp(44), dp(40))
    }

    private fun isToday(): Boolean = dayKey == KEY.format(Date())

    private fun shortDay(key: String): String = runCatching { SimpleDateFormat("d MMM", Locale.getDefault()).format(KEY.parse(key)!!) }.getOrDefault(key)

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    companion object {
        const val EXTRA_DAY = "day"
        private const val REQ_EXPORT = 41
        private val KEY = SimpleDateFormat("yyyyMMdd", Locale.US)
    }
}
