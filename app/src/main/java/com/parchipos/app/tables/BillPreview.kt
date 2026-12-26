package com.parchipos.app.tables

import android.app.AlertDialog
import android.text.InputType
import android.view.Gravity
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import com.parchipos.app.MainActivity
import com.parchipos.app.R
import com.parchipos.app.access.Manager
import com.parchipos.app.access.Rules
import com.parchipos.app.customers.Contacts
import com.parchipos.app.sales.Sale
import com.parchipos.app.sales.Sales
import com.parchipos.app.sync.Cloud
import com.parchipos.app.ui.Fonts
import com.parchipos.app.ui.ParchiActivity
import com.parchipos.app.ui.Type
import com.parchipos.app.ui.Ui
import com.parchipos.app.ui.dp
import com.parchipos.app.ui.onTyped
import com.parchipos.app.ui.text

/**
 * A table's bill before it prints: its figures, a discount, the outlet's
 * service charge (which the guest may refuse), and the guest's name and
 * number. [print] runs with what was chosen.
 */
class BillPreview(private val a: ParchiActivity, private val name: String, private val net: List<Tables.Net>, private val print: (BillPreview) -> Unit) {
    var discount = 0.0
        private set
    var reason = ""
        private set
    val approvals = ArrayList<Manager.Approval>()
    val guestName get() = nameField.text.toString().trim()
    val guestPhone get() = Contacts.normalize(phoneField.text.toString())

    private val service = Cloud.outlet(a)?.optJSONObject("serviceCharge")
    private val outletPct = service?.optDouble("pct", 0.0)?.takeIf { !it.isNaN() && it > 0 } ?: 0.0
    private val serviceName = service?.optString("label")?.ifBlank { null } ?: "Service charge"
    var servicePct = outletPct
        private set
    private val subtotal = net.sumOf { it.amount }

    /** Laid out like the slip: items and amounts in two columns, the total in the display face. */
    private val figures = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
    /** The guest's name and mobile number, for the bill and the customer list. Both optional. */
    private val nameField = EditText(a).apply { inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PERSON_NAME or InputType.TYPE_TEXT_FLAG_CAP_WORDS }
    private val phoneField = EditText(a).apply { inputType = InputType.TYPE_CLASS_PHONE }

    fun show() {
        draw()
        phoneField.onTyped { phone ->
            if (nameField.text.isNotBlank() || Contacts.normalize(phone).length != 10) return@onTyped
            Contacts.find(a, phone)?.name?.takeIf { it.isNotBlank() }?.let { nameField.setText(it) }
        }
        val box = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(a.dp(24), a.dp(8), a.dp(24), 0) }
        box.addView(figures)
        box.addView(changes())
        Ui.addField(box, a.getString(R.string.hint_customer_phone), phoneField)
        Ui.addField(box, a.getString(R.string.hint_customer), nameField)
        AlertDialog.Builder(a)
            .setTitle(a.getString(R.string.bill_preview_title, name))
            .setView(ScrollView(a).apply { addView(box) })
            .setPositiveButton(R.string.btn_print_bill) { _, _ -> print(this) }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /** The discount, and the service charge on or off. */
    private fun changes() = LinearLayout(a).apply {
        orientation = LinearLayout.HORIZONTAL
        setPadding(0, a.dp(12), 0, 0)
        addView(OrderActivity.smallButton(a, a.getString(R.string.btn_discount_short)) { askDiscount() })
        if (outletPct <= 0) return@apply
        lateinit var toggle: Button
        toggle = OrderActivity.smallButton(a, a.getString(R.string.btn_service_charge_off)) {
            servicePct = if (servicePct > 0) 0.0 else outletPct
            toggle.text = a.getString(if (servicePct > 0) R.string.btn_service_charge_off else R.string.btn_service_charge_on)
            draw()
        }
        addView(toggle)
    }

    private fun row(tag: String, left: String, right: String, size: Type.Role = Type.Role.TITLE, colour: Int = R.color.ink, display: Boolean = false, top: Int = 0) {
        figures.addView(LinearLayout(a).apply {
            this.tag = "fig:$tag"
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, a.dp(top + 3), 0, a.dp(3))
            addView(a.text(left, size, colour).apply { if (display) typeface = Fonts.display(a) }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(a.text(right, size, colour).apply { gravity = Gravity.END; if (display) typeface = Fonts.display(a) })
        })
    }

    private fun draw() {
        val sale = Sale(id = "", token = 0, time = 0, lines = net.map { it.line.toSaleLine(it.qty) }, payment = "", customer = "", discount = discount, serviceChargePct = servicePct)
        figures.removeAllViews()
        net.forEachIndexed { i, it -> row("line$i", "${it.qty} × ${it.line.name}", MainActivity.rs(it.amount)) }
        val soft = R.color.ink_soft
        if (discount > 0 || servicePct > 0) row("subtotal", a.getString(R.string.figure_subtotal), MainActivity.rs(subtotal), colour = soft, top = 8)
        if (discount > 0) row("discount", a.getString(R.string.figure_discount) + (if (reason.isNotBlank()) " · $reason" else ""), "−" + MainActivity.rs(discount), colour = soft)
        if (servicePct > 0) row("service", a.getString(R.string.bill_service_charge, serviceName, Sales.money(servicePct).removeSuffix(".00")), MainActivity.rs(sale.serviceCharge), colour = soft)
        else if (outletPct > 0) row("service", a.getString(R.string.bill_service_off), "", colour = R.color.ink_faint)
        row("total", a.getString(R.string.figure_total), MainActivity.rs(sale.total), size = Type.Role.HEADING, display = true, top = 10)
    }

    /** "50" is ₹50 off, "10%" is 10%. Over the till rules' limit, a PIN first. */
    private fun askDiscount() {
        val amount = EditText(a).apply { inputType = InputType.TYPE_CLASS_TEXT }
        val why = EditText(a).apply { hint = a.getString(R.string.hint_disc_reason) }
        val box = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(a.dp(24), a.dp(8), a.dp(24), 0) }
        Ui.addField(box, a.getString(R.string.label_disc_amount), amount)
        Ui.addField(box, a.getString(R.string.label_disc_reason), why)
        AlertDialog.Builder(a).setTitle(R.string.title_discount).setView(box)
            .setPositiveButton(R.string.btn_apply) { _, _ ->
                val t = amount.text.toString().trim()
                val off = (if (t.endsWith("%")) t.dropLast(1).trim().toDoubleOrNull()?.let { subtotal * it / 100 } else t.toDoubleOrNull())
                    ?.coerceIn(0.0, subtotal)?.let { Math.round(it * 100) / 100.0 } ?: return@setPositiveButton
                if (Rules.discountNeedsPin(a, off, subtotal)) Manager.approve(a, Rules.DISCOUNT) { setDiscount(off, why.text.toString().trim(), it) }
                else setDiscount(off, why.text.toString().trim(), null)
            }
            .setNegativeButton(android.R.string.cancel, null).show()
    }

    private fun setDiscount(off: Double, why: String, approval: Manager.Approval?) {
        discount = off
        reason = why
        approvals.removeAll { it.action == Rules.DISCOUNT }
        approval?.let(approvals::add)
        draw()
    }
}
