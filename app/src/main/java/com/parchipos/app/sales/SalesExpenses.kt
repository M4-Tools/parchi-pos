package com.parchipos.app.sales

import android.app.AlertDialog
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import com.parchipos.app.MainActivity
import com.parchipos.app.R
import com.parchipos.app.sync.Sync
import com.parchipos.app.ui.Fonts
import com.parchipos.app.ui.ParchiActivity
import com.parchipos.app.ui.Type
import com.parchipos.app.ui.Ui
import com.parchipos.app.ui.dp
import com.parchipos.app.ui.text
import com.parchipos.app.ui.toast
import java.util.Calendar

/** [day]'s expenses on [SalesActivity]: the list, recording one and voiding one. [changed] is called after either. */
class SalesExpenses(private val a: ParchiActivity, private val day: Calendar, private val changed: () -> Unit) {

    fun render(box: LinearLayout, total: TextView, list: List<Expenses.Expense>, spent: Expenses.Totals) {
        box.removeAllViews()
        total.text = if (spent.count > 0) MainActivity.rs(spent.all) else ""
        if (list.isEmpty()) box.addView(Type.text(a, a.getString(R.string.expense_none), Type.Role.BODY, R.color.ink_faint, lines = 3))
        for (e in list) box.addView(SalesRecords.row(a, e.category,
            SalesRecords.join(listOf(SalesRecords.time(e.time), e.note, e.origin.takeIf { !Expenses.mine(a, e) } ?: "",
                if (e.voided) a.getString(R.string.expense_voided_because, e.voidReason) else "")),
            e.voided,
            listOf(pill(e.paidFrom) to SalesRecords.wrap(a, start = 8, end = 10),
                Type.text(a, "−" + MainActivity.rs(e.amount), Type.Role.AMOUNT, bold = true, figures = true) to SalesRecords.wrap(a))) { actions(e) })
    }

    private fun label(from: String) = a.getString(when (from) {
        Expenses.UPI -> R.string.expense_upi
        Expenses.OWNER -> R.string.expense_owner
        else -> R.string.expense_cash
    })

    private fun pill(from: String) = when (from) {
        Expenses.UPI -> Ui.pill(a, label(from), R.color.accent, R.color.accent_soft)
        Expenses.OWNER -> Ui.pill(a, label(from), R.color.warn, R.color.warn_soft)
        else -> Ui.pill(a, label(from), R.color.ink_soft, R.color.bg_2)
    }

    private fun actions(e: Expenses.Expense) {
        val detail = SalesRecords.join(listOf(MainActivity.rs(e.amount) + "  ·  " + label(e.paidFrom), e.note, e.origin,
            if (e.voided) a.getString(R.string.expense_voided_because, e.voidReason) else a.getString(R.string.expense_never_edited)), "\n")
        val b = AlertDialog.Builder(a).setTitle(e.category).setMessage(detail).setNegativeButton(R.string.btn_close, null)
        if (!e.voided) b.setPositiveButton(R.string.btn_void_expense) { _, _ ->
            SalesRecords.askVoid(a, R.string.expense_void_prompt, R.string.btn_void_expense) { why ->
                Expenses.void(a, e.id, why)
                Sync.kick(a)
                a.toast(a.getString(R.string.expense_voided))
                changed()
            }
        }
        b.show()
    }

    fun add() = Form().show()

    /** Amount, where the money came from, what it was for. */
    private inner class Form {
        private val dayKey = SalesRecords.dayKey(day)
        private var paidFrom = Expenses.CASH
        private val categories = Expenses.categories(a)

        private val amount = EditText(a).apply {
            hint = a.getString(R.string.expense_amount)
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            Type.size(this, Type.Role.HEADING)
            typeface = Fonts.display(a)
        }
        private val fromHint = a.text("", Type.Role.META, R.color.ink_faint)
        private val category = SalesRecords.nameField(a, R.string.expense_category_hint, categories)
        private val note = SalesRecords.noteField(a)

        fun show() {
            val box = LinearLayout(a).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(a.dp(24), a.dp(8), a.dp(24), 0)
                addView(amount)
                addView(usualAmounts())
                addView(TextView(a, null, 0, R.style.GridHeading).apply { text = a.getString(R.string.expense_paid_from) })
                addView(sources())
                addView(fromHint)
                addView(TextView(a, null, 0, R.style.GridHeading).apply { text = a.getString(R.string.expense_category) })
                addView(usualCategories())
                addView(category)
                addView(note)
            }
            SalesRecords.form(a, R.string.expense_title, R.string.btn_record_expense, box, amount, ::save)
        }

        private fun chip(label: String, role: Type.Role, click: () -> Unit) = TextView(a).apply {
            text = label
            Type.size(this, role)
            gravity = Gravity.CENTER
            setTextColor(a.getColor(R.color.ink))
            setBackgroundResource(R.drawable.chip)
            setOnClickListener { click() }
        }

        /** The usual amounts, one tap each. */
        private fun usualAmounts() = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            listOf(50, 100, 200, 500).forEachIndexed { i, v ->
                addView(chip("₹$v", Type.Role.TITLE) { amount.setText(v.toString()); amount.setSelection(amount.text.length) },
                    LinearLayout.LayoutParams(0, a.dp(40), 1f).apply { if (i > 0) marginStart = a.dp(6) })
            }
        }

        private fun sources(): View {
            val buttons = listOf(Expenses.CASH, Expenses.UPI, Expenses.OWNER).map { code ->
                Button(a).apply { text = label(code); isAllCaps = false; tag = code }
            }
            fun paint() {
                buttons.forEach { Ui.choose(it, it.tag == paidFrom) }
                fromHint.text = a.getString(when (paidFrom) {
                    Expenses.UPI -> R.string.expense_hint_upi
                    Expenses.OWNER -> R.string.expense_hint_owner
                    else -> R.string.expense_hint_cash
                })
            }
            paint()
            return LinearLayout(a).apply {
                orientation = LinearLayout.HORIZONTAL
                buttons.forEachIndexed { i, b ->
                    b.setOnClickListener { paidFrom = b.tag as String; paint() }
                    addView(b, LinearLayout.LayoutParams(0, a.dp(44), 1f).apply { if (i > 0) marginStart = a.dp(8) })
                }
            }
        }

        private fun usualCategories(): View {
            val chips = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL }
            categories.take(8).forEach { c ->
                chips.addView(chip(c, Type.Role.META) { category.setText(c); category.setSelection(c.length) }.apply { setPadding(a.dp(10), 0, a.dp(10), 0) },
                    LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, a.dp(32)).apply { marginEnd = a.dp(6) })
            }
            return HorizontalScrollView(a).apply { isHorizontalScrollBarEnabled = false; addView(chips) }
        }

        private fun save(close: () -> Unit) {
            val rupees = SalesRecords.number(amount)?.let { Math.round(it * 100) / 100.0 }
            val what = category.text.toString().trim()
            if (rupees == null || rupees <= 0) { amount.error = a.getString(R.string.expense_needs_amount); return }
            if (what.isEmpty()) { category.error = a.getString(R.string.expense_needs_category); return }
            close()
            SalesRecords.approve(a, day) {
                Expenses.add(a, dayKey, rupees, what, paidFrom, note.text.toString())
                Sync.kick(a)
                a.toast(a.getString(R.string.expense_recorded, MainActivity.rs(rupees), what))
                changed()
            }
        }
    }
}
