package com.parchipos.app.sales

import android.app.AlertDialog
import android.graphics.Paint
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.ArrayAdapter
import android.widget.AutoCompleteTextView
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.parchipos.app.R
import com.parchipos.app.access.Manager
import com.parchipos.app.access.Rules
import com.parchipos.app.ui.Dialogs
import com.parchipos.app.ui.ParchiActivity
import com.parchipos.app.ui.Type
import com.parchipos.app.ui.dp
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** What the day's expenses ([SalesExpenses]) and wastage ([SalesWastage]) share: both are listed, recorded and voided alike. */
object SalesRecords {

    fun time(t: Long): String = SimpleDateFormat("HH:mm", Locale.US).format(Date(t))

    /** The parts of a line that have something to say. */
    fun join(parts: List<String>, by: String = " · ") = parts.filter { it.isNotBlank() }.joinToString(by)

    /** One entry: its name over when, by whom and why, then [end] at the right. A voided one is struck through. */
    fun row(a: ParchiActivity, name: String, meta: String, voided: Boolean, end: List<Pair<View, LinearLayout.LayoutParams>>, open: () -> Unit): View {
        val row = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = a.dp(56)
            setPadding(0, a.dp(9), 0, a.dp(9))
            setBackgroundResource(R.drawable.row_bg)
            setOnClickListener { open() }
        }
        row.addView(LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            addView(Type.text(a, name, Type.Role.TITLE, bold = true))
            addView(Type.text(a, meta, Type.Role.META, R.color.ink_faint))
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        end.forEach { (v, params) -> row.addView(v, params) }
        if (voided) for (i in 0 until row.childCount) (row.getChildAt(i) as? TextView)?.apply {
            paintFlags = paintFlags or Paint.STRIKE_THRU_TEXT_FLAG; setTextColor(a.getColor(R.color.ink_faint)); background = null
        }
        return row
    }

    /** As wide as its words, [start] and [end] dp from what is beside it. */
    fun wrap(a: ParchiActivity, start: Int = 0, end: Int = 0) =
        LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginStart = a.dp(start); marginEnd = a.dp(end) }

    /** Entries are never edited, only voided, with a reason and a PIN where the till rules ask for one. */
    fun askVoid(a: ParchiActivity, prompt: Int, button: Int, void: (String) -> Unit) =
        Manager.approve(a, Rules.VOID_EXPENSE) { _ -> Dialogs.askReason(a, a.getString(prompt), a.getString(button), void) }

    /** A PIN first if the till rules say so for money or stock out, and again for a day that isn't today. */
    fun approve(a: ParchiActivity, day: Calendar, record: () -> Unit) = Manager.approve(a, Rules.EXPENSES) { _ ->
        if (isToday(day)) record() else Manager.approve(a, Rules.BACK_DATE) { _ -> record() }
    }

    fun isToday(day: Calendar): Boolean {
        val now = Calendar.getInstance()
        return now.get(Calendar.YEAR) == day.get(Calendar.YEAR) && now.get(Calendar.DAY_OF_YEAR) == day.get(Calendar.DAY_OF_YEAR)
    }

    fun dayKey(day: Calendar): String = SimpleDateFormat("yyyyMMdd", Locale.US).format(day.time)

    fun nameField(a: ParchiActivity, hintText: Int, choices: List<String>) = AutoCompleteTextView(a).apply {
        hint = a.getString(hintText)
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
        setSingleLine(true)
        threshold = 1
        setAdapter(ArrayAdapter(a, android.R.layout.simple_dropdown_item_1line, choices))
    }

    fun noteField(a: ParchiActivity) = EditText(a).apply {
        hint = a.getString(R.string.expense_note_hint)
        setSingleLine(true)
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
    }

    fun number(field: EditText): Double? = field.text.toString().trim().replace(",", "").toDoubleOrNull()

    /** The form over the screen, the keyboard up on [first]. [save] calls close once what was typed will do. */
    fun form(a: ParchiActivity, title: Int, button: Int, box: View, first: View, save: (close: () -> Unit) -> Unit) {
        val d = AlertDialog.Builder(a)
            .setTitle(title)
            .setView(ScrollView(a).apply { addView(box) })
            .setPositiveButton(button, null)
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        d.setOnShowListener { d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { save { d.dismiss() } } }
        d.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        d.show()
        first.requestFocus()
    }
}
