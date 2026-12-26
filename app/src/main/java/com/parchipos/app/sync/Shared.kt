package com.parchipos.app.sync

import android.app.Activity
import android.content.Context
import android.util.Base64
import android.widget.Toast
import com.parchipos.app.R
import com.parchipos.app.access.Manager
import com.parchipos.app.data.Store
import com.parchipos.app.data.optStringOrNull
import com.parchipos.app.printing.Logo
import com.parchipos.app.sales.Payouts
import com.parchipos.app.settings.Prefs
import com.parchipos.app.till.Channels
import com.parchipos.app.till.Offers
import org.json.JSONArray
import org.json.JSONObject

/**
 * Settings that are the outlet's, not one phone's: offers, the bill's logo
 * picture, the platforms' listings, packing and payout terms, and the GST
 * details on the bill. Connected, they are records in Parchi Cloud that every
 * device of the outlet gets; on a device of its own they stay in its
 * preferences.
 *
 * A device may hold its own from before they were shared. Until the outlet
 * has any, it keeps using them and offers to share them. If the outlet has
 * others, it still keeps using its own and asks which to keep ([asks], on the
 * Parchi Cloud screen): nothing is replaced silently.
 */
object Shared {

    enum class Group(val title: Int, val kinds: List<String>, val roles: Set<String>) {
        OFFERS(R.string.shared_offers, listOf("offer"), Manager.MANAGERS),
        LOGO(R.string.shared_logo, listOf("logo"), Manager.MANAGERS),
        PAYOUTS(R.string.shared_payouts, listOf("payoutListings", "packingRules", "payoutTerms"), Manager.OWNERS),
        /** Fields of the outlet's own record, beside the shop's name and GSTIN. */
        GST(R.string.shared_gst, emptyList(), Manager.MANAGERS),
    }

    private val GST_FIELDS = listOf("legalName", "state", "stateCode", "gstRate", "sac")
    private val PLATFORMS = listOf(Channels.SWIGGY, Channels.ZOMATO, Channels.OTHER)

    // ── whose is in use ─────────────────────────────────────────────────

    private fun flag(g: Group) = "cloud.shared.${g.name}"
    private fun settled(c: Context, g: Group) = Store.get(c, flag(g)) == "1"
    private fun settle(c: Context, g: Group) = Store.put(c, flag(g), "1")

    private fun rows(c: Context, kind: String): List<Store.Rec> {
        val outlet = Cloud.me(c)?.outletId ?: return emptyList()
        return Store.records(c, kind, includeDeleted = true).filter { it.outletId == null || it.outletId == outlet }
    }

    internal fun records(c: Context, kind: String): List<Store.Rec> = rows(c, kind).filterNot { it.deleted }

    private fun header(c: Context): JSONObject? = Cloud.outlet(c)?.optJSONObject("header")

    /** The outlet has this setting; one it had and removed counts too. */
    fun has(c: Context, g: Group): Boolean = Cloud.connected(c) &&
        if (g == Group.GST) header(c)?.let { h -> GST_FIELDS.any { h.has(it) && !h.isNull(it) } } == true
        else g.kinds.any { rows(c, it).isNotEmpty() }

    /** This device's own differ from the outlet's, and nobody has said which to keep. */
    fun differs(c: Context, g: Group): Boolean {
        if (!has(c, g) || settled(c, g)) return false
        val mine = state(c, g, shared = false)
        if (mine == null || mine == state(c, g, shared = true)) { settle(c, g); return false }
        return true
    }

    /** The outlet's is what this device uses. */
    fun used(c: Context, g: Group): Boolean = has(c, g) && !differs(c, g)

    /** A change here goes to the outlet (signed by whoever is unlocked), not only to this device. */
    fun writes(c: Context, g: Group): Boolean = Manager.available(c) && !differs(c, g)

    enum class Ask { SHARE, CHOOSE }

