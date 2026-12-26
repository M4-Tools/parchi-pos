package com.parchipos.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import com.parchipos.app.data.Store
import com.parchipos.app.menu.Menu
import com.parchipos.app.menu.MenuActivity
import com.parchipos.app.menu.MenuItem
import com.parchipos.app.menu.Variant
import com.parchipos.app.till.Channels
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog
import java.io.File
import java.io.FileOutputStream

/** The menu editor's dialogs, for a UI review. Skipped unless PARCHI_SHOTS is set. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class MenuEditorShotsTest {
    private fun idle() = repeat(10) { shadowOf(Looper.getMainLooper()).idle() }
    private fun save(out: File, name: String, v: View) {
        idle()
        val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        v.draw(Canvas(bmp))
        FileOutputStream(File(out, "$name.png")).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    private fun find(v: View, pred: (View) -> Boolean): View? {
        if (pred(v)) return v
        if (v is ViewGroup) for (i in 0 until v.childCount) find(v.getChildAt(i), pred)?.let { return it }
        return null
    }

    @Test @Config(qualifiers = "w393dp-h852dp-xhdpi") fun editor() = shots("")
    @Test @Config(qualifiers = "w320dp-h640dp-xhdpi") fun editorSmall() = shots("s320-")
    @Test @Config(qualifiers = "w393dp-h852dp-night-xhdpi") fun editorDark() = shots("dark-")

    private fun tapText(root: View, text: String) {
        var v = find(root) { it is TextView && it.text.toString() == text }
        while (v != null && !v.hasOnClickListeners()) v = v.parent as? View
        v!!.performClick(); idle()
    }

    private fun shots(prefix: String) {
        val dir = System.getenv("PARCHI_SHOTS"); assumeTrue(!dir.isNullOrBlank())
        val out = File(dir!!).apply { mkdirs() }
        val c = RuntimeEnvironment.getApplication()
        c.deleteDatabase("parchi.db"); Store.closeForTests()
        c.getSharedPreferences("parchipos", Context.MODE_PRIVATE).edit().clear().commit()
        Channels.setLocal(c, listOf(Channels.SWIGGY, Channels.ZOMATO))
        Menu.replaceAll(c, listOf(
            MenuItem("", "Paneer Steam Momos", 60.0, "Momos", listOf(Variant("Half", 60.0), Variant("Full", 100.0))),
            MenuItem("", "Rajwadi Kulfi Shake", 109.0, "Shakes"),
            MenuItem("", "Nutella Waffle", 129.0, "Waffles", listOf(Variant("Mini", 129.0), Variant("2 Pc", 179.0))),
        ))
        val menu = Robolectric.buildActivity(MenuActivity::class.java).setup().get()
        save(out, prefix + "menu-01-list", menu.window.decorView)
        // Edit the momos: sizes and two platforms.
        var row = find(menu.window.decorView) { it is TextView && it.text == "Paneer Steam Momos" }
        while (row != null && !row.hasOnClickListeners()) row = row.parent as? View
        row!!.performClick(); idle()
        save(out, prefix + "menu-02-edit-sizes", ShadowDialog.getLatestDialog().window!!.decorView)
        ShadowDialog.getLatestDialog().dismiss(); idle()
        // Add a new item, then give it sizes and Zomato's own sizes.
        find(menu.window.decorView) { it.id == R.id.btnAdd }!!.performClick(); idle()
        val add = ShadowDialog.getLatestDialog().window!!.decorView
        save(out, prefix + "menu-03-add", add)
        tapText(add, c.getString(R.string.add_sizes))
        tapText(add, c.getString(R.string.own_sizes_link, "Zomato"))
        save(out, prefix + "menu-03b-add-sizes", add)
        ShadowDialog.getLatestDialog().dismiss(); idle()
        // Platform prices for every item.
        find(menu.window.decorView) { it.id == R.id.btnPlatformPrices }!!.performClick(); idle()
        ShadowDialog.getLatestDialog()?.let { d ->
            // A picker first when there is more than one platform.
            if (d.window!!.decorView.let { v -> find(v) { it is TextView && it.text == "Swiggy" } } != null) {
                save(out, prefix + "menu-04-pick-platform", d.window!!.decorView)
                shadowOf(d as android.app.AlertDialog).clickOnItem(0); idle()
            }
        }
        save(out, prefix + "menu-05-platform-prices", ShadowDialog.getLatestDialog().window!!.decorView)
    }
}
