package com.parchipos.app

import android.app.AlertDialog
import android.app.DatePickerDialog
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.ArrayAdapter
import android.widget.AutoCompleteTextView
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.UUID

/**
 * The till: tap items, take payment, and both slips come out.
 *
 * The sale is written to disk before anything is sent to the printer, and the
 * cart clears straight away, so the next customer is never waiting on a slow
 * printer — and a printer that is off never costs a sale, only a reprint.
 */
class MainActivity : ParchiActivity() {

    private lateinit var titleView: TextView
    private lateinit var search: EditText
    private lateinit var categoryScroll: HorizontalScrollView
    private lateinit var categoryBar: LinearLayout
    private lateinit var itemGrid: LinearLayout
    private lateinit var emptyMenu: View
    private lateinit var cartCard: View
    private lateinit var cartTitle: TextView
    private lateinit var cartScroll: ScrollView
    private lateinit var cartLines: LinearLayout
    private lateinit var customer: AutoCompleteTextView
    /** The customer's mobile number, beside their name: on the bill and in [Contacts]. */
    private lateinit var customerPhone: EditText
    private lateinit var customerRow: View
    private lateinit var btnKot: TextView
    private lateinit var payCash: Button
    private lateinit var payUpi: Button
    private lateinit var payCredit: Button
    private lateinit var btnDiscount: TextView
    private lateinit var discountLine: TextView
    private lateinit var btnCharge: Button
    private lateinit var btnBillDay: TextView
    private lateinit var cloudDot: TextView
    private lateinit var managerChip: TextView
    private lateinit var body: LinearLayout
    private lateinit var menuPane: LinearLayout
    private lateinit var gridScroll: ScrollView
    private lateinit var stickyHead: TextView
    private lateinit var cartEmpty: TextView
    /** Tablet or open Fold: the order sits beside the menu instead of under it. */
    private var wide = false
    /** On a phone: the order is open over the menu, rather than a bar under it. */
    private var cartOpen = false
    /** A phone with the keyboard up: too short for the whole order. */
    private var tight = false
    /** The line last added, for the order to scroll to when it is next on screen. */
    private var addedKey: String? = null
    /** "All" with categories: each heading in the grid, for the one held at the top. */
    private val headings = ArrayList<TextView>()
    /** Counts down an unlock on the chip. */
    private val chipTick = object : Runnable {
        override fun run() {
            renderManagerChip()
            if (Manager.remainingMs() > 0) ui.postDelayed(this, 1000)
        }
    }
    /** A sync brought something: the menu may have changed (the cart never does). */
    private val cloudChanged: () -> Unit = { if (!isFinishing) { reloadMenu(); renderCloudDot()
        btnTables.visibility = if (!inTable && Tables.enabled(this)) View.VISIBLE else View.GONE; showKitchenNav() } }

    private var menu: List<MenuItem> = emptyList()
    private val cart = Cart()
    private val forms = CartForms(this, cart, object : CartForms.Till {
        override val menu get() = this@MainActivity.menu
        override val category get() = this@MainActivity.category
        override val inTable get() = this@MainActivity.inTable
        override fun redraw() = renderCart()
        override fun changed(added: String?) = cartChanged(added)
        override fun takeOff(line: Cart.Line) = step(line, -line.qty)
        override fun menuChanged() = reloadMenu()
    })
    private var category: String? = null
    /** The order as last kept ([keepOrder]); not until onCreate has read the one before. */
    private var keptOrder: String? = null
    private var ready = false

    /**
     * Table mode (dine-in, plan §15): the cart is the next round for this table, sent to the
     * kitchen rather than charged. [tableOrderId] is null until the table's first round.
     */
    private var tableId: String? = null
    private var tableName = ""
    private var tableOrderId: String? = null
    private var tableCovers: Int? = null
    private val inTable: Boolean get() = tableId != null
    private lateinit var tableBar: View
    private lateinit var tableTitle: TextView
    private lateinit var btnTables: Button

    private val ui = Handler(Looper.getMainLooper())
    /** Catches up bills rung up while offline, for as long as the till is open. */
    private val syncTick = object : Runnable {
        override fun run() {
            Sync.kick(this@MainActivity)
            ui.postDelayed(this, SYNC_EVERY_MS)
        }
    }
    /** Views padded with side_padding, which the layout only reads once; see onConfigurationChanged. */
    private val sidePadded = ArrayList<View>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        PrintLog.init(this)
        setContentView(R.layout.activity_main)
        // A till sits on the counter all day: the screen stays on while it is open.
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        collectSidePadded(findViewById(android.R.id.content))

