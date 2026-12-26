package com.parchipos.app

import android.content.Context
import com.parchipos.app.data.Store
import com.parchipos.app.settings.Prefs
import com.parchipos.app.sync.Cloud
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * The portal once stored a cleared invoice prefix as null, and the app read it
 * with optString, which turns null into the text "null": bills were numbered
 * "null-D/26-27/000002" and refused by the cloud (1 Dec 2026). A null prefix,
 * or a null bill header field, now reads as nothing.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class InvoicePrefixTest {

    private lateinit var c: Context
    private val me = Cloud.Me("https://cloud.test", "dev_suraj", "pk_acc_x_key", "acc_x", "Scoops and Sips", "out_main", "Main", "D", "Suraj", 1)

    @Before fun setUp() {
        Store.closeForTests()
        c = RuntimeEnvironment.getApplication()
        c.deleteDatabase("parchi.db")
        c.getSharedPreferences("parchipos", Context.MODE_PRIVATE).edit().clear().commit()
        Cloud.saveMe(c, me)
    }

    @After fun tearDown() = Store.closeForTests()

    private fun outlet(data: JSONObject) = Store.saveRecord(c, Store.Rec("outlet", me.outletId, data.put("name", "Main"), outletId = me.outletId, seq = 1))

    @Test fun aClearedPrefixIsNoPrefix() {
        outlet(JSONObject().put("invoicePrefix", JSONObject.NULL))
        assertEquals("D/26-27/000001", Cloud.nextInvoice(c, "20261201"))
        outlet(JSONObject().put("invoicePrefix", ""))
        assertEquals("D/26-27/000002", Cloud.nextInvoice(c, "20261201"))
        outlet(JSONObject().put("invoicePrefix", "MAIN"))
        assertEquals("MAIN-D/26-27/000003", Cloud.nextInvoice(c, "20261201"))
    }

    @Test fun aClearedHeaderFieldPrintsAsNothing() {
        outlet(JSONObject().put("header", JSONObject().put("shopName", "Scoops and Sips").put("address", JSONObject.NULL).put("gstin", JSONObject.NULL).put("footer", "Thank you")))
        val shop = Prefs.shop(c)
        assertEquals("Scoops and Sips", shop.name)
        assertEquals("", shop.address)
        assertEquals("", shop.gstin)
        assertEquals("Thank you", shop.footer)
    }
}
