package com.parchipos.app

import android.content.Context
import org.json.JSONArray

/**
 * KOTs for table rounds saved without one.
 *
 * A round saved with KOT off ([Tables.Round.kot] false) is on the table and on
 * its bill like any other, but the kitchen hasn't been told. It waits here
 * until someone presses Print KOT on the order: every waiting round then goes
 * to the kitchen on one slip. Which ones this phone has printed is kept on the
 * phone, as QR orders' are ([QrKot]).
 */
object Kot {
    private const val KEY_PRINTED = "kot.printed"
    private const val KEEP = 300

    /** [rounds] the kitchen hasn't had a KOT for yet, oldest first. */
    fun pending(c: Context, rounds: List<Tables.Round>): List<Tables.Round> {
        val printed = printed(c)
        return rounds.filter { r -> !r.kot && r.id !in printed && r.lines.any { it.qty > 0 } }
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

    fun markPrinted(c: Context, ids: List<String>) {
        if (ids.isEmpty()) return
        val all = (printed(c).toList() + ids).distinct().takeLast(KEEP)
        Store.put(c, KEY_PRINTED, JSONArray(all).toString())
    }

    private fun printed(c: Context): Set<String> {
        val arr = Store.get(c, KEY_PRINTED)?.let { runCatching { JSONArray(it) }.getOrNull() } ?: return emptySet()
        return (0 until arr.length()).map { arr.getString(it) }.toSet()
    }
}
