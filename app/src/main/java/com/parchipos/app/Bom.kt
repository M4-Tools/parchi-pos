package com.parchipos.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/**
 * The bill of materials, after OmniPOS's recipes and production batches
 * (prisma Recipe / RecipeLine / ProductionBatch):
 *
 * - A **menu recipe** says what one sale of a dish (one size of it, or any
 *   size) takes from stock: "Veg Momos (Full)" takes 8 pcs of Veg momos and
 *   20 g of chutney. Every bill then takes it off stock by itself.
 * - A **production recipe** makes a semi-finished stock item in batches:
 *   one batch of waffle batter yields 2 kg from 1 kg flour, 1 ltr milk and
 *   0.2 kg sugar.
 * - A **production batch** runs that recipe N times: the ingredients come
 *   off stock, the good output goes on, and what was expected, made and
 *   spoiled is kept, as in OmniPOS.
 *
 * Each recipe line is in its own unit (g of a stock item kept in kg) with an
 * optional loss % for frying, trimming or boiling off: 100 g at 10% loss
 * takes 111.11 g ([withLoss], as OmniPOS's recipeDeduction.withLoss).
 *
 * Kept on this phone, like the rest of the stock register ([Stock]).
 */
object Bom {
    const val RECIPE = "recipe"
    const val PRODUCTION = "production"
    const val MENU = "MENU"
    const val STOCK = "STOCK"

    data class Line(val stockId: String, val qty: Double, val unit: String, val lossPct: Double = 0.0)

    data class Recipe(
        val id: String,
        /** [MENU]: a dish on the menu. [STOCK]: a semi-finished stock item made in batches. */
        val target: String,
        val itemId: String?,
        /** The size it is for; null for every size without its own recipe. */
        val variant: String?,
        val stockId: String?,
        /** As shown: "Veg Momos (Full)", "Waffle batter". */
        val name: String,
        /** What one batch makes, in the target's unit; 1 sale for a menu recipe. */
        val yieldQty: Double,
        val lines: List<Line>,
        val notes: String = "",
    )

    data class Batch(
        val id: String,
        val number: String,
        val day: String,
        val time: Long,
        val stockId: String,
        val recipeId: String,
        val batchCount: Double,
        val expected: Double,
        val produced: Double,
        val wastage: Double,
        val wastageReason: String,
        /** What left stock, in each stock item's own unit. */
        val components: Map<String, Double>,
        /** Rupees of ingredients, at their last purchase prices. */
        val cost: Double,
        val voided: Boolean,
        val voidReason: String,
        val origin: String,
    ) {
        val unitCost: Double? get() = if (produced > 0 && cost > 0) cost / produced else null
    }

    /** Stock used for a recipe line once its loss is allowed for; loss is capped at 95%. */
    fun withLoss(qty: Double, lossPct: Double): Double {
        val loss = lossPct.coerceIn(0.0, 95.0)
        return if (loss > 0) qty / (1 - loss / 100) else qty
    }

    // ── reading ─────────────────────────────────────────────────────────

    fun recipes(c: Context): List<Recipe> = Store.records(c, RECIPE).mapNotNull(::recipeFrom)

    fun batches(c: Context): List<Batch> = Store.records(c, PRODUCTION).mapNotNull(::batchFrom).sortedBy { it.time }

    /** The recipe a sale of [itemId] in [variant] follows: the size's own, else the any-size one. */
    fun recipeFor(recipes: List<Recipe>, itemId: String?, variant: String?): Recipe? {
        if (itemId == null) return null
        val mine = recipes.filter { it.target == MENU && it.itemId == itemId }
        return mine.firstOrNull { it.variant != null && it.variant == variant } ?: mine.firstOrNull { it.variant == null }
    }

    fun productionRecipe(recipes: List<Recipe>, stockId: String): Recipe? = recipes.firstOrNull { it.target == STOCK && it.stockId == stockId }

