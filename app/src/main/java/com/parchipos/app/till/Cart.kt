package com.parchipos.app.till

import android.content.Context
import com.parchipos.app.access.Manager
import com.parchipos.app.access.Rules
import com.parchipos.app.menu.MenuItem
import com.parchipos.app.sales.Payouts
import com.parchipos.app.settings.Prefs
import org.json.JSONArray
import org.json.JSONObject

/**
 * The order being rung up: its lines and everything chosen for it, and the sums over
 * them. It draws nothing; [MainActivity] shows it and [CartForms] asks about it.
 */
class Cart {

    /**
     * A snapshot of the menu item at the moment it was rung up, editable from
     * then on: a price agreed at the counter or a note for the kitchen applies
     * to this bill only and never touches the menu.
     */
    data class Line(
        /** Item id plus variant, so Half and Full momos are separate lines. */
        val key: String,
        /** Null for a custom item typed in at the counter, until it is saved to the menu. */
        var itemId: String?,
        var name: String,
        var price: Double,
        var qty: Int,
        var note: String = "",
        /** The size picked ("Half"), for reports; null for single-price and custom items. */
        val variant: String? = null,
        /** GST percent from the menu when rung up. */
        val tax: Double? = null,
        /** The menu's price when rung up, so a changed price can be told apart; null for custom items. */
        var basePrice: Double? = null,
        /** Given free: the offer, or the reason it was made free; null for a paid line. */
        var foc: String? = null,
        /** What a free line would have cost, so reports can say what was given away. */
        var mrp: Double? = null,
        /** The bill this offer's free item needs: below it the item comes off. Null when a PIN gave it anyway. */
        var offerMin: Double? = null,
    ) {
        val amount: Double get() = price * qty
        val isAddOn: Boolean get() = key.startsWith("addon:")
    }

    /** Insertion-ordered, so the bill lists items in the order they were rung up. */
    private val byKey = LinkedHashMap<String, Line>()
    val lines: Collection<Line> get() = byKey.values

    var payment = "CASH"
    /** The cash part of a split bill, asked for when Split is tapped; the rest is UPI. */
    var splitCash: Double? = null
    /** Where this order is from: null for the counter, else a platform (Swiggy, Zomato) whose prices it uses. */
    var channel: String? = null
    /** Which of the outlet's restaurants on [channel] the order came to, when it has several. */
    var listing: Payouts.Listing? = null
    /** Packing charge on a platform order; starts at that platform's usual one (Payouts terms). */
    var packing = 0.0
    /** The cashier typed this order's packing: it no longer follows the cart. */
    var packingEdited = false
    /** Dine-in or takeaway for a counter bill; starts at the outlet's usual one (Settings) for each new order. */
    var orderType = OrderType.TAKEAWAY
    /** Percent off the bill, or null when the discount is a flat amount in [discountFlat]. */
    var discountPct: Double? = null
    var discountFlat = 0.0
    var discountReason = ""
    /** Special instructions for the whole order, printed as Remarks on the KOT and the bill. */
    var remark = ""
    /** This order's KOT prints (the kitchen's slip); starts at the Settings default for each new order. */
    var kot = true
    /**
     * Midnight of a past day when ringing up a bill that was missed, else null
     * for now. It belongs to the one order: cleared with the cart, and when the
     * till is left with an empty cart, so a new order always starts on today.
     * Keeping it across bills once put a following day's sales on the old date.
     */
    var billDay: Long? = null
    /** PINs that let restricted actions through for the order being rung up; they go on its bill. */
    val approvals = ArrayList<Manager.Approval>()
    /** What a PIN allowed on an order that was kept without it: asked for again when it is charged. */
    val askAgain = LinkedHashSet<String>()

    // ── Lines ─────────────────────────────────────────────────────────

    fun isEmpty() = byKey.isEmpty()
    fun isNotEmpty() = byKey.isNotEmpty()
    operator fun get(key: String): Line? = byKey[key]
    fun indexOf(key: String): Int = byKey.keys.indexOf(key)
    fun put(line: Line) { byKey[line.key] = line }
    fun remove(key: String) { byKey.remove(key) }

    /** One more of [line]: of the one already there, when there is one. */
    fun addOne(line: Line): Line = byKey.getOrPut(line.key) { line.copy(qty = 0) }.also { it.qty += 1 }

    /** One more add-on, just below [parent] and any add-ons it already has, so the kitchen reads them together. */
    fun addOneBelow(parent: Line, line: Line) {
        if (line.key in byKey) { addOne(line); return }
        val before = lines.toList()
        val after = before.indexOfLast { it.key == parent.key || it.key.startsWith("addon:" + parent.key + ":") }
        byKey.clear()
        before.forEachIndexed { i, l -> put(l); if (i == after) put(line) }
        if (after < 0) put(line)
    }

    /** Takes off the offers' free items that the bill has dropped below the minimum for, and returns them. */
    fun dropUnearned(): List<Line> {
        if (lines.none { it.offerMin != null }) return emptyList()
        val bill = billForOffers
        val gone = lines.filter { l -> l.offerMin?.let { bill + 0.005 < it } == true }
        gone.forEach { remove(it.key) }
        return gone
    }

    /** Gives the lines [menu]'s prices where the order is from now; whether any changed. */
    fun reprice(menu: List<MenuItem>): Boolean {
        var changed = false
        for (line in lines) {
            if (line.foc != null) continue
            val item = menu.find { it.id == line.itemId } ?: continue
            // A size the platform doesn't have (it has its own, 4 pcs / 8 pcs) keeps its price.
            val price = line.variant?.let { v -> item.sizesOn(priceKey).find { it.label == v }?.priceOn(priceKey) ?: line.price } ?: item.priceOn(priceKey)
            if (price != line.price) { line.price = price; line.basePrice = price; changed = true }
        }
        return changed
    }

