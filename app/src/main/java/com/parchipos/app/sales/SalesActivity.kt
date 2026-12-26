package com.parchipos.app.sales

import android.app.AlertDialog
import android.app.DatePickerDialog
import android.content.Intent
import android.graphics.Paint
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import com.parchipos.app.MainActivity
import com.parchipos.app.R
import com.parchipos.app.access.Manager
import com.parchipos.app.access.Rules
import com.parchipos.app.customers.Contacts
import com.parchipos.app.customers.CustomersActivity
import com.parchipos.app.customers.Ledger
import com.parchipos.app.data.Store
import com.parchipos.app.printing.Printer
import com.parchipos.app.settings.Prefs
import com.parchipos.app.stock.StockActivity
import com.parchipos.app.sync.Sync
import com.parchipos.app.sync.SyncEngine
import com.parchipos.app.tables.KitchenActivity
import com.parchipos.app.tables.TableUi
import com.parchipos.app.till.Channels
import com.parchipos.app.till.OrderType
import com.parchipos.app.till.SplitPay
import com.parchipos.app.ui.Dialogs
import com.parchipos.app.ui.Fonts
import com.parchipos.app.ui.ParchiActivity
import com.parchipos.app.ui.Type
import com.parchipos.app.ui.Ui
import com.parchipos.app.ui.dp
import com.parchipos.app.ui.label
import com.parchipos.app.ui.text
import com.parchipos.app.ui.toast
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread

/**
 * One day's takings, the bills behind them, and the way out to a spreadsheet.
 *
 * Voided bills stay listed (struck through) rather than disappearing, so the
 * count of tokens handed out still adds up at closing.
 */
class SalesActivity : ParchiActivity() {

    private lateinit var dayLabel: TextView
    private lateinit var dayTotal: TextView
    private lateinit var dayCount: TextView
    private lateinit var daySummary: LinearLayout
    private lateinit var dayItems: LinearLayout
    private lateinit var payTiles: LinearLayout
    private lateinit var expenseList: LinearLayout
    private lateinit var expensesTotal: TextView
    private lateinit var noBills: TextView
    private lateinit var billList: LinearLayout

    private val day: Calendar = Calendar.getInstance()
    private var sales: List<Sale> = emptyList()

    private val tillCard = SalesTill(this) { load() }
    private val expenseCard = SalesExpenses(this, day) { load(kick = false) }
    private val wastageCard = SalesWastage(this, day) { load(kick = false) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_sales)

        dayLabel = findViewById(R.id.dayLabel)
        dayTotal = findViewById(R.id.dayTotal)
        dayCount = findViewById(R.id.dayCount)
        daySummary = findViewById(R.id.daySummary)
        dayItems = findViewById(R.id.dayItems)
        payTiles = findViewById(R.id.payTiles)
        expenseList = findViewById(R.id.expenseList)
        expensesTotal = findViewById(R.id.expensesTotal)
        findViewById<Button>(R.id.btnAddExpense).setOnClickListener { expenseCard.add() }
        findViewById<Button>(R.id.btnAddWastage).setOnClickListener { wastageCard.add() }
        findViewById<Button>(R.id.btnStock).setOnClickListener { startActivity(android.content.Intent(this, StockActivity::class.java).putExtra(StockActivity.EXTRA_DAY,
            SimpleDateFormat("yyyyMMdd", Locale.US).format(day.time))) }
        findViewById<Button>(R.id.btnCustomers).setOnClickListener { startActivity(android.content.Intent(this, CustomersActivity::class.java)) }
        findViewById<Button>(R.id.btnReports).setOnClickListener { startActivity(android.content.Intent(this, ReportsActivity::class.java)) }
        findViewById<Button>(R.id.btnKitchen).setOnClickListener { startActivity(android.content.Intent(this, KitchenActivity::class.java)) }
        noBills = findViewById(R.id.noBills)
        billList = findViewById(R.id.billList)

