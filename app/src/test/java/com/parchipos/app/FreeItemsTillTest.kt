package com.parchipos.app

import android.app.AlertDialog
import android.content.Context
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.TextView
import com.parchipos.app.data.Store
import com.parchipos.app.menu.Menu
import com.parchipos.app.menu.MenuItem
import com.parchipos.app.sales.Sales
import com.parchipos.app.till.Offers
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlertDialog

/** Free items at the till: they come off when the bill no longer earns them, and never get a price. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w393dp-h852dp")
class FreeItemsTillTest {

    private lateinit var c: Context
    private lateinit var till: MainActivity

    @Before fun setUp() {
        Store.closeForTests()
        c = RuntimeEnvironment.getApplication()
        c.deleteDatabase("parchi.db")
        c.getSharedPreferences("parchipos", Context.MODE_PRIVATE).edit().clear().commit()
        Menu.replaceAll(c, listOf(MenuItem("itm_w", "Waffle", 300.0, "Mains"), MenuItem("itm_b", "Brownie", 90.0, "Sweets")))
        Offers.save(c, listOf(Offers.Offer("of_1", "Free brownie on 500+", "itm_b", null, 500.0, null, true)))
        till = Robolectric.buildActivity(MainActivity::class.java).setup().get()
    }

    @After fun tearDown() = Store.closeForTests()

    private val root: View get() = till.window.decorView
    private fun views(v: View): List<View> = listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { views(v.getChildAt(it)) } else emptyList()
    private fun text(prefix: String, within: View = root): TextView? =
        views(within).filterIsInstance<TextView>().firstOrNull { it.text.toString().startsWith(prefix) && it.isShown }

    private fun tap(prefix: String, within: View = root) {
        var v: View? = text(prefix, within)
        while (v != null && !v.hasOnClickListeners()) v = v.parent as? View
        assertNotNull("nothing to tap for $prefix", v)
        v!!.performClick()
        shadowOf(Looper.getMainLooper()).idle()
    }

    private val cart: View get() = till.findViewById(R.id.cartLines)

    private fun earnBrownie() {
        tap("Waffle"); tap("Waffle")            // ₹600
        tap(till.getString(R.string.cart_open))
        tap("🎁 Offer reached")
        assertNotNull(text("Brownie (FOC)", cart))
    }

    @Test fun comesOffWhenTheBillDropsBelowTheOffer() {
        earnBrownie()
        tap("−", cart)                          // the waffles' −: ₹300
        assertNull(text("Brownie (FOC)", cart))
        assertNotNull(text("Waffle", cart))
        // Earned again, it is offered again.
        tap("+", cart)
        assertNotNull(text("🎁 Offer reached"))
    }

    @Test fun undoBringsBackTheItemAndWhatItEarned() {
        tap("Waffle")
        Offers.save(c, listOf(Offers.Offer("of_1", "Free brownie on 200+", "itm_b", null, 200.0, null, true)))
        tap(till.getString(R.string.cart_open))
        tap("+", cart); tap("−", cart)          // drawn again with the new offer
        tap("🎁 Offer reached")
        tap("−", cart)                          // the only waffle
        assertNull(text("Brownie (FOC)", cart))
        val bar = shadowOf(RuntimeEnvironment.getApplication()).latestPopupWindow.contentView
        val said = views(bar).filterIsInstance<TextView>().map { it.text.toString() }
        assertEquals("Waffle, Brownie (FOC) removed", said.first())
        views(bar).first { it is TextView && it.text.toString() == till.getString(R.string.btn_undo) }.performClick()
        shadowOf(Looper.getMainLooper()).idle()
        assertNotNull(text("Waffle", cart))
        assertNotNull(text("Brownie (FOC)", cart))
    }

    @Test fun aFreeLinesPriceCantBeChanged() {
        earnBrownie()
        tap("Brownie (FOC)", cart)
        val d = ShadowAlertDialog.getLatestAlertDialog() as AlertDialog
        val price = d.findViewById<EditText>(R.id.linePrice)
        assertFalse(price.isEnabled)
        d.findViewById<EditText>(R.id.lineNote).setText("extra sauce")
        d.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        tap(till.getString(R.string.btn_save))
        val s = Sales.all(c).single()
        assertEquals(600.0, s.total, 0.0)
        val free = s.lines.single { it.foc != null }
        assertEquals("extra sauce", free.note)
        assertEquals(0.0, free.price, 0.0)
    }
}
