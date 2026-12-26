package com.parchipos.app.till

import android.content.Context
import com.parchipos.app.customers.Contacts
import com.parchipos.app.sales.ApprovalNote
import com.parchipos.app.sales.CREDIT
import com.parchipos.app.sales.ONLINE
import com.parchipos.app.sales.SPLIT
import com.parchipos.app.sales.Sale
import com.parchipos.app.sales.SaleLine
import com.parchipos.app.sales.Sales
import com.parchipos.app.settings.Prefs
import com.parchipos.app.sync.Cloud
import com.parchipos.app.sync.Customers
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.UUID

/** Turns the order on the till ([Cart]) into a bill, with its time, token and invoice number. */
object Checkout {

    /** [name] is the customer's, or on a platform its order number; [split] the parts of a split bill. Takes the numbers, so call it once per bill. */
    fun sale(c: Context, cart: Cart, name: String, phone: String, split: Map<String, Double>): Sale {
        val counter = cart.channel == null
        val now = time(c, cart.billDay)
        val dayKey = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date(now))
        // Tokens count per phone (other phones' bills are in Sales too, under their own letters).
        val letter = Cloud.letter(c)
        val token = token(c, dayKey, letter, today = cart.billDay == null)
        val me = Cloud.me(c)
        val uid = UUID.randomUUID().toString()
        return Sale(
            uid = uid,
            approvals = cart.approvals.map { ApprovalNote.from(it.toJson(uid)) },
            id = Sales.billId(now, letter, token),
            token = token,
            letter = letter,
            time = now,
            updatedAt = Cloud.now(c),
            deviceId = me?.deviceId,
            origin = me?.name ?: "",
            customerId = if (counter && cart.payment == CREDIT) Customers.ensure(c, name) else null,
            // The platform invoices its customer (GST is paid through it), so a platform's order takes no shop invoice number.
            invoiceNo = if (counter) Cloud.nextInvoice(c, dayKey) else null,
            channel = cart.channel,
            channelOrderId = if (counter) null else name.take(40).ifEmpty { null },
            lines = cart.lines.map { line(c, it) },
            payment = if (counter) cart.payment else ONLINE,
            split = if (counter && cart.payment == SPLIT) split else emptyMap(),
            customer = if (counter) name else "",
            kot = cart.kot,
            customerPhone = if (counter) Contacts.normalize(phone) else "",
            discount = cart.discount,
            discountReason = cart.discountReason,
            remark = cart.remark,
            orderType = if (counter) cart.orderType else OrderType.DELIVERY,
            packing = if (counter) 0.0 else cart.packing,
            listing = if (counter) null else cart.listing?.id,
            listingName = if (counter) null else cart.listing?.name,
        )
    }

    /** GST in the price: the menu's rate, or the shop's (Settings → Company and GST) once it has a GSTIN. */
    private fun line(c: Context, l: Cart.Line) = SaleLine(l.name, l.price, l.qty, l.note, itemId = l.itemId, variant = l.variant,
        custom = l.itemId == null, taxRate = Prefs.lineRate(c, l.tax), foc = l.foc, mrp = l.mrp)

    /**
     * Parchi Cloud's clock when connected, so a phone with a wrong clock still files today as today.
     * For a missed bill, today's clock time on [billDay], so the bills keep the order they were entered in.
     */
    private fun time(c: Context, billDay: Long?): Long {
        if (billDay == null) return Cloud.now(c)
        val clock = Calendar.getInstance().apply { timeInMillis = Cloud.now(c) }
        return Calendar.getInstance().apply {
            timeInMillis = billDay
            for (part in listOf(Calendar.HOUR_OF_DAY, Calendar.MINUTE, Calendar.SECOND)) set(part, clock.get(part))
        }.timeInMillis
    }

    /** The day's next. A missed bill's carries on from that day's last one and leaves today's counter alone. */
    private fun token(c: Context, dayKey: String, letter: String, today: Boolean): Int {
        // A bill moved onto today in Sales may already hold the next number.
        val next = Sales.maxToken(c, dayKey, "", letter) + 1
        return if (today) Prefs.nextToken(c, atLeast = next) else next
    }
}
