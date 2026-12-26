package com.parchipos.app

import android.content.Context
import com.parchipos.app.data.Store
import com.parchipos.app.sales.CREDIT
import com.parchipos.app.sales.ONLINE
import com.parchipos.app.sales.Sales
import com.parchipos.app.stock.Bom
import com.parchipos.app.till.Cart
import com.parchipos.app.till.Checkout
import com.parchipos.app.till.OrderType
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.Calendar

/** An order becomes a bill: its day, its token, and what a platform's order leaves out. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CheckoutTest {

    private lateinit var c: Context

    @Before fun setUp() {
        Store.closeForTests()
        c = RuntimeEnvironment.getApplication()
        c.deleteDatabase("parchi.db")
        c.getSharedPreferences("parchipos", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @After fun tearDown() = Store.closeForTests()

    private fun order(change: Cart.() -> Unit = {}) = Cart().apply {
        addOne(Cart.Line("itm_w", "itm_w", "Waffle", 300.0, 1, basePrice = 300.0))
        change()
    }
    private fun bill(cart: Cart, name: String = "", phone: String = "") = Checkout.sale(c, cart, name, phone, emptyMap()).also { Sales.record(c, it) }

    @Test fun aMissedBillTakesItsOwnDaysNextTokenAndLeavesTodaysAlone() {
        val yesterday = Calendar.getInstance().apply {
            add(Calendar.DAY_OF_MONTH, -1)
            for (part in listOf(Calendar.HOUR_OF_DAY, Calendar.MINUTE, Calendar.SECOND, Calendar.MILLISECOND)) set(part, 0)
        }.timeInMillis
        assertEquals(1, bill(order()).token)
        val missed = listOf(bill(order { billDay = yesterday }), bill(order { billDay = yesterday }))
        assertEquals(listOf(1, 2), missed.map { it.token })
        assertEquals(setOf(Bom.dayOf(yesterday)), missed.map { Bom.dayOf(it.time) }.toSet())
        assertEquals(2, bill(order()).token)
    }

    @Test fun aPlatformsOrderHasItsNumberAndPackingButNoCustomerOrInvoice() {
        val b = bill(order { channel = "SWIGGY"; packing = 12.0; payment = CREDIT }, name = "12345", phone = "9000000001")
        assertEquals(listOf("12345", "", "", ONLINE, 12.0, OrderType.DELIVERY), listOf(b.channelOrderId, b.customer, b.customerPhone, b.payment, b.packing, b.orderType))
        assertNull(b.invoiceNo)
        assertNull(b.customerId)
    }

    @Test fun aCounterBillKeepsItsCustomerAndNoPacking() {
        val b = bill(order { packing = 12.0; orderType = OrderType.DINE_IN }, name = "Ravi", phone = "+91 90000 00001")
        assertEquals(listOf(null, "Ravi", "9000000001", "CASH", 0.0, OrderType.DINE_IN), listOf(b.channelOrderId, b.customer, b.customerPhone, b.payment, b.packing, b.orderType))
    }
}
