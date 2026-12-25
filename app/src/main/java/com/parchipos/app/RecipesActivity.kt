package com.parchipos.app

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.widget.ArrayAdapter
import android.widget.AutoCompleteTextView
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.Locale

/**
 * The BOM: each menu item's recipe (what one sale takes from stock, size by
 * size) and the production recipes of semi-finished items. Recipes come in
 * and go out as a CSV too ([Bom.import], [Bom.toCsv]). See [Bom].
 */
class RecipesActivity : ParchiActivity() {

    private lateinit var list: LinearLayout
    private lateinit var search: EditText
    private var pending: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pad = resources.getDimensionPixelSize(R.dimen.side_padding)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(getColor(R.color.bg)); setPadding(pad, dp(12), pad, 0) }
        root.addView(TextView(this).apply { text = getString(R.string.title_recipes); textSize = 26f; typeface = Fonts.display(this@RecipesActivity); setTextColor(getColor(R.color.ink)) })
        root.addView(text(getString(R.string.recipes_intro), Type.Role.META, R.color.ink_soft).apply { setPadding(0, dp(4), 0, dp(4)) })
        val buttons = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        buttons.addView(button(getString(R.string.btn_import_recipes)) { importCsv() }, LinearLayout.LayoutParams(0, dp(44), 1f))
        buttons.addView(button(getString(R.string.btn_export_recipes)) { export(Bom.toCsv(this), "recipes.csv") }, LinearLayout.LayoutParams(0, dp(44), 1f).apply { marginStart = dp(8) })
        root.addView(buttons)
        root.addView(button(getString(R.string.btn_recipe_changes)) { allChanges() }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(44)).apply { topMargin = dp(6) })
        search = EditText(this, null, 0, R.style.Field).apply {
            hint = getString(R.string.hint_search_menu)
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) = render()
            })
        }
        root.addView(search, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(48)).apply { topMargin = dp(8) })
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, 0, 0, dp(24)) }
        root.addView(ScrollView(this).apply { addView(list) }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
        render()
    }

    private fun render() {
        list.removeAllViews()
        val q = search.text.toString().trim().lowercase(Locale.ROOT)
        // What is in force today; the editor starts from each recipe's newest version.
        val all = Bom.recipes(this)
        val recipes = Bom.current(this)
        val items = Stock.items(this, includeOff = true).associateBy { it.id }

        // Semi-finished items first: they are few, and the dishes use them.
        val semis = items.values.filter { it.kind == Stock.SEMI && it.active }.filter { q.isEmpty() || it.name.lowercase(Locale.ROOT).contains(q) }
        list.addView(heading(getString(R.string.recipes_production_heading)))
        for (s in semis) {
            val r = Bom.productionRecipe(recipes, s.id)
            list.addView(card(s.name + "  (${s.unit})", r?.let { summary(it, items) } ?: getString(R.string.recipe_none), r != null) {
                editRecipe(Bom.latest(all, Bom.recipeKey(Bom.STOCK, null, null, s.id)) ?: Bom.Recipe("", Bom.STOCK, null, null, s.id, s.name, 1.0, emptyList()))
            })
        }
        list.addView(button("+ " + getString(R.string.recipe_new_semi)) { newSemi() }.apply { layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(44)).apply { topMargin = dp(8) } })

        list.addView(heading(getString(R.string.recipes_menu_heading)))
        val menu = Menu.all(this).filter { q.isEmpty() || it.name.lowercase(Locale.ROOT).contains(q) || it.category.lowercase(Locale.ROOT).contains(q) }
        val done = menu.count { m -> recipes.any { it.target == Bom.MENU && it.itemId == m.id } }
        list.addView(text(getString(R.string.recipes_coverage, done, menu.size), Type.Role.META, if (done < menu.size) R.color.warn else R.color.ok))
        // One card a dish: its recipes size by size when it has some, else one amber "no recipe" card.
        for (m in menu) {
            val mine = recipes.filter { it.target == Bom.MENU && it.itemId == m.id }.sortedBy { r -> if (r.variant == null) -1 else m.variants.indexOfFirst { it.label == r.variant } }
            val sub = if (mine.isEmpty()) getString(R.string.recipe_none)
                else mine.joinToString("\n") { r -> (r.variant ?: if (m.variants.isNotEmpty()) getString(R.string.stock_any_size) else "") .let { if (it.isEmpty()) "" else "$it: " } + summary(r, items) }
            list.addView(card(m.name + if (m.variants.isNotEmpty()) "  (" + m.variants.joinToString(" / ") { it.label } + ")" else "", sub, mine.isNotEmpty()) { pickSize(m, recipes, all) })
        }
    }

    /** A dish with sizes: which recipe to edit, any size (the default) or one size's own. */
    private fun pickSize(m: MenuItem, recipes: List<Bom.Recipe>, all: List<Bom.Recipe>) {
        fun open(v: String?) {
            val title = m.name + (v?.let { " ($it)" } ?: if (m.variants.isNotEmpty()) " · " + getString(R.string.stock_any_size) else "")
            val r = Bom.latest(all, Bom.recipeKey(Bom.MENU, m.id, v, null))?.let { if (it.removed) it.copy(lines = emptyList()) else it }
            editRecipe(r ?: Bom.Recipe("", Bom.MENU, m.id, v, null, title, 1.0, Bom.recipeFor(recipes, m.id, v)?.lines ?: emptyList()))
        }
        if (m.variants.isEmpty()) { open(null); return }
        val sizes = listOf<String?>(null) + m.variants.map { it.label }
        val labels = sizes.map { v ->
            val own = recipes.any { it.target == Bom.MENU && it.itemId == m.id && it.variant == v }
            (v ?: getString(R.string.stock_any_size)) + "  ·  " + getString(when { own -> R.string.recipe_size_own; v != null && Bom.recipeFor(recipes, m.id, v) != null -> R.string.recipe_size_follows; else -> R.string.recipe_size_none })
        }
        AlertDialog.Builder(this).setTitle(m.name).setItems(labels.toTypedArray()) { _, i -> open(sizes[i]) }.show()
    }

    private fun summary(r: Bom.Recipe, items: Map<String, Stock.Item>): String =
        (if (r.target == Bom.STOCK) getString(R.string.recipe_yield, Stock.qty(r.yieldQty), items[r.stockId]?.unit ?: "") + ": " else "") +
            r.lines.joinToString(", ") { "${Stock.qty(it.qty)} ${it.unit} ${items[it.stockId]?.name ?: "?"}" + if (it.lossPct > 0) " (${Stock.qty(it.lossPct)}% loss)" else "" }.ifEmpty { getString(R.string.recipe_none) }

    private fun newSemi() {
        val name = EditText(this).apply { hint = getString(R.string.hint_semi_name); inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS }
        var unit = "kg"
        val unitBtn = Button(this).apply { isAllCaps = false; setBackgroundResource(R.drawable.btn_secondary); text = getString(R.string.stock_unit, unit) }
        unitBtn.setOnClickListener { AlertDialog.Builder(this).setItems(Stock.UNITS.toTypedArray()) { _, i -> unit = Stock.UNITS[i]; unitBtn.text = getString(R.string.stock_unit, unit) }.show() }
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(24), dp(8), dp(24), 0); addView(name); addView(unitBtn) }
        AlertDialog.Builder(this).setTitle(R.string.recipe_new_semi).setView(box)
            .setPositiveButton(R.string.btn_ok) { _, _ ->
                val n = name.text.toString().trim().ifEmpty { return@setPositiveButton }
                val s = Stock.ensureItem(this, n, unit).let { Stock.saveItem(this, it.id, it.name, it.unit, it.uses, true, Stock.SEMI) }
                editRecipe(Bom.Recipe("", Bom.STOCK, null, null, s.id, s.name, 1.0, emptyList()))
            }
            .setNegativeButton(android.R.string.cancel, null).show()
    }

    /** A recipe: what it makes (a production recipe's yield), and each ingredient with its quantity, unit and loss %. */
    private fun editRecipe(r: Bom.Recipe) {
        val lines = ArrayList(r.lines)
        val items = Stock.items(this, includeOff = true).associateBy { it.id }
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(24), dp(8), dp(24), 0) }
        val yieldField = EditText(this).apply { inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL; setText(Stock.qty(r.yieldQty)) }
        if (r.target == Bom.STOCK) {
            box.addView(text(getString(R.string.recipe_yield_label, items[r.stockId]?.unit ?: ""), Type.Role.LABEL, R.color.ink_soft))
            box.addView(yieldField)
        } else box.addView(text(getString(R.string.recipe_menu_hint), Type.Role.LABEL, R.color.ink_soft))
        // Which version this is, from when, and by whom; History lists every one.
        if (r.id.isNotEmpty()) {
            box.addView(text(versionLine(r), Type.Role.META, R.color.ink_soft).apply { setPadding(0, dp(4), 0, 0) })
            box.addView(text(getString(R.string.recipe_history_link), Type.Role.BODY, R.color.accent, bold = true).apply {
                setPadding(0, dp(6), 0, dp(6)); setOnClickListener { showHistory(r.key, r.name) }
            })
        }
        val rows = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun show() {
            rows.removeAllViews()
            if (lines.isEmpty()) rows.addView(text(getString(R.string.recipe_no_lines), Type.Role.META, R.color.ink_faint).apply { setPadding(0, dp(8), 0, dp(4)) })
            lines.forEachIndexed { i, l ->
                rows.addView(text("${Stock.qty(l.qty)} ${l.unit}  ${items[l.stockId]?.name ?: Stock.items(this).firstOrNull { it.id == l.stockId }?.name ?: "?"}" +
                    (if (l.lossPct > 0) "  · ${Stock.qty(l.lossPct)}% loss" else "") + "   ✕", Type.Role.BODY, R.color.ink).apply {
                    setPadding(0, dp(8), 0, dp(8)); setBackgroundResource(R.drawable.row_bg_plain)
                    setOnClickListener { lines.removeAt(i); show() }
                })
            }
        }
        show()
        box.addView(rows)
        box.addView(button(getString(R.string.recipe_add_line)) { addLine { lines.add(it); show() } })
        val d = AlertDialog.Builder(this).setTitle(r.name).setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton(R.string.btn_save, null).setNegativeButton(android.R.string.cancel, null)
            .apply { if (r.id.isNotEmpty() && !r.removed) setNeutralButton(R.string.recipe_delete, null) }
            .create()
        d.show()
        d.getButton(AlertDialog.BUTTON_NEUTRAL)?.setOnClickListener {
            confirmChange(getString(R.string.recipe_remove_title, r.name)) { from, note, by, role ->
                Bom.removeRecipe(this, r, from, by, role, note)
                d.dismiss(); render()
            }
        }
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val y = if (r.target == Bom.STOCK) yieldField.text.toString().trim().toDoubleOrNull() else 1.0
            if (y == null || y <= 0) { yieldField.error = getString(R.string.recipe_yield_label, ""); return@setOnClickListener }
            if (lines.isEmpty()) { Toast.makeText(this, R.string.recipe_no_lines_save, Toast.LENGTH_LONG).show(); return@setOnClickListener }
            val next = r.copy(yieldQty = y, lines = lines)
            if (r.id.isNotEmpty() && !r.removed && next.yieldQty == r.yieldQty && next.lines == r.lines) { d.dismiss(); return@setOnClickListener }
            confirmChange(getString(R.string.recipe_save_title, r.name)) { from, note, by, role ->
                Bom.saveRecipe(this, next, from, by, role, note)
                Toast.makeText(this, getString(R.string.recipe_saved_from, shortDay(from)), Toast.LENGTH_LONG).show()
                d.dismiss(); render()
            }
        }
    }

    private fun versionLine(r: Bom.Recipe): String {
        val from = if (r.validFrom == Bom.SINCE_EVER) getString(R.string.recipe_from_start) else getString(R.string.recipe_from_day, shortDay(r.validFrom))
        val upcoming = r.validFrom > Bom.dayOf(Cloud.now(this))
        return getString(R.string.recipe_version_line, r.version, from) +
            (if (upcoming) "  · " + getString(R.string.recipe_upcoming) else "") +
            (if (r.savedBy.isNotBlank()) "  · " + getString(R.string.recipe_saved_by, r.savedBy, roleName(r.savedRole)) else "")
    }

    private fun roleName(role: String) = when (role) { "owner" -> getString(R.string.role_owner); "manager" -> getString(R.string.role_manager); else -> getString(R.string.role_none) }

    /**
     * Before a recipe changes: from which day (today unless picked, never before the
     * last version's start), what changed, then an owner's or manager's PIN.
     */
    private fun confirmChange(title: String, go: (String, String, String, String) -> Unit) {
        val today = Bom.dayOf(Cloud.now(this))
        var from = today
        val fromBtn = Button(this).apply { isAllCaps = false; setBackgroundResource(R.drawable.btn_secondary) }
        fun showFrom() { fromBtn.text = getString(R.string.recipe_effective_from, if (from == today) getString(R.string.range_today) + " · " + shortDay(from) else shortDay(from)) }
        showFrom()
        fromBtn.setOnClickListener {
            val cal = java.util.Calendar.getInstance().apply { time = KEY.parse(from)!! }
            android.app.DatePickerDialog(this, { _, y, m, dd -> cal.set(y, m, dd); from = KEY.format(cal.time); showFrom() },
                cal.get(java.util.Calendar.YEAR), cal.get(java.util.Calendar.MONTH), cal.get(java.util.Calendar.DAY_OF_MONTH)).show()
        }
        val note = EditText(this).apply { hint = getString(R.string.hint_change_note); inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(24), dp(8), dp(24), 0)
            addView(text(getString(R.string.recipe_effective_help), Type.Role.META, R.color.ink_soft))
            addView(fromBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(48)).apply { topMargin = dp(8) })
            addView(note)
            if (!Cloud.connected(this@RecipesActivity)) addView(text(getString(R.string.recipe_no_pins), Type.Role.LABEL, R.color.warn).apply { setPadding(0, dp(8), 0, 0) })
        }
        AlertDialog.Builder(this).setTitle(title).setView(box)
            .setPositiveButton(R.string.btn_save) { _, _ -> withAuthority { by, role -> go(from, note.text.toString(), by, role) } }
            .setNegativeButton(android.R.string.cancel, null).show()
    }

    /**
     * An owner's or manager's PIN before a recipe changes; their name goes on the
     * version. A phone with no staff PINs (not on Parchi Cloud, or none set) can't
     * ask, so the change is saved under the phone's name and the screen says so.
     */
    private fun withAuthority(go: (String, String) -> Unit) {
        when {
            Manager.available(this) -> Manager.unlock(this, Manager.MANAGERS) { s -> go(s.staff.name, s.staff.role) }
            // On Parchi Cloud the server takes a recipe only with a PIN: without any set, it can't be changed here.
            Cloud.connected(this) -> AlertDialog.Builder(this).setTitle(R.string.title_pin).setMessage(R.string.recipe_needs_pin_setup).setPositiveButton(R.string.btn_ok, null).show()
            else -> go(Cloud.me(this)?.name ?: getString(R.string.this_phone), "")
        }
    }

    /** Every version of one recipe, newest first: from when, who saved it, what changed. */
    private fun showHistory(key: String, name: String) {
        val all = Bom.recipes(this)
        val names = Stock.items(this, includeOff = true).associate { it.id to it.name }
        val versions = Bom.history(all, key)
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(24), dp(8), dp(24), dp(8)) }
        val today = Bom.dayOf(Cloud.now(this))
        val inForce = Bom.activeOn(all.filter { it.key == key }, today).firstOrNull()?.version
        versions.forEachIndexed { i, v ->
            val before = versions.getOrNull(i + 1)
            box.addView(text(versionLine(v) + if (v.version == inForce) "  · " + getString(R.string.recipe_in_force) else "", Type.Role.BODY, R.color.ink, bold = true).apply { setPadding(0, dp(10), 0, 0) })
            if (v.savedAt > 0) box.addView(text(getString(R.string.recipe_saved_at, SimpleDateFormat("d MMM yy, HH:mm", Locale.getDefault()).format(java.util.Date(v.savedAt))), Type.Role.LABEL, R.color.ink_faint))
            if (v.changeNote.isNotBlank()) box.addView(text("“" + v.changeNote + "”", Type.Role.META, R.color.ink_soft))
            Bom.changes(before, v, names).forEach { box.addView(text("  " + it, Type.Role.META, if (it.startsWith("−") || it == "Recipe removed") R.color.danger else R.color.ink)) }
        }
        AlertDialog.Builder(this).setTitle(getString(R.string.recipe_history_title, name)).setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton(R.string.btn_ok, null).show()
    }

    /** Every recipe change, newest first, across all dishes and items. */
    private fun allChanges() {
        val all = Bom.recipes(this)
        val names = Stock.items(this, includeOff = true).associate { it.id to it.name }
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(24), dp(8), dp(24), dp(8)) }
        val byKey = all.groupBy { it.key }
        val fmt = SimpleDateFormat("d MMM, HH:mm", Locale.getDefault())
        for (v in all.sortedByDescending { it.savedAt }.take(200)) {
            val before = byKey[v.key]?.filter { it.version < v.version }?.maxByOrNull { it.version }
            box.addView(text(v.name.substringBefore(" · ") + "  v${v.version}", Type.Role.BODY, R.color.ink, bold = true).apply { setPadding(0, dp(10), 0, 0) })
            box.addView(text(listOfNotNull(if (v.savedAt > 0) fmt.format(java.util.Date(v.savedAt)) else null, v.savedBy.ifBlank { null },
                if (v.validFrom == Bom.SINCE_EVER) null else getString(R.string.recipe_from_day, shortDay(v.validFrom)), v.changeNote.ifBlank { null }).joinToString("  ·  "), Type.Role.LABEL, R.color.ink_soft))
            box.addView(text("  " + Bom.changes(before, v, names).joinToString("\n  "), Type.Role.META, R.color.ink))
        }
        if (all.isEmpty()) box.addView(text(getString(R.string.recipe_none), Type.Role.BODY, R.color.ink_soft))
        AlertDialog.Builder(this).setTitle(R.string.btn_recipe_changes).setView(ScrollView(this).apply { addView(box) }).setPositiveButton(R.string.btn_ok, null).show()
    }

    private fun shortDay(key: String): String = runCatching { SimpleDateFormat("d MMM yy", Locale.getDefault()).format(KEY.parse(key)!!) }.getOrDefault(key)

    /** An ingredient: a stock item (a new name makes one), how much, in which unit, and its loss. */
    private fun addLine(done: (Bom.Line) -> Unit) {
        val stock = Stock.items(this)
        val name = AutoCompleteTextView(this).apply {
            hint = getString(R.string.hint_stock_item); threshold = 1
            setAdapter(ArrayAdapter(this@RecipesActivity, android.R.layout.simple_dropdown_item_1line, stock.map { it.name }))
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
        }
        var unit = "pcs"
        val unitBtn = Button(this).apply { isAllCaps = false; setBackgroundResource(R.drawable.btn_secondary); text = getString(R.string.stock_unit, unit) }
        unitBtn.setOnClickListener { AlertDialog.Builder(this).setItems(Stock.UNITS.toTypedArray()) { _, i -> unit = Stock.UNITS[i]; unitBtn.text = getString(R.string.stock_unit, unit) }.show() }
        name.setOnItemClickListener { _, _, _, _ -> stock.firstOrNull { it.name == name.text.toString() }?.let { unit = it.unit; unitBtn.text = getString(R.string.stock_unit, unit) } }
        val qty = EditText(this).apply { hint = getString(R.string.hint_recipe_qty); inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL }
        val loss = EditText(this).apply { hint = getString(R.string.hint_loss_pct); inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL }
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(24), dp(8), dp(24), 0); listOf<View>(name, qty, unitBtn, loss).forEach { addView(it) } }
        val d = AlertDialog.Builder(this).setTitle(R.string.recipe_add_line).setView(box)
            .setPositiveButton(R.string.btn_ok, null).setNegativeButton(android.R.string.cancel, null).create()
        d.show()
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val n = name.text.toString().trim()
            val q = qty.text.toString().trim().toDoubleOrNull()
            when {
                n.isEmpty() -> name.error = getString(R.string.hint_stock_item)
                q == null || q <= 0 -> qty.error = getString(R.string.hint_recipe_qty)
                else -> {
                    val item = Stock.ensureItem(this, n, unit)
                    if (Stock.convert(1.0, unit, item.unit) == null && unit != item.unit) { unitBtn.error = getString(R.string.recipe_unit_mismatch, item.unit); unitBtn.text = getString(R.string.recipe_unit_mismatch, item.unit); return@setOnClickListener }
                    done(Bom.Line(item.id, q, unit, loss.text.toString().trim().toDoubleOrNull()?.coerceIn(0.0, 95.0) ?: 0.0))
                    d.dismiss()
                }
            }
        }
    }

    // ── import and export ──────────────────────────────────────────────

    private fun importCsv() {
        AlertDialog.Builder(this).setTitle(R.string.btn_import_recipes).setMessage(R.string.recipes_import_help)
            .setPositiveButton(R.string.btn_pick_file) { _, _ ->
                try { startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), REQ_IMPORT) }
                catch (_: Exception) { Toast.makeText(this, R.string.export_no_picker, Toast.LENGTH_LONG).show() }
            }
            .setNeutralButton(R.string.btn_paste) { _, _ -> pasteCsv() }
            .setNegativeButton(android.R.string.cancel, null).show()
    }

    private fun pasteCsv() {
        val f = EditText(this).apply { hint = "recipe_for,size,yield,ingredient,qty,unit,loss_pct"; minLines = 6; gravity = Gravity.TOP; inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE }
        AlertDialog.Builder(this).setTitle(R.string.btn_paste).setView(LinearLayout(this).apply { setPadding(dp(24), dp(8), dp(24), 0); addView(f, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)) })
            .setPositiveButton(R.string.btn_import_recipes) { _, _ -> finishImport(f.text.toString()) }
            .setNegativeButton(android.R.string.cancel, null).show()
    }

    private fun finishImport(csv: String) = withAuthority { by, role -> finishImport(csv, by, role) }

    private fun finishImport(csv: String, by: String, role: String) {
        val r = Bom.import(this, csv, by, role)
        AlertDialog.Builder(this).setTitle(R.string.btn_import_recipes)
            .setMessage(getString(R.string.recipes_imported, r.recipes, r.newStockItems) + (if (r.problems.isNotEmpty()) "\n\n" + r.problems.take(15).joinToString("\n") else ""))
            .setPositiveButton(R.string.btn_ok, null).show()
        render()
    }

    private fun export(csv: String, name: String) {
        pending = csv
        try { startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("text/csv").putExtra(Intent.EXTRA_TITLE, name), REQ_EXPORT) }
        catch (_: Exception) { Toast.makeText(this, R.string.export_no_picker, Toast.LENGTH_LONG).show() }
    }

    @Deprecated("Uses the platform's result callback, like Sales")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION") super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data
        if (resultCode != RESULT_OK || uri == null) return
        try {
            when (requestCode) {
                REQ_IMPORT -> finishImport(contentResolver.openInputStream(uri)!!.use { String(it.readBytes()) })
                REQ_EXPORT -> { pending?.let { csv -> contentResolver.openOutputStream(uri)!!.use { it.write(csv.toByteArray()) } }; pending = null; Toast.makeText(this, R.string.export_ok, Toast.LENGTH_LONG).show() }
            }
        } catch (e: Exception) {
            Toast.makeText(this, getString(R.string.export_failed, e.message ?: ""), Toast.LENGTH_LONG).show()
        }
    }

    // ── views ───────────────────────────────────────────────────────────

    private fun card(title: String, sub: String, has: Boolean, faint: Boolean = false, onClick: () -> Unit) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(12), dp(10), dp(12), dp(10))
        setBackgroundResource(if (has || faint) R.drawable.card else R.drawable.tile_settle)
        addView(text(title, Type.Role.TITLE, R.color.ink, bold = true))
        addView(text(sub, Type.Role.META, if (has) R.color.ink_soft else R.color.warn))
        setOnClickListener { onClick() }
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) }
    }

    private fun heading(t: String) = TextView(this, null, 0, R.style.GridHeading).apply { text = t; setPadding(0, dp(18), 0, dp(2)) }

    private fun text(t: String, role: Type.Role, colour: Int, bold: Boolean = false) = TextView(this).apply {
        text = t; Type.size(this, role); setTextColor(getColor(colour)); if (bold) setTypeface(typeface, Typeface.BOLD)
    }

    private fun button(label: String, onClick: () -> Unit) = Button(this).apply {
        text = label; isAllCaps = false; Type.size(this, Type.Role.BODY)
        setTextColor(getColor(R.color.ink)); setBackgroundResource(R.drawable.btn_secondary); setOnClickListener { onClick() }
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    companion object {
        private val KEY = SimpleDateFormat("yyyyMMdd", Locale.US)
        private const val REQ_IMPORT = 51
        private const val REQ_EXPORT = 52
    }
}
