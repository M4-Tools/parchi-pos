package com.parchipos.app.settings

import android.content.Context
import com.parchipos.app.data.Store
import com.parchipos.app.data.optStringOrNull
import com.parchipos.app.printing.KitchenPrinter
import com.parchipos.app.printing.Logo
import com.parchipos.app.printing.PrinterTarget
import com.parchipos.app.sync.Cloud
import com.parchipos.app.sync.Shared
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** The handful of settings the shop actually changes. */
object Prefs {
    private const val FILE = "parchipos"

    const val DEF_PRINTER_IP = "192.168.1.200"
    const val DEF_PRINTER_PORT = 9100
    const val DEF_WIDTH = 48

    fun printerIp(c: Context): String = p(c).getString("printerIp", DEF_PRINTER_IP)!!
    fun printerPort(c: Context): Int = p(c).getInt("printerPort", DEF_PRINTER_PORT)

    // ── Printers ────────────────────────────────────────────────────────
    //
    // The bill printer keeps the keys it always had (printerIp, printerPort,
    // and the paper width in Shop), so an update changes nothing until
    // someone picks Bluetooth or a kitchen printer.

    /** Where bills (and dues receipts) print. */
    fun billPrinter(c: Context): PrinterTarget {
        val p = p(c)
        return PrinterTarget(
            bluetooth = p.getString("printerKind", "net") == "bt",
            host = p.getString("printerIp", DEF_PRINTER_IP)!!,
            port = p.getInt("printerPort", DEF_PRINTER_PORT),
            btAddress = p.getString("printerBtAddress", "")!!,
            btName = p.getString("printerBtName", "")!!,
        )
    }

    /** Where the kitchen parchi prints; the bill printer unless one is set. */
    fun kitchenPrinter(c: Context): KitchenPrinter {
        val p = p(c)
        val mode = p.getString("kitchenMode", "same")
        return KitchenPrinter(
            sameAsBill = mode != "net" && mode != "bt",
            target = PrinterTarget(
                bluetooth = mode == "bt",
                host = p.getString("kitchenIp", "")!!,
                port = p.getInt("kitchenPort", DEF_PRINTER_PORT),
                btAddress = p.getString("kitchenBtAddress", "")!!,
                btName = p.getString("kitchenBtName", "")!!,
            ),
            width = p.getInt("kitchenWidth", p.getInt("width", DEF_WIDTH)),
        )
    }

    fun savePrinters(c: Context, bill: PrinterTarget, kitchen: KitchenPrinter) {
        p(c).edit()
            .putString("printerKind", if (bill.bluetooth) "bt" else "net")
            .putString("printerIp", bill.host)
            .putInt("printerPort", bill.port)
            .putString("printerBtAddress", bill.btAddress)
            .putString("printerBtName", bill.btName)
            .putString("kitchenMode", if (kitchen.sameAsBill) "same" else if (kitchen.target.bluetooth) "bt" else "net")
            .putString("kitchenIp", kitchen.target.host)
            .putInt("kitchenPort", kitchen.target.port)
            .putString("kitchenBtAddress", kitchen.target.btAddress)
            .putString("kitchenBtName", kitchen.target.btName)
            .putInt("kitchenWidth", kitchen.width)
            .apply()
    }

    data class Shop(
        val name: String,
        val address: String,
        val phone: String,
        val gstin: String,
        val footer: String,
        /** 48 columns on 80mm paper, 32 on 58mm. */
        val width: Int,
        /** Off for a counter with no kitchen, where the bill alone is enough. */
        val printParchi: Boolean,
        /** The printer's smaller Font B: same slip, about a third less paper. */
        val small: Boolean,
        /** A logo at the top of the bill: the owner's picture ([logoPath]) or the drawn wordmark. */
        val brand: Boolean,
        /** The owner's logo picture on this phone ([Logo]); "" for the built-in wordmark. */
        val logoPath: String = "",
        /** The name the GSTIN is registered to ("Punjabi Rasoi Foods"), printed under the brand [name]; "" when the same. */
        val legalName: String = "",
        /** The shop's state and its GST state code: the bill's place of supply for a counter sale. */
        val state: String = DEF_STATE,
        val stateCode: String = DEF_STATE_CODE,
        /**
         * GST percent included in the menu prices, for items whose menu entry gives no rate:
         * 5 for a restaurant (CGST 2.5% + SGST 2.5%). Only used once a GSTIN is set.
         */
        val gstRate: Double = DEF_GST_RATE,
        /** Service accounting code printed on the tax invoice: 996331 is restaurant service. */
        val sac: String = DEF_SAC,
    ) {
        /** A registered shop prints a tax invoice with GST split out. */
        val registered: Boolean get() = gstin.isNotBlank()

        /** The rate a line's GST is worked out at: its own, else the shop's, when registered. */
        fun rateFor(lineRate: Double?): Double = when {
            !registered -> lineRate ?: 0.0
            lineRate != null -> lineRate
            else -> gstRate
        }
    }

