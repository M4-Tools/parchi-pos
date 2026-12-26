package com.parchipos.app.printing

import android.content.Context
import com.parchipos.app.data.Store
import com.parchipos.app.tables.Kds
import com.parchipos.app.tables.Tables
import org.json.JSONArray

/**
 * KOTs for table rounds saved without one.
 *
 * A round saved with KOT off ([Tables.Round.kot] false) is on the table and on
 * its bill like any other, but the kitchen hasn't been told. It waits here
 * until someone presses Print KOT on the order: every waiting round then goes
 * to the kitchen on one slip. Once printed, the round has a [Kds] record, which
 * every phone of the outlet gets, so no other phone prints it again.
 *
 * A guest's QR order whose KOT failed to print waits here too, on the phone
 * that prints them ([QrKot]).
 */
object Kot {
    private const val KEY_PRINTED = "kot.printed"
    private const val KEEP = 300

    /**
     * [rounds] the kitchen hasn't had a KOT for yet, oldest first, with only what is still to be
     * made: a dish taken back before its KOT printed never goes to the kitchen. Give it every
     * round of the order, or it can't see the take-backs.
     */
    fun pending(c: Context, rounds: List<Tables.Round>): List<Tables.Round> {
        val unsent = unsent(c, rounds) + QrKot.waiting(c)
        if (rounds.none { it.id in unsent }) return emptyList()
        return rounds.filter { it.id in unsent }.map { it.copy(lines = left(it, rounds)) }.filter { it.lines.isNotEmpty() }
    }

    /** What is still to be made of [round] once the take-backs among [rounds] are off it. */
    fun left(round: Tables.Round, rounds: List<Tables.Round>): List<Tables.Line> {
        val back = HashMap<Int, Int>()
        for (r in rounds) for (l in r.lines) l.cancelOf?.let { (id, i) -> if (id == round.id) back[i] = (back[i] ?: 0) - l.qty }
        return round.lines.mapIndexedNotNull { i, l -> (l.qty - (back[i] ?: 0)).takeIf { it > 0 }?.let { l.copy(qty = it) } }
    }

    /** The ids of [rounds] saved with KOT off and not printed since, by this phone or another. */
    fun unsent(c: Context, rounds: List<Tables.Round>): Set<String> {
        val off = rounds.filter { r -> !r.kot && r.lines.any { it.qty > 0 } }
        if (off.isEmpty()) return emptySet()
        val printed = printed(c)
        return off.filter { it.id !in printed && Store.record(c, Kds.KIND, Kds.roundId(it.id)) == null }.map { it.id }.toSet()
    }

    /**
     * The waiting rounds as one slip: each dish added up across them, and their
     * special instructions together. Null when nothing waits.
     */
    fun combined(pending: List<Tables.Round>): Tables.Round? {
        if (pending.isEmpty()) return null
        val net = Tables.net(pending).first
        if (net.isEmpty()) return null
        val first = pending.first()
        return first.copy(
            id = "kot:" + pending.joinToString(",") { it.id },
            time = pending.last().time,
            lines = net.map { it.line.copy(qty = it.qty) },
            remark = pending.map { it.remark }.filter { it.isNotBlank() }.distinct().joinToString("; "),
            origin = pending.map { it.origin }.filter { it.isNotBlank() }.distinct().joinToString(", "),
        )
    }

    /** The kitchen has [ids] now: remembered here, and told to the outlet's other phones. */
    fun markPrinted(c: Context, ids: List<String>) {
        if (ids.isEmpty()) return
        QrKot.sent(c, ids)
        for (id in ids) Kds.sent(c, id)
        val all = (printed(c).toList() + ids).distinct().takeLast(KEEP)
        Store.put(c, KEY_PRINTED, JSONArray(all).toString())
    }

    private fun printed(c: Context): Set<String> {
        val arr = Store.get(c, KEY_PRINTED)?.let { runCatching { JSONArray(it) }.getOrNull() } ?: return emptySet()
        return (0 until arr.length()).map { arr.getString(it) }.toSet()
    }
}
