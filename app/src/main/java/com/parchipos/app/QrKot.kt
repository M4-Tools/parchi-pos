package com.parchipos.app

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import org.json.JSONArray

/**
 * Kitchen tickets for guest QR orders. OmniPOS, paired with Parchi Cloud as
 * one more device, puts an accepted QR order on the table as a round marked
 * `source: "qr"`. Every till shows it on the table; the one phone with
 * Settings → Print QR orders on prints its KOT, as if it had sent the round.
 *
 * A round prints once: printed ids are remembered, and only rounds from the
 * last [FRESH_MS] print, so a first download or a reconnect never prints old
 * orders.
 */
object QrKot {
    private const val PREF = "printQrOrders"
    private const val KEY_PRINTED = "qr.printed"
    private const val FRESH_MS = 30 * 60_000L
    private const val KEEP = 200

    private val ui = Handler(Looper.getMainLooper())

    fun enabled(c: Context): Boolean = Prefs.p(c).getBoolean(PREF, false)

    fun setEnabled(c: Context, on: Boolean) {
        Prefs.p(c).edit().putBoolean(PREF, on).apply()
    }

    /** The QR rounds among [records] (one page of server changes) that this phone should print now. */
    internal fun toPrint(c: Context, me: Cloud.Me, records: JSONArray, now: Long): List<String> {
        if (!enabled(c)) return emptyList()
        val printed = printed(c)
        val out = mutableListOf<String>()
        for (i in 0 until records.length()) {
            val r = records.getJSONObject(i)
            if (r.optString("kind") != "round" || r.optBoolean("deleted")) continue
            val d = r.optJSONObject("data") ?: continue
            if (d.optString("source") != "qr") continue
            if (d.optString("deviceId") == me.deviceId) continue
            if (now - d.optLong("time") > FRESH_MS) continue
            val id = r.getString("id")
            if (id in printed || id in out) continue
            out += id
        }
        return out
    }

    /** Called with each page of changes once it is stored. */
    fun arrived(c: Context, me: Cloud.Me, records: JSONArray) {
        val ids = toPrint(c, me, records, Cloud.now(c))
        if (ids.isEmpty()) return
        remember(c, ids)
        for (id in ids) print(c.applicationContext, id)
    }

    private fun print(c: Context, roundId: String) {
        val rec = Store.record(c, "round", roundId) ?: return
        val orderId = rec.data.optString("orderId")
        val order = Tables.order(c, orderId) ?: return
        val table = Tables.tables(c, includeOff = true).firstOrNull { it.id == order.tableId }?.name ?: "?"
        val rounds = Tables.rounds(c, setOf(orderId))
        val round = rounds.firstOrNull { it.id == roundId } ?: return
        val no = rounds.filter { r -> r.lines.any { it.qty > 0 } }.indexOfFirst { it.id == roundId } + 1
        Printer.round(c, table, round, no.coerceAtLeast(1), order.covers) { err ->
            val msg = if (err == null) c.getString(R.string.qr_kot_printed, table, no) else c.getString(R.string.qr_kot_failed, table, err)
            ui.post { Toast.makeText(c, msg, if (err == null) Toast.LENGTH_SHORT else Toast.LENGTH_LONG).show() }
        }
    }

    private fun printed(c: Context): Set<String> {
        val arr = Store.get(c, KEY_PRINTED)?.let { runCatching { JSONArray(it) }.getOrNull() } ?: return emptySet()
        return (0 until arr.length()).map { arr.getString(it) }.toSet()
    }

    private fun remember(c: Context, ids: List<String>) {
        val all = (printed(c).toList() + ids).takeLast(KEEP)
        Store.put(c, KEY_PRINTED, JSONArray(all).toString())
    }
}
