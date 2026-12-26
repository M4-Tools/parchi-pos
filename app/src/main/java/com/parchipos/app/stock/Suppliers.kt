package com.parchipos.app.stock

import android.content.Context
import com.parchipos.app.data.Store
import com.parchipos.app.data.optStringOrNull
import com.parchipos.app.sales.Sales
import com.parchipos.app.sync.Cloud
import com.parchipos.app.sync.Protocol
import org.json.JSONObject
import java.util.Locale
import java.util.UUID

/**
 * The supplier ledger: an account for each supplier (milk vendor, cash and
 * carry, packaging), what is owed to them and what was paid.
 *
 *     balance owed = opening balance + purchases − payments
 *
 * A purchase entry ([Stock.addPurchase]) names its supplier and adds its cost
 * to the account; paid on the spot, a payment goes on with it. A payment in
 * cash comes out of the drawer and shows in the till's expected cash ([Till]).
 * Voided purchases and payments stay in the records and leave the balance.
 *
 * Synced with the rest of the stock register.
 */
object Suppliers {
    const val KIND = "supplier"
    const val PAYMENT = "supplierPayment"
    const val CASH = "CASH"
    const val UPI = "UPI"
    const val BANK = "BANK"
    val MODES = listOf(CASH, UPI, BANK)

    data class Supplier(
        val id: String, val name: String, val phone: String, val gstin: String, val address: String,
        /** Owed to them before the app (a positive number), or paid ahead (negative). */
        val opening: Double, val active: Boolean, val note: String,
    )

    data class Payment(
        val id: String, val supplierId: String, val day: String, val time: Long, val amount: Double, val mode: String, val note: String,
        val voided: Boolean, val voidReason: String, val deviceId: String?, val origin: String,
        /** The purchase it was paid with, when paid on the spot. */
        val purchaseId: String? = null,
    )

    /** One line of a supplier's statement: a purchase (owed more) or a payment (owed less). */
    data class Entry(val day: String, val time: Long, val what: String, val purchase: Double, val paid: Double, val balance: Double, val voided: Boolean, val ref: String)

    fun all(c: Context, includeOff: Boolean = false): List<Supplier> =
        Store.records(c, KIND).mapNotNull(::from).filter { includeOff || it.active }.sortedBy { it.name.lowercase(Locale.ROOT) }

    /** A GSTIN as it is kept: capitals, without the spaces people type or paste into it. */
    fun tidyGstin(s: String): String = s.filterNot { it.isWhitespace() }.uppercase(Locale.ROOT)

    /** Blank, or 15 letters and digits: Parchi Cloud refuses a longer one, and the supplier would stay on this phone. */
    fun gstinOk(s: String): Boolean = tidyGstin(s).let { it.isEmpty() || Regex("[0-9A-Z]{15}").matches(it) }

    fun get(c: Context, id: String): Supplier? = Store.record(c, KIND, id)?.let(::from)

    fun payments(c: Context): List<Payment> = Store.records(c, PAYMENT).mapNotNull(::paymentFrom).sortedBy { it.time }

    private fun save(c: Context, kind: String, id: String, data: JSONObject) =
        Store.saveRecord(c, Store.Rec(kind, id, data, outletId = Cloud.me(c)?.outletId, updatedAt = Cloud.now(c), dirty = true))

    fun saveSupplier(c: Context, s: Supplier): Supplier {
        val x = s.copy(id = s.id.ifEmpty { "sup_" + UUID.randomUUID().toString().replace("-", "").take(16) }, name = s.name.trim().take(60))
        save(c, KIND, x.id, JSONObject().put("name", x.name).put("phone", x.phone.trim()).put("gstin", tidyGstin(x.gstin))
            .put("address", x.address.trim()).put("opening", Protocol.paise(x.opening)).put("active", x.active).put("note", x.note.trim()))
        return x
    }

    /** The supplier called [name] (case ignored), made if new; null for a blank name. */
    fun ensure(c: Context, name: String): Supplier? {
        val n = name.trim()
        if (n.isEmpty()) return null
        return all(c, includeOff = true).firstOrNull { it.name.equals(n, ignoreCase = true) }
            ?: saveSupplier(c, Supplier("", n, "", "", "", 0.0, true, ""))
    }

    fun pay(c: Context, supplierId: String, day: String, amount: Double, mode: String, note: String, purchaseId: String? = null): Payment {
        val me = Cloud.me(c)
        val p = Payment("spy_" + UUID.randomUUID().toString().replace("-", "").take(16), supplierId, day, Cloud.now(c), amount, mode, note.trim().take(200),
            false, "", me?.deviceId, me?.name ?: "", purchaseId)
        save(c, PAYMENT, p.id, paymentJson(p))
        return p
    }

    fun voidPayment(c: Context, id: String, reason: String) {
        val p = Store.record(c, PAYMENT, id)?.let(::paymentFrom) ?: return
        save(c, PAYMENT, id, paymentJson(p.copy(voided = true, voidReason = reason.trim().take(200))))
    }

    /** A purchase voided takes its on-the-spot payment with it, so the account stays square. */
    fun voidPurchase(c: Context, purchaseId: String, reason: String) {
        Stock.voidPurchase(c, purchaseId, reason)
        payments(c).filter { it.purchaseId == purchaseId && !it.voided }.forEach { voidPayment(c, it.id, reason) }
    }

