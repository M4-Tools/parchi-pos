package com.parchipos.app.customers

import android.content.Context
import com.parchipos.app.data.Store
import com.parchipos.app.sales.Sale
import com.parchipos.app.sales.Sales
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The outlet's customers, by mobile number, for loyalty and offers (a CRM).
 *
 * Nothing is kept apart from the bills: each bill carries the name and number
 * typed for it ([Sale.customerPhone]), so the list is always what the bills
 * say, follows them across phones through Parchi Cloud, and a corrected bill
 * corrects it. The name shown is the latest one given with that number.
 */
object Contacts {

    data class Contact(
        val phone: String,
        val name: String,
        val visits: Int,
        /** Rupees on the bills, voided ones left out. */
        val spent: Double,
        val first: Long,
        val last: Long,
    )

    /**
     * Ten digits for an Indian mobile, whatever was typed: "+91 98765-43210",
     * "098765 43210" and "9876543210" are one customer. Anything else is kept
     * as its digits (a landline with its STD code), "" for nothing usable.
     */
    fun normalize(raw: String): String {
        var d = raw.filter { it.isDigit() }
        if (d.length == 12 && d.startsWith("91")) d = d.drop(2)
        if (d.length == 11 && d.startsWith("0")) d = d.drop(1)
        return if (d.length < 6) "" else d.take(15)
    }

    /** Whether [raw] is a number the till can keep: empty is fine (not asked), else at least six digits. */
    fun valid(raw: String): Boolean = raw.isBlank() || normalize(raw).isNotEmpty()

    fun of(bills: List<Sale>): List<Contact> =
        bills.filter { it.customerPhone.isNotBlank() && !it.voided }
            .groupBy { it.customerPhone }
            .map { (phone, list) ->
                val sorted = list.sortedBy { it.time }
                Contact(
                    phone = phone,
                    name = sorted.lastOrNull { it.customer.isNotBlank() }?.customer ?: "",
                    visits = list.size,
                    spent = list.sumOf { it.total },
                    first = sorted.first().time,
                    last = sorted.last().time,
                )
            }
            .sortedByDescending { it.last }

    fun all(c: Context): List<Contact> = of(Sales.all(c))

    /** The customer with this number, for filling in the name at the till. */
    fun find(c: Context, phone: String): Contact? {
        val p = normalize(phone)
        if (p.isEmpty()) return null
        return of(Store.bills(c, "data LIKE ?", arrayOf("%\"customerPhone\":\"$p\"%"))).firstOrNull()
    }

    /** The list as a spreadsheet, for a WhatsApp broadcast or a loyalty tool. */
    fun toCsv(list: List<Contact>): String {
        val date = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val sb = StringBuilder("phone,name,visits,total_spent,first_visit,last_visit\n")
        for (k in list) {
            sb.append(listOf(k.phone, k.name, k.visits.toString(), Sales.money(k.spent), date.format(Date(k.first)), date.format(Date(k.last)))
                .joinToString(",") { Sales.csvCell(it) }).append('\n')
        }
        return sb.toString()
    }
}
