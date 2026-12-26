package com.parchipos.app

import android.content.Context
import com.parchipos.app.data.Store
import com.parchipos.app.sales.Expenses
import com.parchipos.app.sales.Reports
import com.parchipos.app.sales.Sale
import com.parchipos.app.sales.SaleLine
import com.parchipos.app.sales.Sales
import com.parchipos.app.sales.Till
import com.parchipos.app.stock.Bom
import com.parchipos.app.stock.Stock
import com.parchipos.app.stock.Suppliers
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The supplier ledger, materials in packs, and the outlet's till. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SupplierTillTest {

    private lateinit var c: Context
    private lateinit var day: String

    @Before fun setUp() {
        Store.closeForTests()
        c = RuntimeEnvironment.getApplication()
        c.deleteDatabase("parchi.db")
        c.getSharedPreferences("parchipos", Context.MODE_PRIVATE).edit().clear().commit()
        day = Bom.dayOf(System.currentTimeMillis())
    }

    @After fun tearDown() = Store.closeForTests()

    @Test fun purchasesGoOnTheSuppliersAccountAndPaymentsComeOff() {
        val milk = Stock.saveItem(c, null, "Milk", "ltr", emptyList(), packs = listOf(Stock.Pack("1 ltr pouch", 1.0), Stock.Pack("Crate", 12.0)))
        assertEquals(2, Stock.items(c).single().packs.size)
        val amul = Suppliers.ensure(c, "Amul dairy")!!
        assertEquals(amul.id, Suppliers.ensure(c, "amul DAIRY")!!.id)
        Suppliers.saveSupplier(c, amul.copy(opening = 500.0, phone = "9000000001"))
        val p1 = Stock.addPurchase(c, day, milk.id, 24.0, 1440.0, "Amul dairy", "", amul.id, "CH-77", "2 × Crate")
        val p2 = Stock.addPurchase(c, day, milk.id, 6.0, 360.0, "Amul dairy", "", amul.id)
        Suppliers.pay(c, amul.id, day, 360.0, Suppliers.CASH, "", p2.id)
        Suppliers.pay(c, amul.id, day, 1000.0, Suppliers.UPI, "part")
        assertEquals(500.0 + 1440 + 360 - 360 - 1000, Suppliers.balances(c).getValue(amul.id), 0.001)
        val st = Suppliers.statement(c, Suppliers.get(c, amul.id)!!)
        assertEquals("Opening balance", st.first().what)
        assertTrue(st.any { it.what.contains("2 × Crate") && it.what.contains("bill CH-77") })
        assertEquals(940.0, st.last().balance, 0.001)
        // A voided purchase takes its on-the-spot payment with it.
        Suppliers.voidPurchase(c, p2.id, "returned")
        assertEquals(940.0, Suppliers.balances(c).getValue(amul.id), 0.001)
        assertEquals(30.0 - 6.0, Stock.reconcile(c, day).single().purchased, 0.0)
        assertEquals(0.0, Suppliers.cashPaid(c, day), 0.0)
        assertTrue(Suppliers.statementCsv(c, Suppliers.get(c, amul.id)!!).contains("VOID"))
        assertTrue(Suppliers.balancesCsv(c).lines()[1].startsWith("Amul dairy,9000000001,,940.00"))
        assertTrue(p1.packText == "2 × Crate")
    }

    @Test fun theTillExpectsOpeningPlusCashInLessCashOutAcrossEveryPhone() {
        val now = System.currentTimeMillis()
        Sales.record(c, Sale(id = "1", token = 1, time = now, payment = "CASH", customer = "", uid = "a", lines = listOf(SaleLine("Momos", 100.0, 3))))
        // Rung up on another phone: the same drawer.
        Sales.record(c, Sale(id = "2", token = 1, time = now, payment = "SPLIT", customer = "", uid = "b", phone = "Counter 2", split = mapOf("CASH" to 50.0, "UPI" to 30.0),
            lines = listOf(SaleLine("Shake", 80.0, 1))))
        Sales.record(c, Sale(id = "3", token = 2, time = now, payment = "UPI", customer = "", uid = "c", lines = listOf(SaleLine("Shake", 80.0, 1))))
        Expenses.add(c, day, 40.0, "Ice", Expenses.CASH, "")
        val s = Suppliers.ensure(c, "Veggie wala")!!
        Suppliers.pay(c, s.id, day, 60.0, Suppliers.CASH, "")
        assertNull(Till.get(c, day))
        Till.open(c, day, 1000.0, "Jatin")
        val k = Till.cash(c, day)
        assertEquals(350.0, k.sales, 0.0)
        assertEquals(1000.0 + 350 - 40 - 60, k.expected(1000.0), 0.0)
        val closed = Till.close(c, day, 1230.0, "Jatin", "")
        assertEquals(-20.0, closed.difference!!, 0.001)
        assertEquals(1230.0, Till.suggestedOpening(c, Reports.nextDay(day))!!, 0.0)
        assertTrue(Till.toCsv(c, day, day).lines()[1].contains("1250.00,1230.00,-20.00"))
        Till.reopen(c, day)
        assertNull(Till.get(c, day)!!.counted)
    }

    @Test fun theStockRegisterWaitsToGoUpToParchiCloud() {
        val milk = Stock.ensureItem(c, "Milk", "ltr")
        Stock.addPurchase(c, day, milk.id, 6.0, 360.0, "", "")
        Till.open(c, day, 500.0, "Jatin")
        val kinds = Store.outbox(c, 50).map { it.kind }.toSet()
        assertTrue(kinds.toString(), kinds.containsAll(listOf("stockItem", "purchase", "till")))
        assertTrue(Store.outboxCount(c) >= 3)
    }
}
