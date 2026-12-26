package com.parchipos.app.sales

import android.content.Context
import com.parchipos.app.printing.Escpos
import com.parchipos.app.settings.Prefs
import com.parchipos.app.stock.Bom
import com.parchipos.app.stock.Stock
import com.parchipos.app.sync.Cloud
import com.parchipos.app.sync.Protocol
import com.parchipos.app.tables.Kds
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * The reports dashboard's figures and downloads, for any run of days: sales
 * (bill by bill, item by item, by payment, GST), stock (consumption by
 * recipe, the day-by-day register, purchases, production, wastage) and the
 * kitchen's KOT times. Each download is a CSV a spreadsheet opens as it is.
 */
object Reports {

    private val KEY = SimpleDateFormat("yyyyMMdd", Locale.US)

    fun nextDay(day: String): String = Calendar.getInstance().apply { time = KEY.parse(day)!!; add(Calendar.DAY_OF_YEAR, 1) }.let { KEY.format(it.time) }

    fun days(from: String, to: String): List<String> = generateSequence(from) { nextDay(it) }.takeWhile { it <= to }.take(400).toList()

    private fun date(day: String) = if (day.length == 8) "${day.take(4)}-${day.substring(4, 6)}-${day.takeLast(2)}" else day

    private fun row(vararg cells: String) = cells.joinToString(",") { Sales.csvCell(it) } + "\n"

    private fun m(n: Double) = Sales.money(n)
    private fun p(n: Long) = Sales.money(Protocol.rupees(n))

    // ── the summary on screen ───────────────────────────────────────────

    data class Summary(
        val bills: Int, val sales: Double, val taxable: Double, val gst: Double, val discount: Double,
        val cash: Double, val upi: Double, val credit: Double, val online: Double, val unsettled: Double,
        val topItems: List<Triple<String, Int, Double>>, val voided: Int,
        val kots: Int, val avgKotMin: Double?, val lateKots: Int,
        val purchases: Double, val consumedValue: Double, val wasteEntries: Int,
    ) {
        val average: Double get() = if (bills > 0) sales / bills else 0.0
    }

    fun summary(c: Context, from: String, to: String): Summary {
        val shop = Prefs.shop(c)
        val all = Sales.between(c, from, to)
        val bills = all.filter { !it.voided }
        var taxable = 0L; var gst = 0L
        for (b in bills) Escpos.gst(shop, b).let { taxable += it.taxable; gst += it.tax }
        val items = bills.flatMap { it.lines }.groupBy { it.name }.map { (n, ls) -> Triple(n, ls.sumOf { it.qty }, ls.sumOf { it.amount }) }.sortedByDescending { it.third }
        val target = Kds.target(c)
        val tickets = days(from, to).flatMap { Kds.tickets(c, it) }
        val ready = tickets.filter { it.readyAt != null }
        val consumption = consumption(c, from, to)
        return Summary(
            bills.size, bills.sumOf { it.total }, Protocol.rupees(taxable), Protocol.rupees(gst), bills.sumOf { it.discount },
            bills.sumOf { it.paidCash }, bills.sumOf { it.paidUpi }, bills.filter { it.onCredit }.sumOf { it.total }, bills.filter { it.online }.sumOf { it.due },
            bills.filter { it.unsettled }.sumOf { it.total }, items.take(5), all.size - bills.size,
            tickets.size, ready.takeIf { it.isNotEmpty() }?.map { it.minutes(it.readyAt!!) }?.average(), Cloud.now(c).let { now -> tickets.count { it.late(target, now) } },
            Stock.purchases(c).filter { !it.voided && it.day in from..to }.sumOf { it.cost },
            consumption.sumOf { it.value ?: 0.0 }, Wastage.all(c).count { !it.voided && it.day in from..to },
        )
    }

    // ── sales ───────────────────────────────────────────────────────────

    /** One row a bill, with its GST split out: the sales register an accountant asks for. */
    fun salesRegister(c: Context, from: String, to: String): String {
        val shop = Prefs.shop(c)
        val t = SimpleDateFormat("HH:mm", Locale.US)
        val sb = StringBuilder("date,time,invoice_no,bill_id,token,customer,customer_phone,order_type,channel,payment,items,sub_total,discount," +
            "taxable_value,cgst,sgst,total,status,void_reason,packing,due\n")
        for (s in Sales.between(c, from, to).sortedBy { it.time }) {
            val g = Escpos.gst(shop, s)
            val half = g.tax / 2
            sb.append(row(date(s.day), t.format(Date(s.time)), s.invoiceNo ?: "", s.id, s.label, s.customer, s.customerPhone, s.type ?: "", Sales.channelName(s.channel),
                if (s.payment == SPLIT) "SPLIT (" + s.splitText { m(it) } + ")" else s.payment.ifEmpty { "NOT SETTLED" },
                s.itemCount.toString(), m(s.subtotal), m(s.discount), p(g.taxable), p(g.tax - half), p(half), m(s.total), if (s.voided) "VOID" else "OK", s.voidReason,
                if (s.packing > 0) m(s.packing) else "", m(s.due)))
        }
        return sb.toString()
    }

