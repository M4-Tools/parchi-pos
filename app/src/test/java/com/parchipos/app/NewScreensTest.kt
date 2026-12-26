package com.parchipos.app

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
import android.graphics.Rect
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import com.parchipos.app.access.Manager
import com.parchipos.app.access.Pin
import com.parchipos.app.customers.CustomersActivity
import com.parchipos.app.data.Store
import com.parchipos.app.menu.Menu
import com.parchipos.app.menu.MenuActivity
import com.parchipos.app.menu.MenuItem
import com.parchipos.app.menu.Variant
import com.parchipos.app.sales.ReportsActivity
import com.parchipos.app.sales.Sale
import com.parchipos.app.sales.SaleLine
import com.parchipos.app.sales.Sales
import com.parchipos.app.sales.SalesActivity
import com.parchipos.app.stock.Bom
import com.parchipos.app.stock.MaterialsActivity
import com.parchipos.app.stock.RecipesActivity
import com.parchipos.app.stock.Stock
import com.parchipos.app.stock.StockActivity
import com.parchipos.app.stock.Suppliers
import com.parchipos.app.stock.SuppliersActivity
import com.parchipos.app.sync.Cloud
import com.parchipos.app.sync.CloudSetup
import com.parchipos.app.tables.KitchenActivity
import com.parchipos.app.till.SplitPay
import com.parchipos.app.ui.ParchiActivity
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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

