package com.parchipos.app.till

import android.app.AlertDialog
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.ArrayAdapter
import android.widget.AutoCompleteTextView
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.parchipos.app.MainActivity
import com.parchipos.app.R
import com.parchipos.app.access.Manager
import com.parchipos.app.access.Rules
import com.parchipos.app.menu.Menu
import com.parchipos.app.menu.MenuItem
import com.parchipos.app.menu.Variant
import com.parchipos.app.sales.Sales
import com.parchipos.app.sync.Cloud
import com.parchipos.app.ui.Dialogs
import com.parchipos.app.ui.ParchiActivity
import com.parchipos.app.ui.Type
import com.parchipos.app.ui.Ui
import com.parchipos.app.ui.dp
import com.parchipos.app.ui.onTyped
import com.parchipos.app.ui.text
import com.parchipos.app.ui.toast

/** What the till asks about the order being rung up: a size, a line, an add-on, a freebie, the discount, the remarks, the packing. */
class CartForms(private val a: ParchiActivity, private val cart: Cart, private val till: Till) {

    /** The screen the order is on. */
    interface Till {
        val menu: List<MenuItem>
        /** The menu category showing, or null for all. */
        val category: String?
        val inTable: Boolean
        /** Something about the order changed, but none of its lines. */
        fun redraw()
        /** Its lines changed; [added] is the key of the one to scroll to. */
        fun changed(added: String? = null)
        /** Takes [line] off, with an Undo. */
        fun takeOff(line: Cart.Line)
        fun menuChanged()
    }

    private fun rs(n: Double) = MainActivity.rs(n)
    private fun named(item: MenuItem, size: String?) = item.name + (size?.let { " ($it)" } ?: "")
    /** The box around a dialog's one field. */
    private fun around(field: View, side: Int, top: Int) = LinearLayout(a).apply {
        setPadding(a.dp(side), a.dp(top), a.dp(side), 0)
        addView(field, Ui.fullWidth(a))
    }

    // ── Adding ────────────────────────────────────────────────────────

    /** Single-price items go straight in; the rest ask which size or flavour. */
    fun pick(item: MenuItem) {
        // On a platform the item may have its own sizes (4 pcs / 8 pcs instead of Half / Full).
        val sizes = item.sizesOn(cart.priceKey)
        if (sizes.isEmpty()) add(item, null, item.priceOn(cart.priceKey)) else pickSize(item, sizes)
    }

    private fun add(item: MenuItem, size: String?, price: Double) {
        val key = item.id + (size?.let { "|$it" } ?: "")
        cart.addOne(Cart.Line(key, item.id, named(item, size), price, 1, variant = size, tax = item.tax, basePrice = price))
        till.changed(key)
    }