    // ── Sums ──────────────────────────────────────────────────────────

    /** Where prices are looked up: the restaurant on the platform ("SWIGGY:l…"), else the platform; null at the counter. */
    val priceKey: String? get() = channel?.let { c -> listing?.let { "$c:${it.id}" } ?: c }

    val count: Int get() = lines.sumOf { it.qty }
    val subtotal: Double get() = lines.sumOf { it.amount }
    val discount: Double get() = subtotal.let { sum ->
        Math.round((discountPct?.let { sum * it / 100 } ?: discountFlat).coerceIn(0.0, sum) * 100) / 100.0
    }
    val total: Double get() = subtotal - discount
    /** The bill an offer is judged on: the paid lines, after the discount. */
    val billForOffers: Double get() = lines.filter { it.foc == null }.sumOf { it.amount } - discount

    fun setDiscount(pct: Double?, flat: Double, reason: String) {
        val none = (pct ?: flat) == 0.0
        discountPct = pct.takeIf { !none }
        discountFlat = if (pct == null) flat else 0.0
        discountReason = if (none) "" else reason
    }

    /** Keeps [approval] for the bill, in place of an earlier one for the same action. */
    fun approve(approval: Manager.Approval) {
        approvals.removeAll { it.action == approval.action }
        approvals.add(approval)
    }

    // ── The whole order ───────────────────────────────────────────────

    /** Empty, and back to the outlet's usual choices for the next order. */
    fun clear(c: Context) {
        byKey.clear()
        chooseLike(Cart().apply { kot = Prefs.kotByDefault(c); orderType = OrderType.counterDefault(c) })
        approvals.clear()
        askAgain.clear()
    }

    /** The order as it is now, for Undo. */
    fun copy(): Cart = Cart().also { it.takeBack(this) }

    /** Undo: [before]'s lines and choices again, along with anything rung up since. */
    fun takeBack(before: Cart) {
        before.lines.forEach { put(it.copy()) }
        chooseLike(before)
        approvals.addAll(before.approvals)
        askAgain.addAll(before.askAgain)
    }

    private fun chooseLike(o: Cart) {
        payment = o.payment; splitCash = o.splitCash
        channel = o.channel; listing = o.listing
        packing = o.packing; packingEdited = o.packingEdited
        orderType = o.orderType; kot = o.kot; remark = o.remark
        discountPct = o.discountPct; discountFlat = o.discountFlat; discountReason = o.discountReason
        billDay = o.billDay
    }

    /** For [HeldOrders]. PIN approvals are named, not kept: only the PIN's holder can give them again. */
    fun toJson(): JSONObject = JSONObject().apply {
        put("lines", JSONArray().apply {
            lines.forEach { l ->
                put(JSONObject().put("key", l.key).put("itemId", l.itemId).put("name", l.name).put("price", l.price).put("qty", l.qty).put("note", l.note)
                    .put("variant", l.variant).put("tax", l.tax).put("basePrice", l.basePrice).put("foc", l.foc).put("mrp", l.mrp).put("offerMin", l.offerMin))
            }
        })
        put("payment", payment); put("splitCash", splitCash)
        put("channel", channel); put("listing", listing?.id)
        put("packing", packing); put("packingEdited", packingEdited)
        put("orderType", orderType); put("kot", kot); put("remark", remark)
        put("discountPct", discountPct); put("discountFlat", discountFlat); put("discountReason", discountReason)
        put("billDay", billDay)
        // The discount's own is asked for again when charging, if the bill still needs it.
        put("approved", JSONArray((approvals.map { it.action } + askAgain).filter { it != Rules.DISCOUNT }.distinct()))
    }

    /** [o] in place of whatever is here; [given] are its PINs, when the app was not closed meanwhile. */
    fun restore(c: Context, o: JSONObject, given: List<Manager.Approval> = emptyList()) {
        fun text(j: JSONObject, k: String) = if (j.isNull(k)) null else j.getString(k)
        fun number(j: JSONObject, k: String) = if (j.isNull(k)) null else j.getDouble(k)
        byKey.clear()
        val saved = o.getJSONArray("lines")
        for (i in 0 until saved.length()) saved.getJSONObject(i).let { l ->
            put(Line(l.getString("key"), text(l, "itemId"), l.getString("name"), l.getDouble("price"), l.getInt("qty"), l.optString("note"), text(l, "variant"),
                number(l, "tax"), number(l, "basePrice"), text(l, "foc"), number(l, "mrp"), number(l, "offerMin")))
        }
        channel = text(o, "channel")?.takeIf { it in Channels.available(c) }
        listing = channel?.let { ch -> Payouts.listings(c, ch).find { it.id == text(o, "listing") } }
        packing = o.optDouble("packing", 0.0); packingEdited = o.optBoolean("packingEdited")
        payment = o.optString("payment", "CASH"); splitCash = number(o, "splitCash")
        orderType = o.optString("orderType", orderType); kot = o.optBoolean("kot", kot); remark = o.optString("remark")
        discountPct = number(o, "discountPct"); discountFlat = o.optDouble("discountFlat", 0.0); discountReason = o.optString("discountReason")
        billDay = if (o.isNull("billDay")) null else o.getLong("billDay")
        approvals.clear(); approvals.addAll(given)
        askAgain.clear()
        o.optJSONArray("approved")?.let { a -> (0 until a.length()).map(a::getString).filterTo(askAgain) { action -> given.none { it.action == action } } }
    }
}
