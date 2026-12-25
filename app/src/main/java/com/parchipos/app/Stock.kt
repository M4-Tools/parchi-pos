package com.parchipos.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.UUID

/**
 * The stock register: what the outlet keeps (milk, ice-cream tubs, momos,
 * bottled drinks), what came in (purchase entries), what was counted at the
 * start and the end of the day, and the day's reconciliation:
 *
 *     opening + purchased − sold − wasted = closing (calculated)
 *     counted closing − calculated closing = variance
 *
 * Sold comes from the day's bills: a stock item says which menu items use it
 * and how much each sale takes ("Veg Momos (Full)" uses 8 pcs of "Veg momos",
 * "Cold Coffee" uses 0.2 ltr of "Milk"). Wasted comes from the wastage
 * register: a dish through the same uses, a raw material by its name.
 *
 * Opening is the start-of-day count when one was taken, else the last
 * closing count before the day.
 *
 * Kept on this phone for now (records of kinds [ITEM], [PURCHASE] and
 * [COUNT], not sent to Parchi Cloud), so count and enter purchases on one
 * phone; a CSV of the day goes to the dashboard.
 */
object Stock {
    const val ITEM = "stockItem"
    const val PURCHASE = "purchase"
    const val COUNT = "stockCount"
    const val OPEN = "OPEN"
    const val CLOSE = "CLOSE"

    val UNITS = listOf("pcs", "kg", "g", "ltr", "ml", "pack", "box", "tub", "bottle", "plate")

    /** One menu item (one of its sizes, or any size when [variant] is null) taking [qty] of the stock item per sale. */
    data class Use(val itemId: String, val variant: String?, val qty: Double, val label: String)

    data class Item(val id: String, val name: String, val unit: String, val uses: List<Use>, val active: Boolean, val sort: Double)

    data class Purchase(
        val id: String, val day: String, val time: Long, val stockId: String, val qty: Double,
        /** Rupees paid for the whole quantity. */
        val cost: Double,
        val supplier: String, val note: String, val voided: Boolean, val voidReason: String, val origin: String,
    ) {
        val unitCost: Double? get() = if (qty > 0 && cost > 0) cost / qty else null
    }

    data class Count(val id: String, val day: String, val stockId: String, val type: String, val qty: Double, val time: Long, val origin: String)

    /** One stock item's day. [counted] and [variance] are null until the closing count is in. */
    data class Row(
        val item: Item,
        val opening: Double,
        /** "" for a start-of-day count, the day (yyyyMMdd) of the closing count it carried over from, or null for none. */
        val openingFrom: String?,
        val purchased: Double,
        val sold: Double,
        val wasted: Double,
        val counted: Double?,
        /** Rupees each, from the latest purchase up to that day. */
        val unitCost: Double?,
    ) {
        val expected: Double get() = opening + purchased - sold - wasted
        val variance: Double? get() = counted?.let { round3(it - expected) }
        /** A difference worth looking into: anything beyond rounding. */
        val flagged: Boolean get() = variance?.let { Math.abs(it) > 0.0005 } ?: false
        val varianceValue: Double? get() = variance?.let { v -> unitCost?.let { v * it } }
    }

    // ── reading ─────────────────────────────────────────────────────────

    fun items(c: Context, includeOff: Boolean = false): List<Item> =
        Store.records(c, ITEM).mapNotNull(::itemFrom).filter { includeOff || it.active }.sortedWith(compareBy<Item> { it.sort }.thenBy { it.name.lowercase(Locale.ROOT) })

    fun purchases(c: Context): List<Purchase> = Store.records(c, PURCHASE).mapNotNull(::purchaseFrom).sortedBy { it.time }

    fun counts(c: Context): List<Count> = Store.records(c, COUNT).mapNotNull(::countFrom)

    /** Suppliers typed before, most used first, for the purchase entry's name box. */
    fun suppliers(c: Context): List<String> =
        purchases(c).map { it.supplier }.filter { it.isNotBlank() }.groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.map { it.key }

    /** The day's reconciliation, every active stock item, from what this phone holds. */
    fun reconcile(c: Context, day: String): List<Row> =
        reconcile(items(c), purchases(c), counts(c), Sales.forDay(c, day), Wastage.forDay(c, day), day)

