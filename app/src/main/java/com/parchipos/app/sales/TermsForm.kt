package com.parchipos.app.sales

import android.app.AlertDialog
import android.text.InputType
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.parchipos.app.R
import com.parchipos.app.sync.Shared
import com.parchipos.app.ui.ParchiActivity
import com.parchipos.app.ui.Type
import com.parchipos.app.ui.Ui
import com.parchipos.app.ui.dp
import com.parchipos.app.ui.text
import java.util.Calendar

/** What a platform charges [account] ([name] on screen) and when it pays, as one form. */
class TermsForm(private val a: ParchiActivity, private val account: Payouts.Account, private val name: String, private val saved: () -> Unit) {
    private val t = Payouts.terms(a, account)
    private val box = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(a.dp(24), a.dp(8), a.dp(24), 0) }
    private var weekStart = t.weekStart

    // In the order they are on the form: each adds itself to it.
    private val commission = number(R.string.terms_label_commission, t.commissionPct)
    private val onPacking = tick(R.string.terms_label_on_packing, t.commissionOnPacking)
    private val gst = number(R.string.terms_label_gst, t.gstOnFeesPct)
    private val feePct = number(R.string.terms_label_fee_pct, t.feePct)
    private val feeFixed = number(R.string.terms_label_fee_fixed, t.feePerOrder)
    private val tds = number(R.string.terms_label_tds, t.tdsPct)
    private val foodGst = number(R.string.terms_label_food_gst, t.platformGstPct)
    /** Zomato: GST added on top for the customer, and commission, fees and ads charged on that value. */
    private val feesOnGst = number(R.string.terms_label_fees_on_gst, t.feesOnGstPct)
    private val share = number(R.string.terms_label_discount_share, t.restaurantDiscountSharePct)
    /** Ads (Grow Maxx): a % of the same value, GST on fees on top, from a start day; switched on the main screen. */
    private val ads = number(R.string.terms_label_ads, t.adsPct)
    private val adsOn = tick(R.string.terms_label_ads_on, t.adsOn)
    private val adsFrom = field(R.string.terms_label_ads_from, if (t.adsFrom.length == 8) "${t.adsFrom.take(4)}-${t.adsFrom.substring(4, 6)}-${t.adsFrom.takeLast(2)}" else "").apply {
        hint = "2026-11-24"
        inputType = InputType.TYPE_CLASS_DATETIME or InputType.TYPE_DATETIME_VARIATION_DATE
    }
    init { addWeekStart() }
    private val after = number(R.string.terms_label_after_days, t.payoutAfterDays.toDouble())

    fun show() {
        box.addView(a.text(a.getString(R.string.terms_help), Type.Role.LABEL, R.color.ink_faint).apply { maxLines = Int.MAX_VALUE; setPadding(0, a.dp(8), 0, 0) })
        val d = AlertDialog.Builder(a)
            .setTitle(a.getString(R.string.title_terms, name))
            .setView(ScrollView(a).apply { addView(box) })
            .setPositiveButton(R.string.btn_save, null)
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        d.show()
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val new = read() ?: return@setOnClickListener
            if (new == t) d.dismiss() else askFrom(new, d)
        }
    }

    private fun title(id: Int) = box.addView(TextView(a, null, 0, R.style.FieldLabel).apply { text = a.getString(id) })

    private fun field(label: Int, value: String): EditText {
        title(label)
        return EditText(a).apply { setSingleLine(true); setText(value); box.addView(this) }
    }

    private fun number(label: Int, v: Double) = field(label, PayoutsActivity.plain(v)).apply { inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL }

    private fun tick(label: Int, on: Boolean) = CheckBox(a).apply {
        text = a.getString(label); isChecked = on
        setTextColor(a.getColor(R.color.ink))
        box.addView(this)
    }

    private fun addWeekStart() {
        title(R.string.terms_label_week_start)
        val b = Ui.button(a, PayoutsActivity.dayName(weekStart), role = Type.Role.TITLE)
        b.setOnClickListener {
            AlertDialog.Builder(a).setItems(DAYS.map(PayoutsActivity::dayName).toTypedArray()) { _, i -> weekStart = DAYS[i]; b.text = PayoutsActivity.dayName(weekStart) }.show()
        }
        box.addView(b, Ui.fullWidth(a, top = 10))
    }

    /** The terms as typed, or null with every wrong field marked. */
    private fun read(): Payouts.Terms? {
        var ok = true
        fun value(e: EditText, max: Double = 100.0): Double {
            val v = e.text.toString().trim().ifEmpty { "0" }.toDoubleOrNull()?.takeIf { it in 0.0..max }
            if (v == null) { e.error = a.getString(R.string.err_terms_value); ok = false }
            return v ?: 0.0
        }
        val edited = Payouts.Terms(
            commissionPct = value(commission), commissionOnPacking = onPacking.isChecked, gstOnFeesPct = value(gst), feePct = value(feePct), feePerOrder = value(feeFixed, 100000.0),
            tdsPct = value(tds), restaurantDiscountSharePct = value(share), weekStart = weekStart, payoutAfterDays = value(after, 60.0).toInt(),
            platformGstPct = value(foodGst), feesOnGstPct = value(feesOnGst), adsPct = value(ads), adsOn = t.adsOn, adsPast = t.adsPast,
            // A start day as YYYY-MM-DD (or blank: from the start).
            adsFrom = adsFrom.text.toString().trim().filter { it.isDigit() },
        )
        if (!ok) return null
        val from = edited.adsFrom
        if (from.isNotEmpty() && (from.length != 8 || from.substring(4, 6).toInt() !in 1..12 || from.takeLast(2).toInt() !in 1..31)) {
            adsFrom.error = a.getString(R.string.err_ads_from)
            return null
        }
        val today = Payouts.dayKey(System.currentTimeMillis())
        return when {
            !adsOn.isChecked -> edited.adsStopped(today)
            // On again after a break without a start day: from today, not over the break.
            !t.adsOn && from.isEmpty() && t.adsPast.isNotEmpty() -> edited.adsStarted(today)
            else -> edited.copy(adsOn = true)
        }
    }

    /** From when: a new rate leaves past weeks alone; a wrong one is put right for them too. */
    private fun askFrom(new: Payouts.Terms, d: AlertDialog) {
        fun save(from: String?) = Shared.edit(a, Shared.Group.PAYOUTS) { Payouts.setTerms(a, account, new, from); d.dismiss(); saved() }
        val had = Payouts.versions(a, account)
        val week = Payouts.weekStartOf(System.currentTimeMillis(), t)
        val thisWeek = Payouts.dayKey(week)
        if (had.isEmpty() || had.last().from >= thisWeek || Payouts.weeks(a, account).none { it.start < week }) { save(null); return }
        val since = had.last().from.takeIf { it != Payouts.FROM_START }
        AlertDialog.Builder(a).setTitle(R.string.terms_from_title)
            .setItems(arrayOf(a.getString(R.string.terms_from_week, PayoutsActivity.short(week)),
                if (since == null) a.getString(R.string.terms_from_all) else a.getString(R.string.terms_from_since, "${since.takeLast(2)}/${since.substring(4, 6)}/${since.take(4)}"))) { _, i ->
                save(if (i == 0) thisWeek else null)
            }
            .setNegativeButton(android.R.string.cancel, null).show()
    }

    private companion object {
        val DAYS = listOf(Calendar.MONDAY, Calendar.TUESDAY, Calendar.WEDNESDAY, Calendar.THURSDAY, Calendar.FRIDAY, Calendar.SATURDAY, Calendar.SUNDAY)
    }
}
