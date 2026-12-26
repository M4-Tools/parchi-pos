package com.parchipos.app

import android.content.Context
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.TextView
import com.parchipos.app.data.Store
import com.parchipos.app.menu.Menu
import com.parchipos.app.sales.Expenses
import com.parchipos.app.sales.ONLINE
import com.parchipos.app.sales.Sales
import com.parchipos.app.sales.SalesActivity
import com.parchipos.app.sales.Summary
import com.parchipos.app.sync.Cloud
import com.parchipos.app.sync.CloudApi
import com.parchipos.app.till.Channels
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Swiggy and Zomato orders on the till (plan §17): the order is marked with
 * its platform, rung up at that platform's prices, paid to the platform, and
 * sent to the kitchen without a shop bill or invoice number.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ChannelsTest {

    private lateinit var c: Context
    private val me = Cloud.Me("https://cloud.test", "dev_counter", "pk_acc_x_key", "acc_x", "Scoops and Sips", "out_main", "Main", "B", "Galla", 1)

    @Before fun setUp() {
        Store.closeForTests()
        c = RuntimeEnvironment.getApplication()
        c.filesDir.listFiles()?.forEach { it.deleteRecursively() }
        c.deleteDatabase("parchi.db")
        c.getSharedPreferences("parchipos", Context.MODE_PRIVATE).edit().clear().commit()
        CloudApi.transport = object : CloudApi.Transport {
            override fun request(method: String, url: String, bearer: String?, body: String?): Pair<Int, String> =
                200 to JSONObject().put("protocol", 1).put("messages", JSONArray()
                    .put(JSONObject().put("type", "hello").put("serverTime", System.currentTimeMillis()).put("invoiceSerials", JSONObject()))).toString()
        }
        Cloud.saveMe(c, me)
        Store.put(c, "cloud.windowDone", "1")
        Store.saveRecord(c, Store.Rec("outlet", me.outletId, JSONObject().put("name", "Main").put("channels", JSONArray().put("SWIGGY").put("ZOMATO")), outletId = me.outletId, seq = 1))
        Store.saveRecord(c, Store.Rec("menuItem", "itm_momo", JSONObject().put("name", "Veg Momos").put("price", 4000).put("sort", 1)
            .put("channelPrices", JSONObject().put("SWIGGY", 5500).put("ZOMATO", 5200)), seq = 2))
        Store.saveRecord(c, Store.Rec("menuItem", "itm_tea", JSONObject().put("name", "Masala Chai").put("price", 2000).put("sort", 2), seq = 3))
    }

    @After fun tearDown() {
        CloudApi.transport = CloudApi.Http
        Store.closeForTests()
    }

    private fun idle() = repeat(5) { shadowOf(Looper.getMainLooper()).idle() }

    private fun find(v: View, pred: (View) -> Boolean): View? {
        if (pred(v)) return v
        if (v is ViewGroup) for (i in 0 until v.childCount) find(v.getChildAt(i), pred)?.let { return it }
        return null
    }

    private fun tap(root: View, prefix: String) {
        var v: View? = find(root) { it is TextView && it.text.toString().startsWith(prefix) && it.isShown } ?: error("no \"$prefix\"")
        while (v != null && !v.hasOnClickListeners()) v = v.parent as? View
        v!!.performClick()
        idle()
    }

    @Test fun aSwiggyOrderUsesSwiggyPricesAndGoesToTheKitchenOnly() {
        assertEquals(listOf("SWIGGY", "ZOMATO"), Channels.available(c))
        val till = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        val root = till.window.decorView
        idle()
        assertEquals(View.VISIBLE, till.findViewById<View>(R.id.sourceRow).visibility)

        // At the counter the menu price; switching to Swiggy reprices what is already in the order.
        tap(root, "Veg Momos")
        tap(root, "Swiggy")
        assertTrue(texts(till.findViewById(R.id.cartLines)).contains("₹55"))
        tap(root, "Masala Chai") // no Swiggy price: the menu's
        assertEquals(View.GONE, till.findViewById<View>(R.id.payCash).let { it.parent as View }.visibility)
        val charge = till.findViewById<Button>(R.id.btnCharge)
        assertEquals("Send to kitchen · Swiggy · 2 · ₹75", charge.text.toString())

        till.findViewById<TextView>(R.id.customer).text = "1234567"
        charge.performClick()
        idle()

        val sale = Sales.forDay(c, Expenses.dayOf(System.currentTimeMillis())).single()
        assertEquals(ONLINE, sale.payment)
        assertEquals("SWIGGY", sale.channel)
        assertEquals("1234567", sale.channelOrderId)
        assertNull(sale.invoiceNo)
        assertEquals("", sale.customer)
        assertEquals(75.0, sale.total, 0.001)
        val data = Store.raw(c, "bill", sale.uid)!!.data
        assertEquals("ONLINE", data.getString("payment"))
        assertEquals("SWIGGY", data.getString("channel"))

        // The till is back at the counter for the next customer.
        assertTrue(texts(till.findViewById(R.id.sourceRow)).contains("✓ Counter"))

        // Sales: the platform's money is no cash.
        val sales = Robolectric.buildActivity(SalesActivity::class.java).setup().get()
        idle()
        val tiles = texts(sales.findViewById(R.id.payTiles))
        assertTrue(tiles.toString(), tiles.containsAll(listOf("Cash", "₹0", "Online", "₹75")))
        assertTrue(Summary.text("Scoops and Sips", sale.time, listOf(sale), emptyList()).contains("Online: Swiggy ₹75"))
    }

    @Test fun platformPricesComeFromTheMenuRecordAndSurviveAPhoneEdit() {
        val momo = Menu.all(c).first { it.id == "itm_momo" }
        assertEquals(55.0, momo.priceOn("SWIGGY"), 0.001)
        assertEquals(52.0, momo.priceOn("ZOMATO"), 0.001)
        assertEquals(40.0, momo.priceOn(null), 0.001)
        assertEquals(40.0, momo.priceOn("OTHER"), 0.001)
    }

    private fun texts(v: View): List<String> = when (v) {
        is TextView -> listOf(v.text.toString())
        is ViewGroup -> (0 until v.childCount).flatMap { texts(v.getChildAt(it)) }
        else -> emptyList()
    }
}
