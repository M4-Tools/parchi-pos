package com.parchipos.app.stock

import android.content.Context
import com.parchipos.app.data.Store
import com.parchipos.app.data.optStringOrNull
import com.parchipos.app.sales.Sale
import com.parchipos.app.sales.Sales
import com.parchipos.app.sales.Wastage
import com.parchipos.app.sync.Cloud
import com.parchipos.app.sync.Protocol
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
 * Records of kinds [ITEM], [PURCHASE] and [COUNT], synced through Parchi
 * Cloud to every phone of the outlet (Store.STOCK_KINDS); a CSV of the day
 * goes to the dashboard.
 */
object Stock {
    const val ITEM = "stockItem"
    const val PURCHASE = "purchase"
    const val COUNT = "stockCount"
    const val OPEN = "OPEN"
    const val CLOSE = "CLOSE"
    /** Bought in as it is (milk, flour, bottled drinks). */
    const val RAW = "RAW"
    /** Made here in batches from other stock ([Bom] production recipe): batter, gravy, dough. */
    const val SEMI = "SEMI"

    val UNITS = listOf("pcs", "kg", "g", "ltr", "ml", "pack", "box", "tub", "bottle", "plate")

    /** One menu item (one of its sizes, or any size when [variant] is null) taking [qty] of the stock item per sale. */
    data class Use(val itemId: String, val variant: String?, val qty: Double, val label: String)

    data class Item(
        val id: String, val name: String, val unit: String, val uses: List<Use>, val active: Boolean, val sort: Double,
        val kind: String = RAW,
        /** Low-stock mark: at or under this, the item is flagged to reorder (or make); 0 for none. */
        val reorder: Double = 0.0,
        /** Dairy, Dry goods, Packaging…: for the material list and reports. */
        val category: String = "",
        /** The sizes it is bought in ("1 ltr pouch" = 1 ltr, "Crate of 24" = 24 pcs), in the item's own unit. */
        val packs: List<Pack> = emptyList(),
    )

    /** One way a material comes: a name and how much of the item's unit it holds. */
    data class Pack(val name: String, val qty: Double)