        titleView = findViewById(R.id.title)
        search = findViewById(R.id.search)
        categoryScroll = findViewById(R.id.categoryScroll)
        categoryBar = findViewById(R.id.categoryBar)
        itemGrid = findViewById(R.id.itemGrid)
        emptyMenu = findViewById(R.id.emptyMenu)
        cartCard = findViewById(R.id.cartCard)
        cartTitle = findViewById(R.id.cartTitle)
        cartScroll = findViewById(R.id.cartScroll)
        cartLines = findViewById(R.id.cartLines)
        customer = findViewById(R.id.customer)
        customerPhone = findViewById(R.id.customerPhone)
        customerRow = findViewById(R.id.customerRow)
        btnKot = findViewById(R.id.btnKot)
        btnKot.setOnClickListener { cart.kot = !cart.kot; renderCart() }
        // A number the outlet has seen fills in the name it was given last time.
        customerPhone.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                customerPhone.error = null
                if (cart.channel != null || customer.text.isNotBlank()) return
                if (Contacts.normalize(s?.toString() ?: "").length != 10) return
                Contacts.find(this@MainActivity, s.toString())?.name?.takeIf { it.isNotBlank() }?.let {
                    customer.setText(it)
                    customer.dismissDropDown()
                    Feedback.bar(this@MainActivity, getString(R.string.customer_known, it))
                }
            }
        })
        payCash = findViewById(R.id.payCash)
        payUpi = findViewById(R.id.payUpi)
        payCredit = findViewById(R.id.payCredit)
        btnDiscount = findViewById(R.id.btnDiscount)
        discountLine = findViewById(R.id.discountLine)
        btnCharge = findViewById(R.id.btnCharge)
        btnBillDay = findViewById(R.id.btnBillDay)
        body = findViewById(R.id.body)
        menuPane = findViewById(R.id.menuPane)
        gridScroll = findViewById(R.id.gridScroll)
        stickyHead = findViewById(R.id.stickyHead)
        cartEmpty = findViewById(R.id.cartEmpty)
        gridScroll.setOnScrollChangeListener { _, _, _, _, _ -> updateStickyHead() }
        cloudDot = findViewById(R.id.cloudDot)
        cloudDot.contentDescription = getString(R.string.cloud_dot_desc)
        cloudDot.setOnClickListener { open(CloudActivity::class.java) }
        managerChip = findViewById(R.id.managerChip)
        managerChip.contentDescription = getString(R.string.manager_locked_desc)
        managerChip.setOnClickListener { managerTapped() }
        btnBillDay.setOnClickListener { if (cart.billDay != null) setBillDay(null) else pickBillDay() }
        tableBar = findViewById(R.id.tableBar)
        tableTitle = findViewById(R.id.tableTitle)
        btnTables = findViewById(R.id.btnTables)
        btnTables.setOnClickListener { openTables() }
        findViewById<Button>(R.id.btnBackToTables).setOnClickListener { leaveTable() }
        findViewById<Button>(R.id.btnOrder).setOnClickListener {
            tableOrderId?.let { startActivity(Intent(this, OrderActivity::class.java).putExtra(OrderActivity.EXTRA_ORDER, it)) }
        }

        findViewById<Button>(R.id.btnSales).setOnClickListener { open(SalesActivity::class.java) }
        findViewById<Button>(R.id.btnMenu).setOnClickListener { open(MenuActivity::class.java) }
        findViewById<Button>(R.id.btnAddItems).setOnClickListener { open(MenuActivity::class.java) }
        findViewById<Button>(R.id.btnSettings).setOnClickListener { open(SettingsActivity::class.java) }
        cart.clear(this)
        findViewById<Button>(R.id.typeDineIn).setOnClickListener { cart.orderType = OrderType.DINE_IN; renderPayment() }
        findViewById<Button>(R.id.typeTakeaway).setOnClickListener { cart.orderType = OrderType.TAKEAWAY; renderPayment() }
        payCash.setOnClickListener { cart.payment = "CASH"; cart.splitCash = null; renderPayment() }
        payUpi.setOnClickListener { cart.payment = "UPI"; cart.splitCash = null; renderPayment() }
        findViewById<Button>(R.id.paySplit).setOnClickListener { askSplit() }
        findViewById<View>(R.id.splitLine).setOnClickListener { askSplit() }
        findViewById<View>(R.id.cartBar).setOnClickListener { cartOpen = true; hideKeyboard(); renderCart() }
        findViewById<View>(R.id.btnCartClose).setOnClickListener { closeCart() }
        body.addOnLayoutChangeListener { _, _, top, _, bottom, _, _, _, _ ->
            val short = !wide && bottom - top < dp(TIGHT_DP)
            if (short != tight) { tight = short; body.post { showCart() } }
        }
        payCredit.setOnClickListener {
            cart.payment = CREDIT
            cart.splitCash = null
            renderPayment()
            if (customer.text.isBlank()) { customer.requestFocus(); customer.showDropDown() }
        }
        btnDiscount.setOnClickListener { forms.discount() }
        findViewById<TextView>(R.id.btnRemark).setOnClickListener { forms.remark() }
        findViewById<Button>(R.id.btnLedger).setOnClickListener { open(LedgerActivity::class.java) }
        findViewById<View>(R.id.btnClear).setOnClickListener { clearWithUndo() }
        findViewById<View>(R.id.btnCartMore).setOnClickListener { cartMore() }
        findViewById<Button>(R.id.btnCustom).setOnClickListener { newCustom(query()) }
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) = renderGrid()
        })
        titleView.typeface = Fonts.display(this)
        titleView.setTextColor(getColor(R.color.ink))
        // Before anything draws, and so saves, an empty order over it.
        val kept = HeldOrders.current(this)
        layoutBody()
        btnCharge.setOnClickListener { charge(printSlips = true) }
        findViewById<Button>(R.id.btnSave).setOnClickListener { charge(printSlips = false) }
        findViewById<Button>(R.id.btnHeld).setOnClickListener { pickHeld() }
        findViewById<Button>(R.id.btnKitchenNav).setOnClickListener { open(KitchenActivity::class.java) }
        val back = kept != null && comeBackTo(kept, recreated = savedInstanceState != null)
        // A counter's order, when a table was opened instead: it waits on hold rather than being written over.
        if (kept != null && !back && kept.optString("table").isEmpty()) { HeldOrders.hold(this, kept); HeldOrders.saveCurrent(this, null) }
        ready = true
        renderPayment()
        intent.takeIf { it.hasExtra(EXTRA_BILL_DAY) }?.let { chooseBillDay(it.getLongExtra(EXTRA_BILL_DAY, 0)) }
        if (back) renderTableMode() else readTable(intent)
    }

    // ── Orders kept and on hold ───────────────────────────────────────

    /**
     * The order that was on the till when Android closed the app. A table's
     * comes back with its table, unless the till was opened for another one.
     */
    private fun comeBackTo(o: JSONObject, recreated: Boolean): Boolean {
        val asked = intent.getStringExtra(EXTRA_TABLE)
        val table = o.optString("table").ifEmpty { null }
        if (!recreated && asked != null && asked != table) return false
        if (table != null) {
            if (Tables.tables(this).none { it.id == table }) return false
            // Billed, cancelled or moved from another device meanwhile: nothing to add a round to.
            val order = o.optString("tableOrder").ifEmpty { null }
            if (order != null && Tables.order(this, order)?.let { it.status == Tables.OPEN && it.tableId == table } != true) return false
            tableId = table
            tableName = o.optString("tableName")
            tableOrderId = order
            tableCovers = o.optInt("covers").takeIf { it > 0 }
        }
        menu = Menu.all(this)
        restore(o)
        body.post { if (cart.isNotEmpty()) Feedback.bar(this, getString(R.string.order_kept, orderLabel(o))) }
        return true
    }

    /** The order on the till as it stands, for [HeldOrders]. */
    private fun snapshot(): JSONObject = cart.toJson()
        .put("customer", customer.text.toString()).put("phone", customerPhone.text.toString())
        .put("table", tableId).put("tableName", tableName).put("tableOrder", tableOrderId).put("covers", tableCovers)

    /** Puts [o] on the till in place of whatever is there. */
    private fun restore(o: JSONObject, given: List<Manager.Approval> = emptyList()) {
        cart.restore(this, o, given)
        // The name first, so the number's look-up leaves it alone.
        customer.setText(o.optString("customer")); customer.dismissDropDown()
        customerPhone.setText(o.optString("phone"))
        cartOpen = false
        renderSource()
        renderPayment()
        renderGrid()
        renderCart()
    }

    /** Keeps the order as it is now, in case Android closes the app; writes only what changed. */
    private fun keepOrder() {
        if (!ready) return
        val o = if (cart.isEmpty()) null else snapshot()
        val s = o?.toString()
        if (s == keptOrder) return
        keptOrder = s
        HeldOrders.saveCurrent(this, o)
    }

    /** "Ramesh · 3 items · ₹240", or without a name when none was typed. */
    private fun orderLabel(o: JSONObject): String {
        val lines = o.getJSONArray("lines").let { a -> (0 until a.length()).map(a::getJSONObject) }
        val count = lines.sumOf { it.getInt("qty") }
        val sum = lines.sumOf { it.getDouble("price") * it.getInt("qty") }
        val off = (if (o.isNull("discountPct")) o.optDouble("discountFlat", 0.0) else sum * o.getDouble("discountPct") / 100).coerceIn(0.0, sum)
        return listOf(o.optString("customer").trim().ifEmpty { lines.first().getString("name") + if (lines.size > 1) "…" else "" },
            resources.getQuantityString(R.plurals.n_items, count, count), rs(Math.round((sum - off) * 100) / 100.0)).joinToString(" · ")
    }

    /** More → Hold: this order waits while someone else is served. */
    private fun holdOrder() {
        if (cart.isEmpty() || inTable) return // a table's round belongs to its table
        val o = snapshot()
        givenFor[HeldOrders.hold(this, o)] = cart.approvals.toList()
        clearCart()
        Feedback.bar(this, getString(R.string.held_toast, orderLabel(o)))
    }

    /** Opens an order on hold; one already on the till changes places with it. */
    private fun pickHeld() {
        val held = HeldOrders.all(this)
        if (held.isEmpty()) { showHeld(); return }
        val time = SimpleDateFormat("HH:mm", Locale.US)
        AlertDialog.Builder(this)
            .setTitle(R.string.held_title)
            .setItems(held.map { time.format(Date(it.at)) + "  ·  " + orderLabel(it.order) }.toTypedArray()) { _, i ->
                holdOrder()
                restore(held[i].order, givenFor.remove(held[i].id).orEmpty())
                HeldOrders.remove(this, held[i].id)
                cartOpen = true
                renderCart()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun showHeld() {
        val n = if (inTable) 0 else HeldOrders.all(this).size
        findViewById<Button>(R.id.btnHeld).apply {
            visibility = if (n > 0) View.VISIBLE else View.GONE
            text = resources.getQuantityString(R.plurals.held_orders, n, n)
        }
    }

    /** The tables grid (or an order screen) sends a table here to ring up its next round. */
    private fun readTable(i: Intent) {
        val id = i.getStringExtra(EXTRA_TABLE) ?: return
        if (inTable && id != tableId && cart.isNotEmpty()) clearCart()
        tableId = id
        tableName = i.getStringExtra(EXTRA_TABLE_NAME) ?: ""
        tableOrderId = i.getStringExtra(EXTRA_ORDER)
        tableCovers = i.getIntExtra(EXTRA_COVERS, 0).takeIf { it > 0 }
        renderTableMode()
    }

    private fun openTables() {
        Prefs.p(this).edit().putString(PREF_MODE, MODE_TABLES).apply()
        startActivity(Intent(this, TablesActivity::class.java))
    }

    /** Back to the grid; an unsent round asks first. */
    private fun leaveTable() {
        if (cart.isNotEmpty()) {
            AlertDialog.Builder(this)
                .setTitle(R.string.discard_round_title)
                .setMessage(cart.count.let { resources.getQuantityString(R.plurals.discard_round_body, it, it) })
                .setPositiveButton(R.string.btn_discard) { _, _ -> clearCart(); exitTable() }
                .setNegativeButton(R.string.btn_keep_adding, null)
                .show()
        } else exitTable()
    }

    private fun exitTable() {
        tableId = null
        tableOrderId = null
        tableCovers = null
        renderTableMode()
        openTables()
    }

    @Deprecated("Back leaves a table's round for the tables grid")
    override fun onBackPressed() {
        if (cartOpen && !wide) closeCart()
        else if (inTable) leaveTable() else @Suppress("DEPRECATION") super.onBackPressed()
    }

    /** Table mode hides what a round doesn't have: payment, customer, discount, another day. */
    private fun renderTableMode() {
        tableBar.visibility = if (inTable) View.VISIBLE else View.GONE
        findViewById<Button>(R.id.btnOrder).visibility = if (inTable && tableOrderId != null) View.VISIBLE else View.GONE
        if (inTable) {
            val sent = tableOrderId?.let { id -> Tables.rounds(this, setOf(id)).count { r -> r.lines.any { it.qty > 0 } } } ?: 0
            tableTitle.text = if (tableOrderId == null) getString(R.string.table_new_order, tableName) else getString(R.string.table_adding, tableName, sent + 1)
        }
        btnTables.visibility = if (!inTable && Tables.enabled(this)) View.VISIBLE else View.GONE
        showKitchenNav()
        renderSource()
        renderCart()
    }

    /** An order in progress keeps its date; an empty till goes back to today. */
    override fun onStop() {
        super.onStop()
        if (cart.isEmpty()) cart.billDay = null
    }

    override fun onPause() {
        super.onPause()
        keepOrder() // the name and number are typed without a redraw
        ui.removeCallbacks(syncTick)
        ui.removeCallbacks(chipTick)
        SyncEngine.unlisten(cloudChanged)
    }

    /** Sales' "add a missed bill" lands here with the day it was showing. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.hasExtra(EXTRA_BILL_DAY)) chooseBillDay(intent.getLongExtra(EXTRA_BILL_DAY, 0))
        readTable(intent)
    }

    /** Menu and shop name may have changed on another screen. */
    override fun onResume() {
        super.onResume()
        reloadMenu()
        renderCart()
        renderCloudDot()
        SyncEngine.listen(cloudChanged)
        ui.removeCallbacks(syncTick)
        syncTick.run()
        ui.removeCallbacks(chipTick)
        chipTick.run()
        renderTableMode()
        // A device that was on Tables opens on Tables (Back or Counter there switches it off).
        if (!inTable && Prefs.p(this).getString(PREF_MODE, MODE_COUNTER) == MODE_TABLES && Tables.enabled(this)) {
            startActivity(Intent(this, TablesActivity::class.java))
        }
    }

    /** Shown once someone here has a PIN: a padlock, or who is unlocked and for how long. */
    private fun renderManagerChip() {
        if (!Manager.available(this)) { managerChip.visibility = View.GONE; return }
        managerChip.visibility = View.VISIBLE
        val name = Manager.unlockedName()
        if (name == null) {
            managerChip.text = getString(R.string.manager_chip_locked)
            managerChip.setTextColor(getColor(R.color.ink_soft))
            managerChip.typeface = Fonts.sans(this)
        } else {
            val left = (Manager.remainingMs() + 999) / 1000
            managerChip.text = getString(R.string.manager_chip_open, "${name.substringBefore(' ')} ${left / 60}:${(left % 60).toString().padStart(2, '0')}")
            managerChip.setTextColor(getColor(R.color.accent))
            managerChip.typeface = Fonts.sans(this, bold = true)
        }
    }

    /** Locked: unlock with a PIN. Unlocked: say who, and offer to lock. */
    private fun managerTapped() {
        val name = Manager.unlockedName()
        if (name == null) {
            Manager.unlock(this) { s ->
                Toast.makeText(this, getString(R.string.unlocked_toast, s.staff.name), Toast.LENGTH_SHORT).show()
                ui.removeCallbacks(chipTick)
                chipTick.run()
            }
            return
        }
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.manager_unlocked_title, name))
            .setMessage(getString(R.string.manager_unlocked_body, name))
            .setPositiveButton(R.string.btn_lock_now) { _, _ -> Manager.lock(); renderManagerChip() }
            .setNegativeButton(R.string.btn_keep, null)
            .show()
    }

    /** Green when every bill is up, amber with the count when some are waiting, red when sync has stopped. */
    private fun renderCloudDot() {
        if (!Cloud.connected(this)) { cloudDot.visibility = View.GONE; return }
        val st = Cloud.status(this)
        cloudDot.visibility = View.VISIBLE
        val state = when {
            st.state == Cloud.State.OFFLINE && st.outbox > 0 -> getString(R.string.dot_offline_waiting, st.outbox)
            st.state == Cloud.State.OFFLINE -> getString(R.string.dot_offline)
            st.outbox > 0 -> getString(R.string.dot_waiting, st.outbox)
            else -> getString(R.string.dot_live)
        }
        cloudDot.text = Cloud.me(this)?.name?.takeIf { it.isNotBlank() }?.let { getString(R.string.dot_with_device, state, it) } ?: state
        cloudDot.setTextColor(getColor(when (st.state) {
            Cloud.State.LIVE -> R.color.ok
            Cloud.State.WAITING, Cloud.State.OFFLINE -> R.color.warn
            else -> R.color.danger
        }))
    }

    /** Menu and shop name, as changed on another screen or on another phone. */
    private fun reloadMenu() {
        val shopName = Prefs.shop(this).name
        titleView.text = shopName.ifBlank { Wordmark.NAME }

        // The cart is left alone: its lines are snapshots, possibly edited,
        // and a menu change mid-order should not reprice what was agreed.
        menu = Menu.all(this)
        if (category != null && menu.none { it.category == category }) category = null
        reloadCustomers()
        renderSource()

        renderCategories()
        renderGrid()
    }

    /** Declared in the manifest so a rotation keeps the cart; only the grid reflows. */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // Folding or unfolding a Fold crosses the sw600dp line without
        // re-inflating, so the margins would stay sized for the other screen.
        layoutBody()
        renderGrid()
        renderCart()
    }

    /**
     * Phone: menu above, the order docked under it once it has something.
     * From 600dp (a tablet, an open Fold): the order beside the menu, always
     * there, so the menu never loses half its height to an open order.
     */
    private fun layoutBody() {
        val w = resources.configuration.screenWidthDp
        wide = w >= 600
        body.orientation = if (wide) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        menuPane.layoutParams = if (wide) LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f)
            else LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        cartCard.layoutParams = if (wide) LinearLayout.LayoutParams(dp(cartWidthDp()), LinearLayout.LayoutParams.MATCH_PARENT)
            else LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        cartCard.setBackgroundResource(if (wide) R.drawable.cart_panel_side else R.drawable.cart_panel)
        // Side by side, the screen is already split; the wide-screen margins would squeeze both halves.
        val pad = if (wide) dp(20) else resources.getDimensionPixelSize(R.dimen.side_padding)
        sidePadded.forEach { it.setPaddingRelative(pad, it.paddingTop, pad, it.paddingBottom) }
        titleView.textSize = if (wide) 22f else 18f
        renderNav()
    }

    private fun cartWidthDp(): Int = (resources.configuration.screenWidthDp * 0.4f).toInt().coerceIn(300, 420)

    /**
     * Every action keeps its word. Where the header has room: icon and word side by side in it.
     * On a phone: a row of its own under the header, each an icon with its word under it.
     */
    private fun renderNav() {
        val inHeader = resources.configuration.screenWidthDp >= 600
        val header = findViewById<LinearLayout>(R.id.header)
        val row = findViewById<LinearLayout>(R.id.navRow)
        row.visibility = if (inHeader) View.GONE else View.VISIBLE
        listOf(
            Triple(R.id.btnTables, R.string.btn_tables, R.drawable.ic_nav_tables), Triple(R.id.btnKitchenNav, R.string.title_kitchen,
                R.drawable.ic_nav_kitchen), Triple(R.id.btnSales, R.string.btn_sales, R.drawable.ic_nav_sales),
            Triple(R.id.btnLedger, R.string.btn_ledger, R.drawable.ic_nav_dues), Triple(R.id.btnMenu, R.string.btn_menu, R.drawable.ic_nav_menu),
            Triple(R.id.btnSettings, R.string.title_settings, R.drawable.ic_nav_settings),
        ).forEach { (id, label, icon) ->
            val b = findViewById<Button>(id)
            (b.parent as? ViewGroup)?.removeView(b)
            b.text = getString(label)
            val d = getDrawable(icon)
            if (inHeader) {
                b.setCompoundDrawablesRelativeWithIntrinsicBounds(d, null, null, null)
                b.compoundDrawablePadding = dp(6)
                Type.size(b, Type.Role.BODY)
                b.setPaddingRelative(dp(12), 0, dp(14), 0)
                header.addView(b, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(40)).apply { marginStart = dp(4) })
            } else {
                b.setCompoundDrawablesRelativeWithIntrinsicBounds(null, d, null, null)
                b.compoundDrawablePadding = dp(1)
                b.textSize = 11.5f
                b.setPaddingRelative(0, dp(6), 0, dp(4))
                row.addView(b, LinearLayout.LayoutParams(0, dp(56), 1f).apply { marginStart = dp(3); marginEnd = dp(3) }) // even whichever are hidden
            }
        }
        showKitchenNav()
    }

    /** The kitchen's screen, one tap from the till: where KOTs are used, and every action still fits with its whole word. */
    private fun showKitchenNav() {
        val b = findViewById<Button>(R.id.btnKitchenNav)
        val words = listOfNotNull(if (btnTables.visibility == View.VISIBLE) R.string.btn_tables else null,
            R.string.title_kitchen, R.string.btn_sales, R.string.btn_ledger, R.string.btn_menu, R.string.title_settings).map { b.paint.measureText(getString(it)) }
        val w = dp(resources.configuration.screenWidthDp)
        val fits = if (resources.configuration.screenWidthDp >= 600) words.sumOf { (it + dp(52)).toDouble() } + dp(4) * words.size <= w - dp(40 + 220)
            else words.max() + dp(4) <= (w - 2 * resources.getDimensionPixelSize(R.dimen.side_padding)) / words.size - dp(6)
        b.visibility = if (fits && (Prefs.kotByDefault(this) || Tables.enabled(this))) View.VISIBLE else View.GONE
    }

    private fun open(cls: Class<*>) = startActivity(Intent(this, cls))

    private fun collectSidePadded(v: View) {
        if (v.tag == "sidePad") sidePadded.add(v)
        if (v is ViewGroup) for (i in 0 until v.childCount) collectSidePadded(v.getChildAt(i))
    }

    // ── Rendering ─────────────────────────────────────────────────────

    private fun reloadCustomers() {
        if (cart.channel == null) customer.setAdapter(ArrayAdapter(this, android.R.layout.simple_dropdown_item_1line, Ledger.names(this)))
    }

    /** Counter, or a platform the outlet takes orders on: the till uses that platform's prices. */
    private fun renderSource() {
        val row = findViewById<LinearLayout>(R.id.sourceRow)
        val chs = Channels.available(this)
        if (cart.channel != null && cart.channel !in chs) cart.channel = null
        row.visibility = if (chs.isEmpty() || inTable) View.GONE else View.VISIBLE
        row.removeAllViews()
        if (chs.isEmpty()) return
        // One chip per restaurant the outlet is on a platform as (two Swiggy listings → two chips).
        val all = listOf<Pair<String?, Payouts.Listing?>>(null to null) +
            chs.flatMap { ch -> Payouts.listings(this, ch).map { ch to it }.ifEmpty { listOf(ch to null) } }
        if (cart.listing != null && all.none { it.first == cart.channel && it.second?.id == cart.listing?.id }) cart.listing = null
        val twoLines = all.any { it.second != null }
        all.forEachIndexed { i, (ch, l) ->
            val on = ch == cart.channel && l?.id == cart.listing?.id
            row.addView(TextView(this).apply {
                text = (if (on) "✓ " else "") + when {
                    ch == null -> getString(R.string.channel_counter)
                    l != null -> l.name + "\n" + Channels.label(this@MainActivity, ch)
                    else -> Channels.label(this@MainActivity, ch)
                }
                Type.size(this, if (twoLines) Type.Role.LABEL else Type.Role.BODY)
                gravity = Gravity.CENTER
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                setPadding(dp(8), 0, dp(8), 0)
                setTypeface(Fonts.sans(this@MainActivity), if (on) Typeface.BOLD else Typeface.NORMAL)
                setTextColor(getColor(if (on) R.color.on_accent else R.color.ink))
                setBackgroundResource(if (on) R.drawable.chip_selected else R.drawable.chip)
                setOnClickListener { setChannel(ch, l) }
            }, LinearLayout.LayoutParams(0, dp(if (twoLines) 48 else 40), 1f).apply { if (i < all.size - 1) marginEnd = dp(6) })
        }
    }

    /** Switches the order's source (and which of the outlet's restaurants on it); lines already in it take the new prices. */
    private fun setChannel(ch: String?, to: Payouts.Listing? = null) {
        if (ch == cart.channel && to?.id == cart.listing?.id) return
        cart.listing = if (ch == null) null else to
        // Another restaurant on the same platform: its prices, but the customer box keeps the order number.
        val sameChannel = ch == cart.channel
        cart.channel = ch
        cart.packingEdited = false
        if (cart.reprice(menu)) Feedback.bar(this, getString(R.string.channel_prices_now, if (ch == null) getString(R.string.channel_counter)
            else cart.listing?.name ?: Channels.label(this, ch)), ms = 3_000)
        if (!sameChannel) { if (ch == null) { customer.setText(""); reloadCustomers() } else customer.setText("") }
        renderSource()
        renderGrid()
        renderCart()
    }

    private fun renderCategories() {
        val cats = menu.map { it.category }.filter { it.isNotBlank() }.distinct()
        categoryScroll.visibility = if (cats.isEmpty()) View.GONE else View.VISIBLE
        categoryBar.removeAllViews()
        (listOf<String?>(null) + cats).forEach { cat ->
            val selected = cat == category
            val chip = TextView(this).apply {
                text = cat ?: getString(R.string.all)
                Type.size(this, Type.Role.BODY)
                gravity = Gravity.CENTER
                setPadding(dp(16), 0, dp(16), 0)
                setTextColor(if (selected) getColor(R.color.on_accent) else getColor(R.color.ink))
                setBackgroundResource(if (selected) R.drawable.chip_selected else R.drawable.chip)
                setOnClickListener { category = cat; renderCategories(); renderGrid() }
            }
            categoryBar.addView(chip, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(36)).apply {
                marginEnd = dp(8)
            })
        }
    }

    private fun renderGrid() {
        itemGrid.removeAllViews()
        emptyMenu.visibility = if (menu.isEmpty()) View.VISIBLE else View.GONE
        // A search looks across the whole menu, whatever category is picked.
        val q = query()
        val shown = if (q.isNotEmpty()) menu.filter { it.name.contains(q, ignoreCase = true) }
            else menu.filter { category == null || it.category == category }

        // Roughly 110dp a tile: three across on a phone, more on a tablet (less the order beside it).
        val padDp = if (wide) 20f else resources.getDimension(R.dimen.side_padding) / resources.displayMetrics.density
        val usableDp = resources.configuration.screenWidthDp - (if (wide) cartWidthDp() else 0) - 2 * padDp
        val cols = (usableDp / (if (wide) 112 else 110)).toInt().coerceIn(2, 8)

        // "All" with more than one category: each category under its name, in menu order.
        headings.clear()
        val cats = shown.map { it.category }.distinct()
        val grouped = q.isEmpty() && category == null && cats.count { it.isNotBlank() } > 1
        val groups: List<Pair<String?, List<MenuItem?>>> =
            if (grouped) cats.sortedBy { it.isBlank() }.map { c -> c to shown.filter { it.category == c } } + listOf<Pair<String?, List<MenuItem?>>>(null to listOf(null))
            // The custom tile rides at the end of every view, so it is always one tap away.
            else listOf(null to (shown + listOf<MenuItem?>(null)))
        for ((cat, items) in groups) {
            if (grouped && cat != null) {
                val h = TextView(this, null, 0, R.style.GridHeading).apply { text = cat.ifBlank { getString(R.string.other_items) } }
                headings += h
                itemGrid.addView(h, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(if (headings.size == 1) 4 else 12) })
            }
            addTileRows(items, cols, q, firstTopMargin = if (grouped && cat != null) 0 else 8)
        }
        stickyHead.visibility = View.GONE
        itemGrid.post { updateStickyHead() }
    }

    private fun addTileRows(tiles: List<MenuItem?>, cols: Int, q: String, firstTopMargin: Int) {
        tiles.chunked(cols).forEachIndexed { index, rowItems ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            for (i in 0 until cols) {
                // MATCH_PARENT in a wrap-content row: every tile takes the
                // height of the tallest, so long names grow the row instead
                // of being cut off.
                val lp = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply {
                    if (i > 0) marginStart = dp(8)
                }
                // An empty slot is a Space, not a View: when the grid is shorter than the screen
                // (fillViewport) a row is offered the rest of the height, and a View at
                // MATCH_PARENT takes all of it, stretching the tile beside it to the bottom. A
                // Space takes none and still lets the row size to its tallest tile.
                val view = when {
                    i >= rowItems.size -> android.widget.Space(this)
                    rowItems[i] == null -> customTile(q)
                    else -> tile(rowItems[i]!!)
                }
                row.addView(view, lp)
            }
            itemGrid.addView(row, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(if (index == 0) firstTopMargin else 8)
            })
        }
    }

    /** Holds the heading of the category scrolled into at the top of the grid. */
    private fun updateStickyHead() {
        val y = gridScroll.scrollY
        val first = headings.firstOrNull()
        // Before layout every heading sits at 0; only once scrolled past the first does one stick.
        if (first == null || first.height == 0 || y <= first.top + itemGrid.top) { stickyHead.visibility = View.GONE; return }
        val current = headings.lastOrNull { it.top + itemGrid.top <= y } ?: run { stickyHead.visibility = View.GONE; return }
        stickyHead.text = current.text
        stickyHead.visibility = View.VISIBLE
    }

    private fun tile(item: MenuItem): View {
        val qty = cart.lines.filter { it.itemId == item.id }.sumOf { it.qty }
        val key = cart.priceKey
        val prices = item.sizesOn(key).map { it.priceOn(key) }.ifEmpty { listOf(item.priceOn(key)) }
        val priceText = if (item.soldOut) getString(R.string.sold_out)
            else if (prices.min() == prices.max()) rs(prices.min()) else "${rs(prices.min())} – ${rs(prices.max())}"

        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(84)
            setPadding(dp(10), dp(10), dp(10), dp(10))
        }
        body.addView(TextView(this).apply {
            text = item.name
            Type.size(this, Type.Role.BODY)
            maxLines = 4
            ellipsize = TextUtils.TruncateAt.END
            setTextColor(getColor(R.color.ink))
            // Room for the badge, so a count never sits on the name.
            if (qty > 0) setPadding(0, 0, dp(18), 0)
        })
        body.addView(TextView(this).apply {
            text = priceText
            Type.size(this, Type.Role.BODY)
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(getColor(if (item.soldOut) R.color.ink_faint else R.color.accent))
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(4)
        })

        return FrameLayout(this).apply {
            setBackgroundResource(if (qty > 0) R.drawable.tile_selected else R.drawable.tile)
            if (item.soldOut) alpha = 0.45f
            setOnClickListener {
                if (item.soldOut) Toast.makeText(this@MainActivity, getString(R.string.toast_sold_out, item.name), Toast.LENGTH_SHORT).show()
                else forms.pick(item)
            }
            // Connected: long-press marks it sold out (or back) on every device of the outlet.
            if (Cloud.connected(this@MainActivity)) setOnLongClickListener { toggleSoldOut(item); true }
            addView(body, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
            if (qty > 0) addView(TextView(this@MainActivity).apply {
                text = qty.toString()
                Type.size(this, Type.Role.LABEL)
                gravity = Gravity.CENTER
                minWidth = dp(22)
                setPadding(dp(6), 0, dp(6), 0)
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(getColor(R.color.on_accent))
                setBackgroundResource(R.drawable.badge)
            }, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, dp(22), Gravity.TOP or Gravity.END).apply {
                setMargins(0, dp(6), dp(6), 0)
            })
        }
    }

    /** Always at the end of the grid; during a search it offers to ring up what was typed. */
    private fun customTile(q: String): View = TextView(this).apply {
        text = if (q.isEmpty()) getString(R.string.custom_item) else getString(R.string.custom_item_named, q)
        Type.size(this, Type.Role.BODY)
        gravity = Gravity.CENTER
        minHeight = dp(84)
        maxLines = 3
        ellipsize = TextUtils.TruncateAt.END
        setPadding(dp(8), dp(8), dp(8), dp(8))
        setTextColor(getColor(R.color.accent))
        setBackgroundResource(R.drawable.tile_custom)
        setOnClickListener { newCustom(q) }
    }

    /** Sold out, or back, for the whole outlet; a PIN first if the till rules say so. */
    private fun toggleSoldOut(item: MenuItem) {
        AlertDialog.Builder(this)
            .setTitle(item.name)
            .setItems(arrayOf(getString(if (item.soldOut) R.string.mark_in_stock else R.string.mark_sold_out, item.name))) { _, _ ->
                Manager.approve(this, Rules.SOLD_OUT) { approval ->
                    Menu.setSoldOut(this, item.id, !item.soldOut, approval)
                    Sync.kick(this)
                    reloadMenu()
                    Toast.makeText(this, getString(if (item.soldOut) R.string.in_stock_toast else R.string.sold_out_toast, item.name), Toast.LENGTH_SHORT).show()
                }
            }
            .show()
    }

    /** Something that isn't on the menu: a PIN first if the till rules say so. */
    private fun newCustom(prefill: String) {
        Manager.approve(this, Rules.OPEN_ITEMS) { approval ->
            approval?.let(cart.approvals::add)
            forms.line(null, prefill)
        }
    }

    private fun renderCart() {
        val unearned = cart.dropUnearned()
        if (unearned.isNotEmpty()) {
            Feedback.bar(this, getString(R.string.offer_lost, unearned.joinToString(", ") { it.name }))
            renderGrid()
        }
        cartLines.removeAllViews()
        if (cart.isEmpty()) {
            cartOpen = false
            addedKey = null
            cartTitle.text = getString(R.string.cart_empty_title)
            showCart()
            return
        }
        // KOT on or off for this order: shown by the tick as well as the colour.
        btnKot.text = getString(if (cart.kot) R.string.kot_on else R.string.kot_off)
        btnKot.setTextColor(getColor(if (cart.kot) R.color.accent else R.color.ink_faint))

        for (line in cart.lines) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            // Tapping the name opens the line for editing; the second line
            // shows the rate and any note, so an edit is visible at a glance.
            val label = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundResource(R.drawable.row_bg_plain)
                setOnClickListener { forms.line(line) }
                // A long press attaches an add-on (extra cheese, a scoop) to this line.
                setOnLongClickListener { forms.addOnFor(line); true }
            }
            label.addView(TextView(this).apply {
                text = line.name
                Type.size(this, Type.Role.TITLE)
                singleLine()
                setTextColor(getColor(R.color.ink))
            })
            label.addView(TextView(this).apply {
                text = listOf(if (line.foc != null) getString(R.string.foc_rate, rs(line.mrp ?: 0.0)) else "@ " + rs(line.price), line.note)
                    .filter { it.isNotBlank() }.joinToString("  ·  ")
                Type.size(this, Type.Role.LABEL)
                singleLine()
                setTextColor(getColor(if (line.note.isBlank()) R.color.ink_faint else R.color.accent))
            })
            row.addView(label, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            val stepDp = if (wide) 36 else 40
            row.addView(stepper("−") { step(line, -1) }, LinearLayout.LayoutParams(dp(stepDp), dp(stepDp)))
            row.addView(TextView(this).apply {
                text = line.qty.toString()
                Type.size(this, Type.Role.AMOUNT)
                gravity = Gravity.CENTER
                setTextColor(getColor(R.color.ink))
            }, LinearLayout.LayoutParams(dp(if (wide) 30 else 36), LinearLayout.LayoutParams.WRAP_CONTENT))
            row.addView(stepper("+") { step(line, 1) }, LinearLayout.LayoutParams(dp(stepDp), dp(stepDp)))
            row.addView(TextView(this).apply {
                text = rs(line.price * line.qty)
                Type.size(this, Type.Role.TITLE)
                gravity = Gravity.END
                setTextColor(getColor(R.color.ink))
            }, LinearLayout.LayoutParams(dp(if (wide) 64 else 76), LinearLayout.LayoutParams.WRAP_CONTENT))
            cartLines.addView(row, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(ROW_DP)))
        }

        if (cart.lines.any { !it.isAddOn } && menu.any { Offers.isAddOnCategory(it.category) }) {
            cartLines.addView(Ui.button(this, getString(R.string.btn_add_addon)) { forms.addOn() }.apply { setTextColor(getColor(R.color.accent)) },
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(4) })
        }
        offerHint()?.let { cartLines.addView(it) }

        val off = cart.discount
        val total = cart.total
        val count = cart.count
        discountLine.text = getString(R.string.discount_applied, rs(cart.subtotal), rs(off),
            cart.discountPct?.let { " (" + Sales.money(it).removeSuffix(".00") + "%)" } ?: "", cart.discountReason)
        findViewById<TextView>(R.id.btnRemark).text = if (cart.remark.isBlank()) getString(R.string.btn_remark) else getString(R.string.btn_remark_on, cart.remark)
        btnDiscount.text = if (off > 0) getString(R.string.btn_discount_on, rs(off)) else getString(R.string.btn_discount)
        val packingLine = findViewById<TextView>(R.id.packingLine)
        val ch = cart.channel
        if (ch != null) {
            // From the packing rules (₹10 an order with waffles, ₹6 a snack…), until the cashier sets it.
            if (!cart.packingEdited) cart.packing = Payouts.packingFor(cart.lines.map { l -> (menu.find { it.id == l.itemId }?.category ?: "") to l.qty }, Payouts.packingRules(this))
            packingLine.text = getString(if (cart.packingEdited) R.string.packing_line_edited else R.string.packing_line, rs(cart.packing))
            packingLine.setOnClickListener { forms.packing() }
        }
        // "Order · 1 item", or the count alone where that and the actions beside it don't fit
        // on one line (a small phone, large text).
        cartTitle.text = resources.getQuantityString(R.plurals.cart_title, count, count)
        cartTitle.post { if ((cartTitle.layout?.getEllipsisCount(0) ?: 0) > 0) cartTitle.text = resources.getQuantityString(R.plurals.n_items, count, count) }
        val items = resources.getQuantityString(R.plurals.n_items, count, count)
        findViewById<TextView>(R.id.cartBarTotal).text = getString(R.string.cart_bar, items, rs(total))
        if (inTable) {
            btnCharge.text = resources.getQuantityString(if (cart.kot) R.plurals.btn_send_kitchen else R.plurals.btn_save_table, count, count)
            showCart()
            return
        }
        val day = cart.billDay
        btnCharge.text = when {
            cart.channel != null -> getString(R.string.btn_send_channel, cart.listing?.name ?: Channels.label(this, cart.channel), count, rs(total))
            day == null -> getString(R.string.btn_charge, count, rs(total))
            else -> getString(R.string.btn_charge_past, count, rs(total), shortDay(day))
        }
        renderPayment()
        btnBillDay.text = if (day == null) getString(R.string.bill_day_today) else getString(R.string.bill_day_past, shortDay(day))
        btnBillDay.setTextColor(getColor(if (day == null) R.color.ink_soft else R.color.accent))
        btnBillDay.compoundDrawableTintList = android.content.res.ColorStateList.valueOf(getColor(if (day == null) R.color.ink_soft else R.color.accent))
        showCart()
    }

    /** What of the order is on screen: the one place that decides it. */
    private fun showCart() {
        keepOrder()
        showHeld()
        fun show(v: View, on: Boolean) { v.visibility = if (on) View.VISIBLE else View.GONE }
        val empty = cart.isEmpty()
        val full = !empty && (wide || cartOpen)
        // Typing a name or number on a phone: the lines, the field and Print; the rest comes back with the screen.
        val room = full && !tight
        val counter = full && !inTable
        val direct = counter && cart.channel == null
        show(menuPane, wide || empty || !cartOpen)
        // Beside the menu the panel is always there; on a phone it comes with the first item.
        show(cartCard, wide || !empty)
        show(findViewById(R.id.cartBar), !empty && !full)
        show(findViewById(R.id.cartHead), room || (wide && empty))
        show(findViewById(R.id.btnCartClose), !wide)
        show(findViewById(R.id.btnClear), !empty)
        show(cartEmpty, wide && empty)
        show(findViewById(R.id.cartActions), room)
        show(btnDiscount, !inTable)
        show(findViewById(R.id.btnCartMore), !inTable)
        show(btnBillDay, counter && !tight && cart.billDay != null)
        show(cartScroll, full)
        show(discountLine, counter && !tight && cart.discount > 0)
        show(findViewById(R.id.packingLine), counter && !tight && cart.channel != null)
        show(customerRow, counter)
        show(customerPhone, cart.channel == null)
        show(findViewById(R.id.orderTypeRow), direct && !tight)
        show(payCash.parent as View, direct && !tight)
        show(findViewById(R.id.splitLine), direct && !tight && cart.payment == SPLIT)
        show(btnCharge.parent as View, full)
        show(findViewById(R.id.btnSave), direct)
        cartScroll.layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        if (!wide) cartCard.layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
            if (full) LinearLayout.LayoutParams.MATCH_PARENT else LinearLayout.LayoutParams.WRAP_CONTENT)
        if (full) addedKey?.let { key ->
            addedKey = null
            val i = cart.indexOf(key)
            cartScroll.post { cartLines.getChildAt(i)?.let { row -> cartScroll.requestChildRectangleOnScreen(cartLines, android.graphics.Rect(0, row.top, row.width, row.bottom), true) } }
        }
    }

    private fun closeCart() {
        cartOpen = false
        hideKeyboard()
        renderCart()
    }

    private fun hideKeyboard() {
        val v = currentFocus ?: return
        (getSystemService(INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager).hideSoftInputFromWindow(v.windowToken, 0)
        v.clearFocus()
    }

    /** Split: how much came in cash; the bill turns into a split one only once that makes sense. */
    private fun askSplit() {
        SplitPay.ask(this, cart.total, cart.splitCash?.let { mapOf("CASH" to it) } ?: emptyMap()) { parts ->
            cart.splitCash = parts.getValue("CASH")
            cart.payment = SPLIT
            renderPayment()
        }
    }

    private fun stepper(label: String, onClick: () -> Unit) = Button(this).apply {
        text = label
        Type.size(this, Type.Role.AMOUNT)
        setPadding(0, 0, 0, 0)
        minWidth = 0; minimumWidth = 0; minHeight = 0; minimumHeight = 0
        isAllCaps = false
        setTextColor(getColor(R.color.ink))
        setBackgroundResource(R.drawable.btn_secondary)
        setOnClickListener { onClick() }
    }

    private fun renderPayment() {
        // A platform's order: the platform is paid, so no Cash/UPI/Credit; the box takes its order number.
        val ch = cart.channel
        showCart()
        listOf(R.id.typeDineIn to OrderType.DINE_IN, R.id.typeTakeaway to OrderType.TAKEAWAY).forEach { (id, type) ->
            val b = findViewById<Button>(id)
            val on = cart.orderType == type
            b.text = (if (on) "✓ " else "") + OrderType.label(this, type)
            b.setBackgroundResource(if (on) R.drawable.btn_primary else R.drawable.btn_secondary)
            b.setTextColor(getColor(if (on) R.color.on_accent else R.color.ink))
        }
        // A platform's order takes its order number in the name box, and no customer number.
        if (ch != null) {
            customer.hint = getString(R.string.channel_order_hint, Channels.label(this, ch))
            customer.setAdapter(null)
            return
        }
        findViewById<TextView>(R.id.splitLine).text = cart.splitCash?.let { SplitPay.parts(cart.total, it) }
            ?.let { getString(R.string.split_line, rs(it.getValue("CASH")), rs(it.getValue("UPI"))) }
            ?: getString(R.string.split_line_again, rs(cart.total))
        customer.hint = getString(if (cart.payment == CREDIT) R.string.hint_customer_credit else R.string.hint_customer)
        listOf(Triple(payCash, "CASH", R.string.pay_cash), Triple(payUpi, "UPI", R.string.pay_upi), Triple(payCredit, CREDIT, R.string.pay_credit),
            Triple(findViewById<Button>(R.id.paySplit), SPLIT, R.string.pay_split)).forEach { (b, mode, label) ->
            val on = cart.payment == mode
            // Chosen is shown by a tick as well as the colour.
            b.text = (if (on) "✓ " else "") + getString(label)
            b.setBackgroundResource(if (on) R.drawable.btn_primary else R.drawable.btn_secondary)
            b.setTextColor(if (on) getColor(R.color.on_accent) else getColor(R.color.ink))
        }
    }

    // ── Actions ───────────────────────────────────────────────────────

    /** The order's lines changed: [added] is the one to scroll to. */
    private fun cartChanged(added: String? = null) {
        added?.let { addedKey = it }
        renderGrid()
        renderCart()
    }

    private fun step(line: Cart.Line, delta: Int) {
        val had = line.qty
        line.qty += delta
        if (line.qty <= 0) {
            // Gone at once, with an Undo for a slip of the thumb.
            cart.remove(line.key)
            // A free item the bill no longer earns goes with it, and comes back with it.
            val unearned = cart.dropUnearned()
            val open = cartOpen; val day = cart.billDay
            Feedback.bar(this, getString(R.string.line_removed, (listOf(line) + unearned).joinToString(", ") { it.name }), getString(R.string.btn_undo)) {
                line.qty = had
                (listOf(line) + unearned).forEach(cart::put)
                cartOpen = open; cart.billDay = day
                cartChanged()
            }
        }
        if (cart.isEmpty()) cart.billDay = null
        cartChanged()
    }

    /** Clear the whole order at once, with an Undo rather than an "Are you sure?". */
    private fun clearWithUndo() {
        val before = cart.copy()
        val name = customer.text.toString(); val phoneNo = customerPhone.text.toString(); val open = cartOpen
        clearCart()
        Feedback.bar(this, getString(R.string.cart_cleared), getString(R.string.btn_undo)) {
            cart.takeBack(before)
            customer.setText(name); customerPhone.setText(phoneNo)
            cartOpen = open
            renderSource()
            renderPayment()
            cartChanged()
        }
    }

    /** The order panel's rare actions. */
    private fun cartMore() {
        val actions = listOf(R.string.cart_more_hold to ::holdOrder, R.string.cart_more_day to ::pickBillDay,
            R.string.cart_more_freebie to forms::freebie, R.string.cart_more_make_free to forms::makeFree)
        AlertDialog.Builder(this).setItems(actions.map { getString(it.first) }.toTypedArray()) { _, which -> actions[which].second() }.show()
    }

    // ── Add-ons and freebies ─────────────────────────────────────────

    /** The first offer this bill has reached and not yet taken, as a line to tap; null if none. */
    private fun offerHint(): View? {
        // A table bill is settled later, from the table: freebies go on at the till.
        if (inTable) return null
        val taken = cart.lines.mapNotNull { it.foc }.toSet()
        val offer = Offers.forOrder(this, cart.channel, cart.billForOffers).firstOrNull { (o, ok) -> ok && o.name !in taken }?.first ?: return null
        if (menu.none { it.id == offer.itemId }) return null
        return TextView(this).apply {
            text = getString(R.string.offer_hint, offer.name)
            Type.size(this, Type.Role.BODY)
            setTextColor(getColor(R.color.accent))
            setBackgroundResource(R.drawable.row_bg_plain)
            setPadding(0, dp(10), 0, dp(10))
            setOnClickListener { forms.addFreebie(offer) }
        }
    }

    private fun clearCart() {
        val wasOnPlatform = cart.channel != null
        cart.clear(this)
        customer.setText("")
        customerPhone.setText("")
        search.setText("")
        cartOpen = false
        if (wasOnPlatform) { renderSource(); reloadCustomers() }
        renderPayment()
        cartChanged()
    }

    /** `printSlips = false` records the sale and skips both slips; Sales can print it later. */
    private fun charge(printSlips: Boolean, split: Map<String, Double>? = null) {
        if (cart.isEmpty()) return
        // Kept or held without its PIN: whoever allowed it says so again, for this bill.
        cart.askAgain.firstOrNull { it != Rules.BACK_DATE || cart.billDay != null }?.let { action ->
            Manager.approve(this, action) { approval -> approval?.let(cart.approvals::add); cart.askAgain.remove(action); charge(printSlips, split) }
            return
        }
        if (inTable) { sendRound(); return }
        val name = customer.text.toString().trim()
        val ch = cart.channel
        if (ch == null && cart.payment == CREDIT && name.isEmpty()) {
            // A credit bill with no name could never be collected.
            customer.error = getString(R.string.err_credit_name)
            customer.requestFocus()
            return
        }
        // A number that can't be a phone would only be noise in the customer list.
        if (ch == null && !Contacts.valid(customerPhone.text.toString())) {
            customerPhone.error = getString(R.string.err_customer_phone)
            customerPhone.requestFocus()
            return
        }
        // Part cash, part UPI: how much of the final total came in cash, asked once the bill is complete.
        if (ch == null && cart.payment == SPLIT && split == null) {
            // The parts shown under Split, or asked again if the bill has since dropped below its cash part.
            val parts = cart.splitCash?.let { SplitPay.parts(cart.total, it) }
            if (parts != null) charge(printSlips, parts)
            else SplitPay.ask(this, cart.total) { charge(printSlips, it) }
            return
        }
        // The cart may have shrunk since the discount was approved: a bigger share of the bill needs its own PIN.
        if (Rules.discountNeedsPin(this, cart.discount, cart.subtotal) && cart.approvals.none { it.action == Rules.DISCOUNT }) {
            Manager.approve(this, Rules.DISCOUNT) { approval ->
                approval?.let(cart.approvals::add)
                if (approval != null || !Rules.needsPin(this, Rules.DISCOUNT)) charge(printSlips, split)
            }
            return
        }
        val day = cart.billDay
        val now: Long
        val token: Int
        // Tokens count per phone (other phones' bills are in Sales too, under their own letters).
        val letter = Cloud.letter(this)
        if (day == null) {
            // Parchi Cloud's clock when connected, so a phone with a wrong clock still files today as today.
            now = Cloud.now(this)
            // A bill moved onto today in Sales may already hold the next number.
            val today = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date(now))
            token = Prefs.nextToken(this, atLeast = Sales.maxToken(this, today, "", letter) + 1)
        } else {
            // Today's clock time on the missed day, so the bills keep the order
            // they were entered in. Tokens carry on from that day's last one and
            // leave today's counter alone.
            val clock = Calendar.getInstance().apply { timeInMillis = Cloud.now(this@MainActivity) }
            now = Calendar.getInstance().apply {
                timeInMillis = day
                set(Calendar.HOUR_OF_DAY, clock.get(Calendar.HOUR_OF_DAY))
                set(Calendar.MINUTE, clock.get(Calendar.MINUTE))
                set(Calendar.SECOND, clock.get(Calendar.SECOND))
            }.timeInMillis
            val dayKey = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date(now))
            token = Sales.maxToken(this, dayKey, "", letter) + 1
        }
        val me = Cloud.me(this)
        val uid = UUID.randomUUID().toString()
        val sale = Sale(
            uid = uid,
            approvals = cart.approvals.map { ApprovalNote.from(it.toJson(uid)) },
            id = Sales.billId(now, letter, token),
            token = token,
            letter = letter,
            time = now,
            updatedAt = Cloud.now(this),
            deviceId = me?.deviceId,
            origin = me?.name ?: "",
            customerId = if (ch == null && cart.payment == CREDIT) Customers.ensure(this, name) else null,
            // The platform invoices its customer (GST is paid through it), so a platform's order takes no shop invoice number.
            invoiceNo = if (ch != null) null else Cloud.nextInvoice(this, SimpleDateFormat("yyyyMMdd", Locale.US).format(Date(now))),
            channel = ch,
            channelOrderId = if (ch != null) name.take(40).ifEmpty { null } else null,
            // GST in the price: the menu's rate, or the shop's (Settings → Company and GST) once it has a GSTIN.
            lines = cart.lines.map {
                SaleLine(it.name, it.price, it.qty, it.note, itemId = it.itemId, variant = it.variant, custom = it.itemId == null, taxRate = Prefs.lineRate(this, it.tax), foc = it.foc, mrp = it.mrp)
            },
            payment = if (ch != null) ONLINE else cart.payment,
            split = if (ch == null && cart.payment == SPLIT) split.orEmpty() else emptyMap(),
            customer = if (ch != null) "" else name,
            kot = cart.kot,
            customerPhone = if (ch != null) "" else Contacts.normalize(customerPhone.text.toString()),
            discount = cart.discount,
            discountReason = cart.discountReason,
            remark = cart.remark,
            orderType = if (ch != null) OrderType.DELIVERY else cart.orderType,
            packing = if (ch != null) cart.packing else 0.0,
            listing = if (ch != null) cart.listing?.id else null,
            listingName = if (ch != null) cart.listing?.name else null,
        )
        try {
            Sales.record(this, sale)
        } catch (e: Exception) {
            // Nothing printed and the cart is untouched, so the sale can simply be retried.
            AlertDialog.Builder(this)
                .setMessage(getString(R.string.save_failed, e.message ?: ""))
                .setPositiveButton(android.R.string.ok, null)
                .show()
            return
        }
        val withKot = cart.kot
        clearCart()
        Sync.kick(this)
        // Done, in a glance: a buzz and a tone, and the token and amount along the bottom.
        Feedback.sale(btnCharge)
        if (ch != null) {
            // The kitchen needs to make it; the platform gives the customer its own invoice.
            Feedback.bar(this, getString(R.string.channel_sent, Channels.label(this, ch) + (sale.listingName?.let { " · $it" } ?: ""), sale.label, rs(sale.total)), ms = 3_500)
            if (withKot) print(sale, bill = false, parchi = true)
            return
        }
        if (sale.onCredit) {
            Feedback.bar(this, getString(R.string.toast_on_credit, sale.customer, rs(Ledger.balance(this, sale.customer))), ms = 6_000)
        }
        if (!printSlips) {
            if (!sale.onCredit) Feedback.bar(this, getString(R.string.toast_sale_saved, sale.label, rs(sale.total)))
            return
        }
        if (!sale.onCredit) Feedback.bar(this, getString(R.string.toast_printing, sale.label, rs(sale.total)), ms = 3_500)
        print(sale, parchi = withKot)
    }

    /**
     * The cart goes on the table as its next round (the table's first opens its order).
     * With KOT on, the round's slip prints on the kitchen printer; with it off the round
     * is only saved, and Print KOT on the order sends it later ([Kot]). The till stays on
     * the table, so more items can be added; ← Tables goes back to the grid.
     */
    private fun sendRound() {
        val id = tableId ?: return
        val table = Tables.tables(this, includeOff = true).find { it.id == id } ?: return
        val lines = cart.lines.map { Tables.Line(it.name, it.price, it.qty, it.note, it.itemId, it.variant, it.itemId == null, Prefs.lineRate(this, it.tax)) }
        val withKot = cart.kot
        val (order, round) = Store.tx(this) {
            val o = tableOrderId?.let { Tables.order(this, it) }?.takeIf { it.status != Tables.CANCELLED } ?: Tables.open(this, table, tableCovers)
            o to Tables.send(this, o.id, lines, cart.approvals.toList(), cart.remark, kot = withKot)
        }
        tableOrderId = order.id
        val no = Tables.rounds(this, setOf(order.id)).count { r -> r.lines.any { it.qty > 0 } }
        val name = tableName.ifBlank { table.name }
        if (withKot) {
            Printer.round(this, name, round, no, order.covers) { err ->
                if (err != null && !isFinishing) Toast.makeText(this, getString(R.string.kitchen_print_failed, name, err), Toast.LENGTH_LONG).show()
            }
        }
        val count = lines.sumOf { it.qty }
        Feedback.bar(this, if (withKot) getString(R.string.sent_to_kitchen, name, no)
            else resources.getQuantityString(R.plurals.saved_to_table, count, count, name), ms = 3_000)
        clearCart()
        Sync.kick(this)
        renderTableMode()
    }

    /** Bill and parchi go to their own printers; Retry reprints only what failed. */
    private fun print(sale: Sale, bill: Boolean = true, parchi: Boolean = Prefs.shop(this).printParchi) {
        Printer.sale(this, sale, bill, parchi) { failed ->
            if (failed.isEmpty() || isFinishing) return@sale
            val why = failed.joinToString("\n") {
                getString(R.string.slip_failed, getString(if (it.slip == Slip.BILL) R.string.slip_bill else R.string.slip_parchi), it.printer, it.reason)
            }
            AlertDialog.Builder(this)
                .setTitle(getString(R.string.print_failed_title, sale.label))
                .setMessage(getString(R.string.print_failed_body, why))
                .setPositiveButton(R.string.btn_retry) { _, _ ->
                    print(sale, bill = failed.any { it.slip == Slip.BILL }, parchi = failed.any { it.slip == Slip.PARCHI })
                }
                .setNegativeButton(R.string.btn_later, null)
                .show()
        }
    }

    // ── Helpers ───────────────────────────────────────────────────────

    private fun query(): String = search.text.toString().trim()

    private fun pickBillDay() {
        val c = Calendar.getInstance()
        DatePickerDialog(this, { _, y, m, d ->
            chooseBillDay(Calendar.getInstance().apply { clear(); set(y, m, d) }.timeInMillis)
        }, c.get(Calendar.YEAR), c.get(Calendar.MONTH), c.get(Calendar.DAY_OF_MONTH)).apply {
            datePicker.maxDate = c.timeInMillis
        }.show()
    }

    /** A day picked for a missed bill: a past one needs a PIN first if the till rules say so. */
    private fun chooseBillDay(time: Long) {
        val today = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())
        if (SimpleDateFormat("yyyyMMdd", Locale.US).format(Date(time)) >= today) { setBillDay(null); return }
        Manager.approve(this, Rules.BACK_DATE) { approval ->
            approval?.let(cart::approve)
            setBillDay(time)
        }
    }

    /** Null, or any time today, goes back to billing now. */
    private fun setBillDay(time: Long?) {
        val today = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())
        val wasPast = cart.billDay != null
        cart.billDay = time?.takeIf { SimpleDateFormat("yyyyMMdd", Locale.US).format(Date(it)) < today }?.let {
            Calendar.getInstance().apply {
                timeInMillis = it
                set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
            }.timeInMillis
        }
        val day = cart.billDay
        if (day != null) Toast.makeText(this, getString(R.string.toast_bill_day, shortDay(day)), Toast.LENGTH_LONG).show()
        else if (wasPast) Toast.makeText(this, R.string.toast_bill_day_today, Toast.LENGTH_SHORT).show()
        renderCart()
    }

    private fun shortDay(t: Long): String = SimpleDateFormat("EEE d MMM", Locale.getDefault()).format(Date(t))

    private fun TextView.singleLine() {
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
    }

    companion object {
        private const val ROW_DP = 48
        /** Less height than this for menu and order together: the keyboard is up. */
        private const val TIGHT_DP = 400
        /** Approvals given on orders now on hold, by the order's id; gone when the app is, and then asked for again. */
        private val givenFor = HashMap<String, List<Manager.Approval>>()
        private const val SYNC_EVERY_MS = 5 * 60 * 1000L
        /** Midnight of a past day to bill, from Sales' "add a missed bill". */
        const val EXTRA_BILL_DAY = "billDay"
        /** Table mode: the table, its name, its running order (if any) and guests counted when seating. */
        const val EXTRA_TABLE = "table"
        const val EXTRA_TABLE_NAME = "tableName"
        const val EXTRA_ORDER = "order"
        const val EXTRA_COVERS = "covers"
        private const val PREF_MODE = "till.mode"
        const val MODE_TABLES = "tables"
        const val MODE_COUNTER = "counter"

        /** Opens the till for [table]'s next round (the order may not exist yet). */
        fun forTable(c: android.content.Context, table: Tables.Table, orderId: String?, covers: Int?): Intent =
            Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(EXTRA_TABLE, table.id).putExtra(EXTRA_TABLE_NAME, table.name)
                .putExtra(EXTRA_ORDER, orderId).putExtra(EXTRA_COVERS, covers ?: 0)

        /** The device stays on the counter from now on (Back or Counter on the tables grid). */
        fun counterMode(c: android.content.Context) = Prefs.p(c).edit().putString(PREF_MODE, MODE_COUNTER).apply()

        /** Whole rupees without the ".00" — the screen is read at a glance — grouped the Indian way: ₹1,23,456. */
        fun rs(n: Double): String {
            val plain = if (n == Math.floor(n)) n.toLong().toString() else String.format(Locale.US, "%.2f", n)
            val neg = plain.startsWith("-")
            val digits = plain.removePrefix("-")
            val whole = digits.substringBefore('.')
            val frac = digits.substringAfter('.', "")
            val grouped = if (whole.length <= 3) whole else {
                val head = whole.dropLast(3)
                head.reversed().chunked(2).joinToString(",").reversed() + "," + whole.takeLast(3)
            }
            return (if (neg) "-" else "") + "₹" + grouped + (if (frac.isNotEmpty()) ".$frac" else "")
        }
    }
}
