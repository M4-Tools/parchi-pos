package com.parchipos.app

import android.content.Context
import android.os.Looper
import android.view.ViewGroup
import android.widget.LinearLayout
import com.parchipos.app.data.Store
import com.parchipos.app.menu.Menu
import com.parchipos.app.menu.MenuItem
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * A short menu (a category of one or two items, or large text leaving the
 * grid shorter than the screen) once stretched a tile to the bottom of the
 * screen, and a first fix collapsed every half-empty row to nothing. Rows
 * are as tall as their tiles, whatever is left empty beside them.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TileGridTest {

    private lateinit var c: Context

    @Before fun setUp() {
        Store.closeForTests()
        c = RuntimeEnvironment.getApplication()
        c.deleteDatabase("parchi.db")
        c.getSharedPreferences("parchipos", Context.MODE_PRIVATE).edit().clear().commit()
        Menu.replaceAll(c, listOf(MenuItem("", "KitKat Shake", 100.0, "Shakes"), MenuItem("", "Cheese Balls", 90.0, "Cheese Balls"), MenuItem("", "Paan Scoop", 50.0, "Scoops")))
    }

    @After fun tearDown() = Store.closeForTests()

    private fun rowHeightsDp(): List<Float> {
        val till = Robolectric.buildActivity(MainActivity::class.java).setup().visible().get()
        repeat(10) { shadowOf(Looper.getMainLooper()).idle() }
        val grid = till.findViewById<ViewGroup>(R.id.itemGrid)
        val density = c.resources.displayMetrics.density
        return (0 until grid.childCount).map { grid.getChildAt(it) }.filterIsInstance<LinearLayout>().map { it.height / density }
    }

    @Test @Config(qualifiers = "w360dp-h780dp-xxhdpi") fun halfEmptyRowsKeepTheirTilesHeight() {
        RuntimeEnvironment.setFontScale(1.3f)
        val rows = rowHeightsDp()
        assertTrue(rows.toString(), rows.size == 4 && rows.all { it in 80f..160f })
    }

    @Test @Config(qualifiers = "w320dp-h640dp-xhdpi") fun onASmallPhoneToo() {
        val rows = rowHeightsDp()
        assertTrue(rows.toString(), rows.size == 4 && rows.all { it in 80f..160f })
    }
}