    /** What is owed to each supplier now. */
    fun balances(c: Context): Map<String, Double> {
        val buys = Stock.purchases(c).filter { !it.voided && it.supplierId != null }.groupBy { it.supplierId!! }
        val paid = payments(c).filter { !it.voided }.groupBy { it.supplierId }
        return all(c, includeOff = true).associate { s ->
            s.id to Stock.round3(s.opening + (buys[s.id]?.sumOf { it.cost } ?: 0.0) - (paid[s.id]?.sumOf { it.amount } ?: 0.0))
        }
    }

    /** The supplier's statement, oldest first, with the running balance; voided lines shown, not counted. */
    fun statement(c: Context, s: Supplier): List<Entry> {
        val names = Stock.items(c, includeOff = true).associateBy { it.id }
        val rows = ArrayList<Triple<Long, String, Entry>>()
        for (p in Stock.purchases(c).filter { it.supplierId == s.id }) {
            val i = names[p.stockId]
            val what = listOf(p.packText.ifBlank { Stock.qty(p.qty) + " " + (i?.unit ?: "") } + " " + (i?.name ?: "?"), p.billNo.takeIf { it.isNotBlank() }?.let { "bill $it" })
                .filterNotNull().joinToString(" · ")
            rows += Triple(p.time, p.day, Entry(p.day, p.time, what, p.cost, 0.0, 0.0, p.voided, p.id))
        }
        for (p in payments(c).filter { it.supplierId == s.id }) {
            rows += Triple(p.time + 1, p.day, Entry(p.day, p.time, "Paid by " + modeName(p.mode) + (p.note.takeIf { it.isNotBlank() }?.let { " · $it" } ?: ""), 0.0, p.amount, 0.0, p.voided, p.id))
        }
        var bal = s.opening
        val out = ArrayList<Entry>()
        if (s.opening != 0.0) out += Entry("", 0, "Opening balance", 0.0, 0.0, bal, false, "")
        for ((_, _, e) in rows.sortedWith(compareBy<Triple<Long, String, Entry>> { it.second }.thenBy { it.first })) {
            if (!e.voided) bal += e.purchase - e.paid
            out += e.copy(balance = Stock.round3(bal))
        }
        return out
    }

    fun modeName(m: String) = when (m) { CASH -> "cash"; UPI -> "UPI"; BANK -> "bank"; else -> m.lowercase(Locale.ROOT) }

    /** Cash paid to suppliers on [day] out of the till. */
    fun cashPaid(c: Context, day: String): Double =
        payments(c).filter { !it.voided && it.day == day && it.mode == CASH }.sumOf { it.amount }

    fun statementCsv(c: Context, s: Supplier): String {
        val sb = StringBuilder("date,particulars,purchase,paid,balance,status\n")
        for (e in statement(c, s)) sb.append(listOf(if (e.day.length == 8) "${e.day.take(4)}-${e.day.substring(4, 6)}-${e.day.takeLast(2)}" else "",
            e.what, if (e.purchase > 0) Sales.money(e.purchase) else "", if (e.paid > 0) Sales.money(e.paid) else "", Sales.money(e.balance), if (e.voided) "VOID" else "")
            .joinToString(",") { Sales.csvCell(it) }).append('\n')
        return sb.toString()
    }

    fun balancesCsv(c: Context): String {
        val bal = balances(c)
        val last = Stock.purchases(c).filter { !it.voided && it.supplierId != null }.groupBy { it.supplierId!! }.mapValues { (_, l) -> l.maxOf { it.day } }
        val sb = StringBuilder("supplier,phone,gstin,owed,last_purchase\n")
        for (s in all(c, includeOff = true)) sb.append(listOf(s.name, s.phone, s.gstin, Sales.money(bal[s.id] ?: 0.0), last[s.id] ?: "").joinToString(",") { Sales.csvCell(it) }).append('\n')
        return sb.toString()
    }

    private fun from(r: Store.Rec): Supplier? {
        if (r.deleted) return null
        val d = r.data
        return Supplier(r.id, d.optString("name"), d.optString("phone"), d.optString("gstin"), d.optString("address"), Protocol.rupees(d.optLong("opening")),
            d.optBoolean("active", true), d.optString("note"))
    }

    private fun paymentJson(p: Payment) = JSONObject().put("supplierId", p.supplierId).put("day", p.day).put("time", p.time).put("amount", Protocol.paise(p.amount))
        .put("mode", p.mode).put("note", p.note).put("voided", p.voided).put("voidReason", p.voidReason).put("deviceId", p.deviceId ?: JSONObject.NULL)
        .put("origin", p.origin).put("purchaseId", p.purchaseId ?: JSONObject.NULL)

    private fun paymentFrom(r: Store.Rec): Payment? {
        if (r.deleted) return null
        val d = r.data
        return Payment(r.id, d.optString("supplierId"), d.optString("day"), d.optLong("time"), Protocol.rupees(d.optLong("amount")), d.optString("mode", CASH),
            d.optString("note"), d.optBoolean("voided"), d.optString("voidReason"), d.optStringOrNull("deviceId"), d.optString("origin"), d.optStringOrNull("purchaseId"))
    }
}
