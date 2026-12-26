package com.parchipos.app.stock

import android.content.Context
import com.parchipos.app.access.Manager
import com.parchipos.app.data.Store
import com.parchipos.app.data.optStringOrNull
import com.parchipos.app.menu.Menu
import com.parchipos.app.sales.Sales
import com.parchipos.app.sync.Cloud
import com.parchipos.app.sync.Protocol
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
 * Synced like the rest of the stock register ([Stock]); a recipe goes up signed with a manager's PIN.
 */
object Bom {
    const val RECIPE = "recipe"
    const val PRODUCTION = "production"
    const val MENU = "MENU"
    const val STOCK = "STOCK"
    /** The start date of a recipe saved before versions existed: in force for every day. */
    const val SINCE_EVER = "00000000"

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
        /** 1, 2, 3…: each save of this dish's (or item's) recipe is a new version; old ones are kept. */
        val version: Int = 1,
        /** The first day (yyyyMMdd) this version is used; bills before it keep the version then in force. */
        val validFrom: String = SINCE_EVER,
        val savedAt: Long = 0,
        /** Who saved it (the owner's or manager's name from their PIN), and their role. */
        val savedBy: String = "",
        val savedRole: String = "",
        /** What changed, in the saver's words. */
        val changeNote: String = "",
    ) {
        /** The recipe this is a version of: one per dish and size, one per semi-finished item. */
        val key: String get() = recipeKey(target, itemId, variant, stockId)
        /** A version with no lines ends the recipe from its date. */
        val removed: Boolean get() = lines.isEmpty()
    }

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

    /**
     * Versions in order. Two phones that saved before syncing both hold a version 3: the one
     * saved later counts as the newer, on every phone, and the other stays in the history.
     */
    private val byVersion: Comparator<Recipe> = compareBy<Recipe> { it.version }.thenBy { it.savedAt }.thenBy { it.id }

    /** Every version of every recipe. Use [activeOn] for the ones in force on a day. */
    fun recipes(c: Context): List<Recipe> = Store.records(c, RECIPE).mapNotNull(::recipeFrom)

    /**
     * The recipes in force on [day]: of each recipe, the version with the latest start
     * on or before it (the higher version when two start the same day); a removal
     * leaves none. Lists already reduced pass through unchanged.
     */
    fun activeOn(all: List<Recipe>, day: String): List<Recipe> =
        all.groupBy { it.key }.mapNotNull { (_, vs) -> vs.filter { it.validFrom <= day }.maxWithOrNull(compareBy<Recipe> { it.validFrom }.then(byVersion)) }
            .filter { !it.removed }

    /** The recipes in force today. */
    fun current(c: Context): List<Recipe> = activeOn(recipes(c), dayOf(Cloud.now(c)))

    /** The newest version of each recipe, a dated change still to come included: what the editor starts from. */
    fun latest(all: List<Recipe>, key: String): Recipe? = all.filter { it.key == key }.maxWithOrNull(byVersion)

    /** One recipe's versions, newest first. */
    fun history(all: List<Recipe>, key: String): List<Recipe> = all.filter { it.key == key }.sortedWith(byVersion.reversed())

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

    /** Goes up to Parchi Cloud; a recipe is signed with the unlocked owner's or manager's PIN, which the server asks for. */
    private fun save(c: Context, kind: String, id: String, data: JSONObject) {
        val rec = Store.Rec(kind, id, data, outletId = Cloud.me(c)?.outletId, updatedAt = Cloud.now(c), dirty = true)
        Store.saveRecord(c, if (kind == RECIPE) Manager.signed(c, rec) else rec)
    }

    /**
     * Which recipe a version belongs to: one per dish and size, and one per semi-finished stock
     * item. Not a record's id: the server's ids are unique across the account, and another outlet
     * has its own recipe for the same dish. (Versions saved before that used it as their id, and
     * are still read.)
     */
    fun recipeKey(target: String, itemId: String?, variant: String?, stockId: String?): String =
        if (target == MENU) "rcp_m_${itemId}_${variant ?: "*"}" else "rcp_s_$stockId"

    /**
     * Saves [r] as the next version of its recipe, in force from [validFrom]
     * (yyyyMMdd; today when null). Earlier versions stay, and every day before
     * it keeps using the one that was in force. [by] and [role] say who saved it.
     */
    fun saveRecipe(c: Context, r: Recipe, validFrom: String? = null, by: String = "", role: String = "", note: String = ""): Recipe {
        val key = recipeKey(r.target, r.itemId, r.variant, r.stockId)
        val versions = recipes(c).filter { it.key == key }
        val n = (versions.maxOfOrNull { it.version } ?: 0) + 1
        val rec = r.copy(id = "rcp_" + UUID.randomUUID().toString().replace("-", ""), version = n, validFrom = validFrom ?: dayOf(Cloud.now(c)),
            savedAt = Cloud.now(c), savedBy = by.take(60), savedRole = role, changeNote = note.trim().take(200))
        save(c, RECIPE, rec.id, recipeJson(rec))
        return rec
    }

    /** Ends a recipe from [validFrom]: a version with no ingredients, so the days before keep theirs. */
    fun removeRecipe(c: Context, r: Recipe, validFrom: String? = null, by: String = "", role: String = "", note: String = ""): Recipe =
        saveRecipe(c, r.copy(lines = emptyList()), validFrom, by, role, note)

    /** What changed between two versions, line by line, in words: "+ 20 g Butter", "Paneer 80 → 100 g", "− Cream". */
    fun changes(before: Recipe?, after: Recipe, names: Map<String, String>): List<String> {
        val out = ArrayList<String>()
        if (before == null) return listOf("New recipe")
        if (after.removed) return listOf("Recipe removed")
        if (before.yieldQty != after.yieldQty) out += "Batch makes ${Stock.qty(before.yieldQty)} → ${Stock.qty(after.yieldQty)}"
        val old = before.lines.associateBy { it.stockId }
        val new = after.lines.associateBy { it.stockId }
        for ((id, l) in new) {
            val o = old[id]
            val n = names[id] ?: "?"
            when {
                o == null -> out += "+ ${Stock.qty(l.qty)} ${l.unit} $n"
                o.qty != l.qty || o.unit != l.unit -> out += "$n ${Stock.qty(o.qty)} ${o.unit} → ${Stock.qty(l.qty)} ${l.unit}"
                o.lossPct != l.lossPct -> out += "$n loss ${Stock.qty(o.lossPct)}% → ${Stock.qty(l.lossPct)}%"
            }
        }
        for ((id, o) in old) if (id !in new) out += "− ${names[id] ?: "?"} (${Stock.qty(o.qty)} ${o.unit})"
        return out.ifEmpty { listOf("No change to the ingredients") }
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
     * Recipes from a sheet, one ingredient a row (the shape the
     * portal's recipe sheet has):
     *
     *     recipe_for,size,yield,ingredient,qty,unit,loss_pct
     *     Veg Momos,Full,1,Veg momos,8,pcs,0
     *     Waffle batter,,2,Maida,1,kg,
     *
     * [recipe_for] is a menu item (with [size], or blank for any size) or, when
     * it is no menu item, a stock item made in batches. An ingredient not in
     * stock yet is added in the row's unit. Rows of one recipe replace it whole.
     */
    fun import(c: Context, csv: String, by: String = "", role: String = ""): ImportResult {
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
                    val variant = size.ifEmpty { null }?.let { s -> dish.variants.firstOrNull { it.label.equals(s,
                        ignoreCase = true) }?.label ?: run { problems += "$forName has no size \"$s\""; return@let null } }
                    if (size.isNotEmpty() && variant == null) continue
                    saveRecipe(c, Recipe("", MENU, dish.id, variant, null, dish.name + (variant?.let { " ($it)" } ?: ""), 1.0, lines), by = by, role = role, note = "Imported from a sheet")
                } else {
                    val semi = Stock.ensureItem(c, forName, lines.first().unit)
                    if (semi.kind != Stock.SEMI) Stock.saveItem(c, semi.id, semi.name, semi.unit, semi.uses, semi.active, Stock.SEMI, semi.reorder)
                    saveRecipe(c, Recipe("", STOCK, null, null, semi.id, semi.name, yieldQty, lines), by = by, role = role, note = "Imported from a sheet")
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
        for (r in current(c).sortedBy { it.name.lowercase(Locale.ROOT) }) for (l in r.lines) {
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
        .put("version", r.version).put("validFrom", r.validFrom).put("savedAt", r.savedAt).put("savedBy", r.savedBy).put("savedRole", r.savedRole).put("changeNote", r.changeNote)
        .put("lines", JSONArray().apply { r.lines.forEach { put(JSONObject().put("stockId", it.stockId).put("qty", it.qty).put("unit", it.unit).put("lossPct", it.lossPct)) } })

    private fun recipeFrom(r: Store.Rec): Recipe? {
        if (r.deleted) return null
        val d = r.data
        val arr = d.optJSONArray("lines") ?: JSONArray()
        return Recipe(r.id, d.optString("target", MENU), d.optStringOrNull("itemId"), d.optStringOrNull("variant"), d.optStringOrNull("stockId"),
            d.optString("name"), d.optDouble("yield", 1.0).takeIf { !it.isNaN() && it > 0 } ?: 1.0,
            (0 until arr.length()).mapNotNull { k -> arr.optJSONObject(k)?.let { Line(it.optString("stockId"), it.optDouble("qty", 0.0), it.optString("unit", "pcs"),
                it.optDouble("lossPct", 0.0).takeIf { x -> !x.isNaN() } ?: 0.0) } },
            d.optString("notes"), d.optInt("version", 1), d.optString("validFrom", SINCE_EVER).ifEmpty { SINCE_EVER },
            d.optLong("savedAt", r.updatedAt), d.optString("savedBy"), d.optString("savedRole"), d.optString("changeNote"))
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