    /**
     * What [qty] of [recipe] takes from each stock item, in that item's unit.
     * A line whose unit can't be turned into the item's (pcs of a kg item) is
     * taken as it is, as OmniPOS does without a pack size.
     */
    fun explode(recipe: Recipe, qty: Double, items: Map<String, Stock.Item>): Map<String, Double> {
        if (recipe.yieldQty <= 0) return emptyMap()
        val out = LinkedHashMap<String, Double>()
        for (l in recipe.lines) {
            val unit = items[l.stockId]?.unit ?: l.unit
            val each = Stock.convert(withLoss(l.qty, l.lossPct), l.unit, unit) ?: withLoss(l.qty, l.lossPct)
            out[l.stockId] = (out[l.stockId] ?: 0.0) + each * qty / recipe.yieldQty
        }
        return out
    }

    /**
     * Stock taken by sales of [itemId] in [variant]: its recipe, plus the older
     * per-item links ([Stock.Use]) for a stock item the recipe doesn't name.
     */
    fun forSale(recipes: List<Recipe>, items: List<Stock.Item>, itemId: String?, variant: String?, qty: Double): Map<String, Double> {
        if (itemId == null || qty == 0.0) return emptyMap()
        val byId = items.associateBy { it.id }
        val r = recipeFor(recipes, itemId, variant)
        val out = LinkedHashMap(r?.let { explode(it, qty, byId) } ?: emptyMap())
        for (i in items) {
            if (i.id in out) continue
            val per = Stock.perSale(i, itemId, variant)
            if (per != 0.0) out[i.id] = per * qty
        }
        return out
    }

    // ── writing ─────────────────────────────────────────────────────────

    private fun save(c: Context, kind: String, id: String, data: JSONObject) =
        Store.saveRecord(c, Store.Rec(kind, id, data, outletId = Cloud.me(c)?.outletId, updatedAt = Cloud.now(c), dirty = false))

    /** One recipe per dish and size, and one per semi-finished stock item: saving one replaces it. */
    fun recipeId(target: String, itemId: String?, variant: String?, stockId: String?): String =
        if (target == MENU) "rcp_m_${itemId}_${variant ?: "*"}" else "rcp_s_$stockId"

    fun saveRecipe(c: Context, r: Recipe): Recipe {
        val rec = r.copy(id = recipeId(r.target, r.itemId, r.variant, r.stockId))
        save(c, RECIPE, rec.id, recipeJson(rec))
        return rec
    }

    fun deleteRecipe(c: Context, id: String) {
        Store.record(c, RECIPE, id)?.let { Store.saveRecord(c, it.copy(deleted = true, updatedAt = Cloud.now(c), dirty = false)) }
    }

    /**
     * Runs [recipe] [batchCount] times on [day]: its ingredients come off stock
     * and [produced] of the stock item goes on (expected is batches × yield;
     * [wastage] spoiled is never added). Costed at the ingredients' last
     * purchase prices.
     */
    fun produce(c: Context, day: String, recipe: Recipe, batchCount: Double, produced: Double, wastage: Double, wastageReason: String): Batch {
        require(recipe.target == STOCK && recipe.stockId != null) { "not a production recipe" }
        val items = Stock.items(c, includeOff = true).associateBy { it.id }
        val used = explode(recipe, batchCount * recipe.yieldQty, items)
        val prices = Stock.lastCosts(c, day)
        val cost = used.entries.sumOf { (id, q) -> (prices[id] ?: 0.0) * q }
        val now = Cloud.now(c)
        val n = batches(c).count { it.day == day } + 1
        val b = Batch(
            "pb_" + UUID.randomUUID().toString().replace("-", "").take(16),
            "PB-" + day.drop(2) + "-" + n.toString().padStart(2, '0'),
            day, now, recipe.stockId, recipe.id, batchCount, Stock.round3(batchCount * recipe.yieldQty), produced, wastage,
            wastageReason.trim().take(120), used.mapValues { Stock.round3(it.value) }, Math.round(cost * 100) / 100.0, false, "", Cloud.me(c)?.name ?: "",
        )
        save(c, PRODUCTION, b.id, batchJson(b))
        return b
    }

    fun voidBatch(c: Context, id: String, reason: String) {
        val b = Store.record(c, PRODUCTION, id)?.let(::batchFrom) ?: return
        save(c, PRODUCTION, id, batchJson(b.copy(voided = true, voidReason = reason.trim().take(200))))
    }

