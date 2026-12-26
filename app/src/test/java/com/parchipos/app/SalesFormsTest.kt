package com.parchipos.app

import android.app.AlertDialog
import android.content.Context
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import com.parchipos.app.access.AppLock
import com.parchipos.app.access.Manager
import com.parchipos.app.access.Pin
import com.parchipos.app.access.Rules
import com.parchipos.app.data.Store
import com.parchipos.app.menu.Menu
import com.parchipos.app.sales.Expenses
import com.parchipos.app.sales.SalesActivity
import com.parchipos.app.sales.Till
import com.parchipos.app.sales.Wastage
import com.parchipos.app.sync.Cloud
import com.parchipos.app.sync.CloudSetup
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** The till, expenses and wastage on the Sales screen, filled in as staff fill them in. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SalesFormsTest {

    private lateinit var c: Context
    private lateinit var a: SalesActivity
    private val day = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())

    @Before fun open() {
        Store.closeForTests()
        c = RuntimeEnvironment.getApplication()
        c.deleteDatabase("parchi.db")
        c.getSharedPreferences("parchipos", Context.MODE_PRIVATE).edit().clear().commit()
        Manager.lock()
        AppLock.reset()
        ShadowAlertDialog.reset()
        a = Robolectric.buildActivity(SalesActivity::class.java).setup().get()
        idle()
    }

    @After fun tearDown() {
        Manager.lock()
        Store.closeForTests()
    }

    private fun idle() = repeat(5) { shadowOf(Looper.getMainLooper()).idle() }

    private fun views(v: View): List<View> = listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { views(v.getChildAt(it)) } else emptyList()
    private fun texts(v: View) = views(v).filterIsInstance<TextView>().map { it.text.toString() }

    private fun tap(within: View, label: String) {
        views(within).filterIsInstance<TextView>().first { it.text.toString() == label }.performClick()
        idle()
    }

    private fun dialog(): AlertDialog = ShadowAlertDialog.getLatestAlertDialog()
    private fun form(): View = dialog().window!!.decorView
    private fun fields() = views(form()).filterIsInstance<EditText>()
    private fun ok() { dialog().getButton(AlertDialog.BUTTON_POSITIVE).performClick(); idle() }
    private fun s(id: Int) = c.getString(id)

    @Test fun theTillIsOpenedClosedShortAndReopened() {
        val card = a.findViewById<ViewGroup>(R.id.tillCard)
        tap(card, s(R.string.btn_open_till))
        fields().first().setText("500")
        ok()
        assertEquals(500.0, Till.get(c, day)!!.opening, 0.001)
        assertTrue(texts(card).toString(), "₹500" in texts(card))

        tap(card, s(R.string.btn_close_till))
        assertFalse("the count comes before what is expected", texts(form()).any { "500" in it })
        ok()
        assertNotNull("closed without a count", fields().first().error)
        assertFalse(Till.get(c, day)!!.closed)
        fields()[0].setText("450")
        fields()[1].setText("Change given")
        ok()
        val closed = Till.get(c, day)!!
        assertEquals(listOf(450.0, -50.0, "Change given"), listOf(closed.counted, closed.difference, closed.note))
        assertTrue(texts(card).toString(), c.getString(R.string.till_short, "₹50") in texts(card))

        tap(card, s(R.string.btn_reopen_till))
        assertFalse(Till.get(c, day)!!.closed)
        assertNotNull(views(card).filterIsInstance<Button>().find { it.text == s(R.string.btn_close_till) })
    }

    @Test fun anExpenseIsRecordedThenVoidedWithAReason() {
        a.findViewById<View>(R.id.btnAddExpense).performClick(); idle()
        ok()
        assertNotNull(fields()[0].error)
        tap(form(), "₹200")
        ok()
        assertNotNull(fields()[1].error)
        tap(form(), s(R.string.expense_upi))
        fields()[1].setText("Gas")
        fields()[2].setText("Two cylinders")
        ok()
        val e = Expenses.forDay(c, day).single()
        assertEquals(listOf(200.0, "Gas", Expenses.UPI, "Two cylinders"), listOf(e.amount, e.category, e.paidFrom, e.note))

        val list = a.findViewById<ViewGroup>(R.id.expenseList)
        assertTrue(texts(list).toString(), texts(list).containsAll(listOf("Gas", s(R.string.expense_upi), "−₹200")))
        list.getChildAt(0).performClick(); idle()
        ok()
        fields().first().setText("Entered twice")
        ok()
        assertEquals("Entered twice", Expenses.forDay(c, day).single().voidReason)
        assertEquals("", a.findViewById<TextView>(R.id.expensesTotal).text.toString())
    }

    @Test fun wastageKnowsADishFromAMaterialAndIsVoidedWithAReason() {
        fun record(name: String, unit: String?, reason: Int) {
            a.findViewById<View>(R.id.btnAddWastage).performClick(); idle()
            ok()
            assertNotNull(fields()[0].error)
            fields()[0].setText(name)
            fields()[1].setText("2")
            unit?.let { tap(form(), it) }
            tap(form(), s(reason))
            ok()
        }
        val dish = Menu.all(c).first { it.variants.isEmpty() }
        record(dish.name, null, R.string.waste_damaged)
        record("Milk", "ltr", R.string.waste_returned)
        val (milk, plate) = Wastage.forDay(c, day).partition { it.material }.let { it.first.single() to it.second.single() }
        assertEquals(listOf("Milk", 2.0, "ltr", Wastage.RETURNED, null), listOf(milk.name, milk.qty, milk.unit, milk.reason, milk.itemId))
        assertEquals(listOf(dish.id, 2.0, "pcs", Wastage.DAMAGED), listOf(plate.itemId, plate.qty, plate.unit, plate.reason))

        val list = a.findViewById<ViewGroup>(R.id.wastageList)
        assertEquals(2, list.childCount)
        views(list).filter { it.isClickable }.first { "Milk" in texts(it) }.performClick(); idle()
        ok()
        fields().first().setText("Wrong item")
        ok()
        assertEquals("Wrong item", Wastage.forDay(c, day).single { it.material }.voidReason)
        assertEquals(c.resources.getQuantityString(R.plurals.n_entries, 1, 1), a.findViewById<TextView>(R.id.wastageCount).text.toString())
    }

    @Test fun anotherDaysExpenseWaitsForAPin() {
        val salt = "00112233445566778899aabbccddeeff"
        Cloud.saveMe(c, Cloud.Me("https://cloud.test", "dev_me", "pk_acc_x_key", "acc_x", "Shop", "out_1", "Main", "A", "Counter", 1))
        Store.saveRecord(c, Store.Rec("staff", "usr_1", JSONObject().put("name", "Asha").put("role", "owner").put("active", true)
            .put("outletIds", JSONArray()).put("pinSalt", salt).put("pinVerifier", Pin.verifier(Pin.key("2468", salt))), seq = 1))
        Store.saveRecord(c, Store.Rec("rules", "rules", JSONObject().put(Rules.EXPENSES, "allow").put(Rules.BACK_DATE, "manager"), seq = 2))
        val yesterday = SimpleDateFormat("yyyyMMdd", Locale.US).format(Calendar.getInstance().apply { add(Calendar.DAY_OF_MONTH, -1) }.time)
        fun record() {
            a.findViewById<View>(R.id.btnAddExpense).performClick(); idle()
            fields()[0].setText("50")
            fields()[1].setText("Gas")
            ok()
        }
        record()
        assertEquals("today's needs none", 1, Expenses.forDay(c, day).size)

        a.findViewById<View>(R.id.btnPrevDay).performClick(); idle()
        record()
        assertTrue("recorded without a PIN", Expenses.forDay(c, yesterday).isEmpty())
        assertTrue("no PIN asked", dialog().isShowing)
        dialog().dismiss()

        Manager.begin(CloudSetup.staff(c).single(), Pin.key("2468", salt))
        record()
        assertEquals(1, Expenses.forDay(c, yesterday).size)
    }
}
