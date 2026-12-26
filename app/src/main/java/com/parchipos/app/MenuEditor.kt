package com.parchipos.app

import android.app.Activity
import android.app.AlertDialog
import android.text.Editable
import android.text.InputType
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextWatcher
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.ArrayAdapter
import android.widget.AutoCompleteTextView
import android.widget.CheckBox
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Space
import android.widget.TextView
import android.widget.Toast
import java.util.Locale

/**
 * Editing prices on a phone, by thumb:
 * - an item's sizes as rows of name and price, added with a tap;
 * - its Swiggy / Zomato prices as a grid of number boxes, one row per size,
 *   each showing the menu price it falls back to;
 * - every item's price on one platform as a compact list.
 *
 * Prices get the number keypad, and blank always means "the menu price".
 * Only a platform's own sizes ("4 pcs 99 / 8 pcs 179"), which are rare, are
 * typed as text. Everything saves through [Menu.upsert] and
 * [Menu.setPlatformPrices], as the old text boxes did, so what syncs is the same.
 */
class MenuEditor(
    private val a: Activity,
    /** Runs a change as the unlocked owner or manager (a PIN first if the unlock ran out). */
    private val asManager: (() -> Unit) -> Unit,
    /** After a save or a delete: show the menu again. */
    private val done: () -> Unit,
    private val confirmDelete: (MenuItem) -> Unit,
    /** Runs a price change as the owner (a manager where the outlet has no owner PIN). */
    private val asOwner: (() -> Unit) -> Unit = asManager,
) {
    private fun dp(v: Int) = a.dp(v)
    private val match = LinearLayout.LayoutParams.MATCH_PARENT
    private val wrap = LinearLayout.LayoutParams.WRAP_CONTENT

    private fun <T : EditText> fieldLook(v: T, number: Boolean): T = v.apply {
        setBackgroundResource(R.drawable.field)
        setPadding(dp(12), 0, dp(12), 0)
        Type.style(this, Type.Role.TITLE, figures = number)
        setTextColor(a.getColor(R.color.ink))
        setHintTextColor(a.getColor(R.color.ink_faint))
        isSingleLine = true
        gravity = Gravity.CENTER_VERTICAL or if (number) Gravity.END else Gravity.START
        inputType = if (number) InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            else InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
        imeOptions = EditorInfo.IME_ACTION_NEXT
    }

    private fun field(hint: String, number: Boolean) = fieldLook(EditText(a), number).apply { this.hint = hint }

    private fun heading(text: String, top: Int = 14) = TextView(a, null, 0, R.style.GridHeading).apply {
        this.text = text
        setPadding(0, dp(top), 0, dp(6))
    }

    private fun link(text: String, onClick: () -> Unit) = TextView(a).apply {
        this.text = text
        Type.style(this, Type.Role.BODY, bold = true)
        setTextColor(a.getColor(R.color.accent))
        setPadding(0, dp(10), 0, dp(10))
        setOnClickListener { onClick() }
    }

    private fun row(top: Int = 6) = LinearLayout(a).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        layoutParams = LinearLayout.LayoutParams(match, wrap).apply { topMargin = dp(top) }
    }

    private fun watch(v: EditText, onChange: () -> Unit) = v.addTextChangedListener(object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
        override fun afterTextChanged(s: Editable?) = onChange()
    })

    /** "Half" over "₹60", the price smaller and fainter: a grid row's label. */
    private fun twoLine(top: String, bottom: String): CharSequence = SpannableStringBuilder(top).apply {
        if (bottom.isEmpty()) return@apply
        append("\n")
        val at = length
        append(bottom)
        setSpan(RelativeSizeSpan(0.85f), at, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        setSpan(ForegroundColorSpan(a.getColor(R.color.ink_faint)), at, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }

    private fun scrolled(form: View) = ScrollView(a).apply { addView(form); isFillViewport = true }

    private fun dialog(title: String, form: View) = AlertDialog.Builder(a).setTitle(title).setView(scrolled(form))

    /**
     * Shrinks the dialog over the keyboard rather than hiding the boxes behind
     * it; [keyboard] opens it at once (a form), else on the first tap (a list).
     */
    private fun showResizing(d: AlertDialog, keyboard: Boolean) {
        d.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or
            if (keyboard) WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE else WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN)
        d.show()
    }

    // ── One item ──────────────────────────────────────────────────────

    /**
     * Add or edit an item: name, category (typed or tapped), its price or
     * sizes, and its price on each platform the outlet sells on. A new one
     * can start [inCategory].
     */
    fun edit(existing: MenuItem?, inCategory: String = "") = ItemForm(existing, inCategory).show()

    /** One size: its name (hidden while it is the only one) and its price. */
    private class Size(val label: EditText, val price: EditText, val remove: TextView, val row: LinearLayout)

    /** Something typed that can't be saved: the box is marked and the form stays open. */
    private class Unreadable(val field: EditText, val why: Int) : Exception()

    private inner class ItemForm(private val existing: MenuItem?, private val inCategory: String) {
        private val platforms = Channels.available(a)
        private val form = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(24), 0, dp(24), dp(8)) }
        private val name = field("", number = false).apply { setText(existing?.name.orEmpty()) }
        private val category = fieldLook(AutoCompleteTextView(a), number = false)

        private val sizes = ArrayList<Size>()
        private val sizesBox = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        private val addLink = link("", ::addAnother)

        /** The platforms' prices: a number box per size and platform; blank is the menu price. */
        private val grid = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        private val cells = HashMap<Pair<Size, String>, EditText>()
        /** What the boxes hold while the grid is drawn again. */
        private val cellText = HashMap<Pair<Size, String>, String>()
        private val gridLabels = HashMap<Size, TextView>()
        /** A platform's own sizes, typed as text. */
        private val own = LinkedHashMap<String, EditText>()

        fun show() {
            form.addView(heading(a.getString(R.string.label_item_name), top = 4))
            form.addView(name, LinearLayout.LayoutParams(match, dp(48)))
            addCategory()
            addPrices()
            if (platforms.isNotEmpty()) addPlatforms()
            paint()

            val builder = dialog(a.getString(if (existing == null) R.string.btn_add_item else R.string.edit_item), form)
                .setPositiveButton(R.string.btn_save, null)
                .setNegativeButton(android.R.string.cancel, null)
            if (existing != null) builder.setNeutralButton(R.string.btn_delete) { _, _ -> confirmDelete(existing) }
            val d = builder.create()
            showResizing(d, keyboard = true)
            if (existing == null) name.requestFocus()
            // Wired after show(), so a mistake keeps the dialog open with everything typed.
            d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                try { save(d) } catch (e: Unreadable) { e.field.error = a.getString(e.why); e.field.requestFocus() }
            }
        }

        // The form, top to bottom.

        /** Typed, or one tap on one the menu already has. */
        private fun addCategory() {
            form.addView(heading(a.getString(R.string.label_item_category)))
            val categories = Menu.categories(a)
            category.apply {
                hint = a.getString(R.string.hint_category)
                threshold = 1
                setAdapter(ArrayAdapter(a, android.R.layout.simple_dropdown_item_1line, categories))
                setText(existing?.category ?: inCategory)
            }
            form.addView(category, LinearLayout.LayoutParams(match, dp(48)))
            if (categories.isEmpty()) return
            val chips = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(8), 0, 0) }
            val chipViews = categories.map { c ->
                TextView(a).apply {
                    text = c
                    Type.size(this, Type.Role.BODY)
                    gravity = Gravity.CENTER
                    setPadding(dp(12), 0, dp(12), 0)
                    setOnClickListener { category.setText(c); category.setSelection(c.length); category.dismissDropDown() }
                    chips.addView(this, LinearLayout.LayoutParams(wrap, dp(36)).apply { marginEnd = dp(6) })
                }
            }
            fun paintChips() = chipViews.forEach { v ->
                val on = Menu.catKey(v.text.toString()) == Menu.catKey(category.text.toString())
                v.setBackgroundResource(if (on) R.drawable.chip_selected else R.drawable.chip)
                v.setTextColor(a.getColor(if (on) R.color.on_accent else R.color.ink))
            }
            paintChips()
            watch(category) { paintChips() }
            form.addView(HorizontalScrollView(a).apply { isHorizontalScrollBarEnabled = false; addView(chips) })
        }

        /** One price, or sizes: a row each, added and removed with a tap. */
        private fun addPrices() {
            form.addView(heading(a.getString(R.string.label_item_price)))
            form.addView(sizesBox)
            val variants = existing?.variants.orEmpty()
            variants.forEach { addSize(it.label, Menu.plain(it.price)) }
            if (variants.isEmpty()) addSize("", existing?.let { Menu.plain(it.price) }.orEmpty())
            form.addView(addLink)
        }

        private fun addSize(label: String, price: String): Size {
            val r = row()
            val l = field(a.getString(if (sizes.isEmpty()) R.string.hint_size_first else R.string.hint_size_next), number = false).apply { setText(label) }
            val p = field("₹", number = true).apply { setText(price) }
            val x = TextView(a).apply {
                text = "✕"
                Type.size(this, Type.Role.TITLE)
                gravity = Gravity.CENTER
                setTextColor(a.getColor(R.color.ink_faint))
                contentDescription = a.getString(R.string.remove_size)
            }
            r.addView(l, LinearLayout.LayoutParams(0, dp(48), 1f))
            r.addView(p, LinearLayout.LayoutParams(dp(96), dp(48)).apply { marginStart = dp(8) })
            r.addView(x, LinearLayout.LayoutParams(dp(40), dp(48)))
            val s = Size(l, p, x, r)
            x.setOnClickListener { sizes.remove(s); sizesBox.removeView(r); paint() }
            watch(l) { refreshGrid() }
            watch(p) { refreshGrid() }
            sizes += s
            sizesBox.addView(r)
            return s
        }

        private fun addAnother() {
            val first = sizes.size == 1
            val s = addSize("", "")
            paint()
            (if (first) sizes.first().label else s.label).requestFocus()
        }

        private fun addPlatforms() {
            for (ch in platforms) {
                val variants = existing?.variants.orEmpty()
                if (variants.isEmpty()) existing?.channelPrices?.get(ch)?.let { cellText[sizes.first() to ch] = Menu.plain(it) }
                else variants.forEachIndexed { i, v -> v.channelPrices[ch]?.let { cellText[sizes[i] to ch] = Menu.plain(it) } }
            }
            form.addView(heading(a.getString(R.string.platform_grid_title)))
            form.addView(Type.text(a, a.getString(R.string.platform_grid_help), Type.Role.META, R.color.ink_faint, lines = 3).apply { setPadding(0, 0, 0, dp(6)) })
            form.addView(grid)
            platforms.forEach { form.addView(ownSizesBox(it)) }
        }

        /** A platform selling it in sizes of its own (4 pcs / 8 pcs): rare, so behind a link, typed as text. */
        private fun ownSizesBox(ch: String): View {
            val f = field(a.getString(R.string.own_sizes_hint), number = false).apply {
                setText(existing?.channelVariants?.get(ch)?.joinToString(" / ") { "${it.label} ${Menu.plain(it.price)}" }.orEmpty())
                inputType = InputType.TYPE_CLASS_TEXT
            }
            own[ch] = f
            watch(f) { refreshGrid() }
            val label = Type.text(a, a.getString(R.string.own_sizes_label, Channels.label(a, ch)), Type.Role.META, R.color.ink_soft).apply { setPadding(0, dp(10), 0, dp(4)) }
            val open = link(a.getString(R.string.own_sizes_link, Channels.label(a, ch))) {}
            fun show(yes: Boolean) {
                open.visibility = if (yes) View.GONE else View.VISIBLE
                label.visibility = if (yes) View.VISIBLE else View.GONE
                f.visibility = if (yes) View.VISIBLE else View.GONE
            }
            open.setOnClickListener { show(true); f.requestFocus() }
            show(f.text.isNotEmpty())
            return LinearLayout(a).apply {
                orientation = LinearLayout.VERTICAL
                addView(open)
                addView(label)
                addView(f, LinearLayout.LayoutParams(match, dp(48)))
            }
        }

        // Keeping it in step with what is typed.

        /** After a size is added or taken off. */
        private fun paint() {
            val multi = sizes.size > 1
            sizes.forEach { s ->
                s.label.visibility = if (multi) View.VISIBLE else View.GONE
                s.remove.visibility = if (multi) View.VISIBLE else View.GONE
                s.price.layoutParams = if (multi) LinearLayout.LayoutParams(dp(96), dp(48)).apply { marginStart = dp(8) }
                    else LinearLayout.LayoutParams(0, dp(48), 1f)
                s.price.hint = if (multi) "₹" else a.getString(R.string.hint_single_price)
            }
            addLink.text = a.getString(if (multi) R.string.add_size else R.string.add_sizes)
            if (platforms.isNotEmpty()) rebuildGrid()
        }

        private fun rebuildGrid() {
            cells.forEach { (k, v) -> cellText[k] = v.text.toString() }
            cells.clear(); gridLabels.clear(); grid.removeAllViews()
            val cellWidth = dp(if (platforms.size > 2) 64 else 76)
            grid.addView(row(top = 0).apply {
                addView(Space(a), LinearLayout.LayoutParams(0, 1, 1f))
                for (ch in platforms) addView(Type.text(a, Channels.label(a, ch), Type.Role.LABEL, R.color.ink_soft, bold = true).apply { gravity = Gravity.CENTER },
                    LinearLayout.LayoutParams(cellWidth, wrap).apply { marginStart = dp(8) })
            })
            for (s in sizes) grid.addView(row().apply {
                addView(Type.text(a, "", Type.Role.BODY, lines = 2).also { gridLabels[s] = it }, LinearLayout.LayoutParams(0, wrap, 1f))
                for (ch in platforms) addView(field("", number = true).apply {
                    setText(cellText[s to ch].orEmpty())
                    cells[s to ch] = this
                }, LinearLayout.LayoutParams(cellWidth, dp(44)).apply { marginStart = dp(8) })
            })
            refreshGrid()
        }

        /** The grid's names and the menu prices behind its blank boxes. */
        private fun refreshGrid() {
            val multi = sizes.size > 1
            sizes.forEachIndexed { i, s ->
                val price = s.price.text.toString().trim()
                val top = if (multi) s.label.text.toString().trim().ifEmpty { a.getString(R.string.size_n, i + 1) } else a.getString(R.string.grid_menu)
                gridLabels[s]?.text = twoLine(top, if (price.isEmpty()) "" else "₹$price")
                for (ch in platforms) cells[s to ch]?.apply {
                    val byOwn = ownSizes(ch).isNotEmpty()
                    isEnabled = !byOwn
                    alpha = if (byOwn) 0.35f else 1f
                    hint = if (byOwn) "—" else price
                }
            }
        }

        private fun ownSizes(ch: String) = own[ch]?.text?.toString()?.trim().orEmpty()

        // Reading and saving it.

        private fun amount(f: EditText) = Menu.amount(f.text.toString()) ?: throw Unreadable(f, R.string.err_price)

        /** The sizes, or none when there is one price. */
        private fun readSizes(): List<Variant> {
            val variants = ArrayList<Variant>()
            if (sizes.size > 1) for (s in sizes) {
                val label = s.label.text.toString().trim().replace(Regex("\\s+"), " ")
                if (label.isEmpty()) throw Unreadable(s.label, R.string.err_size_name)
                if (variants.any { it.label.equals(label, ignoreCase = true) }) throw Unreadable(s.label, R.string.err_size_twice)
                variants += Variant(label, amount(s.price))
            }
            return variants
        }

        private fun readPlatform(ch: String, variants: List<Variant>): Menu.PlatformPrice {
            val typed = ownSizes(ch)
            if (typed.isNotEmpty()) return Menu.parsePlatformPrice(typed, variants) ?: throw Unreadable(own.getValue(ch), R.string.err_own_sizes)
            val byLabel = LinkedHashMap<String, Double>()
            sizes.forEachIndexed { i, s ->
                val cell = cells[s to ch]?.takeIf { it.text.isNotBlank() } ?: return@forEachIndexed
                byLabel[if (variants.isEmpty()) "" else variants[i].label] = amount(cell)
            }
            return when {
                byLabel.isEmpty() -> Menu.PlatformPrice.NONE
                variants.isEmpty() -> Menu.PlatformPrice(byLabel.getValue(""), emptyMap())
                else -> Menu.PlatformPrice(null, byLabel)
            }
        }

        private fun save(d: AlertDialog) {
            val n = name.text.toString().trim()
            if (n.isEmpty()) throw Unreadable(name, R.string.err_name)
            val variants = readSizes()
            val price = variants.firstOrNull()?.price ?: amount(sizes.first().price)
            val prices = platforms.associateWith { readPlatform(it, variants) }
            d.dismiss()
            // A changed price, at the counter or on a platform, is the owner's to make; a new item's first price isn't a change.
            val priceChanged = existing != null && (existing.price != price || existing.variants.map { it.label to it.price } != variants.map { it.label to it.price } ||
                prices.any { (ch, p) -> p != Menu.platformPriceOf(existing, ch) })
            (if (priceChanged) asOwner else asManager) {
                val id = existing?.id ?: Menu.newId()
                Menu.upsert(a, MenuItem(id, n, price, category.text.toString().trim(), variants))
                if (prices.isNotEmpty()) Menu.setPlatformPrices(a, id, prices)
            }
            done()
        }
    }

    // ── Every item on one platform ────────────────────────────────────

    /** "Swiggy · Chaska Club", or "Zomato". */
    fun accountLabel(acc: Payouts.Account) = Channels.label(a, acc.channel) + (acc.listing?.let { " · " + it.name } ?: "")

    /** A price list per platform, or per restaurant on it when the outlet is listed as several. */
    fun pickPlatform() {
        val accounts = Payouts.accounts(a, Channels.available(a).filter { it != Channels.OTHER })
        if (accounts.size == 1) { platformList(accounts.single(), accounts); return }
        AlertDialog.Builder(a)
            .setTitle(R.string.btn_platform_prices)
            .setItems(accounts.map(::accountLabel).toTypedArray()) { _, i -> platformList(accounts[i], accounts) }
            .show()
    }

    /** Lower-case letters and digits only: "Cheese & Corn Balls" matches "cheese and corn balls" closely enough. */
    private fun nameKey(s: String) = s.lowercase(Locale.ROOT).replace("&", "and").filter { it.isLetterOrDigit() }

    /**
     * One item's boxes in the list: a box per size (or one), or, when the
     * platform sells it in sizes of its own, a text box for those.
     */
    private inner class Line(val item: MenuItem, val key: String, val menuWidth: Int) {
        val box = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        private var own: EditText? = null
        private val cells = LinkedHashMap<String, EditText>()

        /** What the box falls back to when blank: a restaurant's platform's price, else the menu's. */
        private fun fallback(v: Variant?): Double {
            val platform = key.substringBefore(':').takeIf { key.contains(':') }
            return if (v == null) item.priceOn(platform) else v.priceOn(platform)
        }

        private fun priceRow(label: CharSequence, bold: Boolean, menu: Double, text: String, sizeKey: String) = row(top = 4).apply {
            addView(Type.text(a, label, Type.Role.BODY, bold = bold, lines = 2), LinearLayout.LayoutParams(0, wrap, 1f))
            addView(Type.text(a, "₹" + Menu.plain(item.variants.find { it.label == sizeKey }?.price ?: item.price), Type.Role.BODY, R.color.ink_faint, figures = true).apply { gravity = Gravity.END },
                LinearLayout.LayoutParams(menuWidth, wrap))
            addView(field(Menu.plain(menu), number = true).apply { setText(text); cells[sizeKey] = this }, LinearLayout.LayoutParams(dp(84), dp(44)).apply { marginStart = dp(10) })
        }

        fun render(p: Menu.PlatformPrice) {
            box.removeAllViews(); cells.clear(); own = null
            val ownSizes = p.ownSizes
            when {
                ownSizes != null -> {
                    box.addView(Type.text(a, item.name, Type.Role.BODY, bold = true, lines = 2).apply { setPadding(0, dp(10), 0, dp(4)) })
                    box.addView(field(a.getString(R.string.own_sizes_hint), number = false).apply {
                        inputType = InputType.TYPE_CLASS_TEXT
                        setText(ownSizes.joinToString(" / ") { "${it.label} ${Menu.plain(it.price)}" })
                        own = this
                    }, LinearLayout.LayoutParams(match, dp(44)))
                }
                item.variants.isEmpty() -> box.addView(priceRow(item.name, false, fallback(null), p.price?.let(Menu::plain).orEmpty(), ""))
                else -> {
                    box.addView(Type.text(a, item.name, Type.Role.BODY, lines = 2).apply { setPadding(0, dp(10), 0, 0) })
                    for (v in item.variants) {
                        val typed = p.sizes.entries.find { it.key.equals(v.label, ignoreCase = true) }?.value
                        box.addView(priceRow("    " + v.label, false, fallback(v), typed?.let(Menu::plain).orEmpty(), v.label))
                    }
                }
            }
        }

        /** What was typed, or null (and the box marked) when a price doesn't read. */
        fun read(): Menu.PlatformPrice? {
            own?.let { f -> return Menu.parsePlatformPrice(f.text.toString(), item.variants).also { if (it == null) f.error = a.getString(R.string.err_own_sizes) } }
            val typed = LinkedHashMap<String, Double>()
            for ((k, f) in cells) {
                val t = f.text.toString().trim()
                if (t.isEmpty()) continue
                typed[k] = Menu.amount(t) ?: run { f.error = a.getString(R.string.err_price); return null }
            }
            return when {
                typed.isEmpty() -> Menu.PlatformPrice.NONE
                item.variants.isEmpty() -> Menu.PlatformPrice(typed.getValue(""), emptyMap())
                else -> Menu.PlatformPrice(null, typed)
            }
        }

        fun firstBox(): View? = own ?: cells.values.firstOrNull()
    }

    /**
     * Every menu item with its price on [account] (a platform, or one of its
     * restaurants), to fill in from the platform's menu in one sitting: a row
     * per item, or per size, with the menu price beside the box. **Paste
     * list** fills the boxes from lines of "Item name = price".
     */
    fun platformList(account: Payouts.Account, accounts: List<Payouts.Account>) {
        val key = account.key
        val items = Menu.all(a)
        val form = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), 0, dp(20), dp(8)) }
        val fallsBackTo = if (account.listing != null) a.getString(R.string.blank_keeps, Channels.label(a, account.channel)) else a.getString(R.string.blank_keeps_menu)
        form.addView(Type.text(a, a.getString(R.string.platform_list_help, fallsBackTo), Type.Role.META, R.color.ink_faint, lines = 4))
        // Copy each to another price list, when the shop charges the same there.
        val other = accounts.firstOrNull { it.key != key }
        val copy = other?.let { o -> CheckBox(a).apply { text = a.getString(R.string.platform_prices_copy, accountLabel(o)); setTextColor(a.getColor(R.color.ink)); form.addView(this) } }

        val menuWidth = Type.widest(a, items.flatMap { m -> listOf(m.price) + m.variants.map { it.price } }.map { "₹" + Menu.plain(it) }, Type.Role.BODY, figures = true) + dp(8)
        // Column names over the figures: the menu's, and this platform's.
        form.addView(row(top = 8).apply {
            addView(Space(a), LinearLayout.LayoutParams(0, 1, 1f))
            addView(Type.text(a, a.getString(R.string.grid_menu), Type.Role.LABEL, R.color.ink_soft, bold = true).apply { gravity = Gravity.END }, LinearLayout.LayoutParams(menuWidth, wrap))
            addView(Type.text(a, accountLabel(account), Type.Role.LABEL, R.color.ink_soft, bold = true).apply { gravity = Gravity.CENTER },
                LinearLayout.LayoutParams(dp(84), wrap).apply { marginStart = dp(10) })
        })
        var lastCat: String? = null
        val lines = items.associate { item ->
            if (item.category != lastCat) {
                lastCat = item.category
                form.addView(heading(item.category.ifBlank { "—" }.uppercase(Locale.getDefault()), top = 16))
            }
            val line = Line(item, key, menuWidth)
            line.render(Menu.platformPriceOf(item, key))
            form.addView(line.box)
            item.id to line
        }
        val scroll = scrolled(form)
        val d = AlertDialog.Builder(a)
            .setTitle(a.getString(R.string.title_platform_prices, accountLabel(account)))
            .setView(scroll)
            .setPositiveButton(R.string.btn_save, null)
            .setNeutralButton(R.string.btn_paste_prices, null)
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        showResizing(d, keyboard = false)
        // Kept open: the pasted prices land in the boxes, to check before saving.
        d.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
            pastePrices(items, lines)
        }
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val changed = LinkedHashMap<String, Menu.PlatformPrice>()
            for (item in items) {
                val line = lines.getValue(item.id)
                val p = line.read()
                if (p == null) {
                    line.firstBox()?.let { b -> b.requestFocus(); scroll.post { scroll.smoothScrollTo(0, line.box.top - dp(60)) } }
                    return@setOnClickListener
                }
                // Only what changed is written, so untouched items stay as they were.
                if (p != Menu.platformPriceOf(item, key) || copy?.isChecked == true) changed[item.id] = p
            }
            (if (changed.isEmpty()) asManager else asOwner) {
                for ((id, p) in changed) Menu.setPlatformPrices(a, id, if (copy?.isChecked == true && other != null) mapOf(key to p, other.key to p) else mapOf(key to p))
            }
            d.dismiss()
            Toast.makeText(a, a.resources.getQuantityString(R.plurals.platform_prices_saved, changed.size, changed.size, accountLabel(account)), Toast.LENGTH_LONG).show()
            done()
        }
    }

    /** Asks for lines of "Item name = price" and fills the list's boxes from them. */
    private fun pastePrices(items: List<MenuItem>, lines: Map<String, Line>) {
        val input = EditText(a).apply {
            hint = a.getString(R.string.paste_prices_hint)
            minLines = 6
            gravity = Gravity.TOP
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        }
        AlertDialog.Builder(a)
            .setTitle(R.string.btn_paste_prices)
            .setView(LinearLayout(a).apply { setPadding(dp(20), dp(8), dp(20), 0); addView(input, LinearLayout.LayoutParams(match, wrap)) })
            .setPositiveButton(R.string.btn_fill) { _, _ -> fill(input.text.lines(), items, lines) }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /** Fills what it can, and says which lines matched nothing. */
    private fun fill(pasted: List<String>, items: List<MenuItem>, lines: Map<String, Line>) {
        val byName = items.associateBy { nameKey(it.name) }
        var filled = 0
        val unknown = ArrayList<String>()
        for (raw in pasted) {
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("#")) continue
            val cut = line.indexOf('=').takeIf { it > 0 } ?: line.indexOf('\t').takeIf { it > 0 }
            if (cut == null) { unknown += line; continue }
            val item = byName[nameKey(line.substring(0, cut))]
            val p = item?.let { Menu.parsePlatformPrice(line.substring(cut + 1), it.variants) }
            if (item == null || p == null) { unknown += line.substring(0, cut).trim(); continue }
            lines.getValue(item.id).render(p)
            filled++
        }
        val msg = a.resources.getQuantityString(R.plurals.prices_filled, filled, filled) +
            if (unknown.isEmpty()) "" else "\n\n" + a.getString(R.string.prices_not_matched) + "\n" + unknown.joinToString("\n")
        AlertDialog.Builder(a).setMessage(msg).setPositiveButton(android.R.string.ok, null).show()
    }
}