    const val DEF_STATE = "Uttar Pradesh"
    const val DEF_STATE_CODE = "09"
    const val DEF_GST_RATE = 5.0
    const val DEF_SAC = "996331"

    /**
     * GST state codes by state, as the GST portal numbers them; the first two digits
     * of a GSTIN are its state's code.
     */
    val STATE_CODES = linkedMapOf(
        "Jammu and Kashmir" to "01", "Himachal Pradesh" to "02", "Punjab" to "03", "Chandigarh" to "04", "Uttarakhand" to "05",
        "Haryana" to "06", "Delhi" to "07", "Rajasthan" to "08", "Uttar Pradesh" to "09", "Bihar" to "10", "Sikkim" to "11",
        "Arunachal Pradesh" to "12", "Nagaland" to "13", "Manipur" to "14", "Mizoram" to "15", "Tripura" to "16", "Meghalaya" to "17",
        "Assam" to "18", "West Bengal" to "19", "Jharkhand" to "20", "Odisha" to "21", "Chhattisgarh" to "22", "Madhya Pradesh" to "23",
        "Gujarat" to "24", "Dadra and Nagar Haveli and Daman and Diu" to "26", "Maharashtra" to "27", "Karnataka" to "29", "Goa" to "30",
        "Lakshadweep" to "31", "Kerala" to "32", "Tamil Nadu" to "33", "Puducherry" to "34", "Andaman and Nicobar Islands" to "35",
        "Telangana" to "36", "Andhra Pradesh" to "37", "Ladakh" to "38",
    )

    /** What is wrong with [gstin] for a shop in [stateCode], or null when it looks right (15 characters, the state's code first). */
    fun gstinProblem(gstin: String, stateCode: String): String? {
        val g = gstin.trim().uppercase()
        if (g.isEmpty()) return null
        if (!Regex("^\\d{2}[A-Z]{5}\\d{4}[A-Z][1-9A-Z]Z[0-9A-Z]$").matches(g)) return "A GSTIN is 15 characters, like 09ABCDE1234F1Z5"
        if (stateCode.isNotBlank() && g.take(2) != stateCode) return "This GSTIN is for state code ${g.take(2)}, not $stateCode"
        return null
    }

    /** The GST rate a new line takes when its menu item has none: the shop's, once it is registered. */
    fun lineRate(c: Context, menuRate: Double?): Double? {
        if (menuRate != null) return menuRate
        val s = localShop(c)
        return if (shop(c).registered) s.gstRate else null
    }

    /** Whether the KOT prints with a counter sale or a table round unless the cashier turns it off for that order. */
    fun kotByDefault(c: Context): Boolean = localShop(c).printParchi

    /**
     * What the bill says, and how it prints. Connected to Parchi Cloud, the
     * header (name, address, phone, GSTIN, footer, logo) is the outlet's, set
     * in the portal; paper and print options stay this phone's own.
     */
    fun shop(c: Context): Shop {
        val local = localShop(c)
        val h = if (Cloud.connected(c)) Cloud.outlet(c)?.optJSONObject("header") else null
        if (h == null || Store.get(c, "cloud.headerChoice") == "ask") return local
        // A field cleared to null prints as nothing, never as the text "null".
        fun text(k: String) = h.optStringOrNull(k) ?: ""
        return (if (Shared.used(c, Shared.Group.GST)) Shared.gst(c, local) else local).copy(
            name = text("shopName").ifBlank { Cloud.outlet(c)?.optStringOrNull("name") ?: local.name },
            address = text("address"),
            phone = text("phone"),
            gstin = text("gstin"),
            footer = text("footer"),
            brand = h.optBoolean("logo", local.brand),
        )
    }

