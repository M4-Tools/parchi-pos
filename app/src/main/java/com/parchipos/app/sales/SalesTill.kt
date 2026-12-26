package com.parchipos.app.sales

import android.app.AlertDialog
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import com.parchipos.app.MainActivity
import com.parchipos.app.R
import com.parchipos.app.access.Manager
import com.parchipos.app.sync.Cloud
import com.parchipos.app.ui.ParchiActivity
import com.parchipos.app.ui.Type
import com.parchipos.app.ui.Ui
import com.parchipos.app.ui.dp
import com.parchipos.app.ui.text
import com.parchipos.app.ui.toast
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The outlet's till for the day ([Till]), as a card on [SalesActivity]: open it with
 * the cash in the drawer, close it with the cash counted; expected and the difference
 * show once it is closed. [changed] is called after each of these.
 */
class SalesTill(private val a: ParchiActivity, private val changed: () -> Unit) {

    /** [hidden]: whether it is open, and opening and closing it; the day's cash stays with the manager. */
    fun render(card: LinearLayout, dayKey: String, hidden: Boolean) {
        card.removeAllViews()
        val s = Till.get(a, dayKey)
        card.addView(state(s))
        if (s != null && !hidden) {
            figures(s, dayKey).forEach { (label, value) -> card.addView(figure(label, value)) }
            if (s.closed) {
                card.addView(counted(s))
                card.addView(a.text(listOfNotNull(s.openedBy.ifBlank { null }?.let { a.getString(R.string.till_opened_by, it) },
                    s.closedBy.ifBlank { null }?.let { a.getString(R.string.till_closed_by, it) },
                    s.note.ifBlank { null }).joinToString("  ·  "), Type.Role.LABEL, R.color.ink_faint))
            }
        }
        card.addView(action(s, dayKey), Ui.fullWidth(a, top = 10))
    }

    private fun rs(n: Double) = MainActivity.rs(Math.round(n * 100) / 100.0)

    /** The card's heading, and whether the till is open. */
    private fun state(s: Till.Session?): View {
        val hm = SimpleDateFormat("HH:mm", Locale.US)
        val (words, colour) = when {
            s == null -> a.getString(R.string.till_not_open) to R.color.warn
            s.closed -> a.getString(R.string.till_closed_at, hm.format(Date(s.closedAt!!))) to R.color.ok
            else -> a.getString(R.string.till_open_since, hm.format(Date(s.openedAt))) to R.color.accent
        }
        return LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(TextView(a, null, 0, R.style.SectionLabel).apply { text = a.getString(R.string.section_cash_till) },
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(a.text(words, Type.Role.META, colour))
        }
    }

    private fun figures(s: Till.Session, dayKey: String): List<Pair<String, String>> {
        val k = Till.cash(a, dayKey)
        return listOf(
            a.getString(R.string.till_opening) to rs(s.opening),
            a.getString(R.string.till_cash_sales) to "+" + rs(k.sales),
            a.getString(R.string.till_dues) to "+" + rs(k.collected),
            a.getString(R.string.till_expenses) to "−" + rs(k.expenses),
            a.getString(R.string.till_suppliers) to "−" + rs(k.suppliers),
            a.getString(R.string.till_expected) to rs(Till.drawer(a, dayKey)),
        )
    }