    /** What the Parchi Cloud screen should ask about. */
    fun asks(c: Context): List<Pair<Group, Ask>> {
        if (!Manager.available(c)) return emptyList()
        return Group.values().mapNotNull { g ->
            when {
                // The shop's name and address come first: until then the whole header is this device's.
                g == Group.GST && (Cloud.outlet(c) == null || Store.get(c, "cloud.headerChoice") == "ask") -> null
                differs(c, g) -> g to Ask.CHOOSE
                !has(c, g) && Store.get(c, flag(g)) != "later" && state(c, g, shared = false) != null -> g to Ask.SHARE
                else -> null
            }
        }
    }

    fun notNow(c: Context, g: Group) = Store.put(c, flag(g), "later")

    fun keepOutlets(c: Context, g: Group) = settle(c, g)

    /**
     * What a group comes to, for telling two devices' settings apart; null for
     * nothing set. Ids are left out: the same offer typed on two phones has two.
     */
    private fun state(c: Context, g: Group, shared: Boolean): Any? = when (g) {
        Group.OFFERS -> (if (shared) sharedOffers(c) else Offers.local(c)).map { it.copy(id = "") }.toSet().takeIf { it.isNotEmpty() || shared }
        Group.LOGO -> if (shared) logo(c)?.toList() ?: emptyList<Byte>() else Logo.localFile(c).takeIf { it.exists() }?.readBytes()?.toList()
        Group.GST -> (if (shared) gst(c, Prefs.localShop(c)) else Prefs.localShop(c)).let { listOf(it.legalName, it.state, it.stateCode, it.gstRate, it.sac) }
            .takeIf { shared || it != listOf("", Prefs.DEF_STATE, Prefs.DEF_STATE_CODE, Prefs.DEF_GST_RATE, Prefs.DEF_SAC) }
        Group.PAYOUTS -> {
            val s = if (shared) SharedPayouts(c) else Payouts.Local(c)
            val rules = s.packingRules()
            val accounts = PLATFORMS.flatMap { ch ->
                val listed = s.listings(ch)
                listed.map { Triple(ch, it.name, s.versions(Payouts.Account(ch, it))) } + Triple(ch, null, s.versions(Payouts.Account(ch)))
            }.filter { it.second != null || it.third.isNotEmpty() }
            (rules to accounts).takeIf { shared || rules.isNotEmpty() || accounts.isNotEmpty() }
        }
    }

    // ── changing them ───────────────────────────────────────────────────

    /** Runs [go] once the change may be made: at once on a device of its own, else after a PIN with the right role. */
    fun edit(a: Activity, g: Group, go: () -> Unit) {
        if (!Manager.available(a)) { go(); return }
        if (differs(a, g)) {
            Toast.makeText(a, a.getString(R.string.shared_choose_first, a.getString(g.title)), Toast.LENGTH_LONG).show()
            go(); return
        }
        Manager.unlock(a, g.roles) { go(); SyncEngine.kick(a) }
    }

    private fun put(c: Context, kind: String, id: String, data: JSONObject, deleted: Boolean = false) {
        val old = Store.record(c, kind, id)
        if (old != null && old.deleted == deleted && old.data.toString() == data.toString()) return
        Store.saveRecord(c, Manager.signed(c, Store.Rec(kind, id, data, outletId = Cloud.me(c)!!.outletId, deleted = deleted,
            updatedAt = maxOf(Cloud.now(c), (old?.updatedAt ?: 0) + 1), seq = old?.seq ?: 0, dirty = true)))
    }

    /** Of [kind], [keep] becomes all there is; the rest are archived, so the removal reaches every device. */
    private fun putAll(c: Context, kind: String, keep: Map<String, JSONObject>, among: (Store.Rec) -> Boolean = { true }) {
        records(c, kind).filter { among(it) && it.id !in keep }.forEach { put(c, kind, it.id, it.data, deleted = true) }
        keep.forEach { (id, d) -> put(c, kind, id, d) }
    }

