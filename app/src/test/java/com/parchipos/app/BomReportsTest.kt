package com.parchipos.app

import android.content.Context
import com.parchipos.app.data.Store
import com.parchipos.app.menu.Menu
import com.parchipos.app.sales.Reports
import com.parchipos.app.sales.Sale
import com.parchipos.app.sales.SaleLine
import com.parchipos.app.sales.Sales
import com.parchipos.app.stock.Bom
import com.parchipos.app.stock.Stock
import com.parchipos.app.tables.Kds
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.text.SimpleDateFormat
import java.util.Locale

/** Recipes (BOM), production batches, stock taken off by sales, the kitchen's KOT times and the reports. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BomReportsTest {

    private lateinit var c: Context
    private val day = "20261225"
    private val noon = SimpleDateFormat("yyyyMMdd", Locale.US).parse(day)!!.time + 12 * 3600_000

    @Before fun setUp() {
        Store.closeForTests()
        c = RuntimeEnvironment.getApplication()
        c.deleteDatabase("parchi.db")
        c.getSharedPreferences("parchipos", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @After fun tearDown() = Store.closeForTests()

    private fun bill(uid: String, vararg lines: SaleLine, at: Long = noon, kot: Boolean = true) =
        Sale(id = uid, token = 1, time = at, payment = "CASH", customer = "", uid = uid, lines = lines.toList(), kot = kot)

    @Test fun aRecipeLineIsInItsOwnUnitWithItsLoss() {
        assertEquals(111.111, Bom.withLoss(100.0, 10.0), 0.001)
        assertEquals(2000.0, Bom.withLoss(100.0, 99.0), 0.001) // capped at 95%
        val maida = Stock.Item("maida", "Maida", "kg", emptyList(), true, 1.0)
        val batter = Bom.Recipe("r", Bom.STOCK, null, null, "bat", "Batter", 2.0, listOf(Bom.Line("maida", 500.0, "g")))
        // 500 g a batch of 2 kg: 4 kg of batter takes 1 kg of maida.
        assertEquals(1.0, Bom.explode(batter, 4.0, mapOf("maida" to maida)).getValue("maida"), 0.0001)
    }

    @Test fun aSizeHasItsOwnRecipeElseTheAnySizeOneAndOldLinksStillCount() {
        val momos = Stock.Item("m", "Veg momos", "pcs", emptyList(), true, 1.0)
        val chutney = Stock.Item("ch", "Chutney", "kg", listOf(Stock.Use("vm", null, 0.01, "Veg Momos")), true, 2.0)
        val recipes = listOf(
            Bom.Recipe("a", Bom.MENU, "vm", "Full", null, "Veg Momos (Full)", 1.0, listOf(Bom.Line("m", 8.0, "pcs"))),
            Bom.Recipe("b", Bom.MENU, "vm", null, null, "Veg Momos", 1.0, listOf(Bom.Line("m", 4.0, "pcs"))),
        )
        assertEquals(mapOf("m" to 24.0, "ch" to 0.03), Bom.forSale(recipes, listOf(momos, chutney), "vm", "Full", 3.0).mapValues { Stock.round3(it.value) })
        assertEquals(8.0, Bom.forSale(recipes, listOf(momos, chutney), "vm", "Half", 2.0).getValue("m"), 0.0)
        assertTrue(Bom.forSale(recipes, listOf(momos), null, null, 1.0).isEmpty())
    }

    @Test fun productionTakesIngredientsAndAddsOutputAndSalesTakeTheBatter() {
        val maida = Stock.ensureItem(c, "Maida", "kg")
        val milk = Stock.ensureItem(c, "Milk", "ltr")
        val batter = Stock.saveItem(c, null, "Waffle batter", "kg", emptyList(), kind = Stock.SEMI, reorder = 3.5)
        Stock.addPurchase(c, day, maida.id, 10.0, 400.0, "", "")
        Stock.addPurchase(c, day, milk.id, 5.0, 300.0, "", "")
        val r = Bom.saveRecipe(c, Bom.Recipe("", Bom.STOCK, null, null, batter.id, "Waffle batter", 2.0, listOf(Bom.Line(maida.id, 1.0, "kg"), Bom.Line(milk.id, 1000.0, "ml"))), validFrom = day)
        Bom.saveRecipe(c, Bom.Recipe("", Bom.MENU, "nw", null, null, "Nutella Waffle", 1.0, listOf(Bom.Line(batter.id, 150.0, "g"))), validFrom = day)
        val b = Bom.produce(c, day, r, 3.0, 5.5, 0.5, "burnt")
        assertEquals(6.0, b.expected, 0.0)
        assertEquals(mapOf(maida.id to 3.0, milk.id to 3.0), b.components)
        assertEquals(120.0 + 180.0, b.cost, 0.001)
        assertTrue(b.number.startsWith("PB-261225-"))
        Sales.record(c, bill("b1", SaleLine("Nutella Waffle", 249.0, 10, itemId = "nw")))

        val rows = Stock.reconcile(c, day).associateBy { it.item.id }
        assertEquals(7.0, rows.getValue(maida.id).expected, 0.0)
        assertEquals(3.0, rows.getValue(maida.id).usedInProduction, 0.0)
        val bat = rows.getValue(batter.id)
        assertEquals(5.5, bat.produced, 0.0); assertEquals(1.5, bat.sold, 0.0); assertEquals(4.0, bat.expected, 0.0)

        // Stock now: with no count, everything since the start.
        val now = Stock.levels(c, day).associateBy { it.item.id }
        assertEquals(4.0, now.getValue(batter.id).qty, 0.0)
        assertFalse(now.getValue(batter.id).low)

        // A closing count, then the next day's sales come off it.
        Stock.setCount(c, day, batter.id, Stock.CLOSE, 3.8)
        Sales.record(c, bill("b2", SaleLine("Nutella Waffle", 249.0, 4, itemId = "nw"), at = noon + 86_400_000))
        val next = Stock.levels(c, "20261226").associateBy { it.item.id }.getValue(batter.id)
        assertEquals(3.2, next.qty, 0.0001)
        assertTrue(next.low)

        // Voided, the batch gives its ingredients back.
        Bom.voidBatch(c, b.id, "entered twice")
        assertEquals(10.0, Stock.reconcile(c, day).first { it.item.id == maida.id }.expected, 0.0)
        assertTrue(Reports.productionCsv(c, day, day).contains("VOID"))
    }

    @Test fun recipesComeInFromASheetAndGoBackOut() {
        val dish = Menu.all(c).first { it.variants.isNotEmpty() }
        val size = dish.variants.first().label
        val csv = """
            recipe_for,size,yield,ingredient,qty,unit,loss_pct
            ${dish.name},$size,1,Paneer,80,g,5
            ${dish.name},$size,1,Butter,"10",g,
            ${dish.name},,1,Paneer,40,g,
            Makhani gravy,,2,Tomato,1.5,kg,10
            ,,,Nothing,1,kg,
            ${dish.name},Jumbo,1,Paneer,1,g,
        """.trimIndent()
        val r = Bom.import(c, csv)
        assertEquals(3, r.recipes)
        assertEquals(4, r.newStockItems) // Paneer, Butter, Makhani gravy, Tomato
        assertEquals(2, r.problems.size)
        val recipes = Bom.recipes(c)
        val sized = Bom.recipeFor(recipes, dish.id, size)!!
        assertEquals(listOf(80.0, 10.0), sized.lines.map { it.qty })
        assertEquals(5.0, sized.lines.first().lossPct, 0.0)
        val gravy = Stock.items(c).first { it.name == "Makhani gravy" }
        assertEquals(Stock.SEMI, gravy.kind)
        assertEquals(2.0, Bom.productionRecipe(recipes, gravy.id)!!.yieldQty, 0.0)
        val out = Bom.toCsv(c)
        assertTrue(out, out.contains("Makhani gravy,,2,Tomato,1.5,kg,10"))
        assertEquals(listOf("a,b", "c\"d", ""), Bom.splitCsv("\"a,b\",\"c\"\"d\","))
    }

    @Test fun theKitchenSeesKotsWithTheirTimes() {
        Sales.record(c, bill("k1", SaleLine("Cold Coffee", 129.0, 2), at = noon))
        Sales.record(c, bill("k2", SaleLine("Water", 20.0, 1), at = noon + 60_000, kot = false))
        Sales.record(c, bill("k3", SaleLine("Shake", 150.0, 1), at = noon + 120_000).copy(voided = true))
        val t = Kds.tickets(c, day)
        assertEquals(listOf("bill:k1"), t.map { it.id })
        assertEquals(Kds.PENDING, t.single().status)
        Kds.setStatus(c, t.single(), Kds.READY)
        val done = Kds.tickets(c, day).single()
        assertTrue(done.done)
        assertNotNull(done.readyAt)
        assertTrue(Kds.toCsv(c, day, day).lines()[1].contains("READY"))
        assertFalse(Store.bill(c, "k2")!!.kot)
    }

    @Test fun reportsAddUpTheBillsAndSplitTheGst() {
        c.getSharedPreferences("parchipos", Context.MODE_PRIVATE).edit().putString("gstin", "09AAWFP3769R1ZS").commit()
        Sales.record(c, bill("r1", SaleLine("Momos", 105.0, 2)).copy(payment = "UPI"))
        Sales.record(c, bill("r2", SaleLine("Momos", 105.0, 1, taxRate = 5.0)))
        Sales.record(c, bill("r3", SaleLine("Momos", 105.0, 9)).copy(voided = true, voidReason = "test"))
        val s = Reports.summary(c, day, day)
        assertEquals(2, s.bills); assertEquals(1, s.voided)
        assertEquals(315.0, s.sales, 0.0); assertEquals(210.0, s.upi, 0.0); assertEquals(105.0, s.cash, 0.0)
        assertEquals(15.0, s.gst, 0.001); assertEquals(300.0, s.taxable, 0.001)
        val gst = Reports.gstSummary(c, day, day).lines()
        assertTrue(gst[1], gst[1].startsWith("2026-12-25,5,2,300.00,7.50,7.50,15.00,315.00"))
        val reg = Reports.salesRegister(c, day, day).lines()
        assertEquals(4, reg.count { it.isNotBlank() })
        assertTrue(Reports.itemSales(c, day, day).lines()[1].startsWith("Momos,,3,315.00"))
        assertTrue(Reports.payments(c, day, day).lines()[1].startsWith("2026-12-25,2,105.00,210.00"))
        assertEquals(listOf("20261230", "20261231", "20270101"), Reports.days("20261230", "20270101"))
    }

    @Test fun theGstSummaryCountsTheServiceCharge() {
        c.getSharedPreferences("parchipos", Context.MODE_PRIVATE).edit().putString("gstin", "09AAWFP3769R1ZS").commit()
        // ₹300 of food before tax with 10% on it, ₹30 of it, at 5% and 18%.
        val sale = bill("t1", SaleLine("Momos", 105.0, 2, taxRate = 5.0), SaleLine("Cola", 118.0, 1, taxRate = 18.0)).copy(serviceChargePct = 10.0)
        Sales.record(c, sale)
        val rows = Reports.gstSummary(c, day, day).lines().filter { it.isNotBlank() }.drop(1)
        assertTrue(rows[0], rows[0].startsWith("2026-12-25,5,1,220.00,5.50,5.50,11.00,231.00"))
        assertTrue(rows[1], rows[1].startsWith("2026-12-25,18,1,110.00,9.90,9.90,19.80,129.80"))
        assertEquals("the bill's own total", 360.8, sale.total, 0.0)
    }

    @Test fun aRecipeChangeIsANewVersionAndPastDaysKeepTheOldOne() {
        val momos = Stock.ensureItem(c, "Veg momos", "pcs")
        val chutney = Stock.ensureItem(c, "Chutney", "g")
        val base = Bom.Recipe("", Bom.MENU, "vm", null, null, "Veg Momos", 1.0, listOf(Bom.Line(momos.id, 8.0, "pcs")))
        val v1 = Bom.saveRecipe(c, base, "20261201", "Mudit", "owner", "first")
        val v2 = Bom.saveRecipe(c, base.copy(lines = listOf(Bom.Line(momos.id, 10.0, "pcs"), Bom.Line(chutney.id, 20.0, "g"))), day, "Jatin", "manager", "bigger plate")
        assertEquals(listOf(1, 2), listOf(v1.version, v2.version))
        assertEquals(2, Bom.recipes(c).size)
        Sales.record(c, bill("y", SaleLine("Veg Momos", 80.0, 2, itemId = "vm"), at = noon - 86_400_000))
        Sales.record(c, bill("t", SaleLine("Veg Momos", 80.0, 2, itemId = "vm")))
        assertEquals(16.0, Stock.reconcile(c, "20261224").first { it.item.id == momos.id }.sold, 0.0)
        assertEquals(20.0, Stock.reconcile(c, day).first { it.item.id == momos.id }.sold, 0.0)
        val names = mapOf(momos.id to "Veg momos", chutney.id to "Chutney")
        assertEquals(listOf("+ 20 g Chutney", "Veg momos 8 pcs → 10 pcs"), Bom.changes(v1, v2, names).sorted())
        val h = Bom.history(Bom.recipes(c), v2.key)
        assertEquals(listOf("Jatin", "Mudit"), h.map { it.savedBy })
        assertEquals("bigger plate", h.first().changeNote)
        Bom.removeRecipe(c, v2, "20261226", "Mudit", "owner")
        assertTrue(Bom.activeOn(Bom.recipes(c), "20261226").isEmpty())
        assertEquals(2, Bom.activeOn(Bom.recipes(c), day).single().lines.size)
        assertEquals(3, Bom.latest(Bom.recipes(c), v2.key)!!.version)
    }

    @Test fun recipeIdsAreTheirOwnSoOutletsAndPhonesNeverShareOne() {
        val momos = Stock.ensureItem(c, "Veg momos", "pcs")
        fun recipe(qty: Double) = Bom.Recipe("", Bom.MENU, "vm", "Full", null, "Veg Momos (Full)", 1.0, listOf(Bom.Line(momos.id, qty, "pcs")))
        // The first save here and the first save at another outlet: the server takes both only if the ids differ.
        val here = Bom.saveRecipe(c, recipe(8.0), "20261201", "Mudit", "owner")
        Store.saveRecord(c, Store.record(c, Bom.RECIPE, here.id)!!.copy(deleted = true))
        val there = Bom.saveRecipe(c, recipe(8.0), "20261201", "Asha", "owner")
        assertEquals(here.version, there.version)
        assertNotEquals(here.id, there.id)
        assertEquals(here.key, there.key)
    }

    @Test fun twoPhonesSavingTheSameVersionOfflineKeepBoth() {
        val momos = Stock.ensureItem(c, "Veg momos", "pcs")
        fun recipe(qty: Double) = Bom.Recipe("", Bom.MENU, "vm", null, null, "Veg Momos", 1.0, listOf(Bom.Line(momos.id, qty, "pcs")))
        Bom.saveRecipe(c, recipe(8.0), "20261201", "Mudit", "owner")
        val mine = Bom.saveRecipe(c, recipe(9.0), day, "Mudit", "owner")
        // The other phone hadn't heard of it, and saved its own version 2 a minute later.
        val rec = Store.record(c, Bom.RECIPE, mine.id)!!
        Store.saveRecord(c, rec.copy(id = "rcp_other", data = JSONObject(rec.data.toString()).put("savedBy", "Jatin").put("savedAt", mine.savedAt + 60_000)))
        val all = Bom.recipes(c)
        assertEquals(3, all.size)
        assertEquals(listOf("Jatin", "Mudit", "Mudit"), Bom.history(all, mine.key).map { it.savedBy })
        // The later one is in force, whichever arrived first.
        for (list in listOf(all, all.reversed())) {
            assertEquals("rcp_other", Bom.latest(list, mine.key)!!.id)
            assertEquals("rcp_other", Bom.activeOn(list, day).single().id)
        }
        assertEquals(3, Bom.saveRecipe(c, recipe(10.0), day, "Mudit", "owner").version)
    }

    @Test fun recipesSavedWithTheOldIdsAreStillRead() {
        val momos = Stock.ensureItem(c, "Veg momos", "pcs")
        val r = Bom.saveRecipe(c, Bom.Recipe("", Bom.MENU, "vm", null, null, "Veg Momos", 1.0, listOf(Bom.Line(momos.id, 8.0, "pcs"))), "20261201")
        val rec = Store.record(c, Bom.RECIPE, r.id)!!
        Store.saveRecord(c, rec.copy(deleted = true))
        Store.saveRecord(c, rec.copy(id = "rcp_m_vm_*"))
        assertEquals("rcp_m_vm_*", Bom.latest(Bom.recipes(c), r.key)!!.id)
        assertEquals(2, Bom.saveRecipe(c, r.copy(yieldQty = 2.0), day).version)
    }
}
