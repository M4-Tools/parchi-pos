package com.parchipos.app.stock

import android.app.AlertDialog
import android.text.InputType
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import com.parchipos.app.R
import com.parchipos.app.ui.ParchiActivity
import com.parchipos.app.ui.Type
import com.parchipos.app.ui.dp
import com.parchipos.app.ui.onTyped
import com.parchipos.app.ui.text
import com.parchipos.app.ui.toast

/**
 * A production batch on [dayKey]: pick what was made, how many
 * batches, and how much good output came out; spoiled output is noted, never stocked.
 */
class BatchForm(private val a: ParchiActivity, private val dayKey: String, private val dayName: CharSequence, private val openRecipes: () -> Unit, private val saved: () -> Unit) {
    private val items = Stock.items(a, includeOff = true).associateBy { it.id }

    fun pick() {
        val ready = Bom.activeOn(Bom.recipes(a), dayKey).filter { it.target == Bom.STOCK && it.lines.isNotEmpty() && items[it.stockId]?.active == true }
        if (ready.isEmpty()) {
            AlertDialog.Builder(a).setTitle(R.string.btn_production).setMessage(R.string.production_none)
                .setPositiveButton(R.string.btn_recipes) { _, _ -> openRecipes() }
                .setNegativeButton(android.R.string.cancel, null).show()
            return
        }
        val names = ready.map { it.name + "  (" + a.getString(R.string.recipe_yield, Stock.qty(it.yieldQty), items[it.stockId]?.unit ?: "") + ")" }
        AlertDialog.Builder(a).setTitle(R.string.production_pick).setItems(names.toTypedArray()) { _, i -> Made(ready[i]).show() }.show()
    }

    /** The batch of [r], once it is picked. */
    private inner class Made(private val r: Bom.Recipe) {
        private val unit = items[r.stockId]?.unit ?: ""
        private val count = number(a.getString(R.string.hint_batches)).apply { setText("1") }
        private val made = number(a.getString(R.string.hint_produced, unit)).apply { setText(Stock.qty(r.yieldQty)) }
        private val spoiled = number(a.getString(R.string.hint_spoiled, unit))
        private val why = EditText(a).apply { hint = a.getString(R.string.hint_spoiled_reason) }
        private val needs = a.text("", Type.Role.META, R.color.ink_soft).apply { setPadding(0, a.dp(10), 0, 0) }

        fun show() {
            count.onTyped { typed ->
                showNeeds()
                typed.trim().toDoubleOrNull()?.let { made.setText(Stock.qty(it * r.yieldQty)) }
            }
            showNeeds()
            // Each box keeps its label above it, so the form still reads once numbers are in.
            val box = LinearLayout(a).apply {
                orientation = LinearLayout.VERTICAL; setPadding(a.dp(24), a.dp(8), a.dp(24), 0)
                listOf(a.getString(R.string.label_batches) to count, a.getString(R.string.label_produced, unit) to made,
                    a.getString(R.string.label_spoiled, unit) to spoiled, a.getString(R.string.label_spoiled_reason) to why).forEach { (label, field) ->
                    addView(a.text(label, Type.Role.LABEL, R.color.ink_soft).apply { setPadding(0, a.dp(8), 0, 0) })
                    addView(field)
                }
                addView(needs)
            }
            val d = AlertDialog.Builder(a).setTitle(a.getString(R.string.production_title, r.name, dayName)).setView(ScrollView(a).apply { addView(box) })
                .setPositiveButton(R.string.btn_save, null).setNegativeButton(android.R.string.cancel, null).create()
            d.show()
            d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { if (save()) { d.dismiss(); saved() } }
        }

        private fun number(hintText: String) = EditText(a).apply { hint = hintText; inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL }

        private fun showNeeds() {
            val n = count.text.toString().trim().toDoubleOrNull() ?: 0.0
            needs.text = a.getString(R.string.production_takes) + "\n" +
                Bom.explode(r, n * r.yieldQty, items).entries.joinToString("\n") { (id, q) -> "−${Stock.qty(q)} ${items[id]?.unit ?: ""} ${items[id]?.name ?: "?"}" }
        }

        private fun save(): Boolean {
            val n = count.text.toString().trim().toDoubleOrNull()
            val out = made.text.toString().trim().toDoubleOrNull()
            val bad = spoiled.text.toString().trim().ifEmpty { "0" }.toDoubleOrNull()
            when {
                n == null || n <= 0 -> count.error = a.getString(R.string.hint_batches)
                out == null || out < 0 -> made.error = a.getString(R.string.hint_produced, unit)
                bad == null || bad < 0 -> spoiled.error = a.getString(R.string.hint_spoiled, unit)
                else -> {
                    val b = Bom.produce(a, dayKey, r, n, out, bad, why.text.toString())
                    a.toast(a.getString(R.string.production_saved, b.number, Stock.qty(b.produced), unit, r.name))
                    return true
                }
            }
            return false
        }
    }
}