    /** This device's own become the outlet's, in place of any it has. Whoever is unlocked signs. */
    fun upload(c: Context, g: Group) = Store.tx(c) {
        when (g) {
            Group.OFFERS -> putOffers(c, Offers.local(c))
            Group.LOGO -> Logo.localFile(c).takeIf { it.exists() }?.let { putLogo(c, it.readBytes()) }
            Group.GST -> putGst(c, Prefs.localShop(c))
            Group.PAYOUTS -> {
                val mine = Payouts.Local(c)
                val to = SharedPayouts(c)
                records(c, "payoutTerms").forEach { put(c, it.kind, it.id, it.data, deleted = true) }
                for (ch in PLATFORMS) {
                    val listed = mine.listings(ch)
                    if (listed.isNotEmpty() || to.listings(ch).isNotEmpty()) to.setListings(ch, listed)
                    for (a in listed.map { Payouts.Account(ch, it) } + Payouts.Account(ch)) mine.versions(a).takeIf { it.isNotEmpty() }?.let { to.setVersions(a, it) }
                }
                to.setPackingRules(mine.packingRules())
            }
        }
        settle(c, g)
    }

    /** Leaving the account: this device keeps what it was using as its own, as it does the menu. */
    fun keepLocally(c: Context) {
        if (!Cloud.connected(c)) return
        if (used(c, Group.OFFERS)) Offers.saveLocal(c, sharedOffers(c))
        if (used(c, Group.LOGO)) logo(c).let { png -> if (png == null) Logo.localFile(c).delete() else Logo.localFile(c).writeBytes(png) }
        if (used(c, Group.GST)) Prefs.saveGst(c, gst(c, Prefs.localShop(c)))
        if (used(c, Group.PAYOUTS)) {
            val from = SharedPayouts(c)
            val to = Payouts.Local(c)
            for (ch in PLATFORMS) {
                val listed = from.listings(ch)
                to.setListings(ch, listed)
                for (a in listed.map { Payouts.Account(ch, it) } + Payouts.Account(ch)) to.setVersions(a, from.versions(a))
            }
            to.setPackingRules(from.packingRules())
        }
    }

    // ── offers ──────────────────────────────────────────────────────────

    internal fun sharedOffers(c: Context): List<Offers.Offer> = records(c, "offer")
        .sortedWith(compareBy({ it.data.optDouble("sort", 0.0) }, { it.id }))
        .map { r -> r.data.let { d -> Offers.Offer(r.id, d.optString("name"), d.optString("itemId"), d.optStringOrNull("variant")?.ifEmpty { null },
            Protocol.rupees(d.optLong("minBill")), d.optStringOrNull("channel")?.ifEmpty { null }, d.optBoolean("active", true)) } }

    internal fun putOffers(c: Context, list: List<Offers.Offer>) = Store.tx(c) {
        putAll(c, "offer", list.withIndex().associate { (i, o) -> o.id to JSONObject().put("name", o.name.take(120)).put("itemId", o.itemId)
            .put("variant", o.variant ?: JSONObject.NULL).put("minBill", Protocol.paise(o.minBill)).put("channel", o.channel ?: JSONObject.NULL)
            .put("active", o.active).put("sort", i) })
        settle(c, Group.OFFERS)
    }

    // ── logo ────────────────────────────────────────────────────────────

    /** The outlet's picture as a PNG; null for the built-in wordmark. */
    internal fun logo(c: Context): ByteArray? = logoRecord(c)?.let { try { Base64.decode(it.data.optString("png"), Base64.DEFAULT) } catch (_: Exception) { null } }

    internal fun logoRecord(c: Context): Store.Rec? = records(c, "logo").firstOrNull()

    /** [png] null: back to the wordmark. */
    internal fun putLogo(c: Context, png: ByteArray?) = Store.tx(c) {
        val id = Cloud.me(c)!!.outletId
        if (png != null) put(c, "logo", id, JSONObject().put("png", Base64.encodeToString(png, Base64.NO_WRAP)))
        else logoRecord(c)?.let { put(c, "logo", id, it.data, deleted = true) }
        settle(c, Group.LOGO)
    }

    // ── GST details ─────────────────────────────────────────────────────