    private fun figure(label: String, value: String) = LinearLayout(a).apply {
        orientation = LinearLayout.HORIZONTAL
        setPadding(0, a.dp(3), 0, a.dp(3))
        addView(a.text(label, Type.Role.BODY, R.color.ink_soft), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        addView(a.text(value, Type.Role.BODY))
    }

    /** What was counted, and how far that is from what was expected. */
    private fun counted(s: Till.Session): View {
        val diff = s.difference ?: 0.0
        val (words, colour) = when {
            Math.abs(diff) < 0.5 -> a.getString(R.string.till_matches) to R.color.ok
            diff < 0 -> a.getString(R.string.till_short, rs(-diff)) to R.color.danger
            else -> a.getString(R.string.till_over, rs(diff)) to R.color.warn
        }
        return LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(a.dp(8), a.dp(8), a.dp(8), a.dp(8))
            if (Math.abs(diff) >= 0.5) setBackgroundResource(if (diff < 0) R.drawable.tile_danger else R.drawable.tile_settle)
            addView(a.text(a.getString(R.string.till_counted, rs(s.counted ?: 0.0)), Type.Role.TITLE, bold = true),
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(a.text(words, Type.Role.TITLE, colour, bold = true))
        }
    }

    private fun action(s: Till.Session?, dayKey: String): View {
        fun act(label: Int, go: () -> Unit) = Ui.button(a, a.getString(label), role = Type.Role.AMOUNT, onClick = go)
        return when {
            s == null -> act(R.string.btn_open_till) { open(dayKey) }
            !s.closed -> act(R.string.btn_close_till) { close(dayKey) }
            // Reopening a counted till changes the day's cash figures: an owner's or manager's PIN where the outlet has them.
            else -> act(R.string.btn_reopen_till) {
                val reopen = { Till.reopen(a, dayKey); changed() }
                if (Manager.available(a)) Manager.unlock(a, Manager.MANAGERS) { reopen() } else reopen()
            }
        }
    }

    /** The name kept with an opening or a closing: the manager signed in, else the account's, else this phone. */
    private fun who(): String = (if (Manager.available(a)) Manager.current(a)?.staff?.name else null) ?: Cloud.me(a)?.name ?: a.getString(R.string.this_phone)

    private fun amountField() = EditText(a).apply { inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL }

    private fun box(help: Int, vararg fields: View) = LinearLayout(a).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(a.dp(24), a.dp(8), a.dp(24), 0)
        addView(a.text(a.getString(help), Type.Role.META, R.color.ink_soft))
        fields.forEach { addView(it) }
    }

    private fun open(dayKey: String) {
        val amount = amountField().apply {
            Till.suggestedOpening(a, dayKey)?.let { setText(Sales.money(it).removeSuffix(".00")); selectAll() }
        }
        AlertDialog.Builder(a).setTitle(R.string.btn_open_till).setView(box(R.string.till_open_help, amount))
            .setPositiveButton(R.string.btn_open_till) { _, _ ->
                val cash = amount.text.toString().trim().ifEmpty { "0" }.toDoubleOrNull() ?: return@setPositiveButton
                Till.open(a, dayKey, cash, who())
                changed()
            }.setNegativeButton(android.R.string.cancel, null).show()
    }

    /** The count first, then the figures: the person counting doesn't see what is expected beforehand. */
    private fun close(dayKey: String) {
        val amount = amountField()
        val note = EditText(a).apply { hint = a.getString(R.string.hint_note_optional) }
        val d = AlertDialog.Builder(a).setTitle(R.string.btn_close_till).setView(box(R.string.till_close_help, amount, note))
            .setPositiveButton(R.string.btn_close_till, null).setNegativeButton(android.R.string.cancel, null).create()
        d.show()
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val cash = amount.text.toString().trim().toDoubleOrNull()
            if (cash == null || cash < 0) { amount.error = a.getString(R.string.till_close_help); return@setOnClickListener }
            d.dismiss()
            val diff = Till.close(a, dayKey, cash, who(), note.text.toString()).difference ?: 0.0
            a.toast(when {
                Manager.totalsHidden(a) -> a.getString(R.string.till_closed_hidden)
                Math.abs(diff) < 0.5 -> a.getString(R.string.till_closed_ok)
                diff < 0 -> a.getString(R.string.till_closed_short, MainActivity.rs(-diff))
                else -> a.getString(R.string.till_closed_over, MainActivity.rs(diff))
            })
            changed()
        }
    }
}
