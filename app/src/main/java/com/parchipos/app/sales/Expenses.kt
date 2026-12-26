package com.parchipos.app.sales

import android.content.Context
import com.parchipos.app.data.Store
import com.parchipos.app.sync.Cloud
import com.parchipos.app.sync.Protocol
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/**
 * Daily expenses (Parchi Cloud plan §16): what the outlet pays out for the
 * day's running: milk, gas, ice, a repair. Each is an `expense` record in
 * parchi.db's records table, synced like a dues payment: voided with a
 * reason, never edited or deleted. Cash expenses come out of the cash in hand.
 *
 * A device not on Parchi Cloud keeps its own; connecting stamps them with the
 * device's id and uploads them (see [CloudSetup]).
 */
object Expenses {
    const val CASH = "CASH"
    const val UPI = "UPI"
    /** Paid out of the owner's pocket: an expense of the day, but not from the till. */
    const val OWNER = "OWNER"

    /** What a small shop spends on most days; the outlet's own categories come first. */
    val STARTER = listOf("Milk & dairy", "Groceries", "Gas", "Ice", "Packaging", "Staff", "Transport", "Electricity", "Rent", "Repairs", "Cleaning")

    data class Expense(
        val id: String,
        val day: String,
        val time: Long,
        /** Rupees, like the rest of the screens; paise in the record. */
        val amount: Double,
        val category: String,
        val note: String,
        val paidFrom: String,
        val deviceId: String?,
        val origin: String,
        val voided: Boolean,
        val voidReason: String,
    )

    fun forDay(c: Context, day: String): List<Expense> =
        Store.records(c, "expense").mapNotNull(::from).filter { it.day == day }.sortedByDescending { it.time }

    /** Categories this outlet has used, most used first, then the starter list. */
    fun categories(c: Context): List<String> {
        val used = Store.records(c, "expense").mapNotNull(::from).groupingBy { it.category }.eachCount()
            .entries.sortedByDescending { it.value }.map { it.key }
        return (used + STARTER).distinct()
    }

    /** Records an expense for [day] (yyyyMMdd), at the moment it is entered. */
    fun add(c: Context, day: String, amount: Double, category: String, paidFrom: String, note: String): Expense {
        val me = Cloud.me(c)
        val now = Cloud.now(c)
        val data = JSONObject()
            .put("day", day).put("time", now)
            .put("deviceId", me?.deviceId ?: JSONObject.NULL)
            .put("origin", me?.name ?: "")
            .put("amount", Protocol.paise(amount))
            .put("category", category.trim().take(40))
            .put("paidFrom", paidFrom)
            .put("voided", false)
        if (note.isNotBlank()) data.put("note", note.trim().take(200))
        val rec = Store.Rec("expense", "exp_" + UUID.randomUUID().toString().replace("-", "").take(20), data,
            outletId = me?.outletId, updatedAt = now, dirty = true, fieldTimes = mapOf("void" to now, "content" to now))
        Store.saveRecord(c, rec)
        return from(rec)!!
    }

    /** Voids [id] with [reason]: it stays in the records and leaves the day's totals. */
    fun void(c: Context, id: String, reason: String) {
        val r = Store.record(c, "expense", id) ?: return
        val now = Cloud.now(c)
        val data = JSONObject(r.data.toString()).put("voided", true).put("voidReason", reason.trim().take(200))
        Store.saveRecord(c, r.copy(data = data, updatedAt = now, dirty = true, fieldTimes = (r.fieldTimes ?: emptyMap()) + ("void" to now)))
    }

    /** The day's live expenses by where the money came from. */
    data class Totals(val cash: Double, val upi: Double, val owner: Double, val count: Int) {
        val all: Double get() = cash + upi + owner
    }

    fun totals(list: List<Expense>): Totals {
        val live = list.filterNot { it.voided }
        return Totals(live.filter { it.paidFrom == CASH }.sumOf { it.amount }, live.filter { it.paidFrom == UPI }.sumOf { it.amount },
            live.filter { it.paidFrom == OWNER }.sumOf { it.amount }, live.size)
    }

    /** A device's own: rung up here, or before this device was on Parchi Cloud. */
    fun mine(c: Context, e: Expense): Boolean = e.deviceId == null || e.deviceId == Cloud.me(c)?.deviceId

    fun dayOf(t: Long): String = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date(t))

    internal fun from(r: Store.Rec): Expense? {
        if (r.kind != "expense" || r.deleted) return null
        val d = r.data
        return Expense(
            id = r.id, day = d.optString("day"), time = d.optLong("time"), amount = d.optLong("amount") / 100.0,
            category = d.optString("category"), note = d.optString("note"), paidFrom = d.optString("paidFrom", CASH),
            deviceId = if (d.isNull("deviceId")) null else d.optString("deviceId").ifEmpty { null },
            origin = d.optString("origin"), voided = d.optBoolean("voided"), voidReason = d.optString("voidReason"),
        )
    }
}