    // ── import ──────────────────────────────────────────────────────────

    data class ImportResult(val recipes: Int, val newStockItems: Int, val problems: List<String>)

    /**
     * Recipes from a sheet, one ingredient a row (the shape OmniPOS's BOM
     * screen lists them in):
     *
     *     recipe_for,size,yield,ingredient,qty,unit,loss_pct
     *     Veg Momos,Full,1,Veg momos,8,pcs,0
     *     Waffle batter,,2,Maida,1,kg,
     *
     * [recipe_for] is a menu item (with [size], or blank for any size) or, when
     * it is no menu item, a stock item made in batches. An ingredient not in
     * stock yet is added in the row's unit. Rows of one recipe replace it whole.
     */
    fun import(c: Context, csv: String): ImportResult {
        val rows = csv.lines().map { it.trim() }.filter { it.isNotEmpty() }.map(::splitCsv)
        if (rows.isEmpty()) return ImportResult(0, 0, listOf("The sheet is empty"))
        val head = rows.first().map { it.trim().lowercase(Locale.ROOT) }
        val hasHead = "ingredient" in head
        fun col(name: String, default: Int) = if (hasHead) head.indexOf(name) else default
        val cFor = col("recipe_for", 0); val cSize = col("size", 1); val cYield = col("yield", 2); val cIng = col("ingredient", 3)
        val cQty = col("qty", 4); val cUnit = col("unit", 5); val cLoss = col("loss_pct", 6)
        val menu = Menu.all(c)
        val problems = ArrayList<String>()
        val before = Stock.items(c, includeOff = true).size
        val groups = LinkedHashMap<Triple<String, String, Double>, MutableList<Line>>()
        (if (hasHead) rows.drop(1) else rows).forEachIndexed { i, r ->
            fun at(k: Int) = r.getOrNull(k)?.trim() ?: ""
            val forName = at(cFor); val ing = at(cIng); val qty = at(cQty).toDoubleOrNull()
            if (forName.isEmpty() || ing.isEmpty() || qty == null || qty <= 0) { problems += "Row ${i + 2}: needs recipe_for, ingredient and a qty"; return@forEachIndexed }
            val unit = at(cUnit).lowercase(Locale.ROOT).ifEmpty { "pcs" }
            val stock = Stock.ensureItem(c, ing, unit)
            groups.getOrPut(Triple(forName, at(cSize), at(cYield).toDoubleOrNull()?.takeIf { it > 0 } ?: 1.0)) { ArrayList() } +=
                Line(stock.id, qty, unit, at(cLoss).toDoubleOrNull() ?: 0.0)
        }
        var n = 0
        Store.tx(c) {
            for ((key, lines) in groups) {
                val (forName, size, yieldQty) = key
                val dish = menu.firstOrNull { it.name.equals(forName, ignoreCase = true) }
                if (dish != null) {
                    val variant = size.ifEmpty { null }?.let { s -> dish.variants.firstOrNull { it.label.equals(s, ignoreCase = true) }?.label ?: run { problems += "$forName has no size \"$s\""; return@let null } }
                    if (size.isNotEmpty() && variant == null) continue
                    saveRecipe(c, Recipe("", MENU, dish.id, variant, null, dish.name + (variant?.let { " ($it)" } ?: ""), 1.0, lines))
                } else {
                    val semi = Stock.ensureItem(c, forName, lines.first().unit)
                    if (semi.kind != Stock.SEMI) Stock.saveItem(c, semi.id, semi.name, semi.unit, semi.uses, semi.active, Stock.SEMI, semi.reorder)
                    saveRecipe(c, Recipe("", STOCK, null, null, semi.id, semi.name, yieldQty, lines))
                }
                n++
            }
        }
        return ImportResult(n, Stock.items(c, includeOff = true).size - before, problems)
    }

