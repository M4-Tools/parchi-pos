package com.parchipos.app

import android.app.AlertDialog
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.Space
import android.widget.TextView
import java.util.Calendar

/** What was thrown away on [day], on [SalesActivity]: the list, recording an entry and voiding one. [changed] is called after either. */
class SalesWastage(private val a: ParchiActivity, private val day: Calendar, private val changed: () -> Unit) {

    fun render(box: LinearLayout, count: TextView, list: List<Wastage.Entry>) {
        box.removeAllViews()
        val live = list.count { !it.voided }
        count.text = if (live > 0) a.resources.getQuantityString(R.plurals.n_entries, live, live) else ""
        if (list.isEmpty()) box.addView(Type.text(a, a.getString(R.string.wastage_none), Type.Role.BODY, R.color.ink_faint, lines = 3))
        for (e in list) box.addView(SalesRecords.row(a, e.name,
            SalesRecords.join(listOf(SalesRecords.time(e.time), reasonLabel(e.reason), e.note, e.origin.takeIf { !Wastage.mine(a, e) } ?: "",
                if (e.voided) a.getString(R.string.voided_because, e.voidReason) else "")),
            e.voided,
            listOf(Type.text(a, e.qtyText, Type.Role.AMOUNT, bold = true, figures = true) to SalesRecords.wrap(a, start = 12))) { actions(e) })
    }

    private fun reasonLabel(r: String): String = a.getString(when (r) {
        Wastage.EXPIRED -> R.string.waste_expired
        Wastage.COOKING -> R.string.waste_cooking
        Wastage.DAMAGED -> R.string.waste_damaged
        Wastage.RETURNED -> R.string.waste_returned
        else -> R.string.waste_other
    })

    private fun actions(e: Wastage.Entry) {
        val detail = SalesRecords.join(listOf(e.qtyText + "  ·  " + reasonLabel(e.reason),
            if (e.material) a.getString(R.string.wastage_is_material) else e.variant ?: "",
            e.note, e.origin,
            if (e.voided) a.getString(R.string.voided_because, e.voidReason) else a.getString(R.string.expense_never_edited)), "\n")
        val b = AlertDialog.Builder(a).setTitle(e.name).setMessage(detail).setNegativeButton(R.string.btn_close, null)
        if (!e.voided) b.setPositiveButton(R.string.btn_void_wastage) { _, _ ->
            SalesRecords.askVoid(a, R.string.wastage_void_prompt, R.string.btn_void_wastage) { why ->
                Wastage.void(a, e.id, why)
                Sync.kick(a)
                a.toast(a.getString(R.string.wastage_voided))
                changed()
            }
        }
        b.show()
    }

    fun add() = Form().show()

    private class Pick(val itemId: String, val variant: String?)

    /** Every dish and size on the menu, by the name shown, so a pick carries its menu id. */
    private fun menuPicks(): Map<String, Pick> {
        val picks = LinkedHashMap<String, Pick>()
        Menu.all(a).forEach { m ->
            if (m.variants.isEmpty()) picks[m.name] = Pick(m.id, null)
            else m.variants.forEach { v -> picks["${m.name} (${v.label})"] = Pick(m.id, v.label) }
        }
        return picks
    }

    /**
     * What was thrown away: a dish from the menu (picked by name) or a raw
     * material (typed), how much, and why. No rupees: the BOM costs it.
     */
    private inner class Form {
        private val dayKey = SalesRecords.dayKey(day)
        private val picks = menuPicks()
        private var reason = Wastage.EXPIRED
        private var unit = "pcs"

        private val what = SalesRecords.nameField(a, R.string.wastage_what_hint, picks.keys.toList() + Wastage.materials(a))
        private val kindHint = a.text("", Type.Role.META, R.color.ink_faint)
        private val qty = EditText(a).apply {
            setText("1")
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            Type.size(this, Type.Role.HEADING)
        }
        private val units = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL }
        private val reasons = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        private val note = SalesRecords.noteField(a)

        private val typed get() = what.text.toString().trim()

        fun show() {
            what.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) = paintUnits()
            })
            paintUnits()
            paintReasons()
            val box = LinearLayout(a).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(a.dp(24), a.dp(8), a.dp(24), 0)
                addView(TextView(a, null, 0, R.style.GridHeading).apply { text = a.getString(R.string.wastage_what) })
                addView(what)
                addView(kindHint)
                addView(TextView(a, null, 0, R.style.GridHeading).apply { text = a.getString(R.string.wastage_qty) })
                addView(qty)
                addView(HorizontalScrollView(a).apply { isHorizontalScrollBarEnabled = false; addView(units) })
                addView(TextView(a, null, 0, R.style.GridHeading).apply { text = a.getString(R.string.wastage_reason) })
                addView(reasons)
                addView(note)
            }
            SalesRecords.form(a, R.string.wastage_title, R.string.btn_record_wastage, box, what, ::save)
        }

        private fun chip(label: String, on: Boolean, click: () -> Unit) = TextView(a).apply {
            text = (if (on) "✓ " else "") + label
            Type.size(this, Type.Role.BODY)
            gravity = Gravity.CENTER
            // Two lines with large text ("Expired / spoiled"): the chip grows rather than cutting one off.
            maxLines = 2
            minHeight = a.dp(40)
            setPadding(a.dp(12), a.dp(6), a.dp(12), a.dp(6))
            setTextColor(a.getColor(if (on) R.color.on_accent else R.color.ink))
            setBackgroundResource(if (on) R.drawable.chip_selected else R.drawable.chip)
            setOnClickListener { click() }
        }

        /** The units that suit what is typed, and whether it was found on the menu. */
        private fun paintUnits() {
            val onMenu = typed in picks
            val list = if (onMenu) Wastage.ITEM_UNITS else Wastage.MATERIAL_UNITS
            if (unit !in list) unit = list.first()
            units.removeAllViews()
            list.forEach { u ->
                units.addView(chip(u, u == unit) { unit = u; paintUnits() },
                    LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, a.dp(36)).apply { marginEnd = a.dp(6) })
            }
            kindHint.text = when {
                typed.isEmpty() -> ""
                onMenu -> a.getString(R.string.wastage_menu_item)
                else -> a.getString(R.string.wastage_material)
            }
        }

        private fun paintReasons() {
            // MATCH_PARENT: the pair as tall as the taller (see MainActivity.addTileRows for the Space).
            fun half(second: Boolean) = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply { if (second) marginStart = a.dp(6) }
            reasons.removeAllViews()
            Wastage.REASONS.chunked(2).forEach { pair ->
                val row = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL }
                pair.forEachIndexed { i, code -> row.addView(chip(reasonLabel(code), code == reason) { reason = code; paintReasons() }, half(i > 0)) }
                if (pair.size == 1) row.addView(Space(a), half(true))
                reasons.addView(row, Ui.fullWidth(a, top = 6))
            }
        }

        private fun save(close: () -> Unit) {
            val name = typed
            val q = SalesRecords.number(qty)
            if (name.isEmpty()) { what.error = a.getString(R.string.wastage_needs_what); return }
            if (q == null || q <= 0) { qty.error = a.getString(R.string.wastage_needs_qty); return }
            close()
            val pick = picks[name]
            // The same gate as expenses: both come off the day's profit.
            SalesRecords.approve(a, day) {
                Wastage.add(a, dayKey, name, pick?.itemId, pick?.variant, material = pick == null, qty = q, unit = unit, reason = reason, note = note.text.toString())
                Sync.kick(a)
                a.toast(a.getString(R.string.wastage_recorded, name))
                changed()
            }
        }
    }
}
