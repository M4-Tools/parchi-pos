package com.parchipos.app.stock

import android.app.AlertDialog
import android.text.InputType
import android.widget.ArrayAdapter
import android.widget.AutoCompleteTextView
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import com.parchipos.app.R
import com.parchipos.app.ui.ParchiActivity
import com.parchipos.app.ui.Type
import com.parchipos.app.ui.Ui
import com.parchipos.app.ui.dp
import com.parchipos.app.ui.label
import com.parchipos.app.ui.text

/** Adds or edits a material: name, category, unit, raw or made here, reorder level, packs; switched off rather than deleted. */
class MaterialForm(private val a: ParchiActivity, private val item: Stock.Item?, private val saved: () -> Unit) {
    private var unit = item?.unit ?: "pcs"
    private var kind = item?.kind ?: Stock.RAW
    private val packs = ArrayList(item?.packs ?: emptyList())
    private val uses = ArrayList(item?.uses ?: emptyList())

    private val name = EditText(a).apply { setText(item?.name ?: ""); inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS }
    private val category = AutoCompleteTextView(a).apply {
        setText(item?.category ?: ""); threshold = 1; inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
        setAdapter(ArrayAdapter(a, android.R.layout.simple_dropdown_item_1line,
            (Stock.items(a, includeOff = true).map { it.category }.filter { it.isNotBlank() } + STARTER_CATEGORIES).distinct()))
    }
    private val unitBtn = choice { AlertDialog.Builder(a).setItems(Stock.UNITS.toTypedArray()) { _, k -> unit = Stock.UNITS[k]; paint() }.show() }
    private val kindBtn = choice { kind = if (kind == Stock.SEMI) Stock.RAW else Stock.SEMI; paint() }
    private val reorder = number().apply { item?.reorder?.takeIf { it > 0 }?.let { setText(Stock.qty(it)) } }
    private val packList = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
    private val useList = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }

    fun show() {
        paint()
        val box = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL; setPadding(a.dp(24), a.dp(8), a.dp(24), 0)
            addView(a.label(a.getString(R.string.label_material_name))); addView(name)
            addView(a.label(a.getString(R.string.label_material_category))); addView(category)
            addView(a.label(a.getString(R.string.label_material_unit))); addView(unitBtn)
            addView(a.label(a.getString(R.string.label_material_kind))); addView(kindBtn)
            addView(a.label(a.getString(R.string.hint_reorder))); addView(reorder)
            addView(a.label(a.getString(R.string.label_material_packs))); addView(packList)
            addView(Ui.button(a, a.getString(R.string.material_add_pack)) { addPack() })
            addView(useList)
        }
        val b = AlertDialog.Builder(a).setTitle(item?.name ?: a.getString(R.string.material_new))
            .setView(ScrollView(a).apply { addView(box) })
            .setPositiveButton(R.string.btn_save, null).setNegativeButton(android.R.string.cancel, null)
        if (item != null) b.setNeutralButton(if (item.active) R.string.stock_item_off else R.string.stock_item_on, null)
        val d = b.create()
        d.show()
        if (item?.active == true) Ui.danger(d)
        val active = item?.active ?: true
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { if (save(active)) { d.dismiss(); saved() } }
        d.getButton(AlertDialog.BUTTON_NEUTRAL)?.setOnClickListener { if (save(!active)) { d.dismiss(); saved() } }
    }

    private fun choice(click: () -> Unit) = Button(a).apply { isAllCaps = false; setBackgroundResource(R.drawable.btn_secondary); setOnClickListener { click() } }
    private fun number() = EditText(a).apply { inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL }

    private fun paint() {
        unitBtn.text = a.getString(R.string.stock_unit, unit)
        kindBtn.text = a.getString(if (kind == Stock.SEMI) R.string.stock_kind_semi else R.string.stock_kind_raw)
        packList.removeAllViews()
        if (packs.isEmpty()) packList.addView(a.text(a.getString(R.string.material_no_packs), Type.Role.META, R.color.ink_faint))
        packs.forEachIndexed { k, p -> packList.addView(Ui.removable(a, "${p.name}  =  ${Stock.qty(p.qty)} $unit", p.name) { packs.removeAt(k); paint() }) }
        useList.removeAllViews()
        if (uses.isNotEmpty()) useList.addView(a.label(a.getString(R.string.stock_uses_heading)))
        uses.forEachIndexed { k, u -> useList.addView(Ui.removable(a, "${u.label} → ${Stock.qty(u.qty)} $unit", u.label, Type.Role.META) { uses.removeAt(k); paint() }) }
    }

    private fun addPack() {
        val called = EditText(a).apply { hint = a.getString(R.string.hint_pack_name); inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES }
        val holds = number()
        val box = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(a.dp(24), a.dp(8), a.dp(24), 0) }
        Ui.addField(box, a.getString(R.string.label_pack_name), called)
        Ui.addField(box, a.getString(R.string.hint_pack_qty, unit), holds)
        AlertDialog.Builder(a).setTitle(R.string.material_add_pack).setView(box)
            .setPositiveButton(R.string.btn_ok) { _, _ ->
                val q = holds.text.toString().trim().toDoubleOrNull()
                if (called.text.isNotBlank() && q != null && q > 0) { packs.add(Stock.Pack(called.text.toString().trim().take(40), q)); paint() }
            }.setNegativeButton(android.R.string.cancel, null).show()
    }

    /** False, with the reason shown, when it can't be saved as it is. */
    private fun save(active: Boolean): Boolean {
        val n = name.text.toString().trim()
        if (n.isEmpty()) { name.error = a.getString(R.string.label_material_name); return false }
        if (Stock.items(a, includeOff = true).any { it.id != item?.id && it.name.equals(n, ignoreCase = true) }) { name.error = a.getString(R.string.stock_name_taken); return false }
        if (item != null && unitLocked(item)) {
            val why = a.getString(R.string.material_unit_locked, item.unit)
            unitBtn.error = why; unitBtn.text = why; unit = item.unit
            return false
        }
        Stock.saveItem(a, item?.id, n, unit, uses, active, kind, reorder.text.toString().trim().toDoubleOrNull()?.coerceAtLeast(0.0) ?: 0.0, category.text.toString(), packs)
        return true
    }

    /**
     * A material with history keeps its unit: purchases, counts and batches are stored as bare
     * numbers in it, so even kg to g would turn 24 kg into 24 g.
     */
    private fun unitLocked(old: Stock.Item) = unit != old.unit &&
        (Stock.purchases(a).any { it.stockId == old.id } || Stock.counts(a).any { it.stockId == old.id } ||
            Bom.batches(a).any { it.stockId == old.id || old.id in it.components })

    private companion object {
        val STARTER_CATEGORIES = listOf("Dairy", "Dry goods", "Vegetables", "Frozen", "Sauces & spreads", "Beverages", "Packaging", "Semi-finished")
    }
}