    /** The recipes as the same sheet [import] reads, to edit in a spreadsheet and bring back. */
    fun toCsv(c: Context): String {
        val items = Stock.items(c, includeOff = true).associateBy { it.id }
        val menu = Menu.all(c).associateBy { it.id }
        val sb = StringBuilder("recipe_for,size,yield,ingredient,qty,unit,loss_pct\n")
        for (r in recipes(c).sortedBy { it.name.lowercase(Locale.ROOT) }) for (l in r.lines) {
            val forName = if (r.target == MENU) menu[r.itemId]?.name ?: r.name.substringBefore(" (") else items[r.stockId]?.name ?: r.name
            sb.append(listOf(forName, r.variant ?: "", Stock.qty(r.yieldQty), items[l.stockId]?.name ?: "?", Stock.qty(l.qty), l.unit, if (l.lossPct > 0) Stock.qty(l.lossPct) else "")
                .joinToString(",") { Sales.csvCell(it) }).append('\n')
        }
        return sb.toString()
    }

    /** A CSV row's cells, quotes allowed. */
    internal fun splitCsv(line: String): List<String> {
        val out = ArrayList<String>()
        val cur = StringBuilder()
        var quoted = false
        var i = 0
        while (i < line.length) {
            val ch = line[i]
            when {
                quoted && ch == '"' && line.getOrNull(i + 1) == '"' -> { cur.append('"'); i++ }
                ch == '"' -> quoted = !quoted
                ch == ',' && !quoted -> { out += cur.toString(); cur.clear() }
                ch == '\t' && !quoted -> { out += cur.toString(); cur.clear() }
                else -> cur.append(ch)
            }
            i++
        }
        out += cur.toString()
        return out
    }

    // ── records ⇄ objects ───────────────────────────────────────────────

    private fun recipeJson(r: Recipe) = JSONObject().put("target", r.target).put("itemId", r.itemId ?: JSONObject.NULL).put("variant", r.variant ?: JSONObject.NULL)
        .put("stockId", r.stockId ?: JSONObject.NULL).put("name", r.name).put("yield", r.yieldQty).put("notes", r.notes)
        .put("lines", JSONArray().apply { r.lines.forEach { put(JSONObject().put("stockId", it.stockId).put("qty", it.qty).put("unit", it.unit).put("lossPct", it.lossPct)) } })

    private fun recipeFrom(r: Store.Rec): Recipe? {
        if (r.deleted) return null
        val d = r.data
        val arr = d.optJSONArray("lines") ?: JSONArray()
        return Recipe(r.id, d.optString("target", MENU), d.optStringOrNull("itemId"), d.optStringOrNull("variant"), d.optStringOrNull("stockId"),
            d.optString("name"), d.optDouble("yield", 1.0).takeIf { !it.isNaN() && it > 0 } ?: 1.0,
            (0 until arr.length()).mapNotNull { k -> arr.optJSONObject(k)?.let { Line(it.optString("stockId"), it.optDouble("qty", 0.0), it.optString("unit", "pcs"), it.optDouble("lossPct", 0.0).takeIf { x -> !x.isNaN() } ?: 0.0) } },
            d.optString("notes"))
    }

    private fun batchJson(b: Batch) = JSONObject().put("number", b.number).put("day", b.day).put("time", b.time).put("stockId", b.stockId).put("recipeId", b.recipeId)
        .put("batchCount", b.batchCount).put("expected", b.expected).put("produced", b.produced).put("wastage", b.wastage).put("wastageReason", b.wastageReason)
        .put("components", JSONObject().apply { b.components.forEach { (k, v) -> put(k, v) } }).put("cost", Protocol.paise(b.cost))
        .put("voided", b.voided).put("voidReason", b.voidReason).put("origin", b.origin)

    private fun batchFrom(r: Store.Rec): Batch? {
        if (r.deleted) return null
        val d = r.data
        val comp = d.optJSONObject("components") ?: JSONObject()
        return Batch(r.id, d.optString("number"), d.optString("day"), d.optLong("time"), d.optString("stockId"), d.optString("recipeId"),
            d.optDouble("batchCount", 1.0), d.optDouble("expected", 0.0), d.optDouble("produced", 0.0), d.optDouble("wastage", 0.0), d.optString("wastageReason"),
            comp.keys().asSequence().associateWith { comp.optDouble(it, 0.0) }, Protocol.rupees(d.optLong("cost")), d.optBoolean("voided"), d.optString("voidReason"), d.optString("origin"))
    }

    fun dayOf(t: Long): String = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date(t))
}
