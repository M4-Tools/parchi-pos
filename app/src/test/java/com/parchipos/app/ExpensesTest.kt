package com.parchipos.app

import android.content.Context
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import com.parchipos.app.data.Store
import com.parchipos.app.sales.Expenses
import com.parchipos.app.sales.Sale
import com.parchipos.app.sales.SaleLine
import com.parchipos.app.sales.Sales
import com.parchipos.app.sales.SalesActivity
import com.parchipos.app.sales.Summary
import com.parchipos.app.sync.Cloud
import com.parchipos.app.sync.CloudApi
import com.parchipos.app.sync.CloudSetup
import com.parchipos.app.sync.SyncEngine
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
 * Daily expenses (plan §16): recorded on the device, voided not edited, sent
 * up with the outbox, kept as the device's own across connect and disconnect,
 * and taken out of the cash in hand.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ExpensesTest {

    private lateinit var c: Context
    private val me = Cloud.Me("https://cloud.test", "dev_counter", "pk_acc_x_key", "acc_x", "Scoops and Sips", "out_main", "Main", "B", "Galla", 1)
    private val pushed = ArrayList<JSONObject>()

    @Before fun setUp() {
        Store.closeForTests()
        c = RuntimeEnvironment.getApplication()
        c.filesDir.listFiles()?.forEach { it.deleteRecursively() }
        c.deleteDatabase("parchi.db")
        c.getSharedPreferences("parchipos", Context.MODE_PRIVATE).edit().clear().commit()
        pushed.clear()
        CloudApi.transport = object : CloudApi.Transport {
            override fun request(method: String, url: String, bearer: String?, body: String?): Pair<Int, String> {
                val msgs = JSONObject(body ?: "{}").optJSONArray("messages") ?: JSONArray()
                val changes = (0 until msgs.length()).map { msgs.getJSONObject(it) }.firstOrNull { it.optString("type") == "push" }?.getJSONArray("changes") ?: JSONArray()
                for (i in 0 until changes.length()) pushed += changes.getJSONObject(i)
                val acks = JSONArray().apply { for (i in 0 until changes.length()) changes.getJSONObject(i).let { put(JSONObject().put("kind", it.getString("kind")).put("id",
                    it.getString("id")).put("seq", 100 + i)) } }
                return 200 to JSONObject().put("protocol", 1).put("messages", JSONArray()
                    .put(JSONObject().put("type", "hello").put("serverTime", System.currentTimeMillis()).put("invoiceSerials", JSONObject()))
                    .put(JSONObject().put("type", "ack").put("results", acks))
                    .put(JSONObject().put("type", "changes").put("records", JSONArray()).put("last", 5).put("more", false))).toString()
            }
        }
    }

    @After fun tearDown() {
        CloudApi.transport = CloudApi.Http
        Store.closeForTests()
    }

    private val today get() = Expenses.dayOf(System.currentTimeMillis())

    @Test fun recordedOnAStandaloneDeviceThenUploadedOnConnect() {
        // Before Parchi Cloud: kept here, nobody's device id yet.
        val e = Expenses.add(c, today, 350.0, "Milk & dairy", Expenses.CASH, "Amul, 10 L")
        assertNull(e.deviceId)
        assertEquals(listOf("Milk & dairy"), Expenses.forDay(c, today).map { it.category })
        assertEquals("Milk & dairy", Expenses.categories(c).first())

        // Connecting stamps it as this device's, and it goes up with the outbox.
        Store.tx(c) { Cloud.saveMe(c, me); CloudSetup.prepare(c, me) }
        Store.put(c, "cloud.windowDone", "1")
        val stamped = Store.record(c, "expense", e.id)!!
        assertEquals(me.deviceId, stamped.data.getString("deviceId"))
        assertEquals(me.outletId, stamped.outletId)
        SyncEngine.runOnce(c)
        val sent = pushed.single { it.getString("kind") == "expense" }
        assertEquals(35000, sent.getJSONObject("data").getInt("amount"))
        assertEquals("CASH", sent.getJSONObject("data").getString("paidFrom"))
        assertTrue(sent.getJSONObject("fieldTimes").has("void"))
        assertTrue(!Store.record(c, "expense", e.id)!!.dirty)
    }

    @Test fun voidedNotEditedAndTakenOutOfTheTotals() {
        Store.tx(c) { Cloud.saveMe(c, me) }
        val milk = Expenses.add(c, today, 350.0, "Milk & dairy", Expenses.CASH, "")
        Expenses.add(c, today, 120.0, "Gas", Expenses.UPI, "")
        Expenses.add(c, today, 500.0, "Repairs", Expenses.OWNER, "plumber")
        assertEquals(Expenses.Totals(350.0, 120.0, 500.0, 3), Expenses.totals(Expenses.forDay(c, today)))

        Expenses.void(c, milk.id, "wrong amount")
        val voided = Expenses.forDay(c, today).first { it.id == milk.id }
        assertTrue(voided.voided)
        assertEquals("wrong amount", voided.voidReason)
        assertEquals(Expenses.Totals(0.0, 120.0, 500.0, 2), Expenses.totals(Expenses.forDay(c, today)))
    }

    @Test fun disconnectingKeepsOnlyThisDevicesOwn() {
        Store.tx(c) { Cloud.saveMe(c, me) }
        val own = Expenses.add(c, today, 80.0, "Ice", Expenses.CASH, "")
        // Another device's, as a pull brings it.
        SyncEngine.applyRecord(c, me, JSONObject().put("kind", "expense").put("id", "exp_other").put("outletId", me.outletId).put("seq", 7)
            .put("updatedAt", 1L).put("deleted", false).put("byDevice", "dev_tab")
            .put("data", JSONObject().put("day", today).put("time", 1L).put("deviceId", "dev_tab").put("origin", "Tab").put("amount", 6000).put("category", "Gas").put("paidFrom", "CASH")))
        assertEquals(2, Expenses.forDay(c, today).size)

        CloudSetup.disconnect(c)
        val left = Expenses.forDay(c, today)
        assertEquals(listOf(own.id), left.map { it.id })
        assertNull(left.single().deviceId) // its own again, until it connects somewhere
    }

    @Test fun salesShowsCashInHandLessCashExpenses() {
        val now = System.currentTimeMillis()
        Sales.record(c, Sale(id = Sales.billId(now, "", 1), token = 1, time = now, lines = listOf(SaleLine("Chai", 500.0, 2)), payment = "CASH", customer = ""))
        Expenses.add(c, today, 350.0, "Milk & dairy", Expenses.CASH, "")
        Expenses.add(c, today, 100.0, "Transport", Expenses.OWNER, "")

        val screen = Robolectric.buildActivity(SalesActivity::class.java).setup().get()
        repeat(5) { shadowOf(Looper.getMainLooper()).idle() }
        // The summary's label / figure rows.
        val rows = texts(screen.findViewById<ViewGroup>(R.id.daySummary)).zipWithNext()
        assertTrue(rows.toString(), rows.containsAll(listOf("Cash in hand" to "₹650", "Spent" to "₹450", "Sales after expenses" to "₹550")))
        assertEquals("₹450", screen.findViewById<TextView>(R.id.expensesTotal).text.toString())
        val expenseRows = screen.findViewById<ViewGroup>(R.id.expenseList)
        assertEquals(2, expenseRows.childCount)
        assertTrue(texts(expenseRows).any { it == "Milk & dairy" })

        val summary = Summary.text("Scoops and Sips", now, Sales.forDay(c, today), emptyList(), Expenses.forDay(c, today))
        assertTrue(summary, summary.contains("Expenses: ₹450 (cash ₹350)"))
        assertTrue(summary, summary.contains("Cash in hand: ₹650"))
        assertTrue(summary, summary.contains("Sales after expenses: ₹550"))
    }

    private fun texts(v: View): List<String> = when (v) {
        is TextView -> listOf(v.text.toString())
        is ViewGroup -> (0 until v.childCount).flatMap { texts(v.getChildAt(it)) }
        else -> emptyList()
    }
}
