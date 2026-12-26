package com.parchipos.app.menu

import android.app.AlertDialog
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.parchipos.app.R
import com.parchipos.app.access.Manager
import com.parchipos.app.access.Rules
import com.parchipos.app.data.Store
import com.parchipos.app.sync.Cloud
import com.parchipos.app.sync.SyncEngine
import com.parchipos.app.till.Channels
import com.parchipos.app.till.Offers
import com.parchipos.app.till.OffersEditor
import com.parchipos.app.ui.FlowRow
import com.parchipos.app.ui.ParchiActivity
import com.parchipos.app.ui.Type
import com.parchipos.app.ui.Ui
import com.parchipos.app.ui.dp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Add, edit, reorder and remove what the till sells. */
class MenuActivity : ParchiActivity() {

    private lateinit var itemList: LinearLayout
    private lateinit var noItems: TextView
    /** The item editor and the per-platform price list (MenuEditor). */
    private val editor by lazy { MenuEditor(this, ::asManager, ::render, ::confirmDelete, ::asOwner) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_menu)
        itemList = findViewById(R.id.itemList)
        noItems = findViewById(R.id.noItems)
        findViewById<Button>(R.id.btnAdd).setOnClickListener { asManager { editor.edit(null) } }
        findViewById<Button>(R.id.btnAddOn).setOnClickListener {
            val category = Menu.categories(this).firstOrNull(Offers::isAddOnCategory) ?: getString(R.string.addon_category)
            asManager { editor.edit(null, category) }
        }
        findViewById<Button>(R.id.btnPaste).setOnClickListener { asManager { paste() } }
        findViewById<Button>(R.id.btnPlatformPrices).setOnClickListener { asManager { editor.pickPlatform() } }
        findViewById<Button>(R.id.btnReset).setOnClickListener { confirmReset() }
        findViewById<Button>(R.id.btnOffers).setOnClickListener { asManager { OffersEditor(this).list() } }
    }

    override fun onResume() {
        super.onResume()
        SyncEngine.listen(refresh)
        render()
    }

    override fun onPause() {
        super.onPause()
        SyncEngine.unlisten(refresh)
    }

    /** What [render] last showed; an edit from the portal or another device shows as it arrives. */
    private var shownVersion = ""
    private val refresh: () -> Unit = { if (!isFinishing && Store.version(this) != shownVersion) render() }

    private val connected: Boolean get() = Cloud.connected(this)

    /**
     * Connected, the menu is the account's: anyone sees it, owners and
     * managers edit it after unlocking, and each edit goes up signed with
     * their PIN. A device of its own edits freely, as before.
     */
    private val readOnly: Boolean get() = connected && Manager.current(this) == null

    /** Runs [action] as the unlocked owner or manager, asking for a PIN if the unlock has run out. */
    private fun asManager(action: () -> Unit) {
        if (connected) Manager.unlock(this) { action(); render() } else action()
    }

    /** Prices are the owner's: their PIN (a manager's where no owner has one), on a connected device. */
    private fun asOwner(action: () -> Unit) {
        if (connected) Manager.unlock(this, Manager.priceRoles(this)) { action(); render() } else action()
    }

    private fun render() {
        shownVersion = Store.version(this)
        val readOnly = readOnly // once per render: it reads the staff list
        val items = Menu.all(this)
        noItems.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
        itemList.removeAllViews()
        showButtons(items, readOnly)
        if (connected) addLockNote(readOnly)
        items.forEach { itemList.addView(itemRow(items, it, readOnly), Ui.fullWidth(this)) }
    }

    /** The page's own buttons: which there are depends on who may edit, and what there is to edit. */
    private fun showButtons(items: List<MenuItem>, readOnly: Boolean) {
        for (id in listOf(R.id.btnAdd, R.id.btnPaste, R.id.btnAddOn)) findViewById<View>(id).visibility = if (readOnly) View.GONE else View.VISIBLE
        findViewById<View>(R.id.btnPlatformPrices).visibility =
            if (readOnly || items.isEmpty() || Channels.available(this).none { it != Channels.OTHER }) View.GONE else View.VISIBLE
        // The built-in board would replace the whole account's menu: only for a device of its own.
        findViewById<View>(R.id.btnReset).visibility = if (connected) View.GONE else View.VISIBLE
        findViewById<Button>(R.id.btnReset).setText(if (!connected && MenuBackups.list(this).isNotEmpty()) R.string.btn_restore_menu else R.string.btn_reset_menu)
    }

    /** On a connected device: whether the menu is locked, and who unlocked it. */
    private fun addLockNote(readOnly: Boolean) {
        itemList.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, 0, dp(12))
            addView(TextView(this@MenuActivity).apply {
                text = if (readOnly) getString(R.string.menu_from_cloud_locked) else getString(R.string.menu_unlocked, Manager.unlockedName())
                Type.size(this, Type.Role.META)
                setTextColor(getColor(R.color.accent))
            })
            if (readOnly && Manager.available(this@MenuActivity)) addView(Ui.button(this@MenuActivity, getString(R.string.btn_unlock_to_edit)) { Manager.unlock(this@MenuActivity) { render() } },
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })
        })
    }

    private fun itemRow(items: List<MenuItem>, item: MenuItem, readOnly: Boolean): View {
        // The buttons go under the name where the two don't fit side by side.
        val row = FlowRow(this, 0).apply {
            setPadding(0, dp(4), 0, dp(4))
            setBackgroundResource(R.drawable.row_bg)
            setOnClickListener { editItem(item) }
        }
        val controls = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL or Gravity.END }
        val label = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_VERTICAL; minimumWidth = dp(150); setPadding(0, dp(4), dp(8), dp(4)) }
        label.addView(TextView(this).apply {
            text = item.name
            Type.size(this, Type.Role.AMOUNT)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setTextColor(getColor(R.color.ink))
        })
        label.addView(TextView(this).apply {
            text = listOf(if (item.soldOut) getString(R.string.sold_out) else "", Menu.formatPrice(item), item.category).filter { it.isNotBlank() }.joinToString("  ·  ")
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            Type.size(this, Type.Role.META)
            setTextColor(getColor(R.color.ink_soft))
        })
        row.addView(label, FlowRow.Params(grow = true))
        if (connected) controls.addView(soldOutButton(item), LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(40)).apply { marginEnd = dp(4) })
        controls.addView(editButton(item))
        // Items move within their category, which is how the till lists them.
        if (!readOnly) {
            controls.addView(arrow("↑", enabled = Menu.canMove(items, item, -1)) { asManager { Menu.move(this, item.id, -1) }; render() })
            controls.addView(arrow("↓", enabled = Menu.canMove(items, item, 1)) { asManager { Menu.move(this, item.id, 1) }; render() })
        }
        row.addView(controls)
        return row
    }

    /** Sold out for this outlet: anyone, or a PIN, as the till rules say. */
    private fun soldOutButton(item: MenuItem) = TextView(this).apply {
        text = getString(R.string.btn_sold_out_toggle)
        Type.size(this, Type.Role.LABEL)
        gravity = Gravity.CENTER
        setPadding(dp(10), 0, dp(10), 0)
        setTextColor(getColor(if (item.soldOut) R.color.on_accent else R.color.ink_soft))
        setBackgroundResource(if (item.soldOut) R.drawable.chip_selected else R.drawable.chip)
        setOnClickListener {
            Manager.approve(this@MenuActivity, Rules.SOLD_OUT) { approval ->
                Menu.setSoldOut(this@MenuActivity, item.id, !item.soldOut, approval)
                SyncEngine.kick(this@MenuActivity)
                render()
            }
        }
    }

    /** Opens the editor. On a locked menu that asks for the PIN first, and says so where there is none to ask for. */
    private fun editItem(item: MenuItem) {
        if (readOnly && !Manager.available(this)) Toast.makeText(this, R.string.menu_no_pin, Toast.LENGTH_LONG).show()
        else asManager { editor.edit(item) }
    }

    private fun editButton(item: MenuItem) = Ui.button(this, getString(R.string.btn_edit)) { editItem(item) }.apply {
        setTextColor(getColor(R.color.accent))
        setBackgroundResource(R.drawable.row_bg_plain)
        contentDescription = getString(R.string.edit_named, item.name)
    }

    private fun items(n: Int) = resources.getQuantityString(R.plurals.n_items, n, n)

    private fun arrow(label: String, enabled: Boolean, onClick: () -> Unit) = TextView(this).apply {
        text = label
        Type.size(this, Type.Role.AMOUNT)
        gravity = Gravity.CENTER
        setTextColor(getColor(R.color.ink_soft))
        alpha = if (enabled) 1f else 0.25f
        isEnabled = enabled
        setOnClickListener { onClick() }
        layoutParams = LinearLayout.LayoutParams(dp(44), dp(48))
    }

    private fun confirmDelete(item: MenuItem) {
        AlertDialog.Builder(this)
            .setMessage(getString(R.string.delete_confirm, item.name))
            .setPositiveButton(R.string.btn_delete) { _, _ -> asManager { Menu.delete(this, item.id) }; render() }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /**
     * Bulk add from text, one item per line — see Menu's text format. Typing
     * forty items one dialog at a time on a phone is what makes people give up
     * on setting a till up.
     */
    private fun paste() {
        val form = layoutInflater.inflate(R.layout.dialog_paste, null)
        val input = form.findViewById<EditText>(R.id.pasteText)
        AlertDialog.Builder(this)
            .setTitle(R.string.btn_paste_list)
            .setView(form)
            .setPositiveButton(R.string.btn_add) { _, _ ->
                val parsed = Menu.parseLines(input.text.toString())
                asManager { Menu.addAll(this, parsed.items) }
                render()
                val added = parsed.items.size
                val msg = if (parsed.skipped == 0) resources.getQuantityString(R.plurals.paste_added, added, added)
                    else resources.getQuantityString(R.plurals.paste_added_skipped, added, added, parsed.skipped)
                Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /**
     * A device of its own can go back to a menu it saved (before the SQLite
     * store, or when it joined an account) or to the board menu.
     */
    private fun confirmReset() {
        val saved = MenuBackups.list(this)
        if (saved.isEmpty()) {
            AlertDialog.Builder(this)
                .setMessage(R.string.reset_confirm)
                .setPositiveButton(R.string.btn_reset_menu) { _, _ -> Menu.resetToDefault(this); render() }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
            return
        }
        val when_ = SimpleDateFormat("d MMM, HH:mm", Locale.getDefault())
        val rows = saved.map { b ->
            resources.getQuantityString(R.plurals.backup_row, b.items.size, b.title, b.items.size, when_.format(Date(b.savedAt)),
                b.items.take(4).joinToString(", ") { it.name } + if (b.items.size > 4) "…" else "")
        } + getString(R.string.backup_board)
        AlertDialog.Builder(this)
            .setTitle(R.string.title_restore_menu)
            .setItems(rows.toTypedArray()) { _, i ->
                val b = saved.getOrNull(i)
                AlertDialog.Builder(this)
                    .setMessage(if (b == null) getString(R.string.reset_confirm) else getString(R.string.restore_confirm, items(Menu.all(this).size), b.title, items(b.items.size)))
                    .setPositiveButton(R.string.btn_replace_menu) { _, _ ->
                        if (b == null) Menu.resetToDefault(this) else Menu.replaceAll(this, b.items)
                        render()
                    }
                    .setNegativeButton(android.R.string.cancel, null)
                    .show()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }
}
