package com.parchipos.app

import android.app.AlertDialog
import android.content.Context
import android.graphics.Rect
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import com.parchipos.app.data.Store
import com.parchipos.app.menu.Menu
import com.parchipos.app.menu.MenuItem
import com.parchipos.app.sales.Sales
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
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowAlertDialog

/** On a phone the menu stays in view however long the order gets, and the open order fits the screen. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h720dp")
class CartTest {

    private lateinit var c: Context
    private lateinit var till: MainActivity

    @Before fun setUp() {
        Store.closeForTests()
        c = RuntimeEnvironment.getApplication()
        c.deleteDatabase("parchi.db")
        c.getSharedPreferences("parchipos", Context.MODE_PRIVATE).edit().clear().commit()
        ShadowAlertDialog.reset()
        Menu.replaceAll(c, (1..12).map { MenuItem("itm_$it", "Dish $it", 100.0, if (it < 7) "Mains" else "Sweets") })
    }

    @After fun tearDown() = Store.closeForTests()

    private fun start() { till = Robolectric.buildActivity(MainActivity::class.java).setup().get(); idle() }
    private fun idle() = shadowOf(Looper.getMainLooper()).idle()
    private fun view(id: Int): View = till.findViewById(id)
    private fun press(id: Int) { view(id).performClick(); idle() }
    private fun dp(px: Int) = px / till.resources.displayMetrics.density
    private fun views(v: View): List<View> = listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { views(v.getChildAt(it)) } else emptyList()

    private fun add(name: String) {
        var v: View? = views(view(R.id.itemGrid)).first { it is TextView && it.text.toString() == name }
        while (v != null && !v.hasOnClickListeners()) v = v.parent as? View
        v!!.performClick()
        idle()
    }

    /** The whole of [v] is on screen, inside everything that holds it. */
    private fun whole(v: View): Boolean = v.isShown && Rect().let { r -> v.getGlobalVisibleRect(r) && r.width() == v.width && r.height() == v.height }

    private fun menuStaysAndTheOrderFits() {
        start()
        (1..8).forEach { add("Dish $it") }
        val grid = dp(view(R.id.gridScroll).height)
        assertTrue("only ${grid}dp left for the menu", grid >= 2 * 85 + 8 && view(R.id.gridScroll).isShown)
        assertTrue(whole(view(R.id.cartBar)))
        assertEquals("8 items · ₹800", till.findViewById<TextView>(R.id.cartBarTotal).text.toString())

        press(R.id.cartBar)
        for (id in listOf(R.id.btnClear, R.id.btnCartClose, R.id.btnDiscount, R.id.btnRemark, R.id.btnKot, R.id.btnCartMore)) {
            val v = till.findViewById<TextView>(id)
            assertTrue("${v.text} is cut off", whole(v) && (0 until v.layout.lineCount).all { v.layout.getEllipsisCount(it) == 0 })
            assertTrue("${v.text} is ${dp(v.height)}dp high", dp(v.height) >= 48)
        }
        for (id in listOf(R.id.customer, R.id.customerPhone, R.id.typeDineIn, R.id.payCash, R.id.paySplit, R.id.btnSave, R.id.btnCharge)) assertTrue(whole(view(id)))
        assertTrue("room for the lines: ${dp(view(R.id.cartScroll).height)}dp", dp(view(R.id.cartScroll).height) >= 96)
        // The dish added last is the one in view.
        assertTrue(whole(views(view(R.id.cartLines)).first { it is TextView && it.text.toString() == "Dish 8" }))
    }

    @Test @Config(qualifiers = "w320dp-h640dp") fun smallPhone() = menuStaysAndTheOrderFits()
    @Test fun commonPhone() = menuStaysAndTheOrderFits()
    @Test @Config(qualifiers = "w393dp-h852dp") fun tallPhone() = menuStaysAndTheOrderFits()
    @Test fun commonPhoneWithLargeText() { RuntimeEnvironment.setFontScale(1.3f); menuStaysAndTheOrderFits() }

    @Test fun backAndAddItemsReturnToTheMenuWithTheOrderKept() {
        start()
        add("Dish 1")
        press(R.id.cartBar)
        assertFalse(view(R.id.menuPane).isShown)
        press(R.id.btnCartClose)
        assertTrue(view(R.id.menuPane).isShown && view(R.id.cartBar).isShown)
        press(R.id.cartBar)
        @Suppress("DEPRECATION") till.onBackPressed()
        idle()
        assertFalse(till.isFinishing)
        assertTrue(view(R.id.menuPane).isShown && view(R.id.cartBar).isShown)
        // Cleared: the bar goes too.
        press(R.id.cartBar); press(R.id.btnClear)
        assertTrue(view(R.id.menuPane).isShown)
        assertFalse(view(R.id.cartCard).isShown)
    }

    @Test @Config(qualifiers = "w1280dp-h800dp-land") fun besideTheMenuTheOrderIsAlwaysOpen() {
        start()
        assertTrue(view(R.id.cartEmpty).isShown)
        (1..8).forEach { add("Dish $it") }
        assertTrue(view(R.id.menuPane).isShown && whole(view(R.id.btnCharge)) && whole(view(R.id.btnClear)))
        assertFalse(view(R.id.cartBar).isShown || view(R.id.btnCartClose).isShown)
    }

    private fun answerSplit(cash: String) {
        val d = ShadowAlertDialog.getLatestAlertDialog() as AlertDialog
        views(d.window!!.decorView).filterIsInstance<EditText>().first().setText(cash)
        d.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        idle()
    }

    @Test fun splitAsksAtOnceShowsBothPartsAndFollowsTheBill() {
        start()
        add("Dish 1"); add("Dish 2")
        press(R.id.cartBar)
        press(R.id.paySplit)
        val line = till.findViewById<TextView>(R.id.splitLine)
        assertFalse("a split bill only once its parts are known", line.isShown)
        answerSplit("150")
        assertTrue(line.isShown && whole(view(R.id.btnCharge)))
        assertEquals("Cash ₹150 · UPI ₹50 · change", line.text.toString())
        // Another dish: the cash stays, the rest is UPI.
        press(R.id.btnCartClose); add("Dish 3"); press(R.id.cartBar)
        assertEquals("Cash ₹150 · UPI ₹150 · change", line.text.toString())
        ShadowAlertDialog.reset()
        press(R.id.btnSave)
        assertEquals(mapOf("CASH" to 150.0, "UPI" to 150.0), Sales.all(c).single().split)
    }

    @Test fun aBillThatDropsBelowItsCashPartAsksAgain() {
        start()
        add("Dish 1"); add("Dish 2")
        press(R.id.cartBar); press(R.id.paySplit); answerSplit("150")
        views(view(R.id.cartLines)).first { it is Button && it.text == "−" }.performClick()
        idle()
        assertTrue(till.findViewById<TextView>(R.id.splitLine).text.startsWith("The bill is now ₹100"))
        ShadowAlertDialog.reset()
        press(R.id.btnSave)
        assertTrue(Sales.all(c).isEmpty())
        assertNotNull(ShadowAlertDialog.getLatestAlertDialog())
        answerSplit("40")
        assertEquals(mapOf("CASH" to 40.0, "UPI" to 60.0), Sales.all(c).single().split)
    }
}
