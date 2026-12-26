package com.parchipos.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import com.parchipos.app.access.Manager
import com.parchipos.app.access.Pin
import com.parchipos.app.data.Store
import com.parchipos.app.printing.Logo
import com.parchipos.app.sales.Payouts
import com.parchipos.app.sales.Sale
import com.parchipos.app.sales.SaleLine
import com.parchipos.app.sales.Sales
import com.parchipos.app.settings.Prefs
import com.parchipos.app.sync.Cloud
import com.parchipos.app.sync.CloudSetup
import com.parchipos.app.sync.Shared
import com.parchipos.app.sync.SyncEngine
import com.parchipos.app.till.Offers
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

/** Offers, logo, GST details and payout terms are the outlet's: on every phone, and never replaced without asking. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class SharedTest {

    private lateinit var c: Context
    private val me = Cloud.Me("https://cloud.test", "dev_me", "pk_acc_x_key", "acc_x", "Shop", "out_1", "Main", "A", "Counter", 1)
    private val salt = "00112233445566778899aabbccddeeff"

    @Before fun setUp() { c = RuntimeEnvironment.getApplication(); wipe() }
    @After fun tearDown() { Manager.lock(); Store.closeForTests() }

    private fun wipe() {
        Manager.lock()
        Store.closeForTests()
        c.filesDir.listFiles()?.forEach { it.delete() }
        c.deleteDatabase("parchi.db")
        c.getSharedPreferences("parchipos", Context.MODE_PRIVATE).edit().clear().commit()
    }

    private fun connect(unlocked: Boolean = true) {
        Cloud.saveMe(c, me)
        Store.saveRecord(c, Store.Rec("staff", "usr_1", JSONObject().put("name", "Asha").put("role", "owner").put("active", true)
            .put("outletIds", JSONArray()).put("pinSalt", salt).put("pinVerifier", Pin.verifier(Pin.key("2468", salt))), seq = 1))
        if (Store.record(c, "outlet", me.outletId) == null)
            Store.saveRecord(c, Store.Rec("outlet", me.outletId, JSONObject().put("name", "Main").put("header",
                JSONObject().put("shopName", "Shop").put("gstin", "09ABCDE1234F1Z5")), outletId = me.outletId, seq = 2))
        if (unlocked) Manager.begin(CloudSetup.staff(c).single(), Pin.key("2468", salt))
    }

    /** What this phone would send, as the server hands it to the next one. */
    private fun sent(): List<JSONObject> = Store.outbox(c, 100).mapIndexed { i, r ->
        assertTrue("${r.kind} ${r.id} isn't signed", r.byUser != null && r.proof != null)
        JSONObject().put("kind", r.kind).put("id", r.id).put("outletId", me.outletId).put("seq", 50 + i).put("updatedAt", r.updatedAt).put("deleted", r.deleted)
            .put("data", JSONObject(r.data.toString()))
    }

    private fun receive(records: List<JSONObject>) = records.forEach { SyncEngine.applyRecord(c, me, it) }

    private val brownie = Offers.Offer("of_1", "Free brownie on ₹399+", "itm_b", "Mini", 399.0, "ZOMATO", true)
    private val shake = Offers.Offer("of_2", "Free shake", "itm_s", null, 0.0, null, false)
    private val rules = listOf(Payouts.PackingRule("Waffles", 10.0, false), Payouts.PackingRule("", 6.5, true))
    private val sns = Payouts.Listing("l1", "Scoops and Sips")
    private val chaska = Payouts.Listing("l2", "Chaska Club")
    private val zomato = Payouts.Terms(commissionPct = 21.5, feePerOrder = 7.25, feesOnGstPct = 5.0, adsPct = 5.0, adsOn = true, adsFrom = "20261124",
        adsPast = listOf(Payouts.AdRun("20260901", "20260930")))

    private fun setUpHere() {
        Offers.save(c, listOf(brownie, shake))
        Payouts.setListings(c, "SWIGGY", listOf(sns, chaska))
        Payouts.setPackingRules(c, rules)
        Payouts.setTerms(c, Payouts.Account("ZOMATO"), zomato)
        Payouts.setTerms(c, Payouts.Account("SWIGGY", chaska), Payouts.Terms(commissionPct = 24.0))
        Prefs.saveGst(c, Prefs.localShop(c).copy(legalName = "Punjabi Rasoi Foods", state = "Delhi", stateCode = "07", gstRate = 12.0, sac = "996332"))
        Logo.localFile(c).writeBytes(png(Color.BLACK))
    }

    private fun png(colour: Int): ByteArray = ByteArrayOutputStream().also {
        Bitmap.createBitmap(64, 32, Bitmap.Config.ARGB_8888).apply { eraseColor(colour) }.compress(Bitmap.CompressFormat.PNG, 100, it)
    }.toByteArray()

    private fun assertAllHere() {
        assertEquals(listOf(brownie, shake), Offers.all(c))
        assertEquals(listOf(sns, chaska), Payouts.listings(c, "SWIGGY"))
        assertEquals(rules, Payouts.packingRules(c))
        assertEquals(zomato, Payouts.terms(c, Payouts.Account("ZOMATO")))
        assertEquals(24.0, Payouts.terms(c, Payouts.Account("SWIGGY", chaska)).commissionPct, 0.0)
        val shop = Prefs.shop(c)
        assertEquals(listOf("Punjabi Rasoi Foods", "Delhi", "07", 12.0, "996332"), listOf(shop.legalName, shop.state, shop.stateCode, shop.gstRate, shop.sac))
        assertArrayEquals(png(Color.BLACK), File(shop.logoPath).readBytes())
    }

    @Test fun aNewlyPairedPhoneGetsEverythingWithoutTyping() {
        setUpHere()
        connect()
        assertEquals("offered, not sent on its own", Shared.Group.values().map { it to Shared.Ask.SHARE }, Shared.asks(c))
        assertTrue(Store.outbox(c, 100).isEmpty())
        assertAllHere()
        Shared.Group.values().forEach { Shared.upload(c, it) }
        assertTrue(Shared.asks(c).isEmpty())
        assertAllHere()
        val records = sent()

        wipe()
        connect(unlocked = false)
        receive(records)
        assertAllHere()
        assertTrue("nothing to ask", Shared.asks(c).isEmpty())
        assertTrue("nothing to send back", Store.outbox(c, 100).isEmpty())
    }

    @Test fun aPhoneWithItsOwnKeepsThemUntilSomeoneChooses() {
        setUpHere(); connect()
        Shared.Group.values().forEach { Shared.upload(c, it) }
        val records = sent()

        fun other() {
            wipe()
            Offers.save(c, listOf(shake.copy(id = "of_9", name = "Free lassi")))
            Payouts.setTerms(c, Payouts.Account("ZOMATO"), Payouts.Terms(commissionPct = 30.0))
            Prefs.saveGst(c, Prefs.localShop(c).copy(legalName = "Other Foods"))
            Logo.localFile(c).writeBytes(png(Color.RED))
            connect()
            receive(records)
        }
        other()
        assertEquals(Shared.Group.values().map { it to Shared.Ask.CHOOSE }, Shared.asks(c))
        assertEquals("Free lassi", Offers.all(c).single().name)
        assertEquals("Other Foods", Prefs.shop(c).legalName)
        assertArrayEquals(png(Color.RED), File(Prefs.shop(c).logoPath).readBytes())
        // An edit meanwhile stays on this phone.
        Payouts.setTerms(c, Payouts.Account("ZOMATO"), Payouts.Terms(commissionPct = 31.0))
        assertEquals(31.0, Payouts.terms(c, Payouts.Account("ZOMATO")).commissionPct, 0.0)
        assertTrue(Store.outbox(c, 100).isEmpty())
        Shared.Group.values().forEach { Shared.keepOutlets(c, it) }
        assertAllHere()
        assertTrue(Shared.asks(c).isEmpty())

        other()
        Shared.Group.values().forEach { Shared.upload(c, it) }
        assertEquals("Free lassi", Offers.all(c).single().name)
        assertEquals("the outlet's go everywhere", listOf("of_1", "of_2"), Store.outbox(c, 100).filter { it.kind == "offer" && it.deleted }.map { it.id }.sorted())
        assertTrue(Payouts.listings(c, "SWIGGY").isEmpty() && Payouts.packingRules(c).isEmpty())
        assertEquals(30.0, Payouts.terms(c, Payouts.Account("ZOMATO")).commissionPct, 0.0)
        assertEquals("Other Foods", Prefs.shop(c).legalName)
    }

    @Test fun theSameOffersTypedOnTwoPhonesAskNothing() {
        setUpHere(); connect()
        Shared.upload(c, Shared.Group.OFFERS)
        val records = sent()
        wipe()
        Offers.save(c, listOf(brownie.copy(id = "of_7"), shake.copy(id = "of_8")))
        connect(); receive(records)
        assertTrue(Shared.asks(c).isEmpty())
        assertEquals(listOf("of_1", "of_2"), Offers.all(c).map { it.id })
    }

    @Test fun changesAndRemovalsReachTheOtherPhones() {
        connect()
        Offers.save(c, listOf(brownie, shake))
        Logo.localFile(c).writeBytes(png(Color.BLACK)); Shared.upload(c, Shared.Group.LOGO)
        val first = sent()
        val before = Logo.path(c)
        Offers.save(c, listOf(shake.copy(active = true)))
        Shared.putLogo(c, png(Color.RED))
        assertNotEquals("a new picture isn't printed from the old one's cache", before, Logo.path(c))
        val second = sent()
        Logo.clear(c)
        assertEquals("", Logo.path(c))
        val third = sent()

        wipe(); connect(unlocked = false)
        receive(first); assertEquals(2, Offers.all(c).size)
        receive(second); assertEquals(listOf(shake.copy(active = true)), Offers.all(c))
        assertArrayEquals(png(Color.RED), File(Logo.path(c)).readBytes())
        receive(third); assertEquals("", Logo.path(c))
    }

    @Test fun leavingTheAccountKeepsWhatWasInUse() {
        setUpHere(); connect()
        Shared.Group.values().forEach { Shared.upload(c, it) }
        val records = sent()
        wipe(); connect(unlocked = false); receive(records)
        CloudSetup.disconnect(c)
        assertFalse(Cloud.connected(c))
        assertAllHere()
    }

    @Test fun anOutletWithoutPinsKeepsThemOnThePhone() {
        Cloud.saveMe(c, me)
        Offers.save(c, listOf(brownie))
        assertEquals(listOf(brownie), Offers.all(c))
        assertTrue(Store.outbox(c, 100).isEmpty() && Shared.asks(c).isEmpty())
    }

    @Test fun newTermsLeavePastWeeksAlone() {
        for (connected in listOf(false, true)) {
            wipe()
            if (connected) connect()
            val a = Payouts.Account("ZOMATO")
            val at = SimpleDateFormat("yyyyMMdd HH", Locale.US)
            for (d in listOf("20261124", "20261201", "20261208")) Sales.record(c, Sale(id = d, token = 1, time = at.parse("$d 13")!!.time, payment = "ONLINE", customer = "",
                uid = d, channel = "ZOMATO", lines = listOf(SaleLine("Waffle", 1000.0, 1))))
            fun commissions() = Payouts.weeks(c, a).sortedBy { it.start }.map { it.expected.commission }
            Payouts.setTerms(c, a, Payouts.Terms(commissionPct = 20.0, weekStart = Calendar.MONDAY))
            assertEquals(listOf(200.0, 200.0, 200.0), commissions())
            Payouts.setTerms(c, a, Payouts.Terms(commissionPct = 25.0), from = "20261207")
            assertEquals(listOf(200.0, 200.0, 250.0), commissions())
            // Correcting the latest changes only the weeks it covers; saved for the same week again, it replaces it.
            Payouts.setTerms(c, a, Payouts.Terms(commissionPct = 26.0))
            assertEquals(listOf(200.0, 200.0, 260.0), commissions())
            Payouts.setTerms(c, a, Payouts.Terms(commissionPct = 27.0), from = "20261207")
            assertEquals(listOf(200.0, 200.0, 270.0), commissions())
            assertEquals(listOf("00000000", "20261207"), Payouts.versions(c, a).map { it.from })
        }
    }

    @Test fun anOrderFromAPhoneWithItsOwnListingsGoesByTheRestaurantsName() {
        val listed = listOf(sns, chaska)
        fun order(id: String?, name: String?) = Sale(id = "1", token = 1, time = 1, payment = "ONLINE", customer = "", uid = "1", channel = "SWIGGY", listing = id,
            listingName = name, lines = emptyList())
        fun whose(s: Sale) = listed.single { Payouts.belongs(s, Payouts.Account("SWIGGY", it), listed) }
        assertEquals(chaska, whose(order("l2", "Chaska Club")))
        assertEquals("another phone's id", chaska, whose(order("lxyz", "chaska club")))
        assertEquals("before there were listings", sns, whose(order(null, null)))
        assertEquals("one since removed", sns, whose(order("gone", "Old name")))
    }
}
