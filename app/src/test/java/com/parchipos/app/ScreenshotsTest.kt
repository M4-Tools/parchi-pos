package com.parchipos.app

import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import com.parchipos.app.customers.CustomersActivity
import com.parchipos.app.customers.LedgerActivity
import com.parchipos.app.data.Bills
import com.parchipos.app.data.Store
import com.parchipos.app.menu.Menu
import com.parchipos.app.menu.MenuActivity
import com.parchipos.app.menu.MenuItem
import com.parchipos.app.sales.CREDIT
import com.parchipos.app.sales.Expenses
import com.parchipos.app.sales.ONLINE
import com.parchipos.app.sales.ReportsActivity
import com.parchipos.app.sales.Sale
import com.parchipos.app.sales.SaleLine
import com.parchipos.app.sales.Sales
import com.parchipos.app.sales.SalesActivity
import com.parchipos.app.settings.Prefs
import com.parchipos.app.settings.SettingsActivity
import com.parchipos.app.stock.Bom
import com.parchipos.app.stock.MaterialsActivity
import com.parchipos.app.stock.RecipesActivity
import com.parchipos.app.stock.Stock
import com.parchipos.app.stock.StockActivity
import com.parchipos.app.stock.Suppliers
import com.parchipos.app.stock.SuppliersActivity
import com.parchipos.app.sync.Cloud
import com.parchipos.app.sync.CloudActivity
import com.parchipos.app.sync.CloudApi
import com.parchipos.app.sync.SyncEngine
import com.parchipos.app.tables.KitchenActivity
import com.parchipos.app.tables.OrderActivity
import com.parchipos.app.tables.Tables
import com.parchipos.app.tables.TablesActivity
import com.parchipos.app.till.HeldOrders
import com.parchipos.app.till.Offers
import com.parchipos.app.till.OrderType
import com.parchipos.app.till.SplitPay
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assume.assumeTrue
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
import java.io.File
import java.io.FileOutputStream

