package com.parchipos.app

import android.app.AlertDialog
import android.content.Context
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.TextView
import com.parchipos.app.data.Store
import com.parchipos.app.menu.Menu
import com.parchipos.app.menu.MenuActivity
import com.parchipos.app.menu.MenuItem
import com.parchipos.app.menu.Variant
import com.parchipos.app.till.Channels
import org.junit.After
import org.junit.Assert.assertEquals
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
import org.robolectric.shadows.ShadowDialog

/**
 * The menu editors as a phone uses them: sizes added and removed as rows,
 * platform prices typed into a grid of number boxes, a platform's own
 * sizes, and the whole-menu list for one platform. What they save is what
 * the old "Half 160 / Full 290" text boxes saved.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MenuEditorTest {

    private lateinit var c: Context
    private lateinit var menu: MenuActivity

    @Before fun setUp() {
        Store.closeForTests()
        c = RuntimeEnvironment.getApplication()
        c.deleteDatabase("parchi.db")
        c.getSharedPreferences("parchipos", Context.MODE_PRIVATE).edit().clear().commit()
        Channels.setLocal(c, listOf(Channels.SWIGGY, Channels.ZOMATO))
        Menu.replaceAll(c, listOf(
            MenuItem("", "Paneer Steam Momos", 60.0, "Momos", listOf(Variant("Half", 60.0), Variant("Full", 100.0))),
            MenuItem("", "Rajwadi Kulfi Shake", 109.0, "Shakes"),
            MenuItem("", "Nutella Waffle", 129.0, "Waffles", listOf(Variant("Mini", 129.0), Variant("2 Pc", 179.0))),
        ))
        menu = Robolectric.buildActivity(MenuActivity::class.java).setup().get()
    }

    @After fun tearDown() = Store.closeForTests()

    private fun idle() = repeat(5) { shadowOf(Looper.getMainLooper()).idle() }
    private fun item(name: String) = Menu.all(c).first { it.name == name }
    private fun dialog() = ShadowDialog.getLatestDialog() as AlertDialog
    private fun root() = dialog().window!!.decorView

    private fun all(v: View, out: MutableList<View> = ArrayList()): List<View> {
        out += v
        if (v is ViewGroup) for (i in 0 until v.childCount) all(v.getChildAt(i), out)
        return out
    }
    /** The boxes on show, top to bottom. */
    private fun boxes() = all(root()).filterIsInstance<EditText>().filter { it.isShown }
    private fun tap(text: String) {
        var v: View? = all(root()).first { it is TextView && it !is EditText && it.text.toString() == text && it.isShown }
        while (v != null && !v.hasOnClickListeners()) v = v.parent as? View
        v!!.performClick(); idle()
    }
    private fun save() { dialog().getButton(AlertDialog.BUTTON_POSITIVE).performClick(); idle() }
    private fun open(name: String) {
        var v: View? = all(menu.window.decorView).first { it is TextView && it.text.toString() == name }
        while (v != null && !v.hasOnClickListeners()) v = v.parent as? View
        v!!.performClick(); idle()
    }

    @Test fun pricesASizeOnOnePlatform() {
        open("Paneer Steam Momos")
        // name, category, Half + price, Full + price, then the grid: Half (Swiggy, Zomato), Full (Swiggy, Zomato)
        val b = boxes()
        assertEquals(10, b.size)
        assertEquals("60", b[6].hint.toString()) // a blank box shows the menu price it falls back to
        b[6].setText("75")
        save()
        val m = item("Paneer Steam Momos")
        assertEquals(75.0, m.variants.first { it.label == "Half" }.channelPrices[Channels.SWIGGY]!!, 0.0)
        assertNull(m.variants.first { it.label == "Full" }.channelPrices[Channels.SWIGGY])
        assertTrue(m.variants.all { it.channelPrices[Channels.ZOMATO] == null })
    }

    @Test fun addsAnItemWithSizesAsRows() {
        menu.findViewById<View>(R.id.btnAdd).performClick(); idle()
        boxes()[0].setText("Veg Momos")
        boxes()[1].setText("Momos")
        tap(c.getString(R.string.add_sizes))
        // name, category, size 1 (name, price), size 2 (name, price), grid 2 × 2
        val b = boxes()
        b[2].setText("Half"); b[3].setText("40"); b[4].setText("Full"); b[5].setText("80")
        b[9].setText("95") // Full on Zomato
        save()
        val m = item("Veg Momos")
        assertEquals(listOf("Half" to 40.0, "Full" to 80.0), m.variants.map { it.label to it.price })
        assertEquals(40.0, m.price, 0.0)
        assertEquals(95.0, m.variants[1].channelPrices[Channels.ZOMATO]!!, 0.0)
        assertEquals("Momos", m.category)
    }

    @Test fun removingTheLastButOneSizeLeavesOnePrice() {
        open("Paneer Steam Momos")
        boxes()[6].setText("70") // Half on Swiggy
        // The ✕ of the second size.
        all(root()).filter { it is TextView && it.text == "✕" && it.isShown }[1].performClick(); idle()
        // name, category, one price, grid: one row
        val b = boxes()
        assertEquals(5, b.size)
        assertEquals("70", b[3].text.toString()) // what was typed for that size stays
        save()
        val m = item("Paneer Steam Momos")
        assertTrue(m.variants.isEmpty())
        assertEquals(60.0, m.price, 0.0)
        assertEquals(70.0, m.channelPrices[Channels.SWIGGY]!!, 0.0)
    }

    @Test fun twoSizesWithOneNameStayOpen() {
        open("Paneer Steam Momos")
        boxes()[4].setText("half")
        save()
        assertTrue(dialog().isShowing)
        assertEquals(c.getString(R.string.err_size_twice), boxes()[4].error.toString())
        assertEquals(listOf("Half", "Full"), item("Paneer Steam Momos").variants.map { it.label })
    }

    @Test fun aPlatformsOwnSizes() {
        open("Paneer Steam Momos")
        tap(c.getString(R.string.own_sizes_link, "Zomato"))
        boxes().last().setText("4 pcs 99 / 8 pcs 179")
        save()
        val own = item("Paneer Steam Momos").channelVariants[Channels.ZOMATO]
        assertEquals(listOf("4 pcs" to 99.0, "8 pcs" to 179.0), own!!.map { it.label to it.price })
        // Opened again, they are there, and Zomato's grid boxes stand aside.
        open("Paneer Steam Momos")
        assertEquals("4 pcs 99 / 8 pcs 179", boxes().last().text.toString())
        assertTrue(boxes().filter { !it.isEnabled }.size == 2)
    }

    @Test fun theWholeMenuOnOnePlatform() {
        val before = Store.record(c, "menuItem", item("Nutella Waffle").id)!!.updatedAt
        menu.findViewById<View>(R.id.btnPlatformPrices).performClick(); idle()
        shadowOf(dialog()).clickOnItem(0); idle() // Swiggy
        // Momos Half, Full; Kulfi Shake; Waffle Mini, 2 Pc
        val b = boxes()
        assertEquals(5, b.size)
        assertEquals("109", b[2].hint.toString())
        b[0].setText("70"); b[2].setText("129")
        save()
        assertEquals(70.0, item("Paneer Steam Momos").variants[0].channelPrices[Channels.SWIGGY]!!, 0.0)
        assertEquals(129.0, item("Rajwadi Kulfi Shake").channelPrices[Channels.SWIGGY]!!, 0.0)
        // Untouched items are not written.
        assertEquals(before, Store.record(c, "menuItem", item("Nutella Waffle").id)!!.updatedAt)
    }

    @Test fun pastingAPlatformsPricesFillsTheBoxes() {
        menu.findViewById<View>(R.id.btnPlatformPrices).performClick(); idle()
        shadowOf(dialog()).clickOnItem(1); idle() // Zomato
        val list = dialog()
        list.getButton(AlertDialog.BUTTON_NEUTRAL).performClick(); idle()
        (all(dialog().window!!.decorView).first { it is EditText } as EditText).setText("Nutella Waffle = Mini 140 / 2 Pc 199\nPaneer Steam Momos = 4 pcs 99 / 8 pcs 179\nGhost item = 10")
        dialog().getButton(AlertDialog.BUTTON_POSITIVE).performClick(); idle()
        dialog().dismiss(); idle() // the "2 filled, 1 not matched" note
        list.getButton(AlertDialog.BUTTON_POSITIVE).performClick(); idle()
        val w = item("Nutella Waffle")
        assertEquals(listOf(140.0, 199.0), w.variants.map { it.channelPrices[Channels.ZOMATO] })
        assertNotNull(item("Paneer Steam Momos").channelVariants[Channels.ZOMATO])
        assertNull(item("Rajwadi Kulfi Shake").channelPrices[Channels.ZOMATO])
    }
}
