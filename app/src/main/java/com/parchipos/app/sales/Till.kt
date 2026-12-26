package com.parchipos.app.sales

import android.content.Context
import com.parchipos.app.customers.Ledger
import com.parchipos.app.data.Store
import com.parchipos.app.stock.Suppliers
import com.parchipos.app.sync.Cloud
import com.parchipos.app.sync.Protocol
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Opening and closing the till: the cash in the drawer when the day starts,
 * the cash counted when it ends, and what the day says should be there:
 *
 *     expected = opening cash + cash sales + dues collected in cash
 *                − cash expenses − cash paid to suppliers
 *     difference = counted − expected   (short below zero, over above)
 *
 * One till for the outlet a day: the shop has one cash drawer, whichever
 * phone rang the bill up, so every phone's cash bills, cash collections and
 * cash expenses count (they reach this phone through Parchi Cloud). The till
 * ([KIND] records) syncs too, so any phone can open or close it; a CSV is in Reports.
 */
object Till {
    const val KIND = "till"

    data class Session(
        val day: String,
        val openedAt: Long, val opening: Double, val openedBy: String,
        val closedAt: Long?, val counted: Double?, val closedBy: String, val note: String,
        /** What the day said should be in the drawer when it was closed. */
        val expectedAtClose: Double?,
    ) {
        val closed: Boolean get() = closedAt != null
        val difference: Double? get() = if (counted != null && expectedAtClose != null) Math.round((counted - expectedAtClose) * 100) / 100.0 else null
    }

    /** The cash movements of [day] across the outlet, rupees. */
    data class Cash(val sales: Double, val collected: Double, val expenses: Double, val suppliers: Double) {
        fun expected(opening: Double) = Math.round((opening + sales + collected - expenses - suppliers) * 100) / 100.0
    }

    private fun id(c: Context, day: String) = "till_${Cloud.me(c)?.outletId ?: "shop"}_$day"

    fun get(c: Context, day: String): Session? = Store.record(c, KIND, id(c, day))?.takeIf { !it.deleted }?.let(::from)

    fun all(c: Context): List<Session> = Store.records(c, KIND).filter { !it.deleted && it.id.startsWith("till_${Cloud.me(c)?.outletId ?: "shop"}_") }.mapNotNull(::from).sortedBy { it.day }

    /** The last closing count before [day]: a sensible opening for it. */
    fun suggestedOpening(c: Context, day: String): Double? = all(c).filter { it.day < day && it.counted != null }.maxByOrNull { it.day }?.counted

    fun cash(c: Context, day: String): Cash {
        val bills = Sales.forDay(c, day).filter { !it.voided }
        val dues = Ledger.receipts(c).filter { !it.voided && it.mode == "CASH" && it.day == day }
        val spent = Expenses.forDay(c, day).filter { !it.voided && it.paidFrom == Expenses.CASH }
        return Cash(bills.sumOf { it.paidCash }, dues.sumOf { it.amount }, spent.sumOf { it.amount }, Suppliers.cashPaid(c, day))
    }

    /** The one figure for the cash that should be in the drawer on [day]: as it stood at closing, once closed. */
    fun drawer(c: Context, day: String): Double = get(c, day).let { it?.expectedAtClose ?: cash(c, day).expected(it?.opening ?: 0.0) }

    private fun save(c: Context, day: String, s: Session) {
        val d = JSONObject().put("day", day).put("openedAt", s.openedAt).put("opening", Protocol.paise(s.opening)).put("openedBy", s.openedBy)
            .put("closedAt", s.closedAt ?: JSONObject.NULL).put("counted", s.counted?.let { Protocol.paise(it) } ?: JSONObject.NULL)
            .put("closedBy", s.closedBy).put("note", s.note).put("expectedAtClose", s.expectedAtClose?.let { Protocol.paise(it) } ?: JSONObject.NULL)
            .put("deviceId", Cloud.me(c)?.deviceId ?: JSONObject.NULL)
        Store.saveRecord(c, Store.Rec(KIND, id(c, day), d, outletId = Cloud.me(c)?.outletId, updatedAt = Cloud.now(c), dirty = true))
    }

    fun open(c: Context, day: String, opening: Double, by: String): Session {
        val s = Session(day, Cloud.now(c), opening, by, null, null, "", "", null)
        save(c, day, s)
        return s
    }

    /** Closes [day]'s till with the cash counted; the expected figure is kept as it stood. */
    fun close(c: Context, day: String, counted: Double, by: String, note: String): Session {
        val open = get(c, day) ?: open(c, day, 0.0, by)
        val s = open.copy(closedAt = Cloud.now(c), counted = counted, closedBy = by, note = note.trim().take(200), expectedAtClose = cash(c, day).expected(open.opening))
        save(c, day, s)
        return s
    }

    /** Reopens a closed till (a count was wrong): the closing figures go. */
    fun reopen(c: Context, day: String) {
        get(c, day)?.let { save(c, day, it.copy(closedAt = null, counted = null, closedBy = "", expectedAtClose = null)) }
    }

    fun toCsv(c: Context, from: String, to: String): String {
        val t = SimpleDateFormat("HH:mm", Locale.US)
        val sb = StringBuilder("date,opened,opening_cash,opened_by,cash_sales,dues_in_cash,cash_expenses,paid_to_suppliers,expected,counted,difference,closed,closed_by,note\n")
        for (s in all(c).filter { it.day in from..to }) {
            val k = cash(c, s.day)
            sb.append(listOf("${s.day.take(4)}-${s.day.substring(4, 6)}-${s.day.takeLast(2)}", t.format(Date(s.openedAt)), Sales.money(s.opening), s.openedBy,
                Sales.money(k.sales), Sales.money(k.collected), Sales.money(k.expenses), Sales.money(k.suppliers), Sales.money(s.expectedAtClose ?: k.expected(s.opening)),
                s.counted?.let { Sales.money(it) } ?: "", s.difference?.let { Sales.money(it) } ?: "", s.closedAt?.let { t.format(Date(it)) } ?: "", s.closedBy, s.note,
            ).joinToString(",") { Sales.csvCell(it) }).append('\n')
        }
        return sb.toString()
    }

    private fun from(r: Store.Rec): Session? {
        val d = r.data
        fun money(k: String) = if (d.has(k) && !d.isNull(k)) Protocol.rupees(d.optLong(k)) else null
        return Session(d.optString("day"), d.optLong("openedAt"), money("opening") ?: 0.0, d.optString("openedBy"),
            if (d.isNull("closedAt") || !d.has("closedAt")) null else d.optLong("closedAt"), money("counted"), d.optString("closedBy"), d.optString("note"), money("expectedAtClose"))
    }
}