    data class Purchase(
        val id: String, val day: String, val time: Long, val stockId: String, val qty: Double,
        /** Rupees for the whole quantity: what is owed to the supplier for it. */
        val cost: Double,
        val supplier: String, val note: String, val voided: Boolean, val voidReason: String, val origin: String,
        /** The supplier's account it goes on ([Suppliers]); null for a purchase from no one in particular. */
        val supplierId: String? = null,
        /** The supplier's bill or challan number. */
        val billNo: String = "",
        /** "3 × 1 ltr pouch", when it was entered in packs. */
        val packText: String = "",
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
        /** Made here that day in production batches (a semi-finished item). */
        val produced: Double = 0.0,
        /** Taken by that day's production batches as an ingredient. */
        val usedInProduction: Double = 0.0,
    ) {
        val expected: Double get() = opening + purchased + produced - sold - wasted - usedInProduction
        /** Everything that left stock that day: sales (by recipe), wastage and production. */
        val consumed: Double get() = sold + wasted + usedInProduction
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
        reconcile(items(c), purchases(c), counts(c), Sales.forDay(c, day), Wastage.forDay(c, day), day, Bom.recipes(c), Bom.batches(c))

    /** One day's movements of a stock item. */
    data class Move(val purchased: Double = 0.0, val produced: Double = 0.0, val sold: Double = 0.0, val wasted: Double = 0.0, val usedInProduction: Double = 0.0) {
        val net: Double get() = purchased + produced - sold - wasted - usedInProduction
    }

    /**
     * What came in and went out of each stock item on [day]: purchases,
     * production batches (output in, ingredients out), the day's bills through
     * their recipes ([Bom.forSale]) and the wastage register (a dish through its
     * recipe, a raw material by its name). Voided ones are left out.
     */
    fun movements(items: List<Item>, purchases: List<Purchase>, bills: List<Sale>, wastage: List<Wastage.Entry>, day: String,
                  recipes: List<Bom.Recipe> = emptyList(), batches: List<Bom.Batch> = emptyList()): Map<String, Move> {
        // The recipes as they stood that day: a later change never rewrites an earlier day.
        val recipes = Bom.activeOn(recipes, day)
        val bought = HashMap<String, Double>(); val made = HashMap<String, Double>(); val sold = HashMap<String, Double>()
        val waste = HashMap<String, Double>(); val toMake = HashMap<String, Double>()
        fun add(m: HashMap<String, Double>, k: String, v: Double) { m[k] = (m[k] ?: 0.0) + v }
        purchases.filter { !it.voided && it.day == day }.forEach { add(bought, it.stockId, it.qty) }
        batches.filter { !it.voided && it.day == day }.forEach { b -> add(made, b.stockId, b.produced); b.components.forEach { (k, v) -> add(toMake, k, v) } }
        for (bill in bills) if (!bill.voided && bill.day == day) for (l in bill.lines) Bom.forSale(recipes, items, l.itemId, l.variant, l.qty.toDouble()).forEach { (k, v) -> add(sold, k, v) }
        for (w in wastage) {
            if (w.voided || w.day != day) continue
            if (w.material) items.filter { it.name.trim().equals(w.name.trim(), ignoreCase = true) }.forEach { i -> convert(w.qty, w.unit, i.unit)?.let { add(waste, i.id, it) } }
            else Bom.forSale(recipes, items, w.itemId, w.variant, w.qty).forEach { (k, v) -> add(waste, k, v) }
        }
        return items.associate { i -> i.id to Move(bought[i.id] ?: 0.0, made[i.id] ?: 0.0, sold[i.id] ?: 0.0, waste[i.id] ?: 0.0, toMake[i.id] ?: 0.0) }
    }

    /**
     * The arithmetic, without Android: [bills] and [wastage] are the day's
     * (voided ones are left out here), [purchases], [counts] and [batches] any days.
     */
    fun reconcile(items: List<Item>, purchases: List<Purchase>, counts: List<Count>, bills: List<Sale>, wastage: List<Wastage.Entry>, day: String,
                  recipes: List<Bom.Recipe> = emptyList(), batches: List<Bom.Batch> = emptyList()): List<Row> {
        val live = purchases.filter { !it.voided }
        val moves = movements(items, purchases, bills, wastage, day, recipes, batches)
        return items.map { item ->
            val open = counts.filter { it.stockId == item.id && it.day == day && it.type == OPEN }.maxByOrNull { it.time }
            val lastClose = counts.filter { it.stockId == item.id && it.day < day && it.type == CLOSE }.maxWithOrNull(compareBy<Count> { it.day }.thenBy { it.time })
            val opening = open?.qty ?: lastClose?.qty ?: 0.0
            val from = if (open != null) "" else lastClose?.day
            val m = moves.getValue(item.id)
            val counted = counts.filter { it.stockId == item.id && it.day == day && it.type == CLOSE }.maxByOrNull { it.time }?.qty
            val cost = live.filter { it.stockId == item.id && it.day <= day && it.unitCost != null }.maxByOrNull { it.time }?.unitCost
                ?: batches.filter { !it.voided && it.stockId == item.id && it.day <= day && it.unitCost != null }.maxByOrNull { it.time }?.unitCost
            Row(item, round3(opening), from, round3(m.purchased), round3(m.sold), round3(m.wasted), counted?.let(::round3), cost, round3(m.produced), round3(m.usedInProduction))
        }
    }

    /** Each stock item's price per unit on or before [day]: its last purchase, else its last batch's cost. */
    fun lastCosts(c: Context, day: String): Map<String, Double> {
        val out = HashMap<String, Double>()
        Bom.batches(c).filter { !it.voided && it.day <= day }.forEach { b -> b.unitCost?.let { out[b.stockId] = it } }
        purchases(c).filter { !it.voided && it.day <= day }.forEach { p -> p.unitCost?.let { out[p.stockId] = it } }
        return out
    }

    /** What an item holds now, and from which count that was worked out (null: from nothing, all movements). */
    data class Level(val item: Item, val qty: Double, val since: Count?) {
        val low: Boolean get() = item.reorder > 0 && qty <= item.reorder
    }

    /**
     * Stock as it stands at the end of [today], with every bill taken off by its
     * recipe as it was rung up: the latest count (a morning count holds before that
     * day's movements, an evening count after them), then each day's movements since.
     */
    fun levels(c: Context, today: String = Bom.dayOf(Cloud.now(c))): List<Level> {
        val items = items(c)
        val counts = counts(c)
        val purchases = purchases(c)
        val recipes = Bom.recipes(c)
        val batches = Bom.batches(c)
        val anchors = items.associate { i ->
            i.id to counts.filter { it.stockId == i.id && it.day <= today }.maxWithOrNull(compareBy<Count> { it.day }.thenBy { if (it.type == CLOSE) 1 else 0 }.thenBy { it.time })
        }
        val from = anchors.values.filterNotNull().minOfOrNull { it.day } ?: "00000000"
        val bills = Sales.between(c, from, today)
        val waste = Wastage.all(c).filter { it.day in from..today }
        val days = (bills.map { it.day } + waste.map { it.day } + purchases.map { it.day } + batches.map { it.day }).filter { it in from..today }.toSortedSet()
        val byDay = days.associateWith { d -> movements(items, purchases, bills, waste, d, recipes, batches) }
        return items.map { i ->
            val a = anchors[i.id]
            var q = a?.qty ?: 0.0
            for ((d, moves) in byDay) {
                val counts = a == null || d > a.day || (d == a.day && a.type == OPEN)
                if (counts) q += moves[i.id]?.net ?: 0.0
            }
            Level(i, round3(q), a)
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
        // Dirty: it goes up to Parchi Cloud (on connecting, for a phone not connected yet), and every phone of the outlet gets it.
        Store.saveRecord(c, Store.Rec(kind, id, data, outletId = Cloud.me(c)?.outletId, updatedAt = Cloud.now(c), dirty = true))
    }

    fun saveItem(c: Context, id: String?, name: String, unit: String, uses: List<Use>, active: Boolean = true, kind: String? = null, reorder: Double? = null,
                 category: String? = null, packs: List<Pack>? = null): Item {
        val prev = id?.let { Store.record(c, ITEM, it) }?.let(::itemFrom)
        val item = Item(id ?: newId("stk_"), name.trim().take(60), unit, uses, active, prev?.sort ?: (items(c, includeOff = true).maxOfOrNull { it.sort } ?: 0.0) + 1,
            kind ?: prev?.kind ?: RAW, reorder ?: prev?.reorder ?: 0.0, (category ?: prev?.category ?: "").trim().take(40), packs ?: prev?.packs ?: emptyList())
        save(c, ITEM, item.id, itemJson(item))
        return item
    }

    /** The stock item called [name] (case ignored), made with [unit] if there is none yet. */
    fun ensureItem(c: Context, name: String, unit: String): Item =
        items(c, includeOff = true).firstOrNull { it.name.equals(name.trim(), ignoreCase = true) }?.let { if (!it.active) saveItem(c, it.id, it.name, it.unit, it.uses, true) else it }
            ?: saveItem(c, null, name, unit, emptyList())

    fun addPurchase(c: Context, day: String, stockId: String, qty: Double, cost: Double, supplier: String, note: String,
                    supplierId: String? = null, billNo: String = "", packText: String = ""): Purchase {
        val now = Cloud.now(c)
        val p = Purchase(newId("pur_"), day, now, stockId, qty, cost, supplier.trim().take(60), note.trim().take(200), false, "", Cloud.me(c)?.name ?: "",
            supplierId, billNo.trim().take(40), packText)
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
            Store.record(c, COUNT, id)?.let { Store.saveRecord(c, it.copy(deleted = true, updatedAt = maxOf(Cloud.now(c), it.updatedAt + 1), dirty = true)) }
            return
        }
        save(c, COUNT, id, JSONObject().put("day", day).put("stockId", stockId).put("type", type).put("qty", qty)
            .put("time", Cloud.now(c)).put("origin", Cloud.me(c)?.name ?: ""))
    }

    // ── records ⇄ objects ───────────────────────────────────────────────

    private fun itemJson(i: Item) = JSONObject().put("name", i.name).put("unit", i.unit).put("active", i.active).put("sort", i.sort).put("kind", i.kind).put("reorder", i.reorder)
        .put("category", i.category).put("packs", JSONArray().apply { i.packs.forEach { put(JSONObject().put("name", it.name).put("qty", it.qty)) } })
        .put("uses", JSONArray().apply { i.uses.forEach { u -> put(JSONObject().put("itemId", u.itemId).put("variant", u.variant ?: JSONObject.NULL).put("qty", u.qty).put("label", u.label)) } })

    private fun itemFrom(r: Store.Rec): Item? {
        if (r.deleted) return null
        val d = r.data
        val arr = d.optJSONArray("uses") ?: JSONArray()
        val uses = (0 until arr.length()).mapNotNull { k ->
            val u = arr.optJSONObject(k) ?: return@mapNotNull null
            Use(u.optString("itemId"), u.optStringOrNull("variant"), u.optDouble("qty", 0.0).takeIf { !it.isNaN() } ?: 0.0, u.optString("label"))
        }
        return Item(r.id, d.optString("name"), d.optString("unit", "pcs"), uses, d.optBoolean("active", true), d.optDouble("sort", 0.0),
            d.optString("kind", RAW).ifEmpty { RAW }, d.optDouble("reorder", 0.0).takeIf { !it.isNaN() } ?: 0.0, d.optString("category"),
            (d.optJSONArray("packs") ?: JSONArray()).let { a -> (0 until a.length()).mapNotNull { k ->
                a.optJSONObject(k)?.let { Pack(it.optString("name"), it.optDouble("qty", 0.0)) }?.takeIf { it.qty > 0 } } })
    }

    private fun purchaseJson(p: Purchase) = JSONObject().put("day", p.day).put("time", p.time).put("stockId", p.stockId).put("qty", p.qty)
        .put("cost", Protocol.paise(p.cost)).put("supplier", p.supplier).put("note", p.note).put("voided", p.voided).put("voidReason", p.voidReason).put("origin", p.origin)
        .put("supplierId", p.supplierId ?: JSONObject.NULL).put("billNo", p.billNo).put("packText", p.packText)

    private fun purchaseFrom(r: Store.Rec): Purchase? {
        if (r.deleted) return null
        val d = r.data
        return Purchase(r.id, d.optString("day"), d.optLong("time"), d.optString("stockId"), d.optDouble("qty", 0.0), Protocol.rupees(d.optLong("cost")),
            d.optString("supplier"), d.optString("note"), d.optBoolean("voided"), d.optString("voidReason"), d.optString("origin"),
            d.optStringOrNull("supplierId"), d.optString("billNo"), d.optString("packText"))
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
        val sb = StringBuilder("date,item,unit,opening,purchased,sold,wasted,closing_calculated,closing_counted,variance,variance_value,flag,produced,used_in_production\n")
        for (r in rows) {
            sb.append(listOf(
                date, r.item.name, r.item.unit, qty(r.opening), qty(r.purchased), qty(r.sold), qty(r.wasted), qty(r.expected),
                r.counted?.let(::qty) ?: "", r.variance?.let(::qty) ?: "", r.varianceValue?.let { Sales.money(it) } ?: "",
                when { r.counted == null -> "NOT COUNTED"; !r.flagged -> "OK"; (r.variance ?: 0.0) < 0 -> "SHORT"; else -> "EXCESS" },
                qty(r.produced), qty(r.usedInProduction),
            ).joinToString(",") { Sales.csvCell(it) }).append('\n')
        }
        return sb.toString()
    }
}