/** Stock, Materials, Recipes, Suppliers, Reports, Customers and Kitchen: readable, whole and reachable on every size of screen. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w393dp-h852dp")
class NewScreensTest {

    private lateinit var c: Context
    private val screens = listOf(StockActivity::class.java, MaterialsActivity::class.java, RecipesActivity::class.java, SuppliersActivity::class.java,
        ReportsActivity::class.java, CustomersActivity::class.java, KitchenActivity::class.java)

    @Before fun setUp() {
        Store.closeForTests()
        c = RuntimeEnvironment.getApplication()
        c.deleteDatabase("parchi.db")
        c.getSharedPreferences("parchipos", Context.MODE_PRIVATE).edit().clear().commit()
        Manager.lock()
        ShadowAlertDialog.reset()
        Menu.replaceAll(c, listOf(MenuItem("itm_1", "Paneer Steam Momos", 100.0, "Momos", listOf(Variant("Half", 60.0), Variant("Full", 100.0)))))
        val milk = Stock.saveItem(c, null, "Milk", "ltr", emptyList(), packs = listOf(Stock.Pack("Crate", 12.0)))
        Stock.saveItem(c, null, "Waffle batter", "kg", emptyList(), kind = Stock.SEMI)
        Bom.saveRecipe(c, Bom.Recipe("", Bom.MENU, "itm_1", null, null, "Paneer Steam Momos", 1.0, listOf(Bom.Line(milk.id, 100.0, "ml"))))
        Suppliers.saveSupplier(c, Suppliers.Supplier("", "Amul Dairy", "9000000001", "", "", 1200.0, true, ""))
        for (k in 1..5) Sales.record(c, Sale(id = "b$k", uid = "b$k", token = k, time = System.currentTimeMillis() - k * 1000, payment = "CASH", customer = "Ravi", customerPhone = "9000000001",
            lines = listOf(SaleLine("Paneer Steam Momos (Full)", 100.0, 2, itemId = "itm_1", variant = "Full")), kot = true))
    }

    @After fun tearDown() = Store.closeForTests()

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()
    private fun <T : Activity> open(type: Class<T>): T = Robolectric.buildActivity(type).setup().get().also { idle() }
    private fun views(v: View): List<View> = listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { views(v.getChildAt(it)) } else emptyList()
    private fun views(a: Activity) = views(a.window.decorView)
    private fun dialog() = ShadowAlertDialog.getLatestAlertDialog() as AlertDialog
    private fun button(a: Activity, text: String) = views(a).first { it is Button && it.isShown && it.text.toString().startsWith(text) } as Button

    /** Every word on every button is drawn: no line past its edge, no "…", and nothing off the side of the screen. */
    private fun nothingClipped(where: String, root: View) {
        for (b in views(root).filterIsInstance<Button>().filter { it.isShown && it.text.isNotEmpty() }) {
            val l = b.layout
            assertNotNull("$where: ${b.text}", l)
            assertTrue("$where: \"${b.text}\" needs ${l.height}px, has ${b.height - b.paddingTop - b.paddingBottom}", l.height <= b.height - b.compoundPaddingTop - b.compoundPaddingBottom)
            assertTrue("$where: \"${b.text}\" is shortened", (0 until l.lineCount).all { l.getEllipsisCount(it) == 0 })
            // A word broken over two lines reads as cut off.
            for (i in 0 until l.lineCount - 1) assertTrue("$where: \"${b.text}\" breaks inside a word",
                l.getLineEnd(i).let { e -> b.text[e - 1] == ' ' || b.text[e] == ' ' || b.text[e - 1] == '/' || b.text[e - 1] == '-' })
            val at = IntArray(2).also(b::getLocationInWindow)
            assertTrue("$where: \"${b.text}\" runs off the side", at[0] >= 0 && at[0] + b.width <= root.width)
        }
    }

    private fun everyScreenIsWhole() = screens.forEach { type -> open(type).let { nothingClipped(type.simpleName, it.window.decorView) } }

    @Test fun wholeOnACommonPhone() = everyScreenIsWhole()
    @Test @Config(qualifiers = "w320dp-h640dp") fun wholeOnASmallPhone() = everyScreenIsWhole()
    @Test @Config(qualifiers = "w360dp-h780dp") fun wholeWithLargeText() { RuntimeEnvironment.setFontScale(1.3f); everyScreenIsWhole() }
    @Test @Config(qualifiers = "w320dp-h640dp") fun wholeOnASmallPhoneWithLargeText() { RuntimeEnvironment.setFontScale(1.3f); everyScreenIsWhole() }

    @Test fun everyScreenHasItsWayBack() = screens.forEach { type ->
        val a = open(type)
        val back = a.findViewById<Button>(R.id.btnBack)
        assertEquals("Back", back.contentDescription)
        assertTrue(type.simpleName, back.isShown)
        back.performClick()
        assertTrue(type.simpleName, a.isFinishing)
    }

    /** How many cards share the top row: they are all at the height of the first. */
    private fun kitchenColumns(): Int {
        val starts = views(open(KitchenActivity::class.java)).filter { it is Button && it.text == c.getString(R.string.kds_start) }
            .map { IntArray(2).also(it::getLocationInWindow)[1] }
        assertEquals(5, starts.size)
        return starts.count { it == starts.first() }
    }

    @Test fun theKitchenIsOneColumnOnAPhone() = assertEquals(1, kitchenColumns())
    @Test @Config(qualifiers = "w800dp-h1280dp") fun andTwoOnATabletUpright() = assertEquals(2, kitchenColumns())
    @Test @Config(qualifiers = "w1280dp-h800dp-land") fun andFourOnItsSide() = assertEquals(4, kitchenColumns())

    private fun light(colour: Int): Double {
        fun part(v: Int) = (v / 255.0).let { if (it <= 0.03928) it / 12.92 else Math.pow((it + 0.055) / 1.055, 2.4) }
        return 0.2126 * part(Color.red(colour)) + 0.7152 * part(Color.green(colour)) + 0.0722 * part(Color.blue(colour))
    }

    private fun faintTextReads() {
        val ink = light(c.getColor(R.color.ink_faint))
        for (paper in listOf(R.color.bg, R.color.bg_2, R.color.card, R.color.field_fill, R.color.danger_soft)) {
            val p = light(c.getColor(paper))
            val ratio = (maxOf(ink, p) + 0.05) / (minOf(ink, p) + 0.05)
            assertTrue("${c.resources.getResourceEntryName(paper)}: $ratio", ratio >= 4.5)
        }
    }

    @Test fun faintTextReadsInLight() = faintTextReads()
    @Test @Config(qualifiers = "night") fun faintTextReadsInDark() = faintTextReads()

    @Test fun aPackHasItsOwnRemoveButtonAndStopCountingIsRed() {
        val a = open(MaterialsActivity::class.java)
        views(a).first { it is TextView && it.text.startsWith("Milk") }.let { var v: View? = it; while (v != null && !v.hasOnClickListeners()) v = v.parent as? View; v!!.performClick() }
        idle()
        val root = dialog().window!!.decorView
        val x = views(root).first { it.contentDescription == "Remove Crate" }
        val density = c.resources.displayMetrics.density
        assertTrue(x.width >= 48 * density && x.height >= 48 * density)
        // A tap on the words leaves it alone; only the ✕ takes it off.
        views(root).first { it is TextView && it.text.startsWith("Crate") }.performClick(); idle()
        assertTrue(views(root).any { it is TextView && it.text.startsWith("Crate") })
        x.performClick(); idle()
        assertFalse(views(root).any { it is TextView && it.text.startsWith("Crate") })
        assertEquals(c.getColor(R.color.danger), dialog().getButton(AlertDialog.BUTTON_NEUTRAL).currentTextColor)
    }

    @Test fun reportsTicksTheRangeShowing() {
        val a = open(ReportsActivity::class.java)
        assertEquals("✓ Today", button(a, "✓").text.toString())
        button(a, c.getString(R.string.range_yesterday)).performClick(); idle()
        assertEquals(listOf("✓ Yesterday"), views(a).filter { it is Button && it.text.startsWith("✓") }.map { (it as Button).text.toString() })
        button(a, c.getString(R.string.range_month)).performClick(); idle()
        assertEquals("✓ " + c.getString(R.string.range_month), button(a, "✓").text.toString())
    }

    @Test fun oneSupplierIsNotSeveral() {
        assertTrue(views(open(SuppliersActivity::class.java)).any { it is TextView && it.text.toString() == "₹1,200 owed to 1 supplier" })
    }

    @Test fun splitNamesItsField() {
        SplitPay.ask(open(CustomersActivity::class.java), 200.0) {}
        idle()
        val all = views(dialog().window!!.decorView)
        val field = all.filterIsInstance<EditText>().single()
        assertEquals("Cash received (₹)", all.filterIsInstance<TextView>().single { it.labelFor == field.id && field.id != View.NO_ID }.text.toString())
        field.setText("50")
        assertTrue(all.filterIsInstance<TextView>().any { it.text.toString() == "Cash received (₹)" && it.isShown })
    }

    /** The app lock and the manager's idle clock live in [ParchiActivity]: a screen outside it stays open when the app locks. */
    @Test fun theLockCoversEveryScreen() {
        val all = c.packageManager.getPackageInfo(c.packageName, android.content.pm.PackageManager.GET_ACTIVITIES).activities!!
            .map { it.name }.filter { it.startsWith("com.parchipos.app.") && !it.endsWith(".LockActivity") }
        assertTrue(all.size >= 15)
        assertEquals(emptyList<String>(), all.filterNot { ParchiActivity::class.java.isAssignableFrom(Class.forName(it)) })
    }

    @Test fun staffSeeNoOtherProductsNames() {
        for (f in R.string::class.java.fields) {
            val s = c.resources.getText(f.getInt(null)).toString()
            for (word in listOf("IceCreamOS", "OmniPOS", "BOM")) assertFalse("${f.name}: $s", s.contains(word))
        }
    }

    // ── The menu ──────────────────────────────────────────────────────

    private fun connect(withPin: Boolean) {
        val salt = "00112233445566778899aabbccddeeff"
        Cloud.saveMe(c, Cloud.Me("https://cloud.test", "dev_me", "pk_acc_x_key", "acc_x", "Shop", "out_1", "Main", "A", "Counter", 1))
        if (withPin) Store.saveRecord(c, Store.Rec("staff", "usr_1", org.json.JSONObject().put("name", "Asha").put("role", "owner").put("active", true)
            .put("outletIds", org.json.JSONArray()).put("pinSalt", salt).put("pinVerifier", Pin.verifier(Pin.key("2468", salt))), seq = 1))
    }

    @Test fun tappingAnItemOnALockedMenuAsksForThePin() {
        connect(withPin = true)
        val a = open(MenuActivity::class.java)
        views(a).first { it.contentDescription == "Edit Paneer Steam Momos" }.performClick(); idle()
        assertTrue(views(dialog().window!!.decorView).any { it is EditText && it.hint == c.getString(R.string.hint_pin) })
    }

    @Test fun withNoPinToAskForItSaysWhy() {
        connect(withPin = false)
        views(open(MenuActivity::class.java)).first { it.contentDescription == "Edit Paneer Steam Momos" }.performClick(); idle()
        assertNull(ShadowAlertDialog.getLatestAlertDialog())
        assertEquals(c.getString(R.string.menu_no_pin), org.robolectric.shadows.ShadowToast.getTextOfLatestToast())
    }

    private fun menuRowsKeepRoomForTheName() {
        connect(withPin = true)
        Manager.begin(CloudSetup.staff(c).single(), Pin.key("2468", "00112233445566778899aabbccddeeff"))
        val a = open(MenuActivity::class.java)
        val name = views(a).first { it is TextView && it.text.toString() == "Paneer Steam Momos" } as TextView
        assertTrue("${name.width}px", name.width >= 140 * c.resources.displayMetrics.density)
        val edit = views(a).first { it.contentDescription == "Edit Paneer Steam Momos" }
        assertTrue(Rect().let { edit.getGlobalVisibleRect(it) && it.width() == edit.width })
        Manager.lock()
    }

    @Test fun menuNamesKeepTheirRoom() = menuRowsKeepRoomForTheName()
    @Test @Config(qualifiers = "w320dp-h640dp") fun menuNamesKeepTheirRoomOnASmallPhone() = menuRowsKeepRoomForTheName()

    @Test fun addOnStartsInItsCategory() {
        button(open(MenuActivity::class.java), "+ Add-on").performClick(); idle()
        val d = org.robolectric.shadows.ShadowDialog.getLatestDialog()
        assertTrue(views(d.window!!.decorView).any { it is EditText && it.text.toString() == "Add-ons" })
    }

    @Test fun theKitchenAndReportsAreAtTheTopOfSales() {
        val a = open(SalesActivity::class.java)
        for (id in listOf(R.id.btnKitchen, R.id.btnReports, R.id.btnStock, R.id.btnCustomers)) {
            val b = a.findViewById<View>(id)
            assertTrue(Rect().let { b.getGlobalVisibleRect(it) && it.height() == b.height && it.bottom < 300 * c.resources.displayMetrics.density })
        }
    }
}