    /** Each dish and size: how many went and for how much, voided bills left out. */
    fun itemSales(c: Context, from: String, to: String): String {
        val sb = StringBuilder("item,size,qty,amount,free_qty,free_worth,bills\n")
        val lines = Sales.between(c, from, to).filter { !it.voided }.flatMap { b -> b.lines.map { b.uid to it } }
        lines.groupBy { it.second.name }.map { (name, ls) ->
            val paid = ls.filter { it.second.foc == null }
            val free = ls.filter { it.second.foc != null }
            Triple(name, ls, paid.sumOf { it.second.amount }) to free
        }.sortedByDescending { it.first.third }.forEach { (t, free) ->
            val (name, ls, amount) = t
            sb.append(row(name, ls.first().second.variant ?: "", ls.filter { it.second.foc == null }.sumOf { it.second.qty }.toString(), m(amount),
                free.sumOf { it.second.qty }.toString().takeIf { free.isNotEmpty() } ?: "", if (free.isNotEmpty()) m(free.sumOf { (it.second.mrp ?: 0.0) * it.second.qty }) else "",
                ls.map { it.first }.distinct().size.toString()))
        }
        return sb.toString()
    }

    /** GST by day and rate: taxable value with any service charge, CGST and SGST (for GSTR-1's B2C summary and GSTR-3B). */
    fun gstSummary(c: Context, from: String, to: String): String {
        val shop = Prefs.shop(c)
        val sb = StringBuilder("date,gst_rate,bills,taxable_value,cgst,sgst,total_tax,invoice_value,place_of_supply\n")
        for ((day, bills) in Sales.between(c, from, to).filter { !it.voided && !it.online }.groupBy { it.day }.toSortedMap()) {
            val byRate = HashMap<Double, LongArray>()
            for (b in bills) {
                val rates = b.lines.map { shop.rateFor(it.taxRate) }
                val tt = Protocol.billTotals(b.lines.mapIndexed { i, l -> Protocol.Line(Protocol.paise(l.price), l.qty, rates[i]) }, Protocol.paise(b.discount), true, b.serviceChargePct)
                tt.lines.forEachIndexed { i, f ->
                    // The line by itself, after its share of the discount: its value with any service charge on it.
                    val one = Protocol.billTotals(listOf(Protocol.Line(f.net, 1, rates[i])), 0, true, b.serviceChargePct)
                    val a = byRate.getOrPut(rates[i]) { LongArray(2) }
                    a[0] += one.total - one.tax; a[1] += one.tax
                }
            }
            for ((rate, a) in byRate.toSortedMap()) {
                val half = a[1] / 2
                sb.append(row(date(day), Stock.qty(rate), bills.size.toString(), p(a[0]), p(a[1] - half), p(half), p(a[1]), p(a[0] + a[1]), "${shop.state} (${shop.stateCode})"))
            }
        }
        return sb.toString()
    }

    /** Each day's takings by how they were paid, for the cash book. */
    fun payments(c: Context, from: String, to: String): String {
        val sb = StringBuilder("date,bills,cash,upi,credit,online_platforms,not_settled,discounts,voided_bills,total,platform_packing,due_from_platforms\n")
        for ((day, all) in Sales.between(c, from, to).groupBy { it.day }.toSortedMap()) {
            val b = all.filter { !it.voided }
            sb.append(row(date(day), b.size.toString(), m(b.sumOf { it.paidCash }), m(b.sumOf { it.paidUpi }), m(b.filter { it.onCredit }.sumOf { it.total }),
                m(b.filter { it.online }.sumOf { it.total }), m(b.filter { it.unsettled }.sumOf { it.total }), m(b.sumOf { it.discount }), (all.size - b.size).toString(), m(b.sumOf { it.total }),
                m(b.filter { it.online }.sumOf { it.packing }), m(b.filter { it.online }.sumOf { it.due })))
        }
        return sb.toString()
    }

    // ── stock ───────────────────────────────────────────────────────────

    data class Use(val item: Stock.Item, val sold: Double, val wasted: Double, val production: Double, val unitCost: Double?) {
        val total: Double get() = sold + wasted + production
        val value: Double? get() = unitCost?.let { it * total }
    }

