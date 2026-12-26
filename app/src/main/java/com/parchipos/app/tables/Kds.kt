package com.parchipos.app.tables

import android.content.Context
import com.parchipos.app.R
import com.parchipos.app.data.Store
import com.parchipos.app.printing.Kot
import com.parchipos.app.sales.Reports
import com.parchipos.app.sales.Sales
import com.parchipos.app.settings.Prefs
import com.parchipos.app.stock.Bom
import com.parchipos.app.sync.Cloud
import com.parchipos.app.till.OrderType
import com.parchipos.app.ui.label
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * KOT time management: every KOT the kitchen got today, how long it has been
 * waiting, and how long each took, after OmniPOS's kitchen display (tickets
 * PENDING → PREPARING → COMPLETED, with startedAt and completedAt).
 *
 * The KOTs are read from what the till already holds: counter and platform
 * bills that printed a KOT ([Sale.kot]), and table rounds that went to the
 * kitchen (a round saved without its KOT joins once Print KOT sends it).
 * Their progress (started, ready) is in [KIND] records, synced to every
 * phone of the outlet.
 */
object Kds {
    const val KIND = "kotStatus"
    const val PENDING = "PENDING"
    const val PREPARING = "PREPARING"
    const val READY = "READY"
    const val DEF_TARGET_MIN = 15

    data class Ticket(
        val id: String,
        /** "A14", or "T3 · round 2". */
        val label: String,
        /** Takeaway, dine-in, Swiggy…: how it leaves the kitchen. */
        val how: String,
        val sentAt: Long,
        val lines: List<Pair<String, Int>>,
        val remark: String,
        val status: String,
        val startedAt: Long?,
        val readyAt: Long?,
    ) {
        /** Minutes from the KOT to ready, or to [now] while it is still being made. */
        fun minutes(now: Long): Double = ((readyAt ?: now) - sentAt) / 60_000.0
        val done: Boolean get() = status == READY

        /**
         * Took longer than [target] minutes, or is still being made and already past it. One from an
         * earlier day never marked ready isn't counted: nobody knows when it went out.
         */
        fun late(target: Int, now: Long): Boolean =
            if (readyAt != null) minutes(now) > target else Bom.dayOf(sentAt) == Bom.dayOf(now) && minutes(now) > target
    }

    fun target(c: Context): Int = Prefs.p(c).getInt("kds.target", DEF_TARGET_MIN)
    fun setTarget(c: Context, min: Int) = Prefs.p(c).edit().putInt("kds.target", min.coerceIn(1, 120)).apply()

    /** Every KOT of [day], oldest first. */
    fun tickets(c: Context, day: String): List<Ticket> {
        val status = Store.records(c, KIND).filter { !it.deleted }.associateBy { it.id }
        val out = ArrayList<Ticket>()
        for (s in Sales.forDay(c, day)) {
            if (s.voided || !s.kot || s.table != null || s.orderId != null || s.lines.isEmpty()) continue
            val how = when {
                s.channel != null -> Sales.channelName(s.channel) + (s.listingName?.let { " · $it" } ?: "")
                else -> OrderType.label(c, s.type)
            }
            out += ticket("bill:" + s.uid, "Token " + s.label, how, s.time, s.lines.map { it.name to it.qty }, s.remark, status)
        }
        val orders = Tables.orders(c).filter { it.status != Tables.CANCELLED }.associateBy { it.id }
        val rounds = Tables.rounds(c, orders.keys).filter { Bom.dayOf(it.time) == day }
        val waiting = Kot.unsent(c, rounds)
        val tables = Tables.tables(c, includeOff = true).associateBy { it.id }
        for ((orderId, list) in rounds.groupBy { it.orderId }) {
            val name = orders[orderId]?.let { o -> tables[Tables.root(orders, o).tableId]?.name } ?: "?"
            var no = 0
            val whole = Tables.rounds(c, setOf(orderId))
            for (r in whole) {
                if (r.lines.all { it.qty < 0 }) continue
                no++
                if (r !in list || r.id in waiting) continue
                // A KOT printed later leaves out what was taken back before it: so does the screen.
                val lines = if (r.kot) r.lines else Kot.left(r, whole).ifEmpty { r.lines }
                out += ticket(roundId(r.id), "$name · round $no", c.getString(R.string.order_dine_in) + if (r.source == "qr") " · QR" else "",
                    r.time, lines.filter { it.qty > 0 }.map { it.name to it.qty }, r.remark, status)
            }
        }
        return out.sortedBy { it.sentAt }
    }

    private fun ticket(id: String, label: String, how: String, at: Long, lines: List<Pair<String, Int>>, remark: String, status: Map<String, Store.Rec>): Ticket {
        val d = status[id]?.data
        return Ticket(id, label, how, at, lines, remark, d?.optString("status", PENDING) ?: PENDING,
            d?.optLong("startedAt", 0)?.takeIf { it > 0 }, d?.optLong("readyAt", 0)?.takeIf { it > 0 })
    }

    /** The [KIND] record of a table round's KOT. */
    fun roundId(id: String): String = "round:$id"

    /** A round saved without its KOT has gone to the kitchen: a record, so every phone knows ([Kot]). */
    fun sent(c: Context, round: String) {
        val id = roundId(round)
        if (Store.record(c, KIND, id) != null) return
        val data = JSONObject().put("status", PENDING).put("startedAt", 0).put("readyAt", 0)
        Store.saveRecord(c, Store.Rec(KIND, id, data, outletId = Cloud.me(c)?.outletId, updatedAt = Cloud.now(c), dirty = true))
    }

    /** Moves a KOT on: started now, or ready now (a ready one can be taken back to preparing). */
    fun setStatus(c: Context, t: Ticket, status: String) {
        val now = Cloud.now(c)
        val data = JSONObject().put("status", status)
            .put("startedAt", if (status == PENDING) 0 else t.startedAt ?: now)
            .put("readyAt", if (status == READY) t.readyAt ?: now else 0)
        Store.saveRecord(c, Store.Rec(KIND, t.id, data, outletId = Cloud.me(c)?.outletId, updatedAt = now, dirty = true))
    }

    /** The day's KOTs with their times, for the reports. */
    fun toCsv(c: Context, from: String, to: String): String {
        val time = SimpleDateFormat("HH:mm", Locale.US)
        val date = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val target = target(c)
        val now = Cloud.now(c)
        val sb = StringBuilder("date,kot,type,sent,started,ready,minutes,status,late,items\n")
        var d = from
        while (d <= to) {
            for (t in tickets(c, d)) {
                val mins = t.readyAt?.let { Math.round(t.minutes(it) * 10) / 10.0 }
                sb.append(listOf(date.format(Date(t.sentAt)), t.label, t.how, time.format(Date(t.sentAt)), t.startedAt?.let { time.format(Date(it)) } ?: "",
                    t.readyAt?.let { time.format(Date(it)) } ?: "", mins?.toString() ?: "", t.status, if (t.late(target, now)) "LATE" else "",
                    t.lines.joinToString("; ") { "${it.second} x ${it.first}" }).joinToString(",") { Sales.csvCell(it) }).append('\n')
            }
            d = Reports.nextDay(d)
        }
        return sb.toString()
    }
}