    /**
     * The arithmetic, without Android: [bills] and [wastage] are the day's
     * (voided ones are left out here), [purchases] and [counts] any days.
     */
    fun reconcile(items: List<Item>, purchases: List<Purchase>, counts: List<Count>, bills: List<Sale>, wastage: List<Wastage.Entry>, day: String): List<Row> {
        val live = purchases.filter { !it.voided }
        val lines = bills.filter { !it.voided && it.day == day }.flatMap { it.lines }
        val waste = wastage.filter { !it.voided && it.day == day }
        return items.map { item ->
            val open = counts.filter { it.stockId == item.id && it.day == day && it.type == OPEN }.maxByOrNull { it.time }
            val lastClose = counts.filter { it.stockId == item.id && it.day < day && it.type == CLOSE }.maxWithOrNull(compareBy<Count> { it.day }.thenBy { it.time })
            val opening = open?.qty ?: lastClose?.qty ?: 0.0
            val from = if (open != null) "" else lastClose?.day
            val purchased = live.filter { it.stockId == item.id && it.day == day }.sumOf { it.qty }
            val sold = lines.sumOf { l -> l.qty * perSale(item, l.itemId, l.variant) }
            val wasted = waste.sumOf { w ->
                if (w.material) { if (w.name.trim().equals(item.name.trim(), ignoreCase = true)) convert(w.qty, w.unit, item.unit) ?: 0.0 else 0.0 }
                else w.qty * perSale(item, w.itemId, w.variant)
            }
            val counted = counts.filter { it.stockId == item.id && it.day == day && it.type == CLOSE }.maxByOrNull { it.time }?.qty
            val cost = live.filter { it.stockId == item.id && it.day <= day && it.unitCost != null }.maxByOrNull { it.time }?.unitCost
            Row(item, round3(opening), from, round3(purchased), round3(sold), round3(wasted), counted?.let(::round3), cost)
        }
    }

    /** How much of [item] one sale of a menu item (in that size) takes: the size's own use, else the any-size one. */
    fun perSale(item: Item, menuItemId: String?, variant: String?): Double {
        if (menuItemId == null) return 0.0
        val uses = item.uses.filter { it.itemId == menuItemId }
        return (uses.firstOrNull { it.variant != null && it.variant == variant } ?: uses.firstOrNull { it.variant == null })?.qty ?: 0.0
    }

    /** [qty] in [from] as [to]: kg and g, ltr and ml convert; other different units don't (null). */
    fun convert(qty: Double, from: String, to: String): Double? {
        val f = from.lowercase(Locale.ROOT); val t = to.lowercase(Locale.ROOT)
        if (f == t) return qty
        val base = mapOf("kg" to ("g" to 1000.0), "g" to ("g" to 1.0), "ltr" to ("ml" to 1000.0), "ml" to ("ml" to 1.0))
        val a = base[f] ?: return null
        val b = base[t] ?: return null
        if (a.first != b.first) return null
        return qty * a.second / b.second
    }

    // ── writing ─────────────────────────────────────────────────────────

    private fun newId(prefix: String) = prefix + UUID.randomUUID().toString().replace("-", "").take(16)

    private fun save(c: Context, kind: String, id: String, data: JSONObject) {
        // Not dirty: these kinds stay on the phone (see the class note), and nothing waits to go up.
        Store.saveRecord(c, Store.Rec(kind, id, data, outletId = Cloud.me(c)?.outletId, updatedAt = Cloud.now(c), dirty = false))
    }

    fun saveItem(c: Context, id: String?, name: String, unit: String, uses: List<Use>, active: Boolean = true): Item {
        val prev = id?.let { Store.record(c, ITEM, it) }?.let(::itemFrom)
        val item = Item(id ?: newId("stk_"), name.trim().take(60), unit, uses, active, prev?.sort ?: (items(c, includeOff = true).maxOfOrNull { it.sort } ?: 0.0) + 1)
        save(c, ITEM, item.id, itemJson(item))
        return item
    }

    /** The stock item called [name] (case ignored), made with [unit] if there is none yet. */
    fun ensureItem(c: Context, name: String, unit: String): Item =
        items(c, includeOff = true).firstOrNull { it.name.equals(name.trim(), ignoreCase = true) }?.let { if (!it.active) saveItem(c, it.id, it.name, it.unit, it.uses, true) else it }
            ?: saveItem(c, null, name, unit, emptyList())

    fun addPurchase(c: Context, day: String, stockId: String, qty: Double, cost: Double, supplier: String, note: String): Purchase {
        val now = Cloud.now(c)
        val p = Purchase(newId("pur_"), day, now, stockId, qty, cost, supplier.trim().take(60), note.trim().take(200), false, "", Cloud.me(c)?.name ?: "")
        save(c, PURCHASE, p.id, purchaseJson(p))
        return p
    }