    /** Big buttons, two across, the price under each size: picked with a thumb, mid-rush. */
    private fun pickSize(item: MenuItem, sizes: List<Variant>) {
        lateinit var dialog: AlertDialog
        val grid = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(a.dp(20), a.dp(4), a.dp(20), a.dp(4)) }
        sizes.chunked(2).forEach { pair ->
            val row = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL }
            for (i in 0 until 2) {
                val tile = pair.getOrNull(i)?.let { v ->
                    val price = v.priceOn(cart.priceKey)
                    sizeTile(v.label, price).apply { setOnClickListener { add(item, v.label, price); dialog.dismiss() } }
                }
                row.addView(tile ?: View(a), LinearLayout.LayoutParams(0, a.dp(68), 1f).apply { if (i > 0) marginStart = a.dp(10) })
            }
            grid.addView(row, Ui.fullWidth(a, top = 10))
        }
        dialog = AlertDialog.Builder(a)
            .setTitle(item.name)
            .setView(ScrollView(a).apply { addView(grid) })
            .setNegativeButton(R.string.size_pick_cancel, null)
            .create()
        dialog.show()
    }

    private fun sizeTile(label: String, price: Double) = LinearLayout(a).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        setBackgroundResource(R.drawable.tile)
        addView(a.text(label, Type.Role.AMOUNT).apply { gravity = Gravity.CENTER; maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
        addView(a.text(rs(price), Type.Role.BODY, R.color.accent, bold = true).apply { gravity = Gravity.CENTER })
    }

    /** The button under the lines: which item it is for, asked only when there are several, the last added first. */
    fun addOn() {
        val lines = cart.lines.filter { !it.isAddOn }.reversed()
        if (lines.size <= 1) { lines.firstOrNull()?.let(::addOnFor); return }
        AlertDialog.Builder(a)
            .setTitle(R.string.addon_pick_line)
            .setItems(lines.map { "${it.qty} × ${it.name}" }.toTypedArray()) { _, i -> addOnFor(lines[i]) }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private class AddOn(val item: MenuItem, val size: String?, val price: Double)

    /** That button, or a long press on a line: pick an add-on from the menu's add-on categories; it goes in just below, for that item. */
    fun addOnFor(parent: Cart.Line) {
        if (parent.isAddOn) return
        val key = cart.priceKey
        val choices = till.menu.filter { Offers.isAddOnCategory(it.category) }.flatMap { item ->
            item.sizesOn(key).map { AddOn(item, it.label, it.priceOn(key)) }.ifEmpty { listOf(AddOn(item, null, item.priceOn(key))) }
        }
        if (choices.isEmpty()) {
            a.toast(a.getString(R.string.no_addons))
            return
        }
        AlertDialog.Builder(a)
            .setTitle(a.getString(R.string.addon_title, parent.name))
            .setItems(choices.map { named(it.item, it.size) + "   " + rs(it.price) }.toTypedArray()) { _, i ->
                val o = choices[i]
                val lineKey = "addon:" + parent.key + ":" + o.item.id + (o.size?.let { ":$it" } ?: "")
                cart.addOneBelow(parent, Cart.Line(lineKey, o.item.id, "+ " + named(o.item, o.size), o.price, 1,
                    note = a.getString(R.string.addon_for, parent.name), variant = o.size, tax = o.item.tax, basePrice = o.price))
                till.changed(lineKey)
            }
            .show()
    }

    // ── Freebies ──────────────────────────────────────────────────────

    /** More → Freebie: every offer that runs here, the ones this bill hasn't reached marked with what they need. */
    fun freebie() {
        val bill = cart.billForOffers
        val offers = Offers.forOrder(a, if (till.inTable) null else cart.channel, bill).filter { (o, _) -> till.menu.any { it.id == o.itemId } }
        if (offers.isEmpty()) {
            a.toast(a.getString(R.string.no_offers))
            return
        }
        AlertDialog.Builder(a)
            .setTitle(R.string.cart_more_freebie)
            .setItems(offers.map { (o, ok) -> if (ok) o.name else a.getString(R.string.offer_needs, o.name, rs(o.minBill - bill)) }.toTypedArray()) { _, i ->
                val (o, ok) = offers[i]
                // Below the offer's bill: the manager says so, as for any price cut.
                if (ok) addFreebie(o) else Manager.approve(a, Rules.PRICE_EDIT) { approval -> approval?.let(cart.approvals::add); addFreebie(o, earned = false) }
            }
            .show()
    }

    /** [earned] false: the bill hasn't reached the offer, and the till rules let it be given anyway. */
    fun addFreebie(o: Offers.Offer, earned: Boolean = true) {
        val item = till.menu.find { it.id == o.itemId } ?: return
        val key = cart.priceKey
        val worth = o.variant?.let { v -> item.sizesOn(key).find { it.label == v }?.priceOn(key) } ?: item.priceOn(key)
        val line = cart.addOne(Cart.Line("foc:" + o.id, item.id, a.getString(R.string.foc_name, named(item, o.variant)), 0.0, 1, note = o.name,
            variant = o.variant, tax = item.tax, basePrice = 0.0, foc = o.name, mrp = worth, offerMin = o.minBill))
        if (!earned) line.offerMin = null
        till.changed(line.key)
    }

    /** More → Make an item free: any paid line, with the reason on record. */
    fun makeFree() {
        val lines = cart.lines.filter { it.foc == null && it.price > 0 }
        if (lines.isEmpty()) return
        AlertDialog.Builder(a)
            .setTitle(R.string.make_free_title)
            .setItems(lines.map { "${it.qty} × ${it.name}   ${rs(it.amount)}" }.toTypedArray()) { _, i ->
                val line = lines[i]
                Dialogs.askReason(a, a.getString(R.string.make_free_confirm, line.name), a.getString(R.string.make_free_ok)) { reason ->
                    Manager.approve(a, Rules.PRICE_EDIT) { approval ->
                        approval?.let(cart.approvals::add)
                        line.mrp = line.price
                        line.price = 0.0
                        line.basePrice = 0.0
                        line.foc = reason
                        line.name = a.getString(R.string.foc_name, line.name)
                        till.changed()
                    }
                }
            }
            .show()
    }

    // ── One line ──────────────────────────────────────────────────────

    /**
     * Edit a line of the bill being rung up — name, rate, quantity, a note for
     * the kitchen — or, with null, add something that is not on the menu.
     */
    fun line(line: Cart.Line?, prefill: String = "") = LineForm(line, prefill).show()

    private inner class LineForm(private val line: Cart.Line?, private val prefill: String) {
        private val form = a.layoutInflater.inflate(R.layout.dialog_line, null)
        private val name = form.findViewById<EditText>(R.id.lineName)
        private val price = form.findViewById<EditText>(R.id.linePrice)
        private val qty = form.findViewById<EditText>(R.id.lineQty)
        private val note = form.findViewById<EditText>(R.id.lineNote)
        // Custom items can be kept on the menu, so they are not typed in again next time.
        private val custom = line == null || line.itemId == null
        private val saveBox = form.findViewById<CheckBox>(R.id.lineSaveToMenu)
        private val saveCategory = form.findViewById<AutoCompleteTextView>(R.id.lineCategory)
        private lateinit var dialog: AlertDialog

        fun show() {
            name.setText(line?.name ?: prefill)
            price.setText(line?.let { Sales.money(it.price).removeSuffix(".00") } ?: "")
            qty.setText((line?.qty ?: 1).toString())
            note.setText(line?.note ?: "")
            form.findViewById<View>(R.id.saveBlock).visibility = if (custom) View.VISIBLE else View.GONE
            saveCategory.setAdapter(ArrayAdapter(a, android.R.layout.simple_dropdown_item_1line, Menu.categories(a)))
            saveCategory.setText(till.category ?: "")
            saveBox.setOnCheckedChangeListener { _, on -> saveCategory.visibility = if (on) View.VISIBLE else View.GONE }

            val builder = AlertDialog.Builder(a)
                .setTitle(if (line == null) R.string.custom_item_title else R.string.edit_line)
                .setView(form)
                .setPositiveButton(R.string.btn_save, null)
                .setNegativeButton(android.R.string.cancel, null)
            // A free line stays free, or the bill would charge for it and still print FREE.
            if (line?.foc != null) {
                price.isEnabled = false
                builder.setMessage(R.string.free_line_price)
            }
            if (line != null) builder.setNeutralButton(R.string.btn_remove) { _, _ -> till.takeOff(line) }
            dialog = builder.create()
            dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
            dialog.show()
            // Wired after show() so a bad value keeps the dialog open with what was typed.
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { save() }
            // A custom item named from the search box only needs its price.
            (if (line == null && prefill.isEmpty()) name else price).requestFocus()
        }

        private fun save() {
            val n = name.text.toString().trim()
            val p = price.text.toString().trim().toDoubleOrNull()
            val q = qty.text.toString().trim().toIntOrNull()
            when {
                n.isEmpty() -> name.error = a.getString(R.string.err_name)
                p == null || p < 0 -> price.error = a.getString(R.string.err_price)
                q == null || q < 0 -> qty.error = a.getString(R.string.err_qty)
                // A menu item at a price other than the menu's: a PIN first if the till rules say so.
                line?.basePrice != null && p != line.price && p != line.basePrice -> Manager.approve(a, Rules.PRICE_EDIT) { approval ->
                    approval?.let(cart.approvals::add)
                    apply(n, p, q)
                }
                else -> apply(n, p, q)
            }
        }

        private fun apply(n: String, p: Double, q: Int) {
            val target = line ?: Cart.Line("custom-" + Menu.newId(), null, n, p, 0).also(cart::put)
            target.name = n
            target.price = p
            target.qty = q
            target.note = note.text.toString().trim()
            if (q == 0) cart.remove(target.key)
            dialog.dismiss()
            if (custom && saveBox.isChecked) {
                val keep = { target.itemId = saveToMenu(n, p, saveCategory.text.toString().trim()); till.menuChanged() }
                // Connected, the menu is the account's: saving to it needs an owner's or manager's PIN.
                if (Cloud.connected(a)) Manager.unlock(a) { keep() } else keep()
            }
            till.changed(if (line == null) target.key else null)
        }
    }

    /**
     * Adds a custom item to the menu, or updates the price of a single-price
     * item of the same name, so the same dish is never on the menu twice.
     * Returns its menu id.
     */
    private fun saveToMenu(name: String, price: Double, cat: String): String {
        val same = Menu.all(a).find { it.name.equals(name, ignoreCase = true) && it.variants.isEmpty() }
        val item = MenuItem(same?.id ?: Menu.newId(), name, price, cat.ifBlank { same?.category ?: "" })
        Menu.upsert(a, item)
        Toast.makeText(a, a.getString(R.string.toast_saved_to_menu, name), Toast.LENGTH_SHORT).show()
        return item.id
    }

    // ── The whole order ───────────────────────────────────────────────

    /** Special instructions for the whole order: blank clears them. */
    fun remark() {
        val field = EditText(a).apply {
            setText(cart.remark)
            hint = a.getString(R.string.hint_remark)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            setSelection(text.length)
        }
        AlertDialog.Builder(a)
            .setTitle(R.string.remark_title)
            .setView(around(field, side = 20, top = 10))
            .setPositiveButton(R.string.btn_save) { _, _ -> cart.remark = field.text.toString().trim().take(200); till.redraw() }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
        field.requestFocus()
    }

    /** This order's packing charge, as the platform's order shows it; the platform's usual one is in its payout terms. */
    fun packing() {
        val field = EditText(a).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            setText(Sales.money(cart.packing).removeSuffix(".00"))
            selectAll()
        }
        val d = AlertDialog.Builder(a)
            .setTitle(R.string.packing_title)
            .setView(around(field, side = 24, top = 8))
            .setPositiveButton(R.string.btn_apply, null)
            .setNegativeButton(android.R.string.cancel, null)
            .apply { if (cart.packingEdited) setNeutralButton(R.string.btn_packing_auto) { _, _ -> cart.packingEdited = false; till.redraw() } }
            .create()
        d.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        d.show()
        field.requestFocus()
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val v = field.text.toString().trim().ifEmpty { "0" }.toDoubleOrNull()
            if (v == null || v < 0) { field.error = a.getString(R.string.err_price); return@setOnClickListener }
            cart.packing = Math.round(v * 100) / 100.0
            cart.packingEdited = true
            d.dismiss()
            till.redraw()
        }
    }

    /** Percent or rupees off the whole bill. Setting it to 0 removes it. */
    fun discount() = DiscountForm().show()

    private inner class DiscountForm {
        private val form = a.layoutInflater.inflate(R.layout.dialog_discount, null)
        private val kind = form.findViewById<RadioGroup>(R.id.discKind)
        private val value = form.findViewById<EditText>(R.id.discValue)
        private val preview = form.findViewById<TextView>(R.id.discPreview)
        private val reason = form.findViewById<EditText>(R.id.discReason)
        private val subtotal = cart.subtotal

        private val byPercent get() = kind.checkedRadioButtonId == R.id.discPercent
        /** What was typed; null when it is no number. */
        private val typed get() = value.text.toString().trim().ifEmpty { "0" }.toDoubleOrNull()
        /** In rupees; null when it is more than the bill, or makes no sense. */
        private val off: Double? get() = typed?.takeIf { it >= 0 && it <= if (byPercent) 100.0 else subtotal }?.let { if (byPercent) subtotal * it / 100 else it }

        fun show() {
            if (cart.discountPct == null && cart.discountFlat > 0) kind.check(R.id.discRupees)
            (cart.discountPct ?: cart.discountFlat.takeIf { it > 0 })?.let { value.setText(Sales.money(it).removeSuffix(".00")) }
            reason.setText(cart.discountReason)
            value.onTyped { refresh() }
            kind.setOnCheckedChangeListener { _, _ -> refresh() }
            refresh()

            val dialog = AlertDialog.Builder(a)
                .setTitle(R.string.title_discount)
                .setView(form)
                .setPositiveButton(R.string.btn_apply, null)
                .setNegativeButton(android.R.string.cancel, null)
                .setNeutralButton(R.string.btn_remove) { _, _ -> cart.setDiscount(null, 0.0, ""); till.redraw() }
                .create()
            dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
            dialog.show()
            value.requestFocus()
            value.selectAll()
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { save(dialog) }
        }

        private fun refresh() {
            preview.text = off?.let { Math.round(it * 100) / 100.0 }?.let { a.getString(R.string.disc_preview, rs(subtotal), rs(it), rs(subtotal - it)) }
                ?: a.getString(R.string.err_discount)
        }

        private fun save(dialog: AlertDialog) {
            val o = off
            val v = typed
            if (o == null || v == null) { value.error = a.getString(R.string.err_discount); return }
            fun apply() {
                cart.setDiscount(v.takeIf { byPercent }, v, reason.text.toString().trim())
                dialog.dismiss()
                till.redraw()
            }
            // Over the limit in the till rules: a PIN first.
            if (Rules.discountNeedsPin(a, o, subtotal)) Manager.approve(a, Rules.DISCOUNT) { approval -> approval?.let(cart::approve); apply() }
            else apply()
        }
    }
}
