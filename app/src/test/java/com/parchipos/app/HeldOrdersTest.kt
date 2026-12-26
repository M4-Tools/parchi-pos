package com.parchipos.app

import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import com.parchipos.app.access.Manager
import com.parchipos.app.access.Pin
import com.parchipos.app.access.Rules
import com.parchipos.app.data.Store
import com.parchipos.app.menu.Menu
import com.parchipos.app.menu.MenuItem
import com.parchipos.app.sales.Sales
import com.parchipos.app.sync.Cloud
import com.parchipos.app.sync.CloudSetup
import com.parchipos.app.tables.Tables
import com.parchipos.app.till.HeldOrders
import com.parchipos.app.till.OrderType
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

/** The order on the till outlives the app, and can wait on hold; add-ons have a button. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w393dp-h852dp")
class HeldOrdersTest {

    private lateinit var c: Context
    private lateinit var till: MainActivity
    private lateinit var screen: org.robolectric.android.controller.ActivityController<MainActivity>
    private val salt = "00112233445566778899aabbccddeeff"

    @Before fun setUp() {
        Store.closeForTests()
        c = RuntimeEnvironment.getApplication()
        c.deleteDatabase("parchi.db")
        c.getSharedPreferences("parchipos", Context.MODE_PRIVATE).edit().clear().commit()
        Manager.lock()
        ShadowAlertDialog.reset()
        Menu.replaceAll(c, listOf(MenuItem("itm_1", "Momos", 100.0, "Mains"), MenuItem("itm_2", "Shake", 80.0, "Drinks"), MenuItem("itm_3", "Extra cheese", 20.0, "Add-ons")))
    }

    @After fun tearDown() { Manager.lock(); Store.closeForTests() }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()
    /** A till started afresh, as after Android closed the app: nothing carried over but what is stored. */
    private fun start(i: Intent? = null) {
        screen = if (i == null) Robolectric.buildActivity(MainActivity::class.java) else Robolectric.buildActivity(MainActivity::class.java, i)
        till = screen.setup().get(); idle()
    }
    private fun view(id: Int): View = till.findViewById(id)
    private fun press(id: Int) { view(id).performClick(); idle() }
    private fun views(v: View): List<View> = listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { views(v.getChildAt(it)) } else emptyList()
    private fun dialog() = ShadowAlertDialog.getLatestAlertDialog() as AlertDialog
    private fun pick(i: Int) { shadowOf(dialog()).clickOnItem(i); idle() }
    private fun add(name: String) {
        var v: View? = views(view(R.id.itemGrid)).first { it is TextView && it.text.toString() == name }
        while (v != null && !v.hasOnClickListeners()) v = v.parent as? View
        v!!.performClick(); idle()
    }
    private fun lines() = views(view(R.id.cartLines)).filterIsInstance<TextView>().map { it.text.toString() }
    private fun bar() = till.findViewById<TextView>(R.id.cartBarTotal).text.toString()
    private fun hold() { press(R.id.btnCartMore); pick(0) }

    @Test fun anOrderIsStillThereAfterTheAppIsClosed() {
        start()
        add("Momos"); add("Momos"); add("Shake")
        till.findViewById<EditText>(R.id.customerPhone).setText("9876543210")
        till.findViewById<EditText>(R.id.customer).setText("Ravi")
        press(R.id.typeDineIn); press(R.id.payUpi)
        screen.pause()
        start()
        assertEquals("3 items · ₹280", bar())
        press(R.id.btnSave)
        val s = Sales.all(c).single()
        assertEquals(listOf("Momos" to 2, "Shake" to 1), s.lines.map { it.name to it.qty })
        assertEquals(listOf("itm_1", "itm_2"), s.lines.map { it.itemId })
        assertEquals(listOf("Ravi", "9876543210", "UPI", OrderType.DINE_IN), listOf(s.customer, s.customerPhone, s.payment, s.orderType))
        // Billed: it does not come back a second time.
        start()
        assertFalse(view(R.id.cartCard).isShown)
        assertNull(HeldOrders.current(c))
    }

    @Test fun anOldOrderIsNotBroughtBack() {
        start(); add("Momos")
        Store.put(c, "till.order", JSONObject(Store.get(c, "till.order")!!).put("at", System.currentTimeMillis() - 13 * 3600_000L).toString())
        start()
        assertFalse(view(R.id.cartCard).isShown)
    }

    @Test fun anOrderWaitsOnHoldAndChangesPlacesWithAnother() {
        start()
        assertFalse(view(R.id.btnHeld).isShown)
        add("Momos"); press(R.id.cartBar)
        hold()
        assertFalse(view(R.id.cartCard).isShown)
        assertEquals("1 order on hold: open", (view(R.id.btnHeld) as Button).text.toString())
        add("Shake")
        // It is on the device, not in memory.
        start()
        assertEquals("1 item · ₹80", bar())
        press(R.id.btnHeld); pick(0)
        assertEquals("1 item · ₹100", bar())
        assertTrue(view(R.id.cartLines).isShown)
        assertEquals("Shake", HeldOrders.all(c).single().order.getJSONArray("lines").getJSONObject(0).getString("name"))
        press(R.id.btnSave)
        press(R.id.btnHeld); pick(0)
        press(R.id.btnSave)
        assertEquals(setOf(100.0, 80.0), Sales.all(c).map { it.total }.toSet())
        assertFalse(view(R.id.btnHeld).isShown)
    }

    private fun connect() {
        Cloud.saveMe(c, Cloud.Me("https://cloud.test", "dev_me", "pk_acc_x_key", "acc_x", "Shop", "out_1", "Main", "A", "Counter", 1))
        Store.put(c, "cloud.windowDone", "1")
        Store.saveRecord(c, Store.Rec("staff", "usr_1", JSONObject().put("name", "Asha").put("role", "owner").put("active", true)
            .put("outletIds", JSONArray()).put("pinSalt", salt).put("pinVerifier", Pin.verifier(Pin.key("2468", salt))), seq = 1))
        Store.saveRecord(c, Store.Rec("rules", "rules", JSONObject().put(Rules.OPEN_ITEMS, "manager"), seq = 2))
    }

    @Test fun whatAPinAllowedIsAskedForAgainAndNeverStored() {
        connect()
        val key = Pin.key("2468", salt)
        Manager.begin(CloudSetup.staff(c).single(), key)
        start()
        press(R.id.btnCustom)
        val form = dialog()
        form.findViewById<EditText>(R.id.lineName).setText("Birthday cake")
        form.findViewById<EditText>(R.id.linePrice).setText("500")
        form.getButton(AlertDialog.BUTTON_POSITIVE).performClick(); idle()
        assertEquals("1 item · ₹500", bar())
        assertFalse(Store.get(c, "till.order")!!.contains(key))
        Manager.lock()
        start()
        ShadowAlertDialog.reset()
        press(R.id.cartBar); press(R.id.btnSave)
        assertTrue("no bill without the PIN", Sales.all(c).isEmpty())
        assertTrue(views(dialog().window!!.decorView).any { it is EditText && it.hint == c.getString(R.string.hint_pin) })
        dialog().dismiss()
        Manager.begin(CloudSetup.staff(c).single(), key)
        press(R.id.btnSave)
        assertEquals(1, Sales.all(c).single().approvals.size)
    }

    @Test fun aTablesRoundComesBackWithItsTableOnly() {
        connect()
        fun table(id: String, name: String) = Store.saveRecord(c, Store.Rec("table", id,
            JSONObject().put("name", name).put("area", "Inside").put("seats", 4).put("sort", 1).put("active", true), outletId = "out_1", seq = 3))
        table("t1", "T1"); table("t2", "T2")
        val (t1, t2) = Tables.tables(c).let { l -> l.first { it.id == "t1" } to l.first { it.id == "t2" } }
        start(MainActivity.forTable(c, t1, null, 2))
        add("Momos")
        // Another table is opened: the first one's round is not put on it.
        start(MainActivity.forTable(c, t2, null, 2))
        assertFalse(view(R.id.cartCard).isShown)
        // Its own table again, or the app itself: the round is back.
        start(MainActivity.forTable(c, t1, null, 2)); add("Shake")
        start()
        assertTrue(till.findViewById<TextView>(R.id.tableTitle).let { it.isShown && it.text.contains("T1") })
        assertEquals("2 items · ₹180", bar())
        assertFalse(view(R.id.btnHeld).isShown)
    }

    @Test fun aCounterOrderWaitsOnHoldWhenATableIsOpenedAfterARestart() {
        connect()
        Store.saveRecord(c, Store.Rec("table", "t1", JSONObject().put("name", "T1").put("area", "Inside").put("seats", 4).put("sort", 1).put("active", true), outletId = "out_1", seq = 3))
        start(); add("Momos")
        start(MainActivity.forTable(c, Tables.tables(c).single(), null, 2))
        assertFalse(view(R.id.cartCard).isShown)
        assertEquals("Momos", HeldOrders.all(c).single().order.getJSONArray("lines").getJSONObject(0).getString("name"))
    }

    @Test fun addOnsHaveAButtonThatAsksForTheItem() {
        start()
        add("Momos"); add("Shake"); press(R.id.cartBar)
        fun addOn() { views(view(R.id.cartLines)).first { it is Button && it.text.toString() == "+ Add-on" }.performClick(); idle() }
        addOn(); pick(1) // the last added comes first, so the second is Momos
        pick(0)
        assertEquals(listOf("Momos", "+ Extra cheese", "Shake"), lines().filter { it in setOf("Momos", "+ Extra cheese", "Shake") })
        // Not offered where the menu has none.
        Menu.replaceAll(c, listOf(MenuItem("itm_1", "Momos", 100.0, "Mains")))
        start()
        assertFalse(lines().contains("+ Add-on"))
    }
}