        findViewById<Button>(R.id.btnPrevDay).setOnClickListener { day.add(Calendar.DAY_OF_MONTH, -1); load() }
        findViewById<Button>(R.id.btnNextDay).setOnClickListener {
            if (!isToday()) { day.add(Calendar.DAY_OF_MONTH, 1); load() }
        }
        findViewById<Button>(R.id.btnShare).setOnClickListener { shareSummary() }
        // Back to the till, which bills the day shown here until told otherwise.
        findViewById<Button>(R.id.btnAddMissed).setOnClickListener {
            startActivity(Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(MainActivity.EXTRA_BILL_DAY, day.timeInMillis))
            finish()
        }
        findViewById<Button>(R.id.btnExportDay).setOnClickListener {
            Manager.approve(this, Rules.STAFF_SEES_TOTALS) { saveCsv(Sales.toCsv(sales), "sales-${fileDay()}.csv") }
        }
        findViewById<Button>(R.id.btnExportAll).setOnClickListener {
            Manager.approve(this, Rules.STAFF_SEES_TOTALS) { saveCsv(Sales.toCsv(Sales.all(this)), "sales-all-${SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())}.csv") }
        }
        // Every wastage entry, voided ones marked, for the dashboard to cost: wastage-<date>.csv.
        findViewById<Button>(R.id.btnExportWastage).setOnClickListener {
            val all = Wastage.all(this)
            if (all.isEmpty()) toast(getString(R.string.wastage_export_none))
            else saveCsv(Wastage.toCsv(all), "wastage-${SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())}.csv")
        }
    }

    /** What [load] last showed; a sync that brought nothing new leaves the screen alone. */
    private var shownVersion = ""
    /** Other devices' bills, payments and expenses show as they arrive, not only on opening Sales. */
    private val refresh: () -> Unit = { if (!isFinishing && Store.version(this) != shownVersion) load(kick = false) }

    override fun onResume() {
        super.onResume()
        SyncEngine.listen(refresh)
        load()
    }

    override fun onPause() {
        super.onPause()
        SyncEngine.unlisten(refresh)
    }

    /** uids of bills IceCreamOS has not got in their current state; empty when sync is off. */
    private var unsynced: Set<String> = emptySet()

    private fun load(kick: Boolean = true) {
        val shownDay = SimpleDateFormat("yyyyMMdd", Locale.US).format(day.time)
        // A day older than this phone's first download: fetch it, then show it.
        if (SyncEngine.needsFetch(this, shownDay)) {
            toast(getString(R.string.loading_day))
            thread { if (SyncEngine.loadDay(this, shownDay)) runOnUiThread { if (!isFinishing) load(kick = false) } }
        }
        shownVersion = Store.version(this)
        sales = Sales.forDay(this, shownDay).sortedByDescending { it.time }
        // load() follows every edit here, so this is also what sends one; when
        // the sync finishes, other phones' bills and edits are shown too.
        if (Sync.configured(this)) {
            unsynced = Sync.pending(this).map { it.uid }.toSet()
            if (kick) Sync.kick(this) { runOnUiThread { if (!isFinishing) load(kick = false) } }
        }
        dayLabel.text = if (isToday()) getString(R.string.today) else SimpleDateFormat("EEE, d MMM yyyy", Locale.getDefault()).format(day.time)

        val live = sales.filterNot { it.voided }
        // The till rules may keep the day's totals for managers; the bills themselves always show.
        val hideTotals = Manager.totalsHidden(this)
        val spent = Expenses.forDay(this, shownDay).let { expenses -> Expenses.totals(expenses).also { expenseCard.render(expenseList, expensesTotal, expenses, it) } }
        wastageCard.render(findViewById(R.id.wastageList), findViewById(R.id.wastageCount), Wastage.forDay(this, shownDay))
        tillCard.render(findViewById(R.id.tillCard), shownDay, hideTotals)
        showTotal(live, hideTotals)
        showPayments(live)
        showSummary(live, shownDay, spent)
        renderItems(live)
        dayItems.visibility = if (live.isEmpty() || hideTotals) View.GONE else View.VISIBLE
        showBills()
    }

    /** The day's total and count, or the button that asks a manager to show them. */
    private fun showTotal(live: List<Sale>, hideTotals: Boolean) {
        dayTotal.setOnClickListener(if (hideTotals) View.OnClickListener { Manager.unlock(this) { load(kick = false) } } else null)
        dayTotal.isClickable = hideTotals
        Type.style(dayTotal, if (hideTotals) Type.Role.TITLE else Type.Role.FIGURE)
        dayTotal.typeface = if (hideTotals) Fonts.sans(this) else Fonts.display(this)
        dayCount.visibility = if (hideTotals) View.GONE else View.VISIBLE
        daySummary.visibility = if (hideTotals) View.GONE else View.VISIBLE
        payTiles.visibility = if (hideTotals || live.isEmpty()) View.GONE else View.VISIBLE
        findViewById<Button>(R.id.btnShare).visibility = if (hideTotals) View.GONE else View.VISIBLE
        dayTotal.text = if (hideTotals) getString(R.string.totals_hidden) else MainActivity.rs(live.sumOf { it.total })
        if (!hideTotals) Type.fit(dayTotal, cardWidth())
        val voided = sales.size - live.size
        dayCount.text = resources.getQuantityString(R.plurals.n_bills, live.size, live.size) + if (voided > 0) " · " + getString(R.string.day_voided, voided) else ""
    }

    /** What came in, by how it was paid. */
    private fun showPayments(live: List<Sale>) {
        // A split bill's parts go to their own tiles: its cash into the drawer, its UPI to UPI.
        val credit = live.filter { it.onCredit }.sumOf { it.total }
        // Swiggy and Zomato orders: sales, but the platform has the money.
        val online = live.filter { it.online }
        val unsettled = live.filter { it.unsettled }
        renderPayTiles(listOf(
            getString(R.string.pay_cash) to live.sumOf { it.paidCash }, getString(R.string.pay_upi) to live.sumOf { it.paidUpi },
        ) + (if (credit > 0) listOf(getString(R.string.pay_credit) to credit) else emptyList())
          // What the platforms owe: the food and the packing they collected for it.
          + (if (online.isNotEmpty()) listOf(getString(R.string.pay_tile_online) to online.sumOf { it.due }) else emptyList())
          + (if (unsettled.isNotEmpty()) listOf(getString(R.string.pay_tile_unsettled) to unsettled.sumOf { it.total }) else emptyList()))
    }

    private fun showSummary(live: List<Sale>, dayKey: String, spent: Expenses.Totals) {
        val cash = live.sumOf { it.paidCash }
        val online = live.filter { it.online }
        val discount = live.sumOf { it.discount }
        // Dues collected today are money in the drawer, though not today's sales.
        val collected = Ledger.receipts(this).filter { !it.voided && SimpleDateFormat("yyyyMMdd", Locale.US).format(Date(it.time)) == dayKey }
        // Every phone's bills arrive through IceCreamOS; say how much was this one's.
        val others = live.filterNot { it.mine }
        // The same figure as the till's own card.
        val cashInHand = Till.drawer(this, dayKey)
        val rs: (Double) -> String = { MainActivity.rs(it) }
        renderSummary(listOf(
            // What the drawer should hold, and what the day made after spending.
            listOfNotNull(
                if (cashInHand != 0.0 || cash > 0 || spent.cash > 0) Row(getString(R.string.sum_cash_in_hand), rs(cashInHand), strong = true) else null,
                if (spent.count > 0) Row(getString(R.string.sum_spent), rs(spent.all)) else null,
                if (spent.count > 0) Row(getString(R.string.sum_after_expenses), rs(live.sumOf { it.total } - spent.all), strong = true) else null,
            ),
            Summary.byType(live).map { (t, n, amt) -> Row(getString(R.string.sum_type, OrderType.label(this, t), n), rs(amt)) },
            online.groupBy { it.channel }.map { (ch, l) -> Row(getString(R.string.sum_platform, Channels.label(this, ch)),
                l.sumOf { it.packing }.let { pk -> if (pk > 0) getString(R.string.sum_platform_packing, rs(l.sumOf { it.due }), rs(pk)) else rs(l.sumOf { it.total }) }) } +
                listOfNotNull(
                    live.sumOf { it.serviceCharge }.takeIf { it > 0 }?.let { Row(getString(R.string.sum_service_charge), rs(it)) },
                    discount.takeIf { it > 0 }?.let { Row(getString(R.string.sum_discounts), rs(it)) },
                    if (collected.isNotEmpty()) Row(getString(R.string.sum_collected), getString(R.string.sum_collected_value,
                        rs(collected.filter { it.mode == "CASH" }.sumOf { it.amount }), rs(collected.filter { it.mode == "UPI" }.sumOf { it.amount }))) else null,
                ),
            if (others.isNotEmpty()) listOf(
                Row(getString(R.string.sum_this_device), rs(live.filter { it.mine }.sumOf { it.total })),
                Row(getString(R.string.sum_other_devices), rs(others.sumOf { it.total })),
            ) else emptyList(),
        ))
    }

    private fun showBills() {
        noBills.visibility = if (sales.isEmpty()) View.VISIBLE else View.GONE
        findViewById<Button>(R.id.btnAddMissed).visibility = if (isToday()) View.GONE else View.VISIBLE
        billList.removeAllViews()
        // Tokens in a column as wide as the widest one today ("#B9" or "#D125"), so every row's text starts in line.
        val tokenWidth = Type.widest(this, sales.map { "#${it.label}" }, Type.Role.TITLE, bold = true, mono = true) + dp(12)
        // And the amounts in one right-hand column, as wide as the widest amount or pill.
        val endWidth = maxOf(Type.widest(this, sales.map { MainActivity.rs(it.total) }, Type.Role.AMOUNT, bold = true, figures = true),
            Type.widest(this, sales.map { payStyle(it).first }, Type.Role.PILL, bold = true) + dp(14)) + dp(2)
        sales.forEach { billList.addView(billRow(it, tokenWidth, endWidth)) }
    }

    /**
     * Two lines, whatever the width: the token; what was on it, then when,
     * how, which device and any discount; the amount over how it was paid.
     * Nothing wraps, so rows keep one height and amounts one column.
     */
    private fun billRow(s: Sale, tokenWidth: Int, endWidth: Int): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(56)
            setPadding(0, dp(9), 0, dp(9))
            setBackgroundResource(R.drawable.row_bg)
            setOnClickListener { billActions(s) }
        }
        val dim = if (s.voided) R.color.ink_faint else R.color.ink
        val token = Type.text(this, "#${s.label}", Type.Role.TITLE, dim, bold = true, mono = true)
        row.addView(token, LinearLayout.LayoutParams(tokenWidth, LinearLayout.LayoutParams.WRAP_CONTENT))

        // "2× Cheese Balls, KitKat Shake": which bill it is, at a glance (so no item count below). A table or a customer leads.
        val items = s.lines.joinToString(", ") { if (it.qty > 1) "${it.qty}× ${it.name}" else it.name }
        val what = (listOfNotNull(s.table, s.customer.takeIf { it.isNotBlank() }) + items).joinToString(" · ")
        val time = SimpleDateFormat("HH:mm", Locale.US).format(Date(s.time))
        val meta = android.text.SpannableStringBuilder()
        fun part(t: String, colour: Int? = null) {
            if (t.isBlank()) return
            if (meta.isNotEmpty()) meta.append(" · ")
            val at = meta.length
            meta.append(t)
            if (colour != null) meta.setSpan(android.text.style.ForegroundColorSpan(getColor(colour)), at, meta.length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        if (s.voided) part(getString(R.string.voided_because, s.voidReason), R.color.danger)
        part(time)
        if (s.table == null && s.channel == null && s.type != null) part(OrderType.label(this, s.type))
        part(s.phone)
        if (s.discount > 0) part(getString(R.string.disc_short, MainActivity.rs(s.discount)))
        if (s.uid in unsynced) part(getString(R.string.not_synced), R.color.warn)
        val middle = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        middle.addView(Type.text(this, what, Type.Role.TITLE, dim).apply { if (s.voided) paintFlags = paintFlags or Paint.STRIKE_THRU_TEXT_FLAG })
        middle.addView(Type.text(this, meta, Type.Role.META, R.color.ink_faint),
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(2) })
        row.addView(middle, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        val end = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.END }
        end.addView(Type.text(this, MainActivity.rs(s.total), Type.Role.AMOUNT, dim, bold = true, figures = true).apply {
            gravity = Gravity.END
            if (s.voided) paintFlags = paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        end.addView(payPill(s).apply { if (s.voided) alpha = 0.5f }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(4) })
        row.addView(end, LinearLayout.LayoutParams(endWidth, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(12) })
        return row
    }

    /** A label and its figure on the right; [strong] for the ones counted at closing. */
    private data class Row(val label: String, val value: String, val strong: Boolean = false)

    /**
     * The day's figures as label / amount rows, in groups split by a hairline.
     * On a wide screen the groups sit two abreast, so a label is never a long
     * way from its amount.
     */
    private fun renderSummary(groups: List<List<Row>>) {
        daySummary.removeAllViews()
        val perLine = if (resources.configuration.screenWidthDp >= 600) 2 else 1
        groups.filter { it.isNotEmpty() }.chunked(perLine).forEach { line ->
            daySummary.addView(View(this).apply { setBackgroundColor(getColor(R.color.line)) },
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1)).apply { topMargin = dp(12); bottomMargin = dp(8) })
            val across = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            line.forEachIndexed { i, rows ->
                val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                rows.forEach { r ->
                    box.addView(LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(0, dp(3), 0, dp(3))
                        addView(Type.text(this@SalesActivity, r.label, Type.Role.BODY, if (r.strong) R.color.ink else R.color.ink_soft, bold = r.strong, lines = 2),
                            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                        addView(Type.text(this@SalesActivity, r.value, Type.Role.BODY, R.color.ink, bold = r.strong, figures = true).apply { gravity = Gravity.END },
                            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(12) })
                    })
                }
                across.addView(box, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { if (i > 0) marginStart = dp(32) })
            }
            if (line.size < perLine) across.addView(View(this), LinearLayout.LayoutParams(0, 0, 1f).apply { marginStart = dp(32) })
            daySummary.addView(across)
        }
    }

    /** The width inside a card on this screen, in px: the window less the page's and the card's padding. */
    private fun cardWidth(): Int = (resources.configuration.screenWidthDp * resources.displayMetrics.density).toInt() -
        2 * resources.getDimensionPixelSize(R.dimen.side_padding) - 2 * resources.getDimensionPixelSize(R.dimen.card_padding)

    private fun billActions(s: Sale) {
        val detail = s.lines.joinToString("\n") { "${it.qty} × ${it.name}   ${MainActivity.rs(it.amount)}" } +
            (if (s.discount > 0) "\n" + getString(R.string.discount_line, MainActivity.rs(s.discount), s.discountReason) else "") +
            (if (s.payment == SPLIT) "\n" + getString(R.string.split_paid_line, s.splitText(MainActivity::rs)) else "") +
            (if (s.voided) "\n\n" + getString(R.string.voided_because, s.voidReason) else "")
        // A table bill printed and not paid yet: settling it comes first.
        if (s.unsettled && !s.voided) {
            AlertDialog.Builder(this)
                .setTitle(getString(R.string.bill_title, s.label, MainActivity.rs(s.total)) + (s.table?.let { "  ·  $it" } ?: ""))
                .setItems(arrayOf(getString(R.string.settle_bill), getString(R.string.reprint_bill), getString(R.string.void_bill),
                    getString(R.string.change_order_type, OrderType.label(this, s.type)), customerLabel(s))) { _, which ->
                    when (which) {
                        0 -> TableUi.settle(this, s, s.table ?: s.label) { load() }
                        1 -> reprint(s, bill = true, parchi = false)
                        2 -> Manager.approve(this, Rules.VOID_BILL) { confirmVoid(s, it) }
                        3 -> changeOrderType(s)
                        4 -> editCustomer(s)
                    }
                }
                .show()
            return
        }
        val labels = arrayOf(
            getString(R.string.reprint_both),
            getString(R.string.reprint_bill),
            getString(R.string.reprint_parchi),
            getString(if (s.voided) R.string.restore_bill else R.string.void_bill),
            getString(R.string.change_date),
            getString(R.string.change_payment_any),
        ) + (if (!s.voided) arrayOf(getString(R.string.change_order_type, OrderType.label(this, s.type))) else emptyArray()) +
            // A Swiggy / Zomato order on the wrong platform or restaurant.
            (if (s.online && !s.voided) arrayOf(getString(R.string.change_platform, platformLabel(s))) else emptyArray()) +
            // The customer's name and mobile number, for the bill and the customer list (not on a platform's order).
            (if (!s.online && !s.voided) arrayOf(customerLabel(s)) else emptyArray())
        // A custom title, because a stock one cuts off after two lines and the
        // point is to see what was on the bill before reprinting or voiding it.
        val header = text(getString(R.string.bill_title, s.label, MainActivity.rs(s.total)) +
            (if (s.mine) "" else "  ·  ${s.phone}") + "\n\n" + detail, Type.Role.TITLE).apply {
            maxLines = Int.MAX_VALUE
            setPadding(dp(24), dp(20), dp(24), dp(8))
        }
        AlertDialog.Builder(this)
            .setCustomTitle(header)
            .setItems(labels) { _, which ->
                when (which) {
                    0 -> reprint(s, bill = true, parchi = true)
                    1 -> reprint(s, bill = true, parchi = false)
                    2 -> reprint(s, bill = false, parchi = true)
                    3 -> Manager.approve(this, Rules.VOID_BILL) { confirmVoid(s, it) }
                    4 -> Manager.approve(this, Rules.BACK_DATE) { changeDate(s, it) }
                    5 -> Manager.approve(this, Rules.CHANGE_PAYMENT) { changePayment(s, it) }
                    6 -> changeOrderType(s)
                    else -> when (labels[which]) {
                        customerLabel(s) -> editCustomer(s)
                        else -> Manager.approve(this, Rules.CHANGE_PAYMENT) { changePlatform(s, it) }
                    }
                }
            }
            .show()
    }

    private fun customerLabel(s: Sale): String =
        if (s.customer.isBlank() && s.customerPhone.isBlank()) getString(R.string.add_customer)
        else getString(R.string.edit_customer, listOf(s.customer, s.customerPhone).filter { it.isNotBlank() }.joinToString(" · "))

    /** Name and mobile number on a bill after it was rung up: a credit bill keeps its account's name. */
    private fun editCustomer(s: Sale) {
        val name = android.widget.EditText(this).apply {
            setText(s.customer); isEnabled = !s.onCredit
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_CAP_WORDS
        }
        val phone = android.widget.EditText(this).apply { setText(s.customerPhone); inputType = android.text.InputType.TYPE_CLASS_PHONE }
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(24), dp(8), dp(24), 0)
            Ui.addField(this, getString(R.string.hint_customer_phone), phone); Ui.addField(this, getString(R.string.hint_customer), name) }
        val d = AlertDialog.Builder(this).setTitle(getString(R.string.customer_title, s.label)).setView(box)
            .setPositiveButton(R.string.btn_save, null).setNegativeButton(android.R.string.cancel, null).create()
        d.show()
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            if (!Contacts.valid(phone.text.toString())) { phone.error = getString(R.string.err_customer_phone); return@setOnClickListener }
            Sales.setCustomer(this, s.uid, name.text.toString(), phone.text.toString())
            Sync.kick(this)
            d.dismiss()
            load()
        }
    }

    private fun changeOrderType(s: Sale) {
        // Any bill can be put right: a table that took its food away, a
        // counter bill rung as the wrong one, a platform order picked up.
        val types = if (s.online) listOf(OrderType.DELIVERY, OrderType.TAKEAWAY) else listOf(OrderType.DINE_IN, OrderType.TAKEAWAY)
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.order_type_title, s.label))
            .setSingleChoiceItems(types.map { OrderType.label(this, it) }.toTypedArray(), types.indexOf(s.type)) { d, which ->
                d.dismiss()
                if (types[which] == s.type) return@setSingleChoiceItems
                Sales.setOrderType(this, s.uid, types[which])
                load()
                toast(getString(R.string.order_type_changed, s.label, OrderType.label(this, types[which])))
            }
            .show()
    }

    private fun reprint(s: Sale, bill: Boolean, parchi: Boolean) {
        // The parchi toggle in Settings governs new sales; an explicit
        // "reprint parchi" should print one even with it switched off.
        Printer.sale(this, s, bill, parchi) { failed ->
            toast(if (failed.isEmpty()) getString(R.string.reprint_ok, s.label)
                else getString(R.string.reprint_failed, failed.joinToString("; ") { "${it.printer}: ${it.reason}" }))
        }
    }

    /** For bills that landed on the wrong day. The bill follows to its new day's list. */
    private fun changeDate(s: Sale, approval: Manager.Approval?) {
        val c = Calendar.getInstance().apply { timeInMillis = s.time }
        DatePickerDialog(this, { _, y, m, d ->
            val day = Calendar.getInstance().apply { clear(); set(y, m, d) }
            val moved = Sales.moveToDay(this, s.uid, day.timeInMillis, approval) ?: return@DatePickerDialog
            if (moved.id == s.id) return@DatePickerDialog
            this.day.timeInMillis = day.timeInMillis
            load()
            toast(getString(R.string.date_changed, s.label, SimpleDateFormat("EEE d MMM", Locale.getDefault()).format(day.time), moved.label))
        }, c.get(Calendar.YEAR), c.get(Calendar.MONTH), c.get(Calendar.DAY_OF_MONTH)).apply {
            datePicker.maxDate = System.currentTimeMillis()
        }.show()
    }

    private fun confirmVoid(s: Sale, approval: Manager.Approval?) {
        if (s.voided) {
            Sales.setVoided(this, s.uid, false, approval = approval)
            load()
            return
        }
        // A void always needs a reason, kept on the bill, shown in Sales and exported.
        Dialogs.askReason(this, getString(R.string.void_confirm, s.label, MainActivity.rs(s.total)), getString(R.string.void_bill)) { reason ->
            Sales.setVoided(this, s.uid, true, reason, approval)
            load()
        }
    }

    /** "Swiggy · Chaska Club", or "Zomato". */
    private fun platformLabel(s: Sale) = Channels.label(this, s.channel) + (s.listingName?.let { " · $it" } ?: "")

    /** Moves a platform order to another platform or restaurant: the platform's prices follow. */
    private fun changePlatform(s: Sale, approval: Manager.Approval?) {
        val accounts = Payouts.accounts(this, Channels.available(this).filter { it != Channels.OTHER }.ifEmpty { listOf(Channels.SWIGGY, Channels.ZOMATO) })
            .filter { it.channel != s.channel || it.listing?.id != s.listing }
        if (accounts.isEmpty()) { toast(getString(R.string.no_other_platform)); return }
        val names = accounts.map { Channels.label(this, it.channel) + (it.listing?.let { l -> " · ${l.name}" } ?: "") }
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.change_platform_title, s.label))
            .setItems(names.toTypedArray()) { _, which ->
                val to = accounts[which]
                Sales.setChannel(this, s.uid, to.channel, to.listing, approval)
                Sync.kick(this)
                load()
                val now = Store.bill(this, s.uid)
                toast(getString(R.string.platform_changed, s.label, names[which], MainActivity.rs(now?.total ?: s.total)))
            }
            .show()
    }

    /** Cash, UPI or credit. Moving to credit needs a customer name, since that is the account it goes on. */
    private fun changePayment(s: Sale, approval: Manager.Approval?) {
        // A split bill can be split again with other amounts, so Split stays on offer.
        val modes = listOf("CASH", "UPI", SPLIT, CREDIT).filter { it != s.payment || it == SPLIT }
        val names = modes.map {
            when (it) { "CASH" -> getString(R.string.pay_cash); "UPI" -> getString(R.string.pay_upi); SPLIT -> getString(R.string.pay_split_long); else -> getString(R.string.pay_credit) }
        }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.change_payment_title, s.label))
            .setItems(names) { _, which ->
                val to = modes[which]
                if (to == CREDIT && s.customer.isBlank()) {
                    toast(getString(R.string.err_credit_needs_name))
                    return@setItems
                }
                if (to == SPLIT) {
                    SplitPay.ask(this, s.total, s.split) { parts ->
                        Sales.setPayment(this, s.uid, SPLIT, approval, parts)
                        load()
                        toast(getString(R.string.payment_changed, s.label, s.copy(payment = SPLIT, split = parts).splitText(MainActivity::rs)))
                    }
                    return@setItems
                }
                Sales.setPayment(this, s.uid, to, approval)
                load()
                toast(getString(R.string.payment_changed, s.label, names[which]))
            }
            .show()
    }

    /** Plain text, so it pastes into WhatsApp for whoever wasn't at the counter. */
    private fun shareSummary() {
        val shopName = Prefs.shop(this).name.ifBlank { getString(R.string.app_name) }
        // Read again rather than trusting the list on screen, so a void made a
        // moment ago (here or synced from another phone) is always reflected.
        val dayKey = SimpleDateFormat("yyyyMMdd", Locale.US).format(day.time)
        val text = Summary.text(shopName, day.timeInMillis, Sales.forDay(this, dayKey), Ledger.receipts(this), Expenses.forDay(this, dayKey), Wastage.forDay(this, dayKey),
            opening = Till.get(this, dayKey)?.opening ?: 0.0, suppliers = Till.cash(this, dayKey).suppliers, drawer = Till.drawer(this, dayKey))
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
        startActivity(Intent.createChooser(send, getString(R.string.btn_share_summary)))
    }

    private fun isToday() = SalesRecords.isToday(day)

    private fun fileDay() = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(day.time)

    /**
     * One tile per way the money came in: the way in small capitals, the
     * amount under it. As many to a row as fit at a readable size (two on a
     * small phone, all of them on a tablet), the rows evened out (2 + 2, not
     * 3 + 1), and an amount too long for its tile shrinks rather than wraps.
     */
    private fun renderPayTiles(tiles: List<Pair<String, Double>>) {
        payTiles.removeAllViews()
        if (tiles.isEmpty()) return
        val gap = dp(8)
        val inner = cardWidth()
        var cols = ((inner + gap) / (dp(92) + gap)).coerceIn(1, tiles.size)
        val rows = (tiles.size + cols - 1) / cols
        cols = (tiles.size + rows - 1) / rows
        val tileWidth = (inner - gap * (cols - 1)) / cols
        tiles.chunked(cols).forEachIndexed { r, chunk ->
            val line = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            chunk.forEachIndexed { i, (label, amount) ->
                line.addView(LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(10), dp(8), dp(10), dp(9))
                    setBackgroundResource(R.drawable.pill)
                    addView(TextView(this@SalesActivity, null, 0, R.style.GridHeading).apply {
                        text = label; setPadding(0, 0, 0, dp(3)); maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
                    })
                    addView(Type.text(this@SalesActivity, MainActivity.rs(amount), Type.Role.AMOUNT, bold = true, figures = true).also { Type.fit(it, tileWidth - dp(20)) })
                }, LinearLayout.LayoutParams(tileWidth, LinearLayout.LayoutParams.WRAP_CONTENT).apply { if (i > 0) marginStart = gap })
            }
            payTiles.addView(line, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { if (r > 0) topMargin = gap })
        }
    }

    /** What sold: each item with how many and what they came to, most sold first, the figures in columns sized to them. */
    private fun renderItems(live: List<Sale>) {
        dayItems.removeAllViews()
        dayItems.addView(TextView(this, null, 0, R.style.GridHeading).apply { text = getString(R.string.items_sold); setPadding(0, 0, 0, dp(6)) })
        val sold = live.flatMap { it.lines }.groupBy { it.name }
            .map { (name, lines) -> Triple(name, lines.sumOf { it.qty }, lines.sumOf { it.amount }) }
            .sortedWith(compareByDescending<Triple<String, Int, Double>> { it.second }.thenBy { it.first })
        val qtyWidth = Type.widest(this, sold.map { "× ${it.second}" }, Type.Role.BODY, figures = true) + dp(16)
        val amountWidth = Type.widest(this, sold.map { MainActivity.rs(it.third) }, Type.Role.BODY, figures = true) + dp(16)
        sold.forEach { (name, qty, amount) ->
            dayItems.addView(LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(4), 0, dp(4))
                addView(Type.text(this@SalesActivity, name, Type.Role.BODY, lines = 2), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                addView(Type.text(this@SalesActivity, "× $qty", Type.Role.BODY, R.color.ink_faint, figures = true).apply { gravity = Gravity.END },
                    LinearLayout.LayoutParams(qtyWidth, LinearLayout.LayoutParams.WRAP_CONTENT))
                addView(Type.text(this@SalesActivity, MainActivity.rs(amount), Type.Role.BODY, figures = true).apply { gravity = Gravity.END },
                    LinearLayout.LayoutParams(amountWidth, LinearLayout.LayoutParams.WRAP_CONTENT))
            })
        }
    }

    /** How a bill was paid, as a small coloured label: Cash, UPI, Credit, or Not settled. */
    private fun payPill(s: Sale): TextView {
        val (label, fg, bg) = payStyle(s)
        return Ui.pill(this, label, fg, bg)
    }

    /** The pill's word, its ink and its tint. */
    private fun payStyle(s: Sale): Triple<String, Int, Int> = when {
        s.unsettled -> Triple(getString(R.string.not_settled), R.color.danger, R.color.danger_soft)
        s.onCredit -> Triple(getString(R.string.pay_credit), R.color.warn, R.color.warn_soft)
        s.online -> Triple(Channels.label(this, s.channel), R.color.ok, R.color.ok_soft)
        s.payment == "UPI" -> Triple(getString(R.string.pay_upi), R.color.accent, R.color.accent_soft)
        s.payment == SPLIT -> Triple(getString(R.string.pay_split), R.color.accent, R.color.accent_soft)
        else -> Triple(getString(R.string.pay_cash), R.color.ok, R.color.ok_soft)
    }
}