    /** What each stock item went into over the days: sales by recipe, wastage and production, with its value. */
    fun consumption(c: Context, from: String, to: String): List<Use> {
        val items = Stock.items(c, includeOff = true)
        val purchases = Stock.purchases(c)
        val recipes = Bom.recipes(c)
        val batches = Bom.batches(c)
        val bills = Sales.between(c, from, to)
        val waste = Wastage.all(c)
        val sum = HashMap<String, DoubleArray>()
        for (d in days(from, to)) for ((id, mv) in Stock.movements(items, purchases, bills, waste, d, recipes, batches)) {
            val a = sum.getOrPut(id) { DoubleArray(3) }
            a[0] += mv.sold; a[1] += mv.wasted; a[2] += mv.usedInProduction
        }
        val cost = Stock.lastCosts(c, to)
        return items.mapNotNull { i -> sum[i.id]?.let { a -> Use(i, Stock.round3(a[0]), Stock.round3(a[1]), Stock.round3(a[2]), cost[i.id]) } }
            .filter { it.total > 0 }.sortedByDescending { it.value ?: it.total }
    }

    fun consumptionCsv(c: Context, from: String, to: String): String {
        val sb = StringBuilder("stock_item,unit,type,sold_by_recipe,wasted,used_in_production,total_consumed,unit_cost,value\n")
        for (u in consumption(c, from, to)) sb.append(row(u.item.name, u.item.unit, u.item.kind, Stock.qty(u.sold), Stock.qty(u.wasted), Stock.qty(u.production),
            Stock.qty(u.total), u.unitCost?.let { m(it) } ?: "", u.value?.let { m(it) } ?: ""))
        return sb.toString()
    }

    /** The stock register day by day: the reconciliation of every day in the run, one file. */
    fun stockRegister(c: Context, from: String, to: String): String {
        val out = StringBuilder()
        days(from, to).forEachIndexed { i, d ->
            val csv = Stock.toCsv(d, Stock.reconcile(c, d))
            out.append(if (i == 0) csv else csv.substringAfter('\n'))
        }
        return out.toString()
    }

    /** Stock now, with what to reorder. */
    fun stockLevels(c: Context): String {
        val sb = StringBuilder("stock_item,unit,type,in_stock,reorder_level,status,last_count_day\n")
        for (l in Stock.levels(c)) sb.append(row(l.item.name, l.item.unit, l.item.kind, Stock.qty(l.qty), if (l.item.reorder > 0) Stock.qty(l.item.reorder) else "",
            when { l.qty < 0 -> "NEGATIVE"; l.low -> "REORDER"; else -> "OK" }, l.since?.day?.let(::date) ?: ""))
        return sb.toString()
    }

    fun purchasesCsv(c: Context, from: String, to: String): String {
        val names = Stock.items(c, includeOff = true).associateBy { it.id }
        val sb = StringBuilder("date,stock_item,qty,unit,cost,unit_cost,supplier,note,status,void_reason\n")
        for (p in Stock.purchases(c).filter { it.day in from..to }) {
            val i = names[p.stockId]
            sb.append(row(date(p.day), i?.name ?: "?", Stock.qty(p.qty), i?.unit ?: "", m(p.cost), p.unitCost?.let { m(it) } ?: "", p.supplier, p.note, if (p.voided) "VOID" else "OK", p.voidReason))
        }
        return sb.toString()
    }

    fun productionCsv(c: Context, from: String, to: String): String {
        val names = Stock.items(c, includeOff = true).associateBy { it.id }
        val sb = StringBuilder("date,batch_no,made,unit,batches,expected,produced,wastage,wastage_reason,yield_pct,ingredients,cost,unit_cost,status,void_reason\n")
        for (b in Bom.batches(c).filter { it.day in from..to }) {
            val i = names[b.stockId]
            sb.append(row(date(b.day), b.number, i?.name ?: "?", i?.unit ?: "", Stock.qty(b.batchCount), Stock.qty(b.expected), Stock.qty(b.produced), Stock.qty(b.wastage), b.wastageReason,
                if (b.expected > 0) Stock.qty(b.produced * 100 / b.expected) else "",
                b.components.entries.joinToString("; ") { (id, q) -> "${Stock.qty(q)} ${names[id]?.unit ?: ""} ${names[id]?.name ?: "?"}" },
                m(b.cost), b.unitCost?.let { m(it) } ?: "", if (b.voided) "VOID" else "OK", b.voidReason))
        }
        return sb.toString()
    }

    fun wastageCsv(c: Context, from: String, to: String): String = Wastage.toCsv(Wastage.all(c).filter { it.day in from..to })

    fun range(cal: Calendar): String = KEY.format(cal.time)
}
