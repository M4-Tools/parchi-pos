package com.parchipos.app.stock

import android.os.Bundle
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.parchipos.app.MainActivity
import com.parchipos.app.R
import com.parchipos.app.sync.Cloud
import com.parchipos.app.ui.FlowRow
import com.parchipos.app.ui.ParchiActivity
import com.parchipos.app.ui.Type
import com.parchipos.app.ui.Ui
import com.parchipos.app.ui.dp
import com.parchipos.app.ui.onTyped
import com.parchipos.app.ui.text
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
    private lateinit var filters: FlowRow
    private var filter = ALL

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pad = resources.getDimensionPixelSize(R.dimen.side_padding)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(getColor(R.color.bg)); setPadding(pad, dp(12), pad, 0) }
        root.addView(Ui.header(this, getString(R.string.title_materials), Ui.button(this, "+ " + getString(R.string.material_new)) { edit(null) }))
        search = EditText(this, null, 0, R.style.Field).apply {
            hint = getString(R.string.hint_search_materials)
            onTyped { render() }
        }
        root.addView(search, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(48)).apply { topMargin = dp(8) })
        filters = FlowRow(this, dp(6)).apply { setPadding(0, dp(8), 0, 0) }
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
        listOf(ALL to R.string.filter_all, Stock.RAW to R.string.filter_raw, Stock.SEMI to R.string.filter_semi, LOW to R.string.filter_low, OFF to R.string.filter_off).forEach { (key, label) ->
            filters.addView(Ui.button(this, (if (filter == key) "✓ " else "") + getString(label), primary = filter == key, minDp = 44) { filter = key; render() }, FlowRow.Params(grow = true))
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
                list.addView(TextView(this, null, 0,
                    R.style.GridHeading).apply { text = i.category.ifBlank { getString(R.string.material_no_category) }.uppercase(Locale.ROOT); setPadding(0, dp(16), 0, dp(2)) })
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
                if (i.packs.isNotEmpty()) addView(text(getString(R.string.material_packs, i.packs.joinToString(", ") { "${it.name} = ${Stock.qty(it.qty)} ${i.unit}" }),
                    Type.Role.META, R.color.ink_soft))
                usedIn[i.id]?.let { addView(text(getString(R.string.material_used_in, it.distinct().take(4).joinToString(", ") + if (it.distinct().size > 4) "…" else ""),
                    Type.Role.LABEL, R.color.ink_faint)) }
                setOnClickListener { edit(i) }
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) }
            })
        }
    }

    private fun edit(item: Stock.Item?) = MaterialForm(this, item) { render() }.show()

    companion object {
        const val EXTRA_ID = "material"
        private const val ALL = "ALL"
        private const val LOW = "LOW"
        private const val OFF = "OFF"
    }
}
