package com.parchipos.app.printing

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import com.parchipos.app.R
import com.parchipos.app.data.Store
import com.parchipos.app.settings.Prefs
import com.parchipos.app.sync.Cloud
import com.parchipos.app.tables.Tables
import org.json.JSONArray
import java.util.Collections

/**
 * Kitchen tickets for guest QR orders. OmniPOS, paired with Parchi Cloud as
 * one more device, puts an accepted QR order on the table as a round marked
 * `source: "qr"`. Every till shows it on the table; the one phone with
 * Settings → Print QR orders on prints its KOT, as if it had sent the round.
 *
 * A round prints once: printed ids are remembered, and only rounds from the
 * last [FRESH_MS] print, so a first download or a reconnect never prints old
 * orders. One whose print failed (or was cut off when Android closed the app)
 * is kept in [waiting], and the table offers Print KOT for it ([Kot.pending]).
 */
object QrKot {
    private const val PREF = "printQrOrders"
    private const val KEY_PRINTED = "qr.printed"
    private const val KEY_WAITING = "qr.waiting"
    private const val FRESH_MS = 30 * 60_000L
    private const val KEEP = 200

    private val ui = Handler(Looper.getMainLooper())

    /** Rounds at the printer right now: not to be offered again until it answers. */
    private val printing: MutableSet<String> = Collections.synchronizedSet(HashSet())

    fun enabled(c: Context): Boolean = Prefs.p(c).getBoolean(PREF, false)

    fun setEnabled(c: Context, on: Boolean) {
        Prefs.p(c).edit().putBoolean(PREF, on).apply()
    }

    /** The QR rounds among [records] (one page of server changes) that this phone should print now. */
    internal fun toPrint(c: Context, me: Cloud.Me, records: JSONArray, now: Long): List<String> {
        if (!enabled(c)) return emptyList()
        val known = ids(c, KEY_PRINTED) + ids(c, KEY_WAITING)
        val out = mutableListOf<String>()
        for (i in 0 until records.length()) {
            val r = records.getJSONObject(i)
            if (r.optString("kind") != "round" || r.optBoolean("deleted")) continue
            val d = r.optJSONObject("data") ?: continue
            if (d.optString("source") != "qr") continue
            if (d.optString("deviceId") == me.deviceId) continue
            if (now - d.optLong("time") > FRESH_MS) continue
            val id = r.getString("id")
            if (id in known || id in out) continue
            out += id
        }
        return out
    }

    /** Called with each page of changes once it is stored. */
    @Synchronized fun arrived(c: Context, me: Cloud.Me, records: JSONArray) {
        val ids = toPrint(c, me, records, Cloud.now(c))
        if (ids.isEmpty()) return
        // Waiting until the printer has taken it, so a failure is not forgotten.
        printing += ids
        update(c, KEY_WAITING) { it + ids }
        for (id in ids) print(c.applicationContext, id)
    }

    /** Rounds this phone should have printed and hasn't: Print KOT on the table sends them. */
    fun waiting(c: Context): Set<String> = ids(c, KEY_WAITING).toSet() - synchronized(printing) { printing.toSet() }

    /** The kitchen has these now. */
    internal fun sent(c: Context, rounds: List<String>) {
        val mine = ids(c, KEY_WAITING).filter { it in rounds }
        if (mine.isEmpty()) return
        update(c, KEY_PRINTED) { it + mine }
        update(c, KEY_WAITING) { it - mine.toSet() }
    }

    private fun print(c: Context, roundId: String) {
        val order = Store.record(c, "round", roundId)?.data?.optString("orderId")?.let { Tables.order(c, it) }
        val rounds = order?.let { Tables.rounds(c, setOf(it.id)) } ?: emptyList()
        val round = rounds.firstOrNull { it.id == roundId }
        if (order == null || round == null) {
            printing -= roundId
            return
        }
        val table = Tables.tables(c, includeOff = true).firstOrNull { it.id == order.tableId }?.name ?: "?"
        val no = rounds.filter { r -> r.lines.any { it.qty > 0 } }.indexOfFirst { it.id == roundId } + 1
        Printer.round(c, table, round, no.coerceAtLeast(1), order.covers) { err ->
            printed(c, roundId, err)
            val msg = if (err == null) c.getString(R.string.qr_kot_printed, table, no) else c.getString(R.string.qr_kot_failed, table, err)
            ui.post { Toast.makeText(c, msg, if (err == null) Toast.LENGTH_SHORT else Toast.LENGTH_LONG).show() }
        }
    }

    /** The printer's answer for a round: null when it printed, else why not. */
    internal fun printed(c: Context, roundId: String, err: String?) {
        if (err == null) sent(c, listOf(roundId))
        printing -= roundId
    }

    private fun ids(c: Context, key: String): List<String> {
        val arr = Store.get(c, key)?.let { runCatching { JSONArray(it) }.getOrNull() } ?: return emptyList()
        return (0 until arr.length()).map { arr.getString(it) }
    }

    @Synchronized private fun update(c: Context, key: String, change: (List<String>) -> List<String>) {
        Store.put(c, key, JSONArray(change(ids(c, key)).distinct().takeLast(KEEP)).toString())
    }
}
