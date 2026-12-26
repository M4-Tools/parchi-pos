package com.parchipos.app

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.Locale

/**
 * The supplier ledger ([Suppliers]): each supplier with what is owed to them,
 * most owed first; tap one for their statement (every purchase and payment,
 * with the running balance), to record a payment, edit them, or export it.
 */
class SuppliersActivity : ParchiActivity() {

    private lateinit var list: LinearLayout
    private var pending: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pad = resources.getDimensionPixelSize(R.dimen.side_padding)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(getColor(R.color.bg)); setPadding(pad, dp(12), pad, 0) }
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        head.addView(TextView(this).apply { text = getString(R.string.title_suppliers); textSize = 26f; typeface = Fonts.display(this@SuppliersActivity); setTextColor(getColor(R.color.ink)) },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        head.addView(button("+ " + getString(R.string.supplier_new)) { edit(null) }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(40)))
        root.addView(head)
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, 0, 0, dp(24)) }
        root.addView(ScrollView(this).apply { addView(list) }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        root.addView(button(getString(R.string.btn_export_supplier_balances)) { export(Suppliers.balancesCsv(this), "supplier-balances.csv") },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(44)).apply { topMargin = dp(6); bottomMargin = dp(12) })
        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
        render()
    }

    private fun render() {
        list.removeAllViews()
        val bal = Suppliers.balances(this)
        val all = Suppliers.all(this)
        val owed = all.sumOf { maxOf(0.0, bal[it.id] ?: 0.0) }
        list.addView(text(if (all.isEmpty()) getString(R.string.suppliers_none) else getString(R.string.suppliers_total, MainActivity.rs(Math.round(owed * 100) / 100.0), all.size),
            Type.Role.BODY, if (owed > 0) R.color.danger else R.color.ink_soft, bold = owed > 0).apply { setPadding(0, dp(10), 0, 0) })
        for (s in all.sortedByDescending { bal[it.id] ?: 0.0 }) {
            val b = bal[s.id] ?: 0.0
            list.addView(LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), dp(10), dp(12), dp(10))
                setBackgroundResource(R.drawable.card)
                val top = LinearLayout(this@SuppliersActivity).apply { orientation = LinearLayout.HORIZONTAL }
                top.addView(text(s.name, Type.Role.TITLE, R.color.ink, bold = true), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                top.addView(text(when {
                    b > 0.005 -> getString(R.string.supplier_owed, MainActivity.rs(Math.round(b * 100) / 100.0))
                    b < -0.005 -> getString(R.string.supplier_advance, MainActivity.rs(Math.round(-b * 100) / 100.0))
                    else -> getString(R.string.supplier_settled)
                }, Type.Role.TITLE, if (b > 0.005) R.color.danger else R.color.ok, bold = true))
                addView(top)
                listOf(s.phone, s.gstin.takeIf { it.isNotBlank() }?.let { "GSTIN $it" } ?: "").filter { it.isNotBlank() }.joinToString("  ·  ").takeIf { it.isNotBlank() }?.let { addView(text(it, Type.Role.META, R.color.ink_soft)) }
                setOnClickListener { statement(s) }
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) }
            })
        }
    }

    /** Every purchase and payment of [s], oldest first, with the balance after each. */
    private fun statement(s: Suppliers.Supplier) {
        val rows = Suppliers.statement(this, s)
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(8), dp(20), dp(8)) }
        val fmt = SimpleDateFormat("d MMM", Locale.getDefault())
        val key = SimpleDateFormat("yyyyMMdd", Locale.US)
        if (rows.isEmpty()) box.addView(text(getString(R.string.supplier_no_entries), Type.Role.BODY, R.color.ink_soft))
        for (e in rows) box.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(6), 0, dp(6))
            val day = e.day.takeIf { it.length == 8 }?.let { runCatching { fmt.format(key.parse(it)!!) }.getOrNull() } ?: ""
            val left = text((if (day.isNotEmpty()) "$day  " else "") + e.what, Type.Role.META, if (e.voided) R.color.ink_faint else R.color.ink)
            val amount = text(when { e.purchase > 0 -> "+" + MainActivity.rs(e.purchase); e.paid > 0 -> "−" + MainActivity.rs(e.paid); else -> "" }, Type.Role.META,
                if (e.voided) R.color.ink_faint else if (e.paid > 0) R.color.ok else R.color.ink, bold = true).apply { gravity = Gravity.END }
            val after = text(MainActivity.rs(Math.round(e.balance * 100) / 100.0), Type.Role.META, R.color.ink_soft).apply { gravity = Gravity.END }
            if (e.voided) listOf(left, amount).forEach { it.paintFlags = it.paintFlags or Paint.STRIKE_THRU_TEXT_FLAG }
            addView(left, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(amount, LinearLayout.LayoutParams(dp(78), LinearLayout.LayoutParams.WRAP_CONTENT))
            addView(after, LinearLayout.LayoutParams(dp(78), LinearLayout.LayoutParams.WRAP_CONTENT))
            // A payment made here can be voided from the statement; a purchase is voided from Stock.
            if (!e.voided && e.paid > 0) setOnClickListener {
                Dialogs.askReason(this@SuppliersActivity, getString(R.string.void_supplier_payment, MainActivity.rs(e.paid)), getString(R.string.void_bill)) { why ->
                    Suppliers.voidPayment(this@SuppliersActivity, e.ref, why); render()
                    Toast.makeText(this@SuppliersActivity, R.string.supplier_payment_voided, Toast.LENGTH_SHORT).show()
                }
            }
        })
        val bal = Suppliers.balances(this)[s.id] ?: 0.0
        AlertDialog.Builder(this).setTitle(s.name + "  ·  " + getString(R.string.supplier_owed, MainActivity.rs(Math.round(bal * 100) / 100.0)))
            .setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton(R.string.btn_supplier_pay) { _, _ -> pay(s, bal) }
            .setNeutralButton(R.string.btn_export_statement) { _, _ -> export(Suppliers.statementCsv(this, s), "supplier-${s.name.lowercase(Locale.ROOT).filter { it.isLetterOrDigit() }}.csv") }
            .setNegativeButton(R.string.supplier_edit) { _, _ -> edit(s) }
            .show()
    }

    /** Money paid to [s]: how much (their balance to start with), how, and a note. Cash comes out of the till. */
    private fun pay(s: Suppliers.Supplier, owed: Double) {
        var mode = Suppliers.CASH
        val amount = EditText(this).apply { inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL; if (owed > 0) setText(Sales.money(owed).removeSuffix(".00")); selectAll() }
        val note = EditText(this).apply { hint = getString(R.string.hint_note_optional) }
        val modes = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fun showModes() {
            modes.removeAllViews()
            Suppliers.MODES.forEachIndexed { i, m -> modes.addView(Button(this).apply {
                text = (if (m == mode) "✓ " else "") + Suppliers.modeName(m).replaceFirstChar { it.uppercase() }; isAllCaps = false
                setBackgroundResource(if (m == mode) R.drawable.btn_primary else R.drawable.btn_secondary); setTextColor(getColor(if (m == mode) R.color.on_accent else R.color.ink))
                setOnClickListener { mode = m; showModes() }
            }, LinearLayout.LayoutParams(0, dp(44), 1f).apply { if (i > 0) marginStart = dp(6) }) }
        }
        showModes()
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(24), dp(8), dp(24), 0)
            addView(label(getString(R.string.label_amount_paid))); addView(amount); addView(label(getString(R.string.label_paid_by))); addView(modes); addView(label(getString(R.string.hint_note_optional))); addView(note) }
        val d = AlertDialog.Builder(this).setTitle(getString(R.string.supplier_pay_title, s.name)).setView(box)
            .setPositiveButton(R.string.btn_save, null).setNegativeButton(android.R.string.cancel, null).create()
        d.show()
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val a = amount.text.toString().trim().toDoubleOrNull()
            if (a == null || a <= 0) { amount.error = getString(R.string.label_amount_paid); return@setOnClickListener }
            Suppliers.pay(this, s.id, Bom.dayOf(Cloud.now(this)), a, mode, note.text.toString())
            Toast.makeText(this, getString(R.string.supplier_paid, MainActivity.rs(a), s.name), Toast.LENGTH_LONG).show()
            d.dismiss(); render()
        }
    }

    private fun edit(s: Suppliers.Supplier?) {
        fun field(v: String, type: Int) = EditText(this).apply { setText(v); inputType = type }
        val name = field(s?.name ?: "", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS)
        val phone = field(s?.phone ?: "", InputType.TYPE_CLASS_PHONE)
        val gstin = field(s?.gstin ?: "", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS)
        val address = field(s?.address ?: "", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS)
        val opening = field(s?.opening?.takeIf { it != 0.0 }?.let { Sales.money(it).removeSuffix(".00") } ?: "", InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL or InputType.TYPE_NUMBER_FLAG_SIGNED)
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(24), dp(8), dp(24), 0)
            listOf(R.string.label_supplier_name to name, R.string.label_phone to phone, R.string.label_supplier_gstin to gstin, R.string.label_address to address,
                R.string.label_supplier_opening to opening).forEach { (l, f) -> addView(label(getString(l))); addView(f) } }
        val b = AlertDialog.Builder(this).setTitle(s?.name ?: getString(R.string.supplier_new)).setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton(R.string.btn_save, null).setNegativeButton(android.R.string.cancel, null)
        if (s != null) b.setNeutralButton(if (s.active) R.string.supplier_off else R.string.stock_item_on) { _, _ -> Suppliers.saveSupplier(this, s.copy(active = !s.active)); render() }
        val d = b.create()
        d.show()
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val n = name.text.toString().trim()
            if (n.isEmpty()) { name.error = getString(R.string.label_supplier_name); return@setOnClickListener }
            if (Suppliers.all(this, includeOff = true).any { it.id != s?.id && it.name.equals(n, ignoreCase = true) }) { name.error = getString(R.string.supplier_name_taken); return@setOnClickListener }
            if (!Suppliers.gstinOk(gstin.text.toString())) { gstin.error = getString(R.string.err_supplier_gstin); gstin.requestFocus(); return@setOnClickListener }
            Suppliers.saveSupplier(this, Suppliers.Supplier(s?.id ?: "", n, phone.text.toString(), gstin.text.toString(), address.text.toString(),
                opening.text.toString().trim().toDoubleOrNull() ?: 0.0, s?.active ?: true, s?.note ?: ""))
            d.dismiss(); render()
        }
    }

    private fun export(csv: String, name: String) {
        pending = csv
        try { startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("text/csv").putExtra(Intent.EXTRA_TITLE, name), REQ_EXPORT) }
        catch (_: Exception) { Toast.makeText(this, R.string.export_no_picker, Toast.LENGTH_LONG).show() }
    }

    @Deprecated("Uses the platform's result callback, like Sales")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION") super.onActivityResult(requestCode, resultCode, data)
        val csv = pending; pending = null
        val uri = data?.data
        if (requestCode != REQ_EXPORT || resultCode != RESULT_OK || uri == null || csv == null) return
        try { contentResolver.openOutputStream(uri)!!.use { it.write(csv.toByteArray()) }; Toast.makeText(this, R.string.export_ok, Toast.LENGTH_LONG).show() }
        catch (e: Exception) { Toast.makeText(this, getString(R.string.export_failed, e.message ?: ""), Toast.LENGTH_LONG).show() }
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
        private const val REQ_EXPORT = 71
    }
}