    /** [s] with the outlet's GST details. */
    internal fun gst(c: Context, s: Prefs.Shop): Prefs.Shop {
        val h = header(c) ?: return s
        return s.copy(
            legalName = h.optStringOrNull("legalName") ?: "",
            state = h.optStringOrNull("state")?.ifBlank { null } ?: Prefs.DEF_STATE,
            stateCode = h.optStringOrNull("stateCode")?.ifBlank { null } ?: Prefs.DEF_STATE_CODE,
            gstRate = h.optDouble("gstRate", Prefs.DEF_GST_RATE).takeUnless { it.isNaN() } ?: Prefs.DEF_GST_RATE,
            sac = h.optStringOrNull("sac") ?: Prefs.DEF_SAC,
        )
    }

    internal fun gstInto(header: JSONObject, s: Prefs.Shop): JSONObject = header.put("legalName", s.legalName.trim())
        .put("state", s.state).put("stateCode", s.stateCode).put("gstRate", s.gstRate).put("sac", s.sac.trim().take(20))

    private fun putGst(c: Context, s: Prefs.Shop) {
        val rec = Store.record(c, "outlet", Cloud.me(c)!!.outletId) ?: return
        val h = gstInto(JSONObject(rec.data.optJSONObject("header")?.toString() ?: "{}"), s)
        put(c, "outlet", rec.id, JSONObject(rec.data.toString()).put("header", h))
    }

    // ── payouts ─────────────────────────────────────────────────────────

    /** The outlet's payout settings, one record per platform's listings, the packing rules, and each version of an account's terms. */
    internal class SharedPayouts(private val c: Context) : Payouts.Settings {
        private val outlet get() = Cloud.me(c)!!.outletId

        override fun listings(channel: String): List<Payouts.Listing> =
            records(c, "payoutListings").firstOrNull { it.data.optString("channel") == channel }?.data?.optJSONArray("listings")
                ?.let { a -> (0 until a.length()).map { a.getJSONObject(it) }.map { Payouts.Listing(it.optString("id"), it.optString("name")) } }.orEmpty()

        override fun setListings(channel: String, list: List<Payouts.Listing>) = put(c, "payoutListings", "$outlet:$channel",
            JSONObject().put("channel", channel).put("listings", JSONArray().apply { list.forEach { put(JSONObject().put("id", it.id).put("name", it.name)) } }))

        override fun packingRules(): List<Payouts.PackingRule> =
            records(c, "packingRules").firstOrNull()?.data?.optJSONArray("rules")
                ?.let { a -> (0 until a.length()).map { a.getJSONObject(it) }.map { Payouts.PackingRule(it.optString("category"), Protocol.rupees(it.optLong("amount")),
                    it.optBoolean("perItem")) } }.orEmpty()

        override fun setPackingRules(rules: List<Payouts.PackingRule>) = put(c, "packingRules", outlet, JSONObject().put("rules", JSONArray().apply {
            rules.forEach { put(JSONObject().put("category", it.category.take(60)).put("amount", Protocol.paise(it.amount)).put("perItem", it.perItem)) }
        }))

        private fun mine(a: Payouts.Account): (Store.Rec) -> Boolean =
            { it.data.optString("channel") == a.channel && it.data.optStringOrNull("listingId") == a.listing?.id }

        override fun versions(a: Payouts.Account): List<Payouts.Version> = records(c, "payoutTerms").filter(mine(a))
            .map { r ->
                val t = JSONObject(r.data.getJSONObject("terms").toString())
                if (t.has("feePerOrderPaise")) t.put("feePerOrder", Protocol.rupees(t.optLong("feePerOrderPaise")))
                Payouts.Version(r.data.optString("from"), Payouts.Terms.from(t))
            }.sortedBy { it.from }

        override fun setVersions(a: Payouts.Account, list: List<Payouts.Version>) = putAll(c, "payoutTerms", list.associate { v ->
            // Money goes as whole paise, like every other amount in Parchi Cloud.
            val t = v.terms.toJson().apply { remove("feePerOrder"); put("feePerOrderPaise", Protocol.paise(v.terms.feePerOrder)) }
            "$outlet:${a.key}:${v.from}" to JSONObject().put("channel", a.channel).apply { a.listing?.let { put("listingId", it.id) } }.put("from", v.from).put("terms", t)
        }, mine(a))
    }
}
