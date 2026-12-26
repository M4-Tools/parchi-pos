package com.parchipos.app.till

import android.app.Activity
import android.app.AlertDialog
import android.text.InputType
import android.view.View
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.parchipos.app.MainActivity
import com.parchipos.app.R
import com.parchipos.app.menu.Menu
import com.parchipos.app.menu.MenuItem
import com.parchipos.app.menu.Variant
import com.parchipos.app.sales.Sales
import com.parchipos.app.sync.Shared
import com.parchipos.app.ui.Type
import com.parchipos.app.ui.dp
import com.parchipos.app.ui.label

/**
 * Menu → Offers & freebies: the list of freebie offers, and the form for one.
 * Each offer is a free item (and size), the bill it needs and where it runs;
 * switch one off when the offer ends rather than deleting it.
 */
class OffersEditor(private val a: Activity) {

    fun list() {
        val offers = Offers.all(a)
        val menu = Menu.all(a).associateBy { it.id }
        val rows = offers.map { o ->
            val item = menu[o.itemId]?.name?.let { it + (o.variant?.let { v -> " ($v)" } ?: "") } ?: "?"
            a.getString(R.string.offer_row, o.name, item,
                (if (o.minBill > 0) a.getString(R.string.offer_row_min, MainActivity.rs(o.minBill)) else "") +
                    " · " + whereLabel(o.channel)) + if (o.active) "" else a.getString(R.string.offer_row_off)
        }
        val b = AlertDialog.Builder(a).setTitle(R.string.offers_title)
            .setPositiveButton(R.string.offer_add) { _, _ -> edit(null) }
            .setNegativeButton(android.R.string.cancel, null)
        if (offers.isEmpty()) b.setMessage(R.string.offers_empty)
        else b.setItems(rows.toTypedArray()) { _, which -> edit(offers[which]) }
        b.show()
    }

    private fun whereLabel(ch: String?): String = when (ch) {
        null -> a.getString(R.string.offer_where_all)
        Offers.COUNTER -> a.getString(R.string.offer_where_counter)
        else -> Channels.label(a, ch)
    }

    private fun edit(o: Offers.Offer?) = Form(o).show()

    private inner class Form(private val o: Offers.Offer?) {
        private val pad = a.dp(20)
        private val box = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(pad, pad / 2, pad, 0) }
        private val name = EditText(a).apply { setText(o?.name ?: ""); inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES }

        /** The free item: every menu item and size, picked from a list. */
        private val choices = Menu.all(a).flatMap { item -> if (item.variants.isEmpty()) listOf(item to null) else item.variants.map { item to it } }
        private var picked: Pair<String, String?>? = o?.let { it.itemId to it.variant }
        private val itemBtn = TextView(a).apply {
            setPadding(0, pad / 2, 0, pad / 2)
            setTextColor(a.getColor(R.color.accent))
            Type.size(this, Type.Role.AMOUNT)
            setOnClickListener { pickItem() }
        }
        private val min = EditText(a).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            setText(o?.minBill?.takeIf { it > 0 }?.let { Sales.money(it).removeSuffix(".00") } ?: "")
        }
        private val places = listOf(null, Offers.COUNTER) + Channels.available(a).filter { it != Channels.OTHER }
        private val where = RadioGroup(a).apply {
            places.forEachIndexed { i, ch -> addView(RadioButton(a).apply { id = 1000 + i; text = whereLabel(ch); setTextColor(a.getColor(R.color.ink)) }) }
            check(1000 + places.indexOf(o?.channel).coerceAtLeast(0))
        }
        private val active = CheckBox(a).apply { text = a.getString(R.string.offer_label_active); isChecked = o?.active ?: true; setTextColor(a.getColor(R.color.ink)) }

        fun show() {
            add(R.string.offer_label_name, name)
            showPicked()
            add(R.string.offer_label_item, itemBtn)
            add(R.string.offer_label_min, min)
            add(R.string.offer_label_where, where)
            box.addView(active)
            val b = AlertDialog.Builder(a).setTitle(R.string.offer_edit_title)
                .setView(ScrollView(a).apply { addView(box) })
                .setPositiveButton(R.string.btn_save, null)
                .setNegativeButton(android.R.string.cancel, null)
            if (o != null) b.setNeutralButton(R.string.offer_delete) { _, _ ->
                Shared.edit(a, Shared.Group.OFFERS) { Offers.save(a, Offers.all(a).filter { it.id != o.id }); list() }
            }
            val d = b.show()
            d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { save(d) }
        }

        private fun add(label: Int, field: View) {
            box.addView(TextView(a, null, 0, R.style.FieldLabel).apply { text = a.getString(label) })
            box.addView(field)
        }

        private fun called(item: MenuItem, size: Variant?) = item.name + (size?.let { " (${it.label})" } ?: "")

        private fun showPicked() {
            itemBtn.text = choices.find { (i, v) -> picked == (i.id to v?.label) }?.let { (i, v) -> called(i, v) } ?: a.getString(R.string.offer_pick_item)
        }

        private fun pickItem() {
            AlertDialog.Builder(a).setTitle(R.string.offer_pick_item)
                .setItems(choices.map { (i, v) -> called(i, v) + "   " + MainActivity.rs(v?.price ?: i.price) }.toTypedArray()) { _, w ->
                    val (item, size) = choices[w]
                    picked = item.id to size?.label
                    if (name.text.isBlank()) name.setText("Free " + item.name)
                    showPicked()
                }.show()
        }

        private fun save(d: AlertDialog) {
            val p = picked
            val n = name.text.toString().trim()
            val m = min.text.toString().trim().ifEmpty { "0" }.toDoubleOrNull()
            when {
                n.isEmpty() -> name.error = a.getString(R.string.err_name)
                p == null -> Toast.makeText(a, R.string.err_offer_item, Toast.LENGTH_SHORT).show()
                m == null || m < 0 -> min.error = a.getString(R.string.err_price)
                else -> {
                    val ch = places[(where.checkedRadioButtonId - 1000).coerceIn(0, places.size - 1)]
                    val saved = Offers.Offer(o?.id ?: Offers.newId(), n, p.first, p.second, m, ch, active.isChecked)
                    Shared.edit(a, Shared.Group.OFFERS) {
                        val all = Offers.all(a)
                        Offers.save(a, if (o == null) all + saved else all.map { if (it.id == o.id) saved else it })
                        d.dismiss()
                        list()
                    }
                }
            }
        }
    }
}