/**
 * Renders every screen to PNG, for UI reviews: before and after pictures of a
 * change, at phone, folding-phone and tablet sizes, light and dark. Skipped
 * unless PARCHI_SHOTS names an output folder; PARCHI_SHOP may name a records
 * dump (category, menuItem, outlet, customer, rules, table) to use a real menu.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class ScreenshotsTest {

    private lateinit var c: Context
    private lateinit var out: File
    private val me = Cloud.Me("https://cloud.test", "dev_galla", "pk_acc_x_key", "acc_x", "Scoops and Sips", "out_main", "Main", "B", "Galla", 1)

    @Before fun setUp() {
        val dir = System.getenv("PARCHI_SHOTS")
        assumeTrue("PARCHI_SHOTS not set", !dir.isNullOrBlank())
        out = File(dir!!).apply { mkdirs() }
        Store.closeForTests()
        c = RuntimeEnvironment.getApplication()
        c.filesDir.listFiles()?.forEach { it.deleteRecursively() }
        c.deleteDatabase("parchi.db")
        c.getSharedPreferences("parchipos", Context.MODE_PRIVATE).edit().clear().commit()
        CloudApi.transport = object : CloudApi.Transport {
            override fun request(method: String, url: String, bearer: String?, body: String?): Pair<Int, String> {
                val msgs = JSONObject(body ?: "{}").optJSONArray("messages") ?: JSONArray()
                val changes = (0 until msgs.length()).map { msgs.getJSONObject(it) }.firstOrNull { it.optString("type") == "push" }?.getJSONArray("changes") ?: JSONArray()
                val acks = JSONArray().apply { for (i in 0 until changes.length()) changes.getJSONObject(i).let { put(JSONObject().put("kind", it.getString("kind")).put("id",
                    it.getString("id")).put("seq", 1000 + i)) } }
                return 200 to JSONObject().put("protocol", 1).put("messages", JSONArray()
                    .put(JSONObject().put("type", "hello").put("serverTime", System.currentTimeMillis()).put("invoiceSerials", JSONObject()))
                    .put(JSONObject().put("type", "ack").put("results", acks))
                    .put(JSONObject().put("type", "changes").put("records", JSONArray()).put("last", 900).put("more", false))).toString()
            }
        }
        seed()
    }

    @After fun tearDown() {
        CloudApi.transport = CloudApi.Http
        Store.closeForTests()
    }

    // ---- data ----

    private var seq = 1L
    private fun apply(kind: String, id: String, outletId: String?, data: JSONObject, byDevice: String? = null) {
        SyncEngine.applyRecord(c, me, JSONObject().put("kind", kind).put("id", id).put("outletId", outletId ?: JSONObject.NULL)
            .put("seq", seq++).put("updatedAt", System.currentTimeMillis() - 3_600_000).put("deleted", false).put("data", data)
            .put("byDevice", byDevice ?: JSONObject.NULL))
    }

    private data class Item(val id: String, val name: String, val price: Double, val variant: String?, val tax: Double?)
    private val items = mutableListOf<Item>()

    private fun seed() {
        Cloud.saveMe(c, me)
        Store.put(c, "cloud.windowDone", "1")
        Store.put(c, "cloud.devices", JSONArray()
            .put(JSONObject().put("id", "dev_tab").put("name", "Tab").put("letter", "A").put("outletId", me.outletId).put("status", "active"))
            .put(JSONObject().put("id", me.deviceId).put("name", "Galla").put("letter", "B").put("outletId", me.outletId).put("status", "active"))
            .put(JSONObject().put("id", "dev_jatin").put("name", "Jatin Phone").put("letter", "C").put("outletId", me.outletId).put("status", "active"))
            .toString())
        val shop = System.getenv("PARCHI_SHOP")?.let { File(it) }?.takeIf { it.exists() }?.let { JSONObject(it.readText()) }
        if (shop != null) {
            // The built-in sample menu goes; the account's comes in as a connected device gets it.
            for (kind in listOf("menuItem", "category")) Store.records(c, kind, includeDeleted = true).forEach { Store.deleteRow(c, kind, it.id) }
            for (kind in listOf("rules", "category", "menuItem", "customer")) {
                val recs = shop.optJSONArray(kind) ?: continue
                for (i in 0 until recs.length()) recs.getJSONObject(i).let { if (!it.optBoolean("deleted")) apply(kind, it.getString("id"),
                    it.optString("outletId").takeIf { o -> o.isNotEmpty() && o != "null" }?.let { me.outletId }, it.getJSONObject("data")) }
            }
            val outlet = (0 until shop.getJSONArray("outlet").length()).map { shop.getJSONArray("outlet").getJSONObject(it) }.first { it.getJSONObject("data").optString("name") == "Main" }
            apply("outlet", me.outletId, me.outletId, outlet.getJSONObject("data").put("serviceCharge", JSONObject().put("pct", 5).put("label", "Service charge"))
                .put("channels", JSONArray().put("SWIGGY").put("ZOMATO")))
            val menu = shop.getJSONArray("menuItem")
            for (i in 0 until menu.length()) {
                val m = menu.getJSONObject(i)
                if (m.optBoolean("deleted")) continue
                val d = m.getJSONObject("data")
                val tax = if (d.has("taxRate") && !d.isNull("taxRate")) d.getDouble("taxRate") else null
                val vs = d.optJSONArray("variants")
                if (vs != null && vs.length() > 0) vs.getJSONObject(0).let { items += Item(m.getString("id"), d.getString("name"), it.getLong("price") / 100.0, it.getString("label"), tax) }
                else items += Item(m.getString("id"), d.getString("name"), d.getLong("price") / 100.0, null, tax)
            }
        } else {
            Menu.replaceAll(c, listOf(MenuItem("", "KitKat Shake", 100.0, "Shakes"), MenuItem("", "Cheese Balls", 90.0, "Cheese Balls"), MenuItem("", "Paan Scoop", 50.0, "Scoops")))
            items += Item("", "KitKat Shake", 100.0, null, null)
            items += Item("", "Cheese Balls", 90.0, null, null)
            items += Item("", "Paan Scoop", 50.0, null, null)
        }
        for ((i, t) in listOf("T1", "T2", "T3", "T4", "T5", "T6").withIndex()) {
            apply("table", "tbl_$i", me.outletId, JSONObject().put("name", t).put("area", if (i < 4) "Inside" else "Terrace").put("seats", 4).put("sort", i + 1).put("active", true))
        }

        // Today's counter bills from three devices, a void, a credit bill, a discount.
        val now = System.currentTimeMillis()
        val customers = shop?.optJSONArray("customer")?.let { a -> (0 until a.length()).map { a.getJSONObject(it).let { r -> r.getString("id") to r.getJSONObject("data").getString("name") } } }
            ?: run { apply("customer", "cust_ramesh", me.outletId, JSONObject().put("name", "Ramesh Kumar")); listOf("cust_ramesh" to "Ramesh Kumar") }
        val pays = listOf("CASH", "UPI", "UPI", "CASH", "UPI")
        for (k in 0 until 14) {
            val dev = listOf("dev_tab" to ("A" to "Tab"), me.deviceId to ("B" to "Galla"), "dev_jatin" to ("C" to "Jatin Phone"))[k % 3]
            val t = now - (14 - k) * 17 * 60_000L
            val lines = (0..(k % 3)).map { j -> items[(k * 7 + j * 5) % items.size].let { SaleLine(it.name, it.price, 1 + (k + j) % 2, itemId = it.id.ifEmpty { null },
                variant = it.variant, taxRate = it.tax) } }
            val credit = k == 9 && customers.isNotEmpty()
            val sale = Sale(
                id = Sales.billId(t, dev.second.first, k / 3 + 1), token = k / 3 + 1, time = t, updatedAt = t, lines = lines,
                payment = if (credit) CREDIT else pays[k % pays.size], customer = if (credit) customers[0].second else "",
                customerId = if (credit) customers[0].first else null, letter = dev.second.first,
                voided = k == 5, voidReason = if (k == 5) "Customer left" else "",
                discount = if (k == 7) 20.0 else 0.0, discountReason = if (k == 7) "Regular" else "",
                deviceId = dev.first, origin = dev.second.second, phone = if (dev.first == me.deviceId) "" else dev.second.second,
            )
            if (dev.first == me.deviceId) Sales.record(c, sale)
            else apply("bill", sale.uid, me.outletId, Bills.toData(sale, null), dev.first)
        }

        // The day's expenses: milk from the drawer, gas by UPI, a repair the owner paid.
        val today = Expenses.dayOf(now)
        Expenses.add(c, today, 350.0, "Milk & dairy", Expenses.CASH, "Amul, 10 L")
        Expenses.add(c, today, 120.0, "Gas", Expenses.UPI, "")
        Expenses.add(c, today, 500.0, "Repairs", Expenses.OWNER, "Freezer door")

        // Tables: T1 eating (two rounds), T2 bill printed, T5 just seated.
        val tables = Tables.tables(c)
        val t1 = Tables.open(c, tables.first { it.name == "T1" }, 4)
        Tables.send(c, t1.id, listOf(line(0, 2), line(3, 1, "less spicy"), line(6, 2)))
        Tables.send(c, t1.id, listOf(line(9, 2)))
        val t2 = Tables.open(c, tables.first { it.name == "T2" }, 2)
        Tables.send(c, t2.id, listOf(line(1, 1), line(4, 2)))
        val r2 = Tables.rounds(c, setOf(t2.id))
        Tables.bill(c, Tables.order(c, t2.id)!!, "T2", Tables.net(r2).first, r2.map { it.id }, 0.0, "", 5.0, emptyList())
        val t5 = Tables.open(c, tables.first { it.name == "T5" }, null)
        Tables.send(c, t5.id, listOf(line(2, 1)))
    }

    private fun line(i: Int, qty: Int, note: String = "") = items[i % items.size].let { Tables.Line(it.name, it.price, qty, note, itemId = it.id.ifEmpty { null },
        variant = it.variant, taxRate = it.tax) }

    // ---- rendering ----

    private fun idle() {
        repeat(20) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(20) }
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun save(name: String, v: View) {
        idle()
        val dm = c.resources.displayMetrics
        if (v.width == 0 || v.height == 0) {
            v.measure(View.MeasureSpec.makeMeasureSpec(dm.widthPixels, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(dm.heightPixels, View.MeasureSpec.AT_MOST))
            v.layout(0, 0, v.measuredWidth, v.measuredHeight)
        }
        val bmp = Bitmap.createBitmap(maxOf(1, v.width), maxOf(1, v.height), Bitmap.Config.ARGB_8888)
        bmp.eraseColor(Color.TRANSPARENT)
        v.draw(Canvas(bmp))
        FileOutputStream(File(out, "$name.png")).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun shot(name: String, a: Activity) = save(name, a.window.decorView)

    /** A scrolling screen top to bottom: its scroll view's content, laid out at full height. */
    private fun shotFull(name: String, a: Activity) {
        idle()
        val scroll = find(a.window.decorView) { it is android.widget.ScrollView } as? ViewGroup ?: return shot(name, a)
        val content = scroll.getChildAt(0)
        val w = scroll.width.takeIf { it > 0 } ?: c.resources.displayMetrics.widthPixels
        content.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        content.layout(0, 0, content.measuredWidth, content.measuredHeight)
        val bmp = Bitmap.createBitmap(content.measuredWidth, content.measuredHeight, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(c.getColor(R.color.bg))
        content.draw(canvas)
        FileOutputStream(File(out, "$name.png")).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    private fun shot(name: String, d: Dialog) = save(name, d.window!!.decorView)

    private fun find(v: View, pred: (View) -> Boolean): View? {
        if (pred(v)) return v
        if (v is ViewGroup) for (i in 0 until v.childCount) find(v.getChildAt(i), pred)?.let { return it }
        return null
    }

    private fun tap(root: View, prefix: String): Boolean {
        var v: View? = find(root) { it is TextView && it.text.toString().startsWith(prefix) && it.isShown } ?: return false
        while (v != null && !v.hasOnClickListeners()) v = v.parent as? View
        v?.performClick() ?: return false
        idle()
        return true
    }

    private fun latestDialog(): Dialog? = ShadowAlertDialog.getLatestAlertDialog() ?: org.robolectric.shadows.ShadowDialog.getLatestDialog()

    private fun all(prefix: String, full: Boolean) {
        // The till: empty, then a cart with a single-price item and a size picked.
        val till = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        shot("${prefix}01-till", till)
        val root = till.window.decorView
        val single = items.filter { it.variant == null }
        single.take(2).forEach { tap(root, it.name) }
        single.firstOrNull()?.let { tap(root, it.name) }
        shot("${prefix}02-till-cart", till)
        if (tap(root, c.getString(R.string.cart_open))) shot("${prefix}02a-till-order", till)
        if (full && tap(root, c.getString(R.string.btn_discount))) latestDialog()?.let { d -> shot("${prefix}02b-discount", d); d.dismiss(); idle() }
        items.firstOrNull { it.variant != null }?.let { v ->
            if (tap(root, v.name)) latestDialog()?.let { d -> shot("${prefix}03-size-picker", d); d.dismiss(); idle() }
        }

        val grid = Robolectric.buildActivity(TablesActivity::class.java).setup().get()
        shot("${prefix}04-tables", grid)

        val t1 = Tables.orders(c).first { o -> Tables.tables(c).first { it.id == o.tableId }.name == "T1" }
        val order = Robolectric.buildActivity(OrderActivity::class.java, Intent(c, OrderActivity::class.java).putExtra(OrderActivity.EXTRA_ORDER, t1.id)).setup().get()
        shot("${prefix}05-order", order)
        if (full && tap(order.window.decorView, "Print bill")) {
            repeat(10) { idle() }
            latestDialog()?.let { shot("${prefix}06-bill-preview", it); it.dismiss() }
        }
        val tableTill = Robolectric.buildActivity(MainActivity::class.java, Intent(c, MainActivity::class.java)
            .putExtra(MainActivity.EXTRA_TABLE, t1.tableId).putExtra(MainActivity.EXTRA_TABLE_NAME, "T1").putExtra(MainActivity.EXTRA_ORDER, t1.id)).setup().get()
        single.take(1).forEach { tap(tableTill.window.decorView, it.name) }
        shot("${prefix}07-till-table", tableTill)

        val sales = Robolectric.buildActivity(SalesActivity::class.java).setup().get()
        shot("${prefix}08-sales", sales)
        if (full) shotFull("${prefix}08b-sales-full", sales)
        if (!full) { newScreens(prefix); return }
        if (tap(sales.window.decorView, c.getString(R.string.btn_add_expense))) latestDialog()?.let { d -> shot("${prefix}08c-expense", d); d.dismiss(); idle() }
        if (tap(sales.window.decorView, c.getString(R.string.btn_add_wastage))) latestDialog()?.let { d -> shot("${prefix}08d-wastage", d); d.dismiss(); idle() }
        val dues = Robolectric.buildActivity(LedgerActivity::class.java).setup().get()
        shot("${prefix}09-dues", dues)
        // A customer's statement, and taking a payment.
        if (tap(dues.window.decorView, "Ramesh")) shadowOf(dues).nextStartedActivity?.let { i ->
            val statement = Robolectric.buildActivity(LedgerActivity::class.java, i).setup().get()
            shot("${prefix}09b-statement", statement)
            if (tap(statement.window.decorView, c.getString(R.string.btn_receive))) latestDialog()?.let { d -> shot("${prefix}09c-receive", d); d.dismiss(); idle() }
        }
        shot("${prefix}10-menu", Robolectric.buildActivity(MenuActivity::class.java).setup().get())
        shot("${prefix}11-settings", Robolectric.buildActivity(SettingsActivity::class.java).setup().get())
        shot("${prefix}12-cloud", Robolectric.buildActivity(CloudActivity::class.java).setup().get())
        // Offers only here, and a legal name that isn't the outlet's: one to share, one to choose.
        Offers.saveLocal(c, listOf(Offers.Offer("of_1", "Free brownie", "itm_b", null, 399.0, null, true)))
        Prefs.saveGst(c, Prefs.localShop(c).copy(legalName = "Punjabi Rasoi Foods"))
        val outlet = Store.record(c, "outlet", me.outletId) ?: Store.Rec("outlet", me.outletId, JSONObject().put("name", "Main"), outletId = me.outletId)
        val header = JSONObject(outlet.data.optJSONObject("header")?.toString() ?: "{}").put("legalName", "Other Foods")
        Store.saveRecord(c, outlet.copy(data = JSONObject(outlet.data.toString()).put("header", header), dirty = false))
        Store.saveRecord(c, Store.Rec("staff", "usr_1", JSONObject().put("name", "Asha").put("role", "owner").put("active", true)
            .put("outletIds", JSONArray()).put("pinSalt", "00").put("pinVerifier", "00"), seq = 1))
        shotFull("${prefix}12b-cloud-choices", Robolectric.buildActivity(CloudActivity::class.java).setup().get())
        newScreens(prefix)
    }

    /** Stock, Materials, Recipes, Suppliers, Reports, Customers and Kitchen, with a little in each. */
    private fun newScreens(prefix: String) {
        val today = Bom.dayOf(System.currentTimeMillis())
        val milk = Stock.saveItem(c, null, "Milk", "ltr", emptyList(), reorder = 10.0, category = "Dairy", packs = listOf(Stock.Pack("Crate", 12.0)))
        val maida = Stock.saveItem(c, null, "Maida", "kg", emptyList(), category = "Dry goods")
        val batter = Stock.saveItem(c, null, "Waffle batter", "kg", emptyList(), kind = Stock.SEMI, category = "Semi-finished")
        Stock.addPurchase(c, today, milk.id, 8.0, 480.0, "Amul Dairy", "")
        Stock.addPurchase(c, today, maida.id, 10.0, 400.0, "", "")
        Bom.saveRecipe(c, Bom.Recipe("", Bom.STOCK, null, null, batter.id, "Waffle batter", 2.0, listOf(Bom.Line(maida.id, 1.0, "kg"), Bom.Line(milk.id, 1000.0, "ml", 5.0))))
        Suppliers.saveSupplier(c, Suppliers.Supplier("", "Amul Dairy", "9000000001", "", "", 1200.0, true, ""))
        for (k in 1..6) Sales.record(c, Sale(id = "kds$k", uid = "kds$k", token = 40 + k, time = System.currentTimeMillis() - k * 4 * 60_000L, payment = "CASH",
            customer = "Ravi", customerPhone = "9000000001",
            lines = (1..(1 + k % 3)).map { SaleLine(listOf("Triple Chocolate Waffle (Mini)", "Rajwadi Kulfi Shake", "Paneer Steam Momos (Full)")[it % 3], 100.0, it) }, kot =
                true, remark = if (k == 2) "less spicy" else ""))
        shot("${prefix}13-kitchen", Robolectric.buildActivity(KitchenActivity::class.java).setup().get())
        val stock = Robolectric.buildActivity(StockActivity::class.java).setup().get()
        shot("${prefix}14-stock", stock)
        if (tap(stock.window.decorView, c.getString(R.string.btn_purchase))) latestDialog()?.let { d -> shot("${prefix}14b-purchase", d); d.dismiss(); idle() }
        val materials = Robolectric.buildActivity(MaterialsActivity::class.java).setup().get()
        shot("${prefix}15-materials", materials)
        if (tap(materials.window.decorView, "Milk")) latestDialog()?.let { d -> shot("${prefix}15b-material", d); d.dismiss(); idle() }
        val recipes = Robolectric.buildActivity(RecipesActivity::class.java).setup().get()
        shot("${prefix}16-recipes", recipes)
        if (tap(recipes.window.decorView, "Waffle batter")) latestDialog()?.let { d -> shot("${prefix}16b-recipe", d); d.dismiss(); idle() }
        shot("${prefix}17-suppliers", Robolectric.buildActivity(SuppliersActivity::class.java).setup().get())
        val reports = Robolectric.buildActivity(ReportsActivity::class.java).setup().get()
        repeat(10) { idle() }
        shot("${prefix}18-reports", reports)
        shot("${prefix}19-customers", Robolectric.buildActivity(CustomersActivity::class.java).setup().get())
        SplitPay.ask(reports, 480.0) {}
        latestDialog()?.let { d -> shot("${prefix}20-split", d); d.dismiss(); idle() }
        HeldOrders.saveCurrent(c, null) // the table round left open above
        // An order on hold, another with an add-on to offer.
        Menu.upsert(c, MenuItem(Menu.newId(), "Extra cheese", 20.0, "Add-ons"))
        val till = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        repeat(2) { items.first { it.variant == null }.let { tap(till.window.decorView, it.name) } }
        if (tap(till.window.decorView, c.getString(R.string.cart_open)) || till.findViewById<View>(R.id.cartLines).isShown) shot("${prefix}21-till-addon", till)
        till.findViewById<View>(R.id.btnCartMore).performClick(); idle()
        (latestDialog() as? android.app.AlertDialog)?.let { shadowOf(it).clickOnItem(0); idle() }
        shot("${prefix}22-till-held", till)
    }

    /**
     * The Sales screen alone, on a busy evening like the shop's: platform
     * orders with discounts, takeaway, other devices, long names. From the
     * smallest phone still behind a counter to a tablet, and with large text.
     */
    private fun sales(prefix: String, fontScale: Float = 1f) {
        if (fontScale != 1f) RuntimeEnvironment.setFontScale(fontScale)
        val now = System.currentTimeMillis()
        val busy = listOf(
            Triple("SWIGGY", 45.6, 5), Triple(null, 0.0, 4), Triple(null, 0.0, 2), Triple("ZOMATO", 40.2, 4),
            Triple(null, 0.0, 1), Triple("SWIGGY", 0.0, 2),
        )
        busy.forEachIndexed { k, (ch, disc, n) ->
            val t = now - (k + 1) * 9 * 60_000L
            val lines = (0 until n).map { j -> SaleLine(listOf("Triple Chocolate Waffle (Mini)", "Rajwadi Kulfi Shake", "Paneer Steam Momos (Full)", "pista cup",
                "Nutella Waffle (2 Pc)")[(k + j) % 5], listOf(149.0, 109.0, 100.0, 10.0, 179.0)[(k + j) % 5], 1 + j % 2) }
            val sale = Sale(id = Sales.billId(t, "D", 20 + k), token = 20 + k, time = t, updatedAt = t, lines = lines,
                payment = if (ch != null) ONLINE else listOf("UPI", "CASH")[k % 2], customer = "", letter = "D",
                discount = disc, discountReason = if (disc > 0) "Platform offer" else "", deviceId = "dev_suraj", origin = "Suraj", phone = "Suraj",
                channel = ch, orderType = if (ch != null) OrderType.DELIVERY else OrderType.TAKEAWAY)
            apply("bill", sale.uid, me.outletId, Bills.toData(sale, null), "dev_suraj")
        }
        val sales = Robolectric.buildActivity(SalesActivity::class.java).setup().get()
        shot("${prefix}sales", sales)
        shotFull("${prefix}sales-full", sales)
    }

    @Test @Config(qualifiers = "w320dp-h640dp-xhdpi") fun salesSmall() = sales("s320-")
    @Test @Config(qualifiers = "w360dp-h780dp-xxhdpi") fun salesCommon() = sales("s360-")
    @Test @Config(qualifiers = "w393dp-h852dp-night-xhdpi") fun salesDark() = sales("s393-dark-")
    @Test @Config(qualifiers = "w360dp-h780dp-xxhdpi") fun salesLargeText() = sales("s360-text130-", 1.3f)
    @Test @Config(qualifiers = "w690dp-h830dp-xhdpi") fun salesFold() = sales("s690-")
    @Test @Config(qualifiers = "w1280dp-h800dp-land-mdpi") fun salesTablet() = sales("s1280-")

    @Test @Config(qualifiers = "w393dp-h852dp-xhdpi") fun phone() {
        all("phone-", true)
        // The launcher icon as a round home-screen icon would show it.
        val icon = c.getDrawable(R.mipmap.ic_launcher)!!
        val bmp = Bitmap.createBitmap(432, 432, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.clipPath(android.graphics.Path().apply { addCircle(216f, 216f, 216f, android.graphics.Path.Direction.CW) })
        icon.setBounds(0, 0, 432, 432)
        icon.draw(canvas)
        FileOutputStream(File(out, "icon.png")).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    @Test @Config(qualifiers = "w393dp-h852dp-night-xhdpi") fun phoneDark() = all("phone-dark-", true)
    @Test @Config(qualifiers = "w320dp-h640dp-xhdpi") fun phoneSmall() = all("small-", true)
    @Test @Config(qualifiers = "w360dp-h780dp-xxhdpi") fun phoneLargeText() { RuntimeEnvironment.setFontScale(1.3f); all("text130-", true) }
    @Test @Config(qualifiers = "w690dp-h830dp-xhdpi") fun foldOpen() = all("fold-", false)
    @Test @Config(qualifiers = "w1280dp-h800dp-land-mdpi") fun tablet() = all("tablet-", false)
}
