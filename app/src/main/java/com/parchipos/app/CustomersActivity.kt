package com.parchipos.app

import android.content.Intent
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The outlet's customers by mobile number ([Contacts]): name, visits, what
 * they spent and when they last came, newest first, with a search and a CSV
 * for a loyalty tool or a WhatsApp broadcast list.
 */
class CustomersActivity : ParchiActivity() {

    private lateinit var list: LinearLayout
    private lateinit var search: EditText
    private lateinit var export: Button
    private var all: List<Contacts.Contact> = emptyList()
    private var pendingCsv: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pad = resources.getDimensionPixelSize(R.dimen.side_padding)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(getColor(R.color.bg)); setPadding(pad, dp(12), pad, 0) }
        root.addView(TextView(this).apply {
            text = getString(R.string.title_customers)
            textSize = 26f
            typeface = Fonts.display(this@CustomersActivity)
            setTextColor(getColor(R.color.ink))
        })
        search = EditText(this, null, 0, R.style.Field).apply {
            hint = getString(R.string.hint_search_customers)
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) = render()
            })
        }
        root.addView(search, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(48)).apply { topMargin = dp(8) })
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(4), 0, dp(16)) }
        root.addView(ScrollView(this).apply { addView(list) }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        export = Button(this).apply {
            text = getString(R.string.btn_export_customers)
            isAllCaps = false
            setTextColor(getColor(R.color.ink))
            setBackgroundResource(R.drawable.btn_secondary)
            setOnClickListener { Manager.forContacts(this@CustomersActivity) { export() } }
        }
        root.addView(export, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(48)).apply { bottomMargin = dp(12); topMargin = dp(6) })
        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
        all = Contacts.all(this)
        render()
    }

    private fun render() {
        list.removeAllViews()
        val locked = Manager.totalsHidden(this)
        search.visibility = if (locked) View.GONE else View.VISIBLE
        export.visibility = search.visibility
        if (locked) { list.addView(Manager.lockedPanel(this) { render() }); return }
        val q = search.text.toString().trim().lowercase(Locale.ROOT)
        val shown = if (q.isEmpty()) all else all.filter { it.name.lowercase(Locale.ROOT).contains(q) || it.phone.contains(q.filter { c -> c.isDigit() }.ifEmpty { "\u0000" }) }
        list.addView(TextView(this).apply {
            text = if (all.isEmpty()) getString(R.string.customers_none) else resources.getQuantityString(R.plurals.n_customers, all.size, all.size)
            Type.size(this, Type.Role.META)
            setTextColor(getColor(R.color.ink_soft))
            setPadding(0, dp(8), 0, dp(4))
        })
        val date = SimpleDateFormat("d MMM yy", Locale.getDefault())
        for (k in shown.take(500)) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), dp(10), dp(12), dp(10))
                setBackgroundResource(R.drawable.card)
            }
            val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            top.addView(TextView(this).apply {
                text = k.name.ifBlank { getString(R.string.customer_no_name) }
                Type.size(this, Type.Role.TITLE)
                setTextColor(getColor(R.color.ink))
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            top.addView(TextView(this).apply { text = MainActivity.rs(Math.round(k.spent * 100) / 100.0); Type.size(this, Type.Role.TITLE); setTextColor(getColor(R.color.ink)) })
            row.addView(top)
            row.addView(TextView(this).apply {
                text = "${k.phone}   ·   " + resources.getQuantityString(R.plurals.n_visits, k.visits, k.visits) + "   ·   " + getString(R.string.customer_last, date.format(Date(k.last)))
                Type.size(this, Type.Role.META)
                setTextColor(getColor(R.color.ink_soft))
            })
            list.addView(row, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })
        }
    }

    private fun export() {
        if (all.isEmpty()) { Toast.makeText(this, R.string.customers_none, Toast.LENGTH_SHORT).show(); return }
        pendingCsv = Contacts.toCsv(all)
        try {
            startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("text/csv")
                .putExtra(Intent.EXTRA_TITLE, "customers-${SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())}.csv"), REQ_EXPORT)
        } catch (_: Exception) {
            Toast.makeText(this, R.string.export_no_picker, Toast.LENGTH_LONG).show()
        }
    }

    @Deprecated("Uses the platform's result callback, like Sales")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION") super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_EXPORT) return
        val csv = pendingCsv
        pendingCsv = null
        val uri = data?.data
        if (resultCode != RESULT_OK || uri == null || csv == null) return
        try {
            contentResolver.openOutputStream(uri)!!.use { it.write(csv.toByteArray()) }
            Toast.makeText(this, R.string.export_ok, Toast.LENGTH_LONG).show()
        } catch (e: Exception) {
            Toast.makeText(this, getString(R.string.export_failed, e.message ?: ""), Toast.LENGTH_LONG).show()
        }
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    companion object {
        private const val REQ_EXPORT = 42
    }
}