    fun voidPurchase(c: Context, id: String, reason: String) {
        val p = Store.record(c, PURCHASE, id)?.let(::purchaseFrom) ?: return
        save(c, PURCHASE, id, purchaseJson(p.copy(voided = true, voidReason = reason.trim().take(200))))
    }

    /** The count of [stockId] at the start ([OPEN]) or end ([CLOSE]) of [day]: one per item, a recount replaces it; null clears it. */
    fun setCount(c: Context, day: String, stockId: String, type: String, qty: Double?) {
        val id = "cnt_${day}_${type}_$stockId"
        if (qty == null) {
            Store.record(c, COUNT, id)?.let { Store.saveRecord(c, it.copy(deleted = true, updatedAt = Cloud.now(c), dirty = false)) }
            return
        }
        save(c, COUNT, id, JSONObject().put("day", day).put("stockId", stockId).put("type", type).put("qty", qty)
            .put("time", Cloud.now(c)).put("origin", Cloud.me(c)?.name ?: ""))
    }

    // ── records ⇄ objects ───────────────────────────────────────────────

    private fun itemJson(i: Item) = JSONObject().put("name", i.name).put("unit", i.unit).put("active", i.active).put("sort", i.sort)
        .put("uses", JSONArray().apply { i.uses.forEach { u -> put(JSONObject().put("itemId", u.itemId).put("variant", u.variant ?: JSONObject.NULL).put("qty", u.qty).put("label", u.label)) } })

    private fun itemFrom(r: Store.Rec): Item? {
        if (r.deleted) return null
        val d = r.data
        val arr = d.optJSONArray("uses") ?: JSONArray()
        val uses = (0 until arr.length()).mapNotNull { k ->
            val u = arr.optJSONObject(k) ?: return@mapNotNull null
            Use(u.optString("itemId"), u.optStringOrNull("variant"), u.optDouble("qty", 0.0).takeIf { !it.isNaN() } ?: 0.0, u.optString("label"))
        }
        return Item(r.id, d.optString("name"), d.optString("unit", "pcs"), uses, d.optBoolean("active", true), d.optDouble("sort", 0.0))
    }

    private fun purchaseJson(p: Purchase) = JSONObject().put("day", p.day).put("time", p.time).put("stockId", p.stockId).put("qty", p.qty)
        .put("cost", Protocol.paise(p.cost)).put("supplier", p.supplier).put("note", p.note).put("voided", p.voided).put("voidReason", p.voidReason).put("origin", p.origin)

    private fun purchaseFrom(r: Store.Rec): Purchase? {
        if (r.deleted) return null
        val d = r.data
        return Purchase(r.id, d.optString("day"), d.optLong("time"), d.optString("stockId"), d.optDouble("qty", 0.0), Protocol.rupees(d.optLong("cost")),
            d.optString("supplier"), d.optString("note"), d.optBoolean("voided"), d.optString("voidReason"), d.optString("origin"))
    }

    private fun countFrom(r: Store.Rec): Count? {
        if (r.deleted) return null
        val d = r.data
        return Count(r.id, d.optString("day"), d.optString("stockId"), d.optString("type", CLOSE), d.optDouble("qty", 0.0), d.optLong("time"), d.optString("origin"))
    }

    // ── showing ─────────────────────────────────────────────────────────

    /** 2, 2.5, 0.125: a quantity without trailing zeros. */
    fun qty(n: Double): String {
        val r = round3(n)
        return if (r == Math.floor(r)) r.toLong().toString() else String.format(Locale.US, "%.3f", r).trimEnd('0').trimEnd('.')
    }

    fun round3(n: Double): Double = Math.round(n * 1000) / 1000.0

    /** The day's reconciliation as a spreadsheet, one row per stock item. */
    fun toCsv(day: String, rows: List<Row>): String {
        val date = if (day.length == 8) "${day.take(4)}-${day.substring(4, 6)}-${day.takeLast(2)}" else day
        val sb = StringBuilder("date,item,unit,opening,purchased,sold,wasted,closing_calculated,closing_counted,variance,variance_value,flag\n")
        for (r in rows) {
            sb.append(listOf(
                date, r.item.name, r.item.unit, qty(r.opening), qty(r.purchased), qty(r.sold), qty(r.wasted), qty(r.expected),
                r.counted?.let(::qty) ?: "", r.variance?.let(::qty) ?: "", r.varianceValue?.let { Sales.money(it) } ?: "",
                when { r.counted == null -> "NOT COUNTED"; !r.flagged -> "OK"; (r.variance ?: 0.0) < 0 -> "SHORT"; else -> "EXCESS" },
            ).joinToString(",") { Sales.csvCell(it) }).append('\n')
        }
        return sb.toString()
    }
}
