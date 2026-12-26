package com.parchipos.app

import android.app.AlertDialog
import android.content.Context
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.EditText
import android.widget.RadioGroup
import android.widget.TextView
import com.parchipos.app.data.Store
import com.parchipos.app.menu.Menu
import com.parchipos.app.menu.MenuItem
import com.parchipos.app.menu.Variant
import com.parchipos.app.sales.Sale
import com.parchipos.app.sales.Sales
import com.parchipos.app.stock.Bom
import com.parchipos.app.till.OrderType
import org.junit.After
import org.junit.Assert.assertEquals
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

/** The order's own dialogs, from the tap to the bill they end up on, and what Undo brings back. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w393dp-h852dp")
class TillFormsTest {

    private lateinit var c: Context
    private lateinit var till: MainActivity

    @Before fun setUp() {
        Store.closeForTests()
        c = RuntimeEnvironment.getApplication()
        c.deleteDatabase("parchi.db")
        c.getSharedPreferences("parchipos", Context.MODE_PRIVATE).edit().clear().commit()
        ShadowAlertDialog.reset()
        Menu.replaceAll(c, listOf(MenuItem("itm_w", "Waffle", 300.0, "Mains"), MenuItem("itm_b", "Brownie", 90.0, "Sweets"),
            MenuItem("itm_m", "Momos", 0.0, "Mains", listOf(Variant("Half", 60.0), Variant("Full", 110.0)))))
        till = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        idle()
    }

    @After fun tearDown() = Store.closeForTests()

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()
    private fun views(v: View): List<View> = listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { views(v.getChildAt(it)) } else emptyList()
    private fun s(id: Int) = c.getString(id)

    private fun tap(within: View, label: String) {
        var v: View? = views(within).first { it is TextView && it.text.toString() == label }
        while (v != null && !v.hasOnClickListeners()) v = v.parent as? View
        v!!.performClick()
        idle()
    }

    private fun add(name: String) = tap(till.findViewById(R.id.itemGrid), name)
    private fun press(id: Int) { till.findViewById<View>(id).performClick(); idle() }
    private fun openCart() = press(R.id.cartBar)
    private fun line(name: String) = tap(till.findViewById(R.id.cartLines), name)
    private fun shown(id: Int) = till.findViewById<TextView>(id).text.toString()
    private fun bill(): Sale { press(R.id.btnSave); return Sales.all(c).single() }

    private fun dialog(): AlertDialog = ShadowAlertDialog.getLatestAlertDialog()
    private fun form(): View = dialog().window!!.decorView
    private fun field(id: Int): EditText = dialog().findViewById(id)
    private fun ok(which: Int = AlertDialog.BUTTON_POSITIVE) { dialog().getButton(which).performClick(); idle() }
    private fun choose(i: Int) { shadowOf(dialog()).clickOnItem(i); idle() }
    private fun undo() { tap(shadowOf(RuntimeEnvironment.getApplication()).latestPopupWindow.contentView, s(R.string.btn_undo)) }

    @Test fun aDiscountIsPercentOrRupeesAndNeverMoreThanTheBill() {
        add("Waffle"); openCart()
        press(R.id.btnDiscount)
        field(R.id.discValue).setText("120")
        ok()
        assertNotNull("120% taken", field(R.id.discValue).error)
        field(R.id.discValue).setText("10")
        field(R.id.discReason).setText("Regular")
        ok()
        assertTrue(shown(R.id.discountLine), shown(R.id.discountLine).contains("(10%)"))
        assertTrue(shown(R.id.btnCharge), shown(R.id.btnCharge).contains("₹270"))

        press(R.id.btnDiscount)
        dialog().findViewById<RadioGroup>(R.id.discKind).check(R.id.discRupees)
        field(R.id.discValue).setText("301")
        ok()
        assertNotNull(field(R.id.discValue).error)
        field(R.id.discValue).setText("50")
        ok()
        val b = bill()
        assertEquals(listOf(50.0, 250.0, "Regular"), listOf(b.discount, b.total, b.discountReason))
    }

    @Test fun aLinesPriceCountAndNoteAreThisBillsOnly() {
        add("Waffle"); openCart()
        line("Waffle")
        field(R.id.linePrice).setText("")
        ok()
        assertNotNull(field(R.id.linePrice).error)
        field(R.id.linePrice).setText("280")
        field(R.id.lineQty).setText("2")
        field(R.id.lineNote).setText("no cream")
        ok()
        press(R.id.btnRemark)
        views(form()).filterIsInstance<EditText>().first().setText("  birthday ")
        ok()
        assertEquals(c.getString(R.string.btn_remark_on, "birthday"), shown(R.id.btnRemark))
        val b = bill()
        assertEquals(listOf("Waffle", 280.0, 2, "no cream"), b.lines.single().let { listOf(it.name, it.price, it.qty, it.note) })
        assertEquals("birthday", b.remark)
        assertEquals(300.0, Menu.all(c).first { it.id == "itm_w" }.price, 0.0)
        add("Brownie"); openCart()
        assertEquals("the next order starts clean", s(R.string.btn_remark), shown(R.id.btnRemark))
    }

    @Test fun aCustomItemCanBeKeptOnTheMenu() {
        press(R.id.btnCustom)
        field(R.id.linePrice).setText("45")
        ok()
        assertNotNull(field(R.id.lineName).error)
        field(R.id.lineName).setText("Lassi")
        dialog().findViewById<CheckBox>(R.id.lineSaveToMenu).isChecked = true
        field(R.id.lineCategory).setText("Drinks")
        ok()
        val kept = Menu.all(c).single { it.name == "Lassi" }
        assertEquals(listOf(45.0, "Drinks"), listOf(kept.price, kept.category))
        openCart()
        assertEquals(kept.id, bill().lines.single().itemId)
    }

    @Test fun aSizeIsPickedAndALineMadeFreeWithItsReason() {
        add("Momos")
        tap(form(), "Half")
        add("Brownie"); openCart()
        press(R.id.btnCartMore); choose(3)
        choose(1)
        views(form()).filterIsInstance<EditText>().first().setText("Late order")
        ok()
        val b = bill()
        assertEquals(listOf("Momos (Half)" to 60.0, c.getString(R.string.foc_name, "Brownie") to 0.0), b.lines.map { it.name to it.price })
        assertEquals(listOf("Half", "Late order", 90.0), listOf(b.lines[0].variant, b.lines[1].foc, b.lines[1].mrp))
    }

    @Test fun undoAfterClearBringsBackTheWholeOrder() {
        add("Waffle"); add("Waffle"); openCart()
        press(R.id.btnDiscount); field(R.id.discValue).setText("10"); ok()
        press(R.id.payUpi)
        val other = if (OrderType.counterDefault(c) == OrderType.DINE_IN) OrderType.TAKEAWAY else OrderType.DINE_IN
        press(if (other == OrderType.TAKEAWAY) R.id.typeTakeaway else R.id.typeDineIn)
        till.findViewById<EditText>(R.id.customer).setText("Ravi")
        press(R.id.btnClear)
        assertEquals(s(R.string.cart_empty_title), shown(R.id.cartTitle))
        undo()
        val b = bill()
        assertEquals(listOf(2, 540.0, "UPI", "Ravi"), listOf(b.lines.single().qty, b.total, b.payment, b.customer))
        assertEquals("its order type too", other, b.orderType)
    }

    @Test fun undoAfterRemoveBringsBackHowMany() {
        add("Waffle"); add("Waffle"); add("Waffle"); add("Brownie"); openCart()
        line("Waffle")
        ok(AlertDialog.BUTTON_NEUTRAL)
        undo()
        assertEquals(mapOf("Waffle" to 3, "Brownie" to 1), bill().lines.associate { it.name to it.qty })
    }

    @Test fun undoingTheOnlyLineKeepsTheMissedBillsDay() {
        val yesterday = System.currentTimeMillis() - 24 * 60 * 60 * 1000L
        till = Robolectric.buildActivity(MainActivity::class.java, android.content.Intent().putExtra(MainActivity.EXTRA_BILL_DAY, yesterday)).setup().get()
        idle()
        add("Waffle"); openCart()
        tap(till.findViewById(R.id.cartLines), "−")
        undo()
        assertEquals(Bom.dayOf(yesterday), Bom.dayOf(bill().time))
    }
}
