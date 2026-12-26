package com.parchipos.app

import android.content.Context
import com.parchipos.app.customers.Contacts
import com.parchipos.app.data.Store
import com.parchipos.app.printing.Escpos
import com.parchipos.app.printing.Kot
import com.parchipos.app.sales.Sale
import com.parchipos.app.sales.SaleLine
import com.parchipos.app.sales.Sales
import com.parchipos.app.sales.Wastage
import com.parchipos.app.settings.Prefs
import com.parchipos.app.stock.Stock
import com.parchipos.app.sync.Protocol
import com.parchipos.app.tables.Kds
import com.parchipos.app.tables.Tables
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The GST tax invoice, customers by mobile number, KOT-less table rounds, and the stock reconciliation. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class StockGstCrmTest {

    private lateinit var c: Context

    @Before fun setUp() {
        Store.closeForTests()
        c = RuntimeEnvironment.getApplication()
        c.deleteDatabase("parchi.db")
        c.getSharedPreferences("parchipos", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @After fun tearDown() = Store.closeForTests()

    private val shop = Prefs.Shop("Scoops & Sips", "Civil Lines, Rampur", "9837177984", "09AAWFP3769R1ZS", "", 48,
        printParchi = true, small = false, brand = false, legalName = "Punjabi Rasoi Foods")

    private fun bill(vararg lines: SaleLine, discount: Double = 0.0, phone: String = "", name: String = "", day: Long = System.currentTimeMillis()) =
        Sale(id = "261225-A001", token = 1, time = day, payment = "CASH", customer = name, customerPhone = phone, lines = lines.toList(), discount = discount, origin = "biller")

    // ── GST ─────────────────────────────────────────────────────────────

    @Test fun taxInvoiceNamesBothBrandAndRegisteredNameAndSplitsGst() {
        val s = bill(SaleLine("Daal Amritsari", 180.0, 1, taxRate = 5.0), SaleLine("Butter Roti", 15.0, 5, taxRate = 5.0), phone = "9876543210", name = "Asha")
        val text = String(Escpos.bill(shop, s), Charsets.ISO_8859_1)
        listOf("Scoops & Sips", "Punjabi Rasoi Foods", "Civil Lines, Rampur", "Phone: 9837177984", "GSTIN: 09AAWFP3769R1ZS",
            "State: Uttar Pradesh (09)", "TAX INVOICE", "Name: Asha", "Ph: 9876543210", "Place of Supply: Uttar Pradesh (09)",
            "Taxable Value", "242.86", "CGST @ 2.5%", "SGST @ 2.5%", "6.07", "Rs.255.00", "Prices are inclusive of GST.", "SAC 996331",
        ).forEach { assertTrue(it, text.contains(it)) }
        text.split('\n').map { l -> l.filter { it.code in 0x20..0x7e } }.forEach { assertTrue(it, it.length <= 48 + 4) }
    }

    @Test fun linesWithoutARateTakeTheShopsFivePercentAndCgstPlusSgstIsTheTax() {
        val s = bill(SaleLine("Cold Coffee", 105.0, 2), SaleLine("Water", 20.0, 1, taxRate = 0.0), discount = 10.0)
        val g = Escpos.gst(shop, s)
        // 210 of coffee less its share of the discount (210/230 of 10), tax taken out at 5%.
        assertEquals(listOf(5.0), g.byRate.map { it.first })
        assertEquals(g.tax, g.byRate.sumOf { it.second })
        assertEquals(Protocol.paise(s.total), g.taxable + g.tax)
        assertEquals(Math.round((21000 - Math.round(1000.0 * 21000 / 23000)) * 5.0 / 105), g.tax)
        // An unregistered shop prints no GST at all.
        val plain = String(Escpos.bill(shop.copy(gstin = ""), s), Charsets.ISO_8859_1)
        assertFalse(plain.contains("CGST")); assertFalse(plain.contains("TAX INVOICE"))
    }

    @Test fun gstinIsCheckedAgainstTheState() {
        assertNull(Prefs.gstinProblem("09AAWFP3769R1ZS", "09"))
        assertNull(Prefs.gstinProblem("", "09"))
        assertNotNull(Prefs.gstinProblem("07AAWFP3769R1ZS", "09"))
        assertNotNull(Prefs.gstinProblem("09AAWFP37", "09"))
        assertEquals("09", Prefs.STATE_CODES["Uttar Pradesh"])
    }

    // ── customers ───────────────────────────────────────────────────────

    @Test fun mobileNumbersAreOneCustomerHoweverTyped() {
        assertEquals("9876543210", Contacts.normalize("+91 98765-43210"))
        assertEquals("9876543210", Contacts.normalize("098765 43210"))
        assertEquals("", Contacts.normalize("12"))
        assertTrue(Contacts.valid("")); assertFalse(Contacts.valid("123"))
    }

    @Test fun customerListComesFromTheBillsWithTheLatestName() {
        val day = System.currentTimeMillis()
        Sales.record(c, bill(SaleLine("Momos", 80.0, 1), phone = "9876543210", name = "Ravi", day = day - 86_400_000).copy(uid = "a"))
        Sales.record(c, bill(SaleLine("Momos", 80.0, 2), phone = "9876543210", name = "Ravi Kumar", day = day).copy(uid = "b"))
        Sales.record(c, bill(SaleLine("Shake", 120.0, 1), phone = "9000000000", day = day).copy(uid = "c", voided = true))
        val all = Contacts.all(c)
        assertEquals(1, all.size)
        val k = all.single()
        assertEquals("Ravi Kumar", k.name); assertEquals(2, k.visits); assertEquals(240.0, k.spent, 0.001)
        assertEquals("Ravi Kumar", Contacts.find(c, "98765 43210")?.name)
        assertEquals("9876543210", Sales.all(c).first { it.uid == "b" }.customerPhone)
        assertTrue(Contacts.toCsv(all).lines()[1].startsWith("9876543210,Ravi Kumar,2,240.00"))

        Sales.setCustomer(c, "a", "Ravi K", "9111111111")
        assertEquals("9111111111", Sales.all(c).first { it.uid == "a" }.customerPhone)
    }

    // ── KOT ─────────────────────────────────────────────────────────────

    @Test fun roundsSavedWithoutKotWaitUntilPrintedTogether() {
        val line = Tables.Line("Veg Momos (Full)", 80.0, 2)
        val r1 = Tables.Round("r1", "o", "d", "Counter", 1, listOf(line), synced = false, kot = false, remark = "less spicy")
        val r2 = Tables.Round("r2", "o", "d", "Counter", 2, listOf(line.copy(qty = 1), Tables.Line("Coke", 40.0, 1)), synced = false, kot = false)
        val sent = Tables.Round("r3", "o", "d", "Counter", 3, listOf(line), synced = false)
        val waiting = Kot.pending(c, listOf(r1, r2, sent))
        assertEquals(listOf("r1", "r2"), waiting.map { it.id })
        val slip = Kot.combined(waiting)!!
        assertEquals(mapOf("Veg Momos (Full)" to 3, "Coke" to 1), slip.lines.associate { it.name to it.qty })
        assertEquals("less spicy", slip.remark)
        Kot.markPrinted(c, waiting.map { it.id })
        assertTrue(Kot.pending(c, listOf(r1, r2, sent)).isEmpty())
    }

    @Test fun aDishTakenBackBeforeItsKotNeverReachesTheKitchen() {
        val r1 = Tables.Round("r1", "o", "d", "Counter", 1, listOf(Tables.Line("Momos", 80.0, 2), Tables.Line("Coke", 40.0, 1)), synced = false, kot = false)
        fun back(idx: Int, qty: Int) = Tables.Round("b$idx$qty", "o", "d", "Counter", 2, listOf(r1.lines[idx].copy(qty = -qty, cancelOf = "r1" to idx, reason = "changed mind")), synced = false)
        fun slip(vararg rounds: Tables.Round) = Kot.combined(Kot.pending(c, rounds.toList()))?.lines?.associate { it.name to it.qty }
        assertEquals(mapOf("Momos" to 2, "Coke" to 1), slip(r1))
        assertEquals(mapOf("Momos" to 1, "Coke" to 1), slip(r1, back(0, 1)))
        assertEquals(mapOf("Momos" to 2), slip(r1, back(1, 1)))
        // All of it back: nothing to print, and still not something the kitchen was sent.
        assertNull(slip(r1, back(0, 2), back(1, 1)))
        assertEquals(setOf("r1"), Kot.unsent(c, listOf(r1, back(0, 2), back(1, 1))))
    }

    @Test fun aKotPrintedOnOnePhoneIsNotPrintedAgainOnAnother() {
        val r = Tables.Round("r1", "o", "d", "Counter", 1, listOf(Tables.Line("Momos", 80.0, 2)), synced = false, kot = false)
        Kot.markPrinted(c, listOf("r1"))
        val told = Store.record(c, Kds.KIND, "round:r1")!!
        assertTrue(told.dirty)
        assertEquals(Kds.PENDING, told.data.getString("status"))
        // The other phone has its own memory, and only what synced.
        Store.put(c, "kot.printed", "[]")
        assertTrue(Kot.pending(c, listOf(r)).isEmpty())
        // The kitchen's progress isn't lost if a second phone printed it at the same moment.
        Store.saveRecord(c, told.copy(data = org.json.JSONObject().put("status", Kds.READY)))
        Kot.markPrinted(c, listOf("r1"))
        assertEquals(Kds.READY, Store.record(c, Kds.KIND, "round:r1")!!.data.getString("status"))
    }

    // ── stock ───────────────────────────────────────────────────────────

    @Test fun reconciliationIsOpeningPlusPurchasesLessSalesAndWastageAgainstTheCount() {
        val momos = Stock.Item("m", "Veg momos", "pcs", listOf(Stock.Use("vm", "Full", 8.0, "Veg Momos (Full)"), Stock.Use("vm", null, 4.0, "Veg Momos")), true, 1.0)
        val milk = Stock.Item("k", "Milk", "ltr", listOf(Stock.Use("cc", null, 0.25, "Cold Coffee")), true, 2.0)
        val day = "20261225"
        val counts = listOf(
            Stock.Count("c1", "20261224", "m", Stock.CLOSE, 100.0, 1, ""),
            Stock.Count("c2", day, "m", Stock.CLOSE, 50.0, 9, ""),
            Stock.Count("c3", day, "k", Stock.OPEN, 10.0, 2, ""),
            Stock.Count("c4", day, "k", Stock.CLOSE, 11.0, 9, ""),
        )
        val purchases = listOf(
            Stock.Purchase("p1", day, 3, "k", 5.0, 300.0, "Amul", "", false, "", ""),
            Stock.Purchase("p2", day, 4, "k", 50.0, 0.0, "", "", true, "typo", ""),
        )
        val t = java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.US).parse(day)!!.time + 12 * 3600_000
        val bills = listOf(
            Sale(id = "1", token = 1, time = t, payment = "CASH", customer = "",
                lines = listOf(SaleLine("Veg Momos (Full)", 80.0, 3, itemId = "vm", variant = "Full"), SaleLine("Veg Momos (Half)", 40.0, 2, itemId = "vm", variant = "Half"),
                SaleLine("Cold Coffee", 105.0, 4, itemId = "cc"))),
            Sale(id = "2", token = 2, time = t, payment = "CASH", customer = "", voided = true, lines = listOf(SaleLine("Veg Momos (Full)", 80.0, 10, itemId = "vm", variant = "Full"))),
        )
        val waste = listOf(
            Wastage.Entry("w1", day, t, "vm", "Full", "Veg Momos (Full)", false, 1.0, "plate", Wastage.COOKING, "", null, "", false, ""),
            Wastage.Entry("w2", day, t, null, null, "milk", true, 500.0, "ml", Wastage.EXPIRED, "", null, "", false, ""),
        )
        val rows = Stock.reconcile(listOf(momos, milk), purchases, counts, bills, waste, day).associateBy { it.item.id }
        val m = rows.getValue("m")
        // 100 carried over; 3 Full × 8 + 2 Half × 4 (any size) sold; one Full plate wasted.
        assertEquals(100.0, m.opening, 0.0); assertEquals("20261224", m.openingFrom)
        assertEquals(32.0, m.sold, 0.0); assertEquals(8.0, m.wasted, 0.0); assertEquals(60.0, m.expected, 0.0)
        assertEquals(-10.0, m.variance!!, 0.0); assertTrue(m.flagged)
        val k = rows.getValue("k")
        // Counted this morning; 5 ltr bought (the voided 50 left out); 4 coffees at 0.25; 500 ml thrown away.
        assertEquals("", k.openingFrom)
        assertEquals(5.0, k.purchased, 0.0); assertEquals(1.0, k.sold, 0.0); assertEquals(0.5, k.wasted, 0.0)
        assertEquals(13.5, k.expected, 0.0); assertEquals(-2.5, k.variance!!, 0.0)
        assertEquals(-150.0, k.varianceValue!!, 0.001)
        val csv = Stock.toCsv(day, rows.values.toList()).lines()
        assertTrue(csv.any { it.startsWith("2026-12-25,Milk,ltr,10,5,1,0.5,13.5,11,-2.5,-150.00,SHORT") })
    }

    @Test fun stockRegisterIsKeptOnThePhone() {
        val item = Stock.ensureItem(c, "Milk", "ltr")
        assertEquals(item.id, Stock.ensureItem(c, "milk", "kg").id)
        Stock.addPurchase(c, "20261225", item.id, 6.0, 360.0, "Amul", "")
        Stock.setCount(c, "20261225", item.id, Stock.CLOSE, 4.0)
        Stock.setCount(c, "20261225", item.id, Stock.CLOSE, 3.5)
        val row = Stock.reconcile(c, "20261225").single()
        assertEquals(6.0, row.purchased, 0.0); assertEquals(3.5, row.counted!!, 0.0); assertEquals(60.0, row.unitCost!!, 0.0)
        assertEquals(listOf("Amul"), Stock.suppliers(c))
        assertEquals(1000.0, Stock.convert(1.0, "kg", "g")!!, 0.0)
        assertNull(Stock.convert(1.0, "kg", "ltr"))
    }
}
