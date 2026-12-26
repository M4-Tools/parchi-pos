package com.parchipos.app

import android.content.Context
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import com.parchipos.app.customers.LedgerActivity
import com.parchipos.app.data.Store
import com.parchipos.app.menu.MenuActivity
import com.parchipos.app.sales.CREDIT
import com.parchipos.app.sales.Sale
import com.parchipos.app.sales.SaleLine
import com.parchipos.app.sales.SalesActivity
import com.parchipos.app.sync.Cloud
import com.parchipos.app.sync.CloudApi
import com.parchipos.app.sync.Src
import com.parchipos.app.sync.SyncEngine
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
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
 * Sales, Dues and Menu stay open on a counter all day: what other devices and
 * the portal do has to show there as it arrives, not only when the screen is
 * opened again. A sync that brings nothing new leaves them alone.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LiveScreensTest {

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
        Store.saveRecord(c, Store.Rec("outlet", me.outletId, JSONObject().put("name", "Main"), outletId = me.outletId, seq = 1))
        Store.saveRecord(c, Store.Rec("menuItem", "itm_tea", JSONObject().put("name", "Masala Chai").put("price", 2000).put("sort", 1), seq = 2))
    }

    @After fun tearDown() {
        CloudApi.transport = CloudApi.Http
        Store.closeForTests()
    }

    private fun idle() = repeat(5) { shadowOf(Looper.getMainLooper()).idle() }

    private fun texts(v: View): List<String> = when (v) {
        is TextView -> listOf(v.text.toString())
        is ViewGroup -> (0 until v.childCount).flatMap { texts(v.getChildAt(it)) }
        else -> emptyList()
    }

    /** Another device's bill, as a sync or the live socket stores it. */
    private fun arrives(uid: String, customer: String = "", payment: String = "CASH", seq: Long) {
        val now = System.currentTimeMillis()
        Store.saveBill(c, Sale(id = "B$seq", token = seq.toInt(), time = now, letter = "A", lines = listOf(SaleLine("Masala Chai", 20.0, 3)),
            payment = payment, customer = customer, uid = uid, updatedAt = now, deviceId = "dev_window", origin = "Window"), dirty = false, src = Src.CLOUD)
        Store.markSent(c, "bill", uid, now, seq)
        SyncEngine.changed()
        idle()
    }

    @Test fun salesShowsAnotherDevicesBillWhileOpen() {
        val sales = Robolectric.buildActivity(SalesActivity::class.java).setup().get()
        idle()
        val bills = sales.findViewById<LinearLayout>(R.id.billList)
        assertFalse(texts(bills).contains("#A10"))

        arrives("bill_w1", seq = 10)
        assertTrue(texts(bills).toString(), texts(bills).contains("#A10"))
        assertTrue(texts(sales.findViewById(R.id.dayTotal)).contains("₹60"))

        // A sync with nothing new: the same views stay, so nothing jumps under a finger.
        val first = bills.getChildAt(0)
        SyncEngine.changed()
        idle()
        assertSame(first, bills.getChildAt(0))
    }

    @Test fun duesShowsACreditBillFromAnotherDeviceWhileOpen() {
        val dues = Robolectric.buildActivity(LedgerActivity::class.java).setup().get()
        idle()
        val root = dues.window.decorView
        assertFalse(texts(root).any { it.contains("Ramesh") })

        arrives("bill_w2", customer = "Ramesh", payment = CREDIT, seq = 11)
        assertTrue(texts(root).toString(), texts(root).any { it.contains("Ramesh") })
    }

    @Test fun menuShowsAPortalEditWhileOpen() {
        val menu = Robolectric.buildActivity(MenuActivity::class.java).setup().get()
        idle()
        val root = menu.window.decorView
        assertFalse(texts(root).any { it.contains("Paan Shot") })

        Store.saveRecord(c, Store.Rec("menuItem", "itm_momo", JSONObject().put("name", "Paan Shot").put("price", 4000).put("sort", 2), seq = 12))
        SyncEngine.changed()
        idle()
        assertTrue(texts(root).any { it.contains("Paan Shot") })
    }
}
