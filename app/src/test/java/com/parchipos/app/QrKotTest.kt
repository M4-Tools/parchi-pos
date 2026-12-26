package com.parchipos.app

import android.content.Context
import com.parchipos.app.data.Store
import com.parchipos.app.printing.Kot
import com.parchipos.app.printing.QrKot
import com.parchipos.app.sync.Cloud
import com.parchipos.app.tables.Tables
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Guest QR orders from OmniPOS: rounds marked source "qr" print their KOT on
 * the one phone set to, once each, and never old ones after a download.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class QrKotTest {

    private lateinit var c: Context
    private val me = Cloud.Me("https://cloud.test", "dev_counter", "pk_acc_x_key", "acc_x", "Scoops and Sips", "out_main", "Main", "B", "Galla", 1)
    private val now = 1_750_000_000_000L

    @Before fun setUp() {
        Store.closeForTests()
        c = RuntimeEnvironment.getApplication()
        c.deleteDatabase("parchi.db")
        c.getSharedPreferences("parchipos", Context.MODE_PRIVATE).edit().clear().commit()
    }

    private fun round(id: String, source: String? = "qr", device: String = "dev_omni", time: Long = now - 60_000, deleted: Boolean = false) =
        JSONObject().put("kind", "round").put("id", id).put("deleted", deleted).put("data", JSONObject()
            .put("orderId", "ord_1").put("deviceId", device).put("time", time).put("origin", "QR order")
            .apply { if (source != null) put("source", source) }
            .put("lines", JSONArray().put(JSONObject().put("name", "Masala Tea").put("price", 2500).put("qty", 2))))

    @Test fun offByDefaultAndPrintsNothing() {
        assertEquals(emptyList<String>(), QrKot.toPrint(c, me, JSONArray().put(round("rnd_1")), now))
    }

    @Test fun picksFreshQrRoundsFromOtherDevicesOnly() {
        QrKot.setEnabled(c, true)
        val page = JSONArray()
            .put(round("rnd_qr"))
            .put(round("rnd_till", source = null))                  // a waiter's round: printed where it was sent
            .put(round("rnd_mine", device = "dev_counter"))         // this phone's own
            .put(round("rnd_old", time = now - 3 * 3600_000L))      // history from a first download
            .put(round("rnd_gone", deleted = true))
            .put(JSONObject().put("kind", "order").put("id", "ord_1").put("data", JSONObject()))
            .put(round("rnd_qr"))                                   // same round twice in one page
        assertEquals(listOf("rnd_qr"), QrKot.toPrint(c, me, page, now))
    }

    @Test fun printsEachRoundOnce() {
        QrKot.setEnabled(c, true)
        val page = JSONArray().put(round("rnd_qr", time = System.currentTimeMillis() - 60_000))
        assertEquals(listOf("rnd_qr"), QrKot.toPrint(c, me, page, System.currentTimeMillis()))
        QrKot.arrived(c, me, page)                                  // remembered even though no printer is set
        assertTrue(QrKot.toPrint(c, me, page, System.currentTimeMillis()).isEmpty())
        // Switching it off and on again does not forget what was printed.
        QrKot.setEnabled(c, false)
        QrKot.setEnabled(c, true)
        assertTrue(QrKot.toPrint(c, me, page, System.currentTimeMillis()).isEmpty())
    }

    @Test fun aFailedPrintWaitsForPrintKotAndIsNotForgotten() {
        QrKot.setEnabled(c, true)
        val page = JSONArray().put(round("rnd_qr", time = System.currentTimeMillis() - 60_000))
        val onTable = Tables.Round("rnd_qr", "ord_1", "dev_omni", "QR order", now, listOf(Tables.Line("Masala Tea", 25.0, 2)), synced = true, source = "qr")
        assertTrue(Kot.pending(c, listOf(onTable)).isEmpty())
        QrKot.arrived(c, me, page)
        QrKot.printed(c, "rnd_qr", "no paper")
        // Not printed again by itself, and offered on the table.
        assertTrue(QrKot.toPrint(c, me, page, System.currentTimeMillis()).isEmpty())
        assertEquals(listOf("rnd_qr"), Kot.pending(c, listOf(onTable)).map { it.id })
        // Print KOT sends it: done, for good.
        Kot.markPrinted(c, listOf("rnd_qr"))
        assertTrue(Kot.pending(c, listOf(onTable)).isEmpty())
        assertTrue(QrKot.toPrint(c, me, page, System.currentTimeMillis()).isEmpty())
    }

    @Test fun aPrintThatWorkedLeavesNothingWaiting() {
        QrKot.setEnabled(c, true)
        val page = JSONArray().put(round("rnd_ok", time = System.currentTimeMillis() - 60_000))
        QrKot.arrived(c, me, page)
        QrKot.printed(c, "rnd_ok", null)
        assertTrue(QrKot.waiting(c).isEmpty())
        assertTrue(QrKot.toPrint(c, me, page, System.currentTimeMillis()).isEmpty())
    }
}
