package com.parchipos.app

import android.app.AlertDialog
import android.graphics.Typeface
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.widget.ArrayAdapter
import android.widget.AutoCompleteTextView
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.util.Locale

/**
 * The material master: every stock material with its category, unit, raw or
 * made here, reorder level, the packs it comes in, its last price and what is
 * in stock now. Tap one to edit it; materials are switched off, never deleted,
 * so old purchases and counts keep their names.
 */
class MaterialsActivity : ParchiActivity() {

    private lateinit var list: LinearLayout
    private lateinit var search: EditText
    private lateinit var filters: LinearLayout
    private var filter = ALL

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pad = resources.getDimensionPixelSize(R.dimen.side_padding)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(getColor(R.color.bg)); setPadding(pad, dp(12), pad, 0) }
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        head.addView(TextView(this).apply { text = getString(R.string.title_materials); textSize = 26f; typeface = Fonts.display(this@MaterialsActivity); setTextColor(getColor(R.color.ink)) },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        head.addView(button("+ " + getString(R.string.material_new)) { edit(null) }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(40)))
        root.addView(head)
        search = EditText(this, null, 0, R.style.Field).apply {
            hint = getString(R.string.hint_search_materials)
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) = render()
            })
        }
        root.addView(search, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(48)).apply { topMargin = dp(8) })
        filters = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(8), 0, 0) }
        root.addView(filters)
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, 0, 0, dp(24)) }
        root.addView(ScrollView(this).apply { addView(list) }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
        render()
        intent.getStringExtra(EXTRA_ID)?.let { id -> intent.removeExtra(EXTRA_ID); Stock.items(this, includeOff = true).firstOrNull { it.id == id }?.let(::edit) }
    }

    private fun render() {
        filters.removeAllViews()
        listOf(ALL to R.string.filter_all, Stock.RAW to R.string.filter_raw, Stock.SEMI to R.string.filter_semi, LOW to R.string.filter_low, OFF to R.string.filter_off).forEachIndexed { i, (key, label) ->
            filters.addView(Button(this).apply {
                text = getString(label); isAllCaps = false; Type.size(this, Type.Role.LABEL); minHeight = 0; minimumHeight = 0; setPadding(dp(6), 0, dp(6), 0)
                setBackgroundResource(if (filter == key) R.drawable.btn_primary else R.drawable.btn_secondary)
                setTextColor(getColor(if (filter == key) R.color.on_accent else R.color.ink))
                setOnClickListener { filter = key; render() }
            }, LinearLayout.LayoutParams(0, dp(36), 1f).apply { if (i > 0) marginStart = dp(4) })
        }
        list.removeAllViews()
        val q = search.text.toString().trim().lowercase(Locale.ROOT)
        val levels = Stock.levels(this).associateBy { it.item.id }
        val costs = Stock.lastCosts(this, Bom.dayOf(Cloud.now(this)))
        val usedIn = Bom.current(this).flatMap { r -> r.lines.map { it.stockId to r.name } }.groupBy({ it.first }, { it.second })
        val shown = Stock.items(this, includeOff = true).filter { i ->
            (q.isEmpty() || i.name.lowercase(Locale.ROOT).contains(q) || i.category.lowercase(Locale.ROOT).contains(q)) && when (filter) {
                ALL -> i.active
                OFF -> !i.active
                LOW -> i.active && (levels[i.id]?.let { it.low || it.qty < 0 } ?: false)
                else -> i.active && i.kind == filter
            }
        }.sortedWith(compareBy<Stock.Item> { it.category.ifBlank { "\uFFFF" }.lowercase(Locale.ROOT) }.thenBy { it.name.lowercase(Locale.ROOT) })
        list.addView(text(resources.getQuantityString(R.plurals.n_materials, shown.size, shown.size), Type.Role.META, R.color.ink_soft).apply { setPadding(0, dp(8), 0, 0) })
        var lastCat: String? = null
        for (i in shown) {
            if (i.category != lastCat) {
                lastCat = i.category
                list.addView(TextView(this, null, 0, R.style.GridHeading).apply { text = i.category.ifBlank { getString(R.string.material_no_category) }.uppercase(Locale.ROOT); setPadding(0, dp(16), 0, dp(2)) })
            }
            val lv = levels[i.id]
            val low = lv != null && (lv.low || lv.qty < 0)
            list.addView(LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), dp(10), dp(12), dp(10))
                setBackgroundResource(if (low) R.drawable.tile_danger else R.drawable.card)
                if (!i.active) alpha = 0.55f
                val top = LinearLayout(this@MaterialsActivity).apply { orientation = LinearLayout.HORIZONTAL }
                top.addView(text(i.name + "  (${i.unit})", Type.Role.TITLE, R.color.ink, bold = true), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                top.addView(text(lv?.let { Stock.qty(it.qty) + " " + i.unit } ?: "", Type.Role.TITLE, if (low) R.color.danger else R.color.ink, bold = true))
                addView(top)
                addView(text(listOfNotNull(
                    getString(if (i.kind == Stock.SEMI) R.string.stock_kind_semi_short else R.string.material_raw_short),
                    if (i.reorder > 0) getString(R.string.material_reorder_at, Stock.qty(i.reorder), i.unit) else null,
                    costs[i.id]?.let { getString(R.string.material_last_price, MainActivity.rs(Math.round(it * 100) / 100.0), i.unit) },
                ).joinToString("  ·  "), Type.Role.META, R.color.ink_soft))
                if (i.packs.isNotEmpty()) addView(text(getString(R.string.material_packs, i.packs.joinToString(", ") { "${it.name} = ${Stock.qty(it.qty)} ${i.unit}" }), Type.Role.META, R.color.ink_soft))
                usedIn[i.id]?.let { addView(text(getString(R.string.material_used_in, it.distinct().take(4).joinToString(", ") + if (it.distinct().size > 4) "…" else ""), Type.Role.LABEL, R.color.ink_faint)) }
                setOnClickListener { edit(i) }
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) }
            })
        }
    }

    /** Add or edit a material: name, category, unit, raw or made here, reorder level, packs; switched off rather than deleted. */
    private fun edit(item: Stock.Item?) {
        var unit = item?.unit ?: "pcs"
        var kind = item?.kind ?: Stock.RAW
        var active = item?.active ?: true
        val packs = ArrayList(item?.packs ?: emptyList())
        val uses = ArrayList(item?.uses ?: emptyList())
        val name = EditText(this).apply { setText(item?.name ?: ""); inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS }
        val category = AutoCompleteTextView(this).apply {
            setText(item?.category ?: ""); threshold = 1; inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
            setAdapter(ArrayAdapter(this@MaterialsActivity, android.R.layout.simple_dropdown_item_1line,
                (Stock.items(this@MaterialsActivity, includeOff = true).map { it.category }.filter { it.isNotBlank() } + STARTER_CATEGORIES).distinct()))
        }
        val unitBtn = Button(this).apply { isAllCaps = false; setBackgroundResource(R.drawable.btn_secondary) }
        val kindBtn = Button(this).apply { isAllCaps = false; setBackgroundResource(R.drawable.btn_secondary) }
        val reorder = EditText(this).apply { inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL; item?.reorder?.takeIf { it > 0 }?.let { setText(Stock.qty(it)) } }
        val packList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val useList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun show() {
            unitBtn.text = getString(R.string.stock_unit, unit)
            kindBtn.text = getString(if (kind == Stock.SEMI) R.string.stock_kind_semi else R.string.stock_kind_raw)
            packList.removeAllViews()
            if (packs.isEmpty()) packList.addView(text(getString(R.string.material_no_packs), Type.Role.META, R.color.ink_faint))
            packs.forEachIndexed { k, p -> packList.addView(text("${p.name}  =  ${Stock.qty(p.qty)} $unit   ✕", Type.Role.BODY, R.color.ink).apply {
                setPadding(0, dp(6), 0, dp(6)); setBackgroundResource(R.drawable.row_bg_plain); setOnClickListener { packs.removeAt(k); show() } }) }
            useList.removeAllViews()
            if (uses.isNotEmpty()) {
                useList.addView(label(getString(R.string.stock_uses_heading)))
                uses.forEachIndexed { k, u -> useList.addView(text("${u.label} → ${Stock.qty(u.qty)} $unit   ✕", Type.Role.META, R.color.ink).apply {
                    setPadding(0, dp(6), 0, dp(6)); setOnClickListener { uses.removeAt(k); show() } }) }
            }
        }
        unitBtn.setOnClickListener { AlertDialog.Builder(this).setItems(Stock.UNITS.toTypedArray()) { _, k -> unit = Stock.UNITS[k]; show() }.show() }
        kindBtn.setOnClickListener { kind = if (kind == Stock.SEMI) Stock.RAW else Stock.SEMI; show() }
        val addPack = button(getString(R.string.material_add_pack)) {
            val pn = EditText(this).apply { hint = getString(R.string.hint_pack_name); inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES }
            val pq = EditText(this).apply { hint = getString(R.string.hint_pack_qty, unit); inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL }
            AlertDialog.Builder(this).setTitle(R.string.material_add_pack)
                .setView(LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(24), dp(8), dp(24), 0); addView(label(getString(R.string.label_pack_name))); addView(pn); addView(label(getString(R.string.hint_pack_qty, unit))); addView(pq) })
                .setPositiveButton(R.string.btn_ok) { _, _ ->
                    val q = pq.text.toString().trim().toDoubleOrNull()
                    if (pn.text.isNotBlank() && q != null && q > 0) { packs.add(Stock.Pack(pn.text.toString().trim().take(40), q)); show() }
                }.setNegativeButton(android.R.string.cancel, null).show()
        }
        show()
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(24), dp(8), dp(24), 0)
            addView(label(getString(R.string.label_material_name))); addView(name)
            addView(label(getString(R.string.label_material_category))); addView(category)
            addView(label(getString(R.string.label_material_unit))); addView(unitBtn)
            addView(label(getString(R.string.label_material_kind))); addView(kindBtn)
            addView(label(getString(R.string.hint_reorder))); addView(reorder)
            addView(label(getString(R.string.label_material_packs))); addView(packList); addView(addPack)
            addView(useList)
        }
        val b = AlertDialog.Builder(this).setTitle(if (item == null) getString(R.string.material_new) else item.name)
            .setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton(R.string.btn_save, null).setNegativeButton(android.R.string.cancel, null)
        if (item != null) b.setNeutralButton(if (item.active) R.string.stock_item_off else R.string.stock_item_on, null)
        val d = b.create()
        d.show()
        fun save(): Boolean {
            val n = name.text.toString().trim()
            if (n.isEmpty()) { name.error = getString(R.string.label_material_name); return false }
            if (Stock.items(this, includeOff = true).any { it.id != item?.id && it.name.equals(n, ignoreCase = true) }) { name.error = getString(R.string.stock_name_taken); return false }
            // A unit change on a material with history would misread its old counts and purchases.
            if (item != null && unit != item.unit && Stock.convert(1.0, item.unit, unit) == null &&
                (Stock.purchases(this).any { it.stockId == item.id } || Stock.counts(this).any { it.stockId == item.id })) {
                unitBtn.error = getString(R.string.material_unit_locked, item.unit); unitBtn.text = getString(R.string.material_unit_locked, item.unit); unit = item.unit; return false
            }
            Stock.saveItem(this, item?.id, n, unit, uses, active, kind, reorder.text.toString().trim().toDoubleOrNull()?.coerceAtLeast(0.0) ?: 0.0, category.text.toString(), packs)
            return true
        }
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { if (save()) { d.dismiss(); render() } }
        d.getButton(AlertDialog.BUTTON_NEUTRAL)?.setOnClickListener { active = !active; if (save()) { d.dismiss(); render() } }
    }

    private fun label(t: String) = text(t, Type.Role.LABEL, R.color.ink_soft).apply { setPadding(0, dp(10), 0, 0) }

    private fun text(t: String, role: Type.Role, colour: Int, bold: Boolean = false) = TextView(this).apply {
        text = t; Type.size(this, role); setTextColor(getColor(colour)); if (bold) setTypeface(typeface, Typeface.BOLD)
    }

    private fun button(label: String, onClick: () -> Unit) = Button(this).apply {
        text = label; isAllCaps = false; Type.size(this, Type.Role.BODY); setPadding(dp(12), 0, dp(12), 0)
        setTextColor(getColor(R.color.ink)); setBackgroundResource(R.drawable.btn_secondary); setOnClickListener { onClick() }
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    companion object {
        const val EXTRA_ID = "material"
        private const val ALL = "ALL"
        private const val LOW = "LOW"
        private const val OFF = "OFF"
        private val STARTER_CATEGORIES = listOf("Dairy", "Dry goods", "Vegetables", "Frozen", "Sauces & spreads", "Beverages", "Packaging", "Semi-finished")
    }
}
