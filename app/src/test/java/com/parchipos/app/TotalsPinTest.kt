package com.parchipos.app

import android.app.Activity
import android.content.Context
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import com.parchipos.app.access.AppLock
import com.parchipos.app.access.Manager
import com.parchipos.app.access.Pin
import com.parchipos.app.access.Rules
import com.parchipos.app.customers.CustomersActivity
import com.parchipos.app.data.Store
import com.parchipos.app.sales.ReportsActivity
import com.parchipos.app.sales.Sale
import com.parchipos.app.sales.SaleLine
import com.parchipos.app.sales.Sales
import com.parchipos.app.sales.SalesActivity
import com.parchipos.app.sales.Summary
import com.parchipos.app.sales.Till
import com.parchipos.app.stock.Bom
import com.parchipos.app.stock.Suppliers
import com.parchipos.app.sync.Cloud
import com.parchipos.app.sync.CloudSetup
import com.parchipos.app.tables.Kds
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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
import org.robolectric.shadows.ShadowAlertDialog

/** "Staff see totals" off keeps them off every screen, and the screens agree on the figures they do show. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w393dp-h852dp")
class TotalsPinTest {

    private lateinit var c: Context
    private val day = Bom.dayOf(System.currentTimeMillis())
    private val salt = "00112233445566778899aabbccddeeff"

    @Before fun setUp() {
        Store.closeForTests()
        c = RuntimeEnvironment.getApplication()
        c.deleteDatabase("parchi.db")
        c.getSharedPreferences("parchipos", Context.MODE_PRIVATE).edit().clear().commit()
        Manager.lock()
        AppLock.reset()
        ShadowAlertDialog.reset()
    }

    @After fun tearDown() {
        Manager.lock()
        Store.closeForTests()
    }

    private fun hideTotals() {
        Cloud.saveMe(c, Cloud.Me("https://cloud.test", "dev_me", "pk_acc_x_key", "acc_x", "Shop", "out_1", "Main", "A", "Counter", 1))
        Store.saveRecord(c, Store.Rec("staff", "usr_1", JSONObject().put("name", "Asha").put("role", "owner").put("active", true)
            .put("outletIds", JSONArray()).put("pinSalt", salt).put("pinVerifier", Pin.verifier(Pin.key("2468", salt))), seq = 1))
        Store.saveRecord(c, Store.Rec("rules", "rules", JSONObject().put(Rules.STAFF_SEES_TOTALS, "manager"), seq = 2))
    }

    private fun unlock() = Manager.begin(CloudSetup.staff(c).single(), Pin.key("2468", salt))

    private fun bill(uid: String, payment: String = "CASH", price: Double = 777.0) =
        Sales.record(c, Sale(id = uid, token = 1, time = System.currentTimeMillis(), payment = payment, customer = "Ravi", uid = uid, customerPhone = "9000000001",
            lines = listOf(SaleLine("Momos", price, 1))))

    private fun texts(v: View): List<String> = (if (v is TextView && v.isShown) listOf(v.text.toString()) else emptyList()) +
        if (v is ViewGroup) (0 until v.childCount).flatMap { texts(v.getChildAt(it)) } else emptyList()

    private fun <T : Activity> open(type: Class<T>, until: String): Pair<T, List<String>> {
        val a = Robolectric.buildActivity(type).setup().get()
        var seen = texts(a.window.decorView)
        // Reports works its figures out on another thread.
        for (i in 1..100) {
            if (seen.any { it.contains(until) }) break
            Thread.sleep(20)
            shadowOf(Looper.getMainLooper()).idle()
            seen = texts(a.window.decorView)
        }
        return a to seen
    }

    @Test fun reportsAndCustomersAskForAPinWhenTotalsAreHidden() {
        hideTotals()
        bill("a")
        val unlockLabel = c.getString(R.string.btn_unlock)
        for (screen in listOf(ReportsActivity::class.java, CustomersActivity::class.java)) {
            val (_, seen) = open(screen, unlockLabel)
            assertTrue("$screen has no way in: $seen", unlockLabel in seen)
            assertTrue("$screen shows figures: $seen", seen.none { it.contains("777") || it.contains("9000000001") || it.contains("CSV") || it.startsWith("⤓") })
        }
        unlock()
        assertTrue(open(ReportsActivity::class.java, "₹777").second.contains("₹777"))
        assertTrue(open(CustomersActivity::class.java, "9000000001").second.any { it.contains("9000000001") })
    }

    @Test fun salesKeepsTheDrawerAndTheSheetsForTheManagerToo() {
        hideTotals()
        bill("a")
        Till.open(c, day, 500.0, "Asha")
        val (a, seen) = open(SalesActivity::class.java, c.getString(R.string.totals_hidden))
        assertTrue(seen.contains(c.getString(R.string.btn_close_till)))
        assertFalse("the till card gives the day's cash away: $seen", seen.any { it.contains("₹1,277") || it == "+₹777" || it == "₹500" })
        for (b in listOf(R.id.btnExportDay, R.id.btnExportAll)) {
            ShadowAlertDialog.reset()
            a.findViewById<View>(b).performClick()
            assertNull("saved without a PIN", shadowOf(a).nextStartedActivityForResult)
            assertNotNull("no PIN asked", ShadowAlertDialog.getLatestAlertDialog())
        }
    }

    @Test fun customersNumbersAreSavedOnlyWithAPin() {
        hideTotals()
        Store.saveRecord(c, Store.Rec("rules", "rules", JSONObject().put(Rules.STAFF_SEES_TOTALS, "allow"), seq = 3))
        bill("a")
        val (a, seen) = open(CustomersActivity::class.java, "9000000001")
        assertTrue(seen.any { it.contains("9000000001") })
        fun save() = Manager.forContacts(a) { a.setTitle("saved") }
        save()
        assertFalse(a.title == "saved")
        assertNotNull(ShadowAlertDialog.getLatestAlertDialog())
        unlock(); save()
        assertEquals("saved", a.title)
    }

    @Test fun salesAndTheTillShowOneCashFigure() {
        bill("a", price = 950.0)
        val amul = Suppliers.ensure(c, "Amul dairy")!!
        Suppliers.pay(c, amul.id, day, 200.0, Suppliers.CASH, "")
        Till.open(c, day, 500.0, "")
        assertEquals(1250.0, Till.drawer(c, day), 0.001)
        val (_, seen) = open(SalesActivity::class.java, "₹1,250")
        val shown = listOf(R.string.sum_cash_in_hand, R.string.till_expected).map { seen[seen.indexOf(c.getString(it)) + 1] }
        assertEquals(listOf("₹1,250", "₹1,250"), shown)
        val text = Summary.text("Shop", System.currentTimeMillis(), Sales.forDay(c, day), emptyList(),
            opening = 500.0, suppliers = 200.0, drawer = Till.drawer(c, day))
        assertTrue(text, text.contains("Cash in hand: ₹1250") && text.contains("Opening cash: ₹500") && text.contains("Paid to suppliers in cash: ₹200"))
    }

    @Test fun lateOrdersAreCountedTheSameEverywhere() {
        val now = Cloud.now(c)
        fun ticket(sent: Long, ready: Long?) = Kds.Ticket("t", "A1", "", sent, emptyList(), "", if (ready != null) Kds.READY else Kds.PENDING, null, ready)
        val noon = java.util.Calendar.getInstance().apply { timeInMillis = now; set(java.util.Calendar.HOUR_OF_DAY, 12) }.timeInMillis
        val min = 60_000L
        assertTrue("open and past the target", ticket(noon - 20 * min, null).late(15, noon))
        assertFalse("open, still in time", ticket(noon - 10 * min, null).late(15, noon))
        assertTrue("ready, but late", ticket(noon - 60 * min, noon - 40 * min).late(15, noon))
        assertFalse("ready in time, long ago", ticket(noon - 60 * min, noon - 50 * min).late(15, noon))
        assertFalse("yesterday's, never marked", ticket(noon - 24 * 60 * min, null).late(15, noon))
    }

    @Test fun aSuppliersGstinIsBlankOrFifteenCharacters() {
        assertTrue(Suppliers.gstinOk(""))
        assertTrue(Suppliers.gstinOk(" 09abcde1234f 1z5 "))
        assertFalse(Suppliers.gstinOk("09ABCDE1234F1Z55"))
        assertFalse(Suppliers.gstinOk("09ABCDE"))
        assertFalse(Suppliers.gstinOk("GSTIN:09ABCDE12"))
        val s = Suppliers.ensure(c, "Amul dairy")!!
        Suppliers.saveSupplier(c, s.copy(gstin = "09abcde1234f 1z5"))
        assertEquals("09ABCDE1234F1Z5", Suppliers.get(c, s.id)!!.gstin)
    }
}
