package com.parchipos.app

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.CompoundButton
import android.widget.EditText
import android.widget.TextView
import com.parchipos.app.access.Manager
import com.parchipos.app.data.Store
import com.parchipos.app.menu.Menu
import com.parchipos.app.menu.MenuActivity
import com.parchipos.app.sales.Payouts
import com.parchipos.app.sales.PayoutsActivity
import com.parchipos.app.stock.Bom
import com.parchipos.app.stock.MaterialsActivity
import com.parchipos.app.stock.Stock
import com.parchipos.app.stock.StockActivity
import com.parchipos.app.stock.Suppliers
import com.parchipos.app.till.Channels
import com.parchipos.app.till.Offers
import com.parchipos.app.till.OffersEditor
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
import org.robolectric.shadows.ShadowDialog

/** Purchases, batches, materials, offers and payout terms, filled in as the outlet fills them in. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BackOfficeFormsTest {

    private lateinit var c: Context
    private val today get() = Bom.dayOf(System.currentTimeMillis())

    @Before fun setUp() {
        Store.closeForTests()
        c = RuntimeEnvironment.getApplication()
        c.deleteDatabase("parchi.db")
        c.getSharedPreferences("parchipos", Context.MODE_PRIVATE).edit().clear().commit()
        Manager.lock()
        ShadowDialog.reset()
    }

    @After fun tearDown() = Store.closeForTests()

    private fun idle() = repeat(5) { shadowOf(Looper.getMainLooper()).idle() }
    private fun <A : Activity> open(type: Class<A>): A = Robolectric.buildActivity(type).setup().get().also { idle() }

    private fun views(v: View): List<View> = listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { views(v.getChildAt(it)) } else emptyList()
    private fun texts(v: View) = views(v).filterIsInstance<TextView>().map { it.text.toString() }

    /** Taps the words, or the row they are in. */
    private fun tap(within: View, label: String) {
        var v: View? = views(within).filterIsInstance<TextView>().first { it.text.toString().startsWith(label) }
        while (v != null && v !is CompoundButton && !v.hasOnClickListeners()) v = v.parent as? View
        v!!.performClick()
        idle()
    }
    private fun tap(a: Activity, id: Int) = tap(a.window.decorView, s(id))

    /** The one on top: a list picked from closes over the form that asked. */
    private fun dialog() = ShadowDialog.getShownDialogs().last { it.isShowing } as AlertDialog
    private fun form(): View = dialog().window!!.decorView
    private fun fields() = views(form()).filterIsInstance<EditText>()
    private fun pick(row: Int) { shadowOf(dialog()).clickOnItem(row); idle() }
    private fun ok() { dialog().getButton(AlertDialog.BUTTON_POSITIVE).performClick(); idle() }
    private fun s(id: Int) = c.getString(id)

    @Test fun aPurchaseOnCreditMakesTheMaterialAndOwesTheSupplier() {
        val a = open(StockActivity::class.java)
        tap(a, R.string.btn_purchase)
        val (name, qty, cost, supplier) = fields()
        ok()
        assertNotNull(name.error)
        name.setText("Sugar")
        ok()
        assertNotNull(qty.error)
        // A new material: its unit is asked for.
        tap(form(), c.getString(R.string.purchase_loose_btn, "pcs"))
        pick(Stock.UNITS.indexOf("kg"))
        qty.setText("5")
        cost.setText("200")
        ok()
        assertNotNull("owed to nobody", supplier.error)
        supplier.setText("Ram Traders")
        fields()[4].setText("b-7")
        fields()[5].setText("Festival")
        ok()

        val sugar = Stock.items(c).single()
        assertEquals("Sugar" to "kg", sugar.name to sugar.unit)
        val p = Stock.purchases(c).single()
        assertEquals(listOf(sugar.id, 5.0, 200.0, today, "Festival", "", 200.0),
            listOf(p.stockId, p.qty, p.cost, p.day, p.note, p.packText, Suppliers.balances(c).values.single()))
        assertEquals("b-7", p.billNo.lowercase())
        assertTrue(texts(a.window.decorView).any { "Sugar" in it })
    }

    @Test fun aPurchaseInPacksPaidInCashComesOffTheTill() {
        Stock.saveItem(c, null, "Milk", "ltr", emptyList(), packs = listOf(Stock.Pack("Crate", 12.0)))
        tap(open(StockActivity::class.java), R.string.btn_purchase)
        val (name, qty, cost, supplier) = fields()
        name.setText("milk")
        name.onFocusChangeListener.onFocusChange(name, false)
        qty.setText("2")
        assertTrue("a known material comes in its pack", c.getString(R.string.purchase_makes, "24", "ltr") in texts(form()))
        cost.setText("1200")
        supplier.setText("Amul")
        tap(form(), "Cash")
        ok()
        val p = Stock.purchases(c).single()
        assertEquals(listOf(24.0, "2 × Crate"), listOf(p.qty, p.packText))
        assertEquals(0.0, Suppliers.balances(c).values.single(), 0.001)
        assertEquals(1200.0, Suppliers.cashPaid(c, today), 0.001)
        assertEquals(p.id, Suppliers.payments(c).single().purchaseId)
    }

    @Test fun aBatchTakesItsIngredientsAndStocksWhatCameOut() {
        val flour = Stock.saveItem(c, null, "Flour", "kg", emptyList())
        val batter = Stock.saveItem(c, null, "Batter", "ltr", emptyList(), kind = Stock.SEMI)
        Bom.saveRecipe(c, recipe(batter.id, Bom.Line(flour.id, 2.0, "kg")))
        val a = open(StockActivity::class.java)
        tap(a, R.string.btn_production)
        pick(0)
        val (count, made, spoiled, why) = fields()
        count.setText("3")
        assertEquals("the yield follows the batches", "15", made.text.toString())
        assertTrue(texts(form()).toString(), texts(form()).any { "−6 kg Flour" in it })
        count.setText("0"); ok()
        assertNotNull(count.error)
        count.setText("3"); made.setText("14"); spoiled.setText("1"); why.setText("Spilt")
        ok()
        val b = Bom.batches(c).single()
        assertEquals(listOf(3.0, 15.0, 14.0, today), listOf(b.batchCount, b.expected, b.produced, b.day))
        assertTrue(texts(a.window.decorView).any { "Batter" in it })
    }

    @Test fun aMaterialKeepsItsNameToItselfAndItsUnitOnceBought() {
        Stock.saveItem(c, null, "Milk", "ltr", emptyList())
        val a = open(MaterialsActivity::class.java)
        tap(a.window.decorView, "+ " + s(R.string.material_new))
        fields()[0].setText("milk"); ok()
        assertNotNull("two materials with one name", fields()[0].error)
        fields()[0].setText("Paneer"); fields()[1].setText("Dairy"); fields()[2].setText("3")
        tap(form(), c.getString(R.string.stock_unit, "pcs")); pick(Stock.UNITS.indexOf("kg"))
        ok()
        val paneer = Stock.items(c).single { it.name == "Paneer" }
        assertEquals(listOf("kg", "Dairy", 3.0, Stock.RAW), listOf(paneer.unit, paneer.category, paneer.reorder, paneer.kind))

        Stock.addPurchase(c, today, paneer.id, 1.0, 300.0, "", "")
        tap(a.window.decorView, "Paneer")
        tap(form(), c.getString(R.string.stock_unit, "kg")); pick(Stock.UNITS.indexOf("pcs"))
        ok()
        assertTrue("its purchases are in kg", dialog().isShowing)
        // Not to g either: 1 kg bought would read as 1 g.
        tap(form(), c.getString(R.string.material_unit_locked, "kg")); pick(Stock.UNITS.indexOf("g"))
        ok()
        assertTrue("its purchases are in kg", dialog().isShowing)
        assertEquals("kg", Stock.items(c).single { it.name == "Paneer" }.unit)
        dialog().getButton(AlertDialog.BUTTON_NEUTRAL).performClick(); idle()
        assertFalse(Stock.items(c, includeOff = true).single { it.name == "Paneer" }.active)
    }

    @Test fun anOfferIsAddedChangedAndDeleted() {
        val a = open(MenuActivity::class.java)
        OffersEditor(a).list()
        ok()
        val (name, min) = fields()
        ok()
        assertNotNull(name.error)
        val editor = dialog()
        tap(form(), s(R.string.offer_pick_item))
        pick(0)
        assertTrue("the offer is named after its item", name.text.startsWith("Free "))
        min.setText("300")
        editor.getButton(AlertDialog.BUTTON_POSITIVE).performClick(); idle()
        val o = Offers.all(c).single()
        assertEquals(listOf(Menu.all(c).first().id, 300.0, null, true), listOf(o.itemId, o.minBill, o.channel, o.active))

        pick(0)
        assertEquals("300", fields()[1].text.toString())
        fields()[1].setText("-1"); ok()
        assertNotNull(fields()[1].error)
        fields()[1].setText("500"); tap(form(), s(R.string.offer_where_counter)); tap(form(), s(R.string.offer_label_active)); ok()
        val changed = Offers.all(c).single()
        assertEquals(listOf(o.id, 500.0, Offers.COUNTER, false), listOf(changed.id, changed.minBill, changed.channel, changed.active))

        pick(0)
        dialog().getButton(AlertDialog.BUTTON_NEUTRAL).performClick(); idle()
        assertTrue(Offers.all(c).isEmpty())
    }

    @Test fun payoutTermsAreReadBackAsTyped() {
        val a = open(PayoutsActivity::class.java)
        val swiggy = Payouts.accounts(c, listOf(Channels.SWIGGY)).first()
        tap(a, R.string.btn_edit_terms)
        val typed = listOf("22", "18", "2", "3", "1", "5", "0", "50", "4", "2026-12-01", "3")
        fields()[0].setText("120"); ok()
        assertNotNull("over 100%", fields()[0].error)
        fields().zip(typed).forEach { (f, v) -> f.setText(v) }
        fields()[9].setText("2026-13-01"); ok()
        assertNotNull("no 13th month", fields()[9].error)
        fields()[9].setText(typed[9])
        tap(form(), s(R.string.terms_label_on_packing))
        tap(form(), s(R.string.terms_label_ads_on))
        val terms = dialog()
        val days = views(form()).filterIsInstance<TextView>().last { it.hasOnClickListeners() && it.isShown && it.text.endsWith("day") }
        days.performClick(); idle()
        pick(2)
        terms.getButton(AlertDialog.BUTTON_POSITIVE).performClick(); idle()
        val t = Payouts.terms(c, swiggy)
        assertEquals(listOf(22.0, false, 18.0, 2.0, 3.0, 1.0, 5.0, 0.0, 50.0, 4.0, true, "20261201", 3, java.util.Calendar.WEDNESDAY),
            listOf(t.commissionPct, t.commissionOnPacking, t.gstOnFeesPct, t.feePct, t.feePerOrder, t.tdsPct, t.platformGstPct, t.feesOnGstPct,
                t.restaurantDiscountSharePct, t.adsPct, t.adsOn, t.adsFrom, t.payoutAfterDays, t.weekStart))
        assertTrue(texts(a.window.decorView).any { "22" in it && "18" in it })
    }

    private fun recipe(stockId: String, vararg lines: Bom.Line) =
        Bom.Recipe("", Bom.STOCK, null, null, stockId, "Batter", 5.0, lines.toList())
}