    /** This phone's own settings, as typed in Settings. */
    fun localShop(c: Context): Shop {
        val p = p(c)
        return Shop(
            p.getString("shopName", "")!!,
            p.getString("address", "")!!,
            p.getString("phone", "")!!,
            p.getString("gstin", "")!!,
            p.getString("footer", "")!!,
            p.getInt("width", DEF_WIDTH),
            p.getBoolean("printParchi", true),
            p.getBoolean("smallPrint", true),
            p.getBoolean("printBrand", true),
            Logo.path(c),
            legalName = p.getString("legalName", "")!!,
            state = p.getString("gstState", DEF_STATE)!!.ifBlank { DEF_STATE },
            stateCode = p.getString("gstStateCode", DEF_STATE_CODE)!!.ifBlank { DEF_STATE_CODE },
            gstRate = p.getFloat("gstRate", DEF_GST_RATE.toFloat()).toDouble(),
            sac = p.getString("sac", DEF_SAC)!!,
        )
    }

    fun save(c: Context, bill: PrinterTarget, kitchen: KitchenPrinter, s: Shop) {
        writeShop(c, s)
        savePrinters(c, bill, kitchen)
    }

    /** This device's own GST details, the rest of its settings left as they are. */
    internal fun saveGst(c: Context, s: Shop) = writeShop(c, localShop(c).copy(legalName = s.legalName, state = s.state, stateCode = s.stateCode, gstRate = s.gstRate, sac = s.sac))

    private fun writeShop(c: Context, s: Shop) {
        p(c).edit()
            .putInt("width", s.width)
            .putString("shopName", s.name)
            .putString("address", s.address)
            .putString("phone", s.phone)
            .putString("gstin", s.gstin)
            .putString("footer", s.footer)
            .putBoolean("printParchi", s.printParchi)
            .putBoolean("smallPrint", s.small)
            .putBoolean("printBrand", s.brand)
            .putString("legalName", s.legalName)
            .putString("gstState", s.state)
            .putString("gstStateCode", s.stateCode)
            .putFloat("gstRate", s.gstRate.toFloat())
            .putString("sac", s.sac)
            .apply()
    }

    /**
     * The next token for today, starting again at 1 each morning.
     *
     * Small numbers on purpose: the kitchen shouts it across the counter, and
     * "fourteen" is easier to hear than a bill number.
     */
    @Synchronized
    fun nextToken(c: Context, atLeast: Int = 1): Int {
        val today = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())
        val prefs = p(c)
        val n = maxOf(atLeast, if (prefs.getString("tokenDay", null) == today) prefs.getInt("token", 0) + 1 else 1)
        prefs.edit().putString("tokenDay", today).putInt("token", n).apply()
        return n
    }

    // ── Cloud sync ──────────────────────────────────────────────────────

    const val DEF_SERVER = "https://icecreamos.sagatheretro.workers.dev"

    /** IceCreamOS, and this phone's key from its Settings → Parchi POS. No key, no sync. */
    fun serverUrl(c: Context): String = p(c).getString("serverUrl", DEF_SERVER)!!.trim().trimEnd('/')
    fun syncKey(c: Context): String = p(c).getString("syncKey", "")!!.trim()

    /** True if the server or key changed, so the caller can resend everything. */
    fun saveSync(c: Context, url: String, key: String): Boolean {
        val newUrl = url.trim().trimEnd('/').ifEmpty { DEF_SERVER }
        val changed = newUrl != serverUrl(c) || key.trim() != syncKey(c)
        p(c).edit().putString("serverUrl", newUrl).putString("syncKey", key.trim()).apply()
        return changed
    }

    /** What the last sync attempt found, for the Settings status line. */
    data class SyncStatus(val at: Long, val error: String, val device: String, val counts: String)

    fun syncStatus(c: Context): SyncStatus {
        val p = p(c)
        return SyncStatus(p.getLong("syncAt", 0), p.getString("syncError", "")!!, p.getString("syncDevice", "")!!, p.getString("syncCounts", "")!!)
    }

    fun saveSyncStatus(c: Context, error: String, device: String? = null, counts: String? = null) {
        val e = p(c).edit().putLong("syncAt", System.currentTimeMillis()).putString("syncError", error)
        if (device != null) e.putString("syncDevice", device)
        if (counts != null) e.putString("syncCounts", counts)
        e.apply()
    }

    // ── Across phones ───────────────────────────────────────────────────

    /** This phone's token letter from IceCreamOS; empty until the first sync. */
    fun letter(c: Context): String = p(c).getString("letter", "")!!
    fun setLetter(c: Context, letter: String) = p(c).edit().putString("letter", letter).apply()

    /** Server-time cursor into IceCreamOS's bill feed. */
    fun feedCursor(c: Context): String = p(c).getString("feedCursor", "")!!
    fun setFeedCursor(c: Context, cursor: String) = p(c).edit().putString("feedCursor", cursor).apply()

    internal fun p(c: Context) = c.getSharedPreferences(FILE, Context.MODE_PRIVATE)
}
