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
import com.parchipos.app.data.Store
import com.parchipos.app.ui.FlowRow
import com.parchipos.app.ui.ParchiActivity
import com.parchipos.app.ui.Type
import com.parchipos.app.ui.Ui
import com.parchipos.app.ui.dp
import com.parchipos.app.ui.label
import com.parchipos.app.ui.onTyped
import com.parchipos.app.ui.text
import com.parchipos.app.ui.toast

/**
 * What came in on [dayKey]: the material (a new name makes one), loose or in its packs, what it
 * cost, the supplier and their bill number, and whether it was paid now or is owed:
 * the cost goes on the supplier's account ([Suppliers]), a payment now comes off it.
 */
class PurchaseForm(private val a: ParchiActivity, private val dayKey: String, private val dayName: CharSequence, preset: Stock.Item?, private val saved: () -> Unit) {
    private val items = Stock.items(a)
    private var item: Stock.Item? = preset
    private var unit = preset?.unit ?: "pcs"
    private var pack: Stock.Pack? = preset?.packs?.firstOrNull()
    /** How it was paid, or null while it is owed. */
    private var paidBy: String? = null

    private val name = nameField(items.map { it.name }).apply { preset?.let { setText(it.name) } }
    private val unitBtn = Button(a).apply { isAllCaps = false; setBackgroundResource(R.drawable.btn_secondary); setOnClickListener { pickUnit() } }
    private val qtyLabel = a.label("")
    private val qty = number()
    private val total = a.text("", Type.Role.META, R.color.ink_soft)
    private val cost = number()
    private val supplier = nameField((Suppliers.all(a).map { it.name } + Stock.suppliers(a)).distinct())
    private val billNo = EditText(a).apply { inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS }
    private val pay = FlowRow(a, a.dp(6))
    private val note = EditText(a)

    fun show() {
        name.setOnItemClickListener { _, _, _, _ -> pickItem() }
        name.setOnFocusChangeListener { _, has -> if (!has) pickItem() }
        qty.onTyped { showUnit() }
        showUnit()
        showPay()
        val box = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL; setPadding(a.dp(24), a.dp(8), a.dp(24), 0)
            addView(a.label(a.getString(R.string.label_purchase_material))); addView(name); addView(unitBtn)
            addView(qtyLabel); addView(qty); addView(total)
            addView(a.label(a.getString(R.string.hint_purchase_cost))); addView(cost)
            addView(a.label(a.getString(R.string.label_purchase_supplier))); addView(supplier)
            addView(a.label(a.getString(R.string.label_purchase_bill))); addView(billNo)
            addView(a.label(a.getString(R.string.label_purchase_paid))); addView(pay)
            addView(a.label(a.getString(R.string.hint_note_optional))); addView(note)
        }
        val d = AlertDialog.Builder(a).setTitle(a.getString(R.string.purchase_title, dayName)).setView(ScrollView(a).apply { addView(box) })
            .setPositiveButton(R.string.btn_save, null).setNegativeButton(android.R.string.cancel, null).create()
        d.show()
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { if (save()) { d.dismiss(); saved() } }
    }

    private fun nameField(choices: List<String>) = AutoCompleteTextView(a).apply {
        threshold = 1
        setAdapter(ArrayAdapter(a, android.R.layout.simple_dropdown_item_1line, choices))
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
    }

    private fun number() = EditText(a).apply { inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL }

    private fun pickItem() {
        item = items.firstOrNull { it.name.equals(name.text.toString().trim(), ignoreCase = true) }
        item?.let { unit = it.unit }
        pack = item?.packs?.firstOrNull()
        showUnit()
    }

    /** A known material: loose in its unit, or one of its packs. A new one: pick its unit. */
    private fun pickUnit() {
        val i = item
        if (i == null) {
            AlertDialog.Builder(a).setItems(Stock.UNITS.toTypedArray()) { _, k -> unit = Stock.UNITS[k]; showUnit() }.show()
            return
        }
        val loose = a.getString(R.string.purchase_loose, i.unit)
        AlertDialog.Builder(a).setItems((listOf(loose) + i.packs.map { "${it.name} (${Stock.qty(it.qty)} ${i.unit})" }).toTypedArray()) { _, k ->
            pack = i.packs.getOrNull(k - 1)
            showUnit()
        }.show()
    }

    private fun showUnit() {
        val p = pack
        unitBtn.text = if (p != null) a.getString(R.string.purchase_pack_btn, p.name, Stock.qty(p.qty), unit) else a.getString(R.string.purchase_loose_btn, unit)
        qtyLabel.text = if (p != null) a.getString(R.string.label_purchase_packs, p.name) else a.getString(R.string.label_purchase_qty, unit)
        val n = qty.text.toString().trim().toDoubleOrNull()
        total.text = if (p != null && n != null) a.getString(R.string.purchase_makes, Stock.qty(n * p.qty), unit) else ""
    }

    private fun showPay() {
        pay.removeAllViews()
        (listOf<String?>(null) + Suppliers.MODES).forEach { m ->
            val label = m?.let { Suppliers.modeName(it).replaceFirstChar { c -> c.uppercase() } } ?: a.getString(R.string.purchase_on_credit)
            pay.addView(Ui.button(a, (if (m == paidBy) "✓ " else "") + label, primary = m == paidBy) { paidBy = m; showPay() }, FlowRow.Params(grow = true))
        }
    }

    /** False, with the field marked, when something is missing. */
    private fun save(): Boolean {
        val n = name.text.toString().trim()
        val count = qty.text.toString().trim().toDoubleOrNull()
        val rupees = cost.text.toString().trim().ifEmpty { "0" }.toDoubleOrNull()
        val from = supplier.text.toString().trim()
        when {
            n.isEmpty() -> name.error = a.getString(R.string.label_purchase_material)
            count == null || count <= 0 -> qty.error = qtyLabel.text
            rupees == null || rupees < 0 -> cost.error = a.getString(R.string.hint_purchase_cost)
            paidBy == null && from.isEmpty() && rupees > 0 -> supplier.error = a.getString(R.string.purchase_credit_needs_supplier)
            else -> { record(n, count, rupees, from); return true }
        }
        return false
    }

    private fun record(material: String, count: Double, rupees: Double, from: String) {
        val mat = Stock.ensureItem(a, material, unit)
        val p = pack?.takeIf { mat.packs.contains(it) }
        val q = Stock.round3(count * (p?.qty ?: 1.0))
        val account = Suppliers.ensure(a, from)
        val bill = billNo.text.toString()
        val paid = paidBy
        Store.tx(a) {
            val buy = Stock.addPurchase(a, dayKey, mat.id, q, rupees, from, note.text.toString(), account?.id, bill, p?.let { "${Stock.qty(count)} × ${it.name}" } ?: "")
            // Paid on the spot: the payment goes on the supplier's account with it, and cash leaves the till.
            if (account != null && paid != null && rupees > 0) Suppliers.pay(a, account.id, dayKey, rupees, paid, if (bill.isBlank()) "" else "bill $bill", buy.id)
        }
        val owed = if (account != null && rupees > 0) "  ·  " + a.getString(if (paid == null) R.string.purchase_owed_to else R.string.purchase_paid_to, account.name) else ""
        a.toast(a.getString(R.string.purchase_saved, Stock.qty(q), mat.unit, mat.name) + owed)
    }
}
