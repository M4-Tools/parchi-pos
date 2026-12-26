package com.parchipos.app

import android.content.Context
import com.parchipos.app.access.Rules
import com.parchipos.app.menu.MenuItem
import com.parchipos.app.sales.Payouts
import com.parchipos.app.sales.SPLIT
import com.parchipos.app.till.Cart
import com.parchipos.app.till.OrderType
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The order's sums and what is kept of it, without a screen. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CartModelTest {

    private lateinit var c: Context
    private val cart = Cart()

    @Before fun setUp() {
        c = RuntimeEnvironment.getApplication()
        c.getSharedPreferences("parchipos", Context.MODE_PRIVATE).edit().clear().commit()
    }

    private fun line(key: String, price: Double, foc: String? = null, min: Double? = null) =
        Cart.Line(key, key, key, price, 1, basePrice = price, foc = foc, offerMin = min)
    private fun keys() = cart.lines.map { it.key to it.qty }

    @Test fun theDiscountFollowsTheBillAndNeverPassesIt() {
        cart.addOne(line("a", 99.99)); cart.addOne(line("a", 99.99))
        assertEquals(listOf(2, 199.98), listOf(cart.count, cart.subtotal))
        cart.setDiscount(12.5, 0.0, "Regular")
        assertEquals(25.0, cart.discount, 0.0001)
        cart.setDiscount(null, 150.0, "Regular")
        assertEquals(49.98, cart.total, 0.0001)
        cart["a"]!!.qty = 1
        assertEquals("no bill below nothing", 0.0, cart.total, 0.0001)
        cart.setDiscount(0.0, 0.0, "Regular")
        assertEquals(listOf(null, 0.0, ""), listOf(cart.discountPct, cart.discountFlat, cart.discountReason))
    }

    @Test fun offersCountPaidLinesAfterTheDiscount() {
        cart.addOne(line("a", 300.0)); cart.addOne(line("a", 300.0))
        cart.addOne(line("foc:1", 0.0, "Free brownie", 500.0))
        assertTrue(cart.dropUnearned().isEmpty())
        cart.setDiscount(20.0, 0.0, "")
        assertEquals(listOf("foc:1"), cart.dropUnearned().map { it.key })
        assertEquals(listOf("a" to 2), keys())
    }

    @Test fun addOnsSitUnderTheirItem() {
        val a = cart.addOne(line("a", 100.0)); cart.addOne(line("b", 50.0))
        cart.addOneBelow(a, line("addon:a:x", 10.0))
        cart.addOneBelow(a, line("addon:a:y", 10.0))
        cart.addOneBelow(a, line("addon:a:x", 10.0))
        assertEquals(listOf("a" to 1, "addon:a:x" to 2, "addon:a:y" to 1, "b" to 1), keys())
    }

    @Test fun switchingPlatformRepricesPaidMenuLinesOnly() {
        val menu = listOf(MenuItem("a", "a", 100.0, "", channelPrices = mapOf("SWIGGY" to 130.0)))
        cart.addOne(line("a", 100.0)); cart.addOne(line("custom", 40.0)); cart.addOne(line("foc:1", 0.0, "Free").copy(itemId = "a"))
        cart.channel = "SWIGGY"; cart.listing = Payouts.Listing("l1", "Scoops")
        assertEquals("SWIGGY:l1", cart.priceKey)
        assertTrue(cart.reprice(menu))
        assertEquals(listOf(130.0, 40.0, 0.0), cart.lines.map { it.price })
        assertFalse(cart.reprice(menu))
    }

    @Test fun undoBringsBackEveryChoiceAndClearLeavesNone() {
        cart.clear(c)
        val fresh = cart.toJson().toString()
        cart.addOne(line("a", 100.0))
        cart.payment = SPLIT; cart.splitCash = 40.0
        cart.channel = "SWIGGY"; cart.listing = Payouts.Listing("l1", "Scoops"); cart.packing = 15.0; cart.packingEdited = true
        cart.orderType = OrderType.TAKEAWAY; cart.kot = !cart.kot; cart.remark = "birthday"
        cart.setDiscount(10.0, 0.0, "Regular"); cart.billDay = 5L; cart.askAgain += Rules.PRICE_EDIT
        val whole = cart.toJson().toString()
        val before = cart.copy()
        cart["a"]!!.qty = 7 // the copy is its own
        cart.clear(c)
        assertEquals(fresh, cart.toJson().toString())
        cart.takeBack(before)
        assertEquals(whole, cart.toJson().toString())
    }

    @Test fun aKeptOrderReadsBackTheSame() {
        cart.addOne(line("a", 100.0).copy(note = "less spicy", variant = "Half", tax = 5.0, mrp = 120.0))
        cart.payment = "UPI"; cart.remark = "birthday"; cart.setDiscount(null, 10.0, "Regular"); cart.billDay = 5L
        val o = JSONObject(cart.toJson().toString())
        val again = Cart().apply { restore(c, o) }
        assertEquals(cart.toJson().toString(), again.toJson().toString())
        assertEquals(cart.lines.toList(), again.lines.toList())
    }
}
