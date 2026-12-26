package com.parchipos.app.ui

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.parchipos.app.R

fun Context.dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

fun Context.toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()

/** Words in one of the scale's sizes ([Type.Role]), on as many lines as they need. */
fun Context.text(t: CharSequence, role: Type.Role, colour: Int = R.color.ink, bold: Boolean = false) = TextView(this).apply {
    text = t
    Type.size(this, role)
    setTextColor(getColor(colour))
    if (bold) setTypeface(typeface, Typeface.BOLD)
}

/** Runs [change] with what the field holds each time it changes. */
fun TextView.onTyped(change: (String) -> Unit) = addTextChangedListener(object : TextWatcher {
    override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
    override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
    override fun afterTextChanged(s: Editable?) = change(s.toString())
})

/** The name above a field. [Ui.addField] adds both. */
fun Context.label(t: String) = text(t, Type.Role.LABEL, R.color.ink_soft).apply { setPadding(0, dp(10), 0, 0) }

/** A section's heading, in small capitals. */
fun Context.heading(t: String, top: Int = 18, bottom: Int = 2) = TextView(this, null, 0, R.style.GridHeading).apply {
    text = t
    setPadding(0, dp(top), 0, dp(bottom))
}

/**
 * The parts screens built in code share: the page header with its way back,
 * buttons that grow with their words, a field with its name above it, and a
 * line that can be taken off a list.
 */
object Ui {

    /**
     * "‹ Stock", with [actions] at the right. Where they don't fit beside the
     * title (a small phone, large text) they go on a line of their own.
     */
    fun header(a: Activity, title: String, vararg actions: View): FlowRow {
        val back = Button(a).apply {
            id = R.id.btnBack
            text = "‹"
            Type.size(this, Type.Role.SCREEN)
            isAllCaps = false
            minWidth = 0; minimumWidth = 0
            setPadding(0, 0, 0, a.dp(4))
            setTextColor(a.getColor(R.color.ink))
            setBackgroundResource(R.drawable.row_bg_plain)
            contentDescription = a.getString(R.string.btn_back)
            setOnClickListener { a.finish() }
        }
        val name = TextView(a).apply {
            text = title
            Type.size(this, Type.Role.SCREEN)
            typeface = Fonts.display(a)
            setTextColor(a.getColor(R.color.ink))
        }
        val lead = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(back, LinearLayout.LayoutParams(a.dp(40), a.dp(48)))
            addView(name, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        }
        return FlowRow(a, a.dp(8)).apply {
            addView(lead, FlowRow.Params(grow = true))
            actions.forEach { addView(it) }
        }
    }

    /** A button at least [minDp] high that grows when its words need a second line. */
    fun button(c: Context, label: String, primary: Boolean = false, role: Type.Role = Type.Role.BODY, minDp: Int = 48, onClick: () -> Unit = {}) = Button(c).apply {
        text = label
        isAllCaps = false
        Type.size(this, role)
        minWidth = 0; minimumWidth = 0
        minHeight = c.dp(minDp); minimumHeight = c.dp(minDp)
        setPadding(c.dp(12), c.dp(6), c.dp(12), c.dp(6))
        choose(this, primary)
        setOnClickListener { onClick() }
    }

    /** Filled when it is the main action or the one picked, outlined when not. */
    fun choose(b: Button, on: Boolean) {
        b.setBackgroundResource(if (on) R.drawable.btn_primary else R.drawable.btn_secondary)
        b.setTextColor(b.context.getColor(if (on) R.color.on_accent else R.color.ink))
    }

    /** A word on its own tint: how a bill was paid, where an expense's money came from. */
    fun pill(c: Context, label: String, ink: Int, tint: Int) = TextView(c).apply {
        text = label
        Type.style(this, Type.Role.PILL, bold = true)
        setTextColor(c.getColor(ink))
        setPadding(c.dp(7), c.dp(2), c.dp(7), c.dp(2))
        background = GradientDrawable().apply { cornerRadius = c.dp(3).toFloat(); setColor(c.getColor(tint)) }
    }

    /** Buttons sharing a row equally, all as tall as the tallest. */
    fun row(c: Context, vararg buttons: View) = LinearLayout(c).apply {
        orientation = LinearLayout.HORIZONTAL
        isBaselineAligned = false
        buttons.forEachIndexed { i, b ->
            addView(b, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply { if (i > 0) marginStart = c.dp(8) })
        }
    }

    /** The full width, as tall as it needs to be, [top] dp below what is above it. */
    fun fullWidth(c: Context, top: Int = 0, bottom: Int = 0) =
        LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = c.dp(top); bottomMargin = c.dp(bottom) }

    /** Adds [field] with its name above it: a placeholder alone is gone once something is typed. */
    fun addField(box: LinearLayout, name: String, field: View) {
        val c = box.context
        if (field.id == View.NO_ID) field.id = View.generateViewId()
        box.addView(TextView(c).apply {
            text = name
            Type.size(this, Type.Role.LABEL)
            setTextColor(c.getColor(R.color.ink_soft))
            setPadding(0, c.dp(10), 0, 0)
            labelFor = field.id
        })
        box.addView(field, fullWidth(c))
    }

    /** One line of a list with its own button to take it off; [name] is what a screen reader says is removed. */
    fun removable(c: Context, line: String, name: String, role: Type.Role = Type.Role.BODY, onRemove: () -> Unit) = LinearLayout(c).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        addView(TextView(c).apply { text = line; Type.size(this, role); setTextColor(c.getColor(R.color.ink)) },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        addView(Button(c).apply {
            text = "✕"
            minWidth = 0; minimumWidth = 0
            setPadding(0, 0, 0, 0)
            Type.size(this, Type.Role.TITLE)
            setTextColor(c.getColor(R.color.ink_soft))
            setBackgroundResource(R.drawable.row_bg_plain)
            contentDescription = c.getString(R.string.remove_named, name)
            setOnClickListener { onRemove() }
        }, LinearLayout.LayoutParams(c.dp(48), c.dp(48)))
    }

    /** A dialog's delete, or switch off, in red. Call once it is showing. */
    fun danger(d: AlertDialog, which: Int = AlertDialog.BUTTON_NEUTRAL) {
        d.getButton(which)?.setTextColor(d.context.getColor(R.color.danger))
    }
}

/**
 * Children side by side, going on to another line when the width runs out. A
 * child that [Params.grow]s takes the width its line has left, and may be
 * squeezed down to its minimum width before the others are moved off its line.
 */
class FlowRow(c: Context, private val gap: Int) : ViewGroup(c) {

    class Params(val grow: Boolean = false) : LayoutParams(WRAP_CONTENT, WRAP_CONTENT)

    private class Line(val views: ArrayList<View> = ArrayList(), var width: Int = 0, var height: Int = 0)
    private var lines: List<Line> = emptyList()

    private fun grows(v: View) = (v.layoutParams as? Params)?.grow == true

    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        val inner = (if (MeasureSpec.getMode(widthSpec) == MeasureSpec.UNSPECIFIED) Int.MAX_VALUE / 4 else MeasureSpec.getSize(widthSpec)) - paddingLeft - paddingRight
        val free = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        val out = ArrayList<Line>()
        val need = HashMap<View, Int>()
        for (i in 0 until childCount) {
            val v = getChildAt(i)
            if (v.visibility == View.GONE) continue
            v.measure(MeasureSpec.makeMeasureSpec(inner, MeasureSpec.AT_MOST), free)
            // What it can't do without: all of it, or for one that grows its minimum width if it has one.
            val w = (if (grows(v) && v.minimumWidth > 0) minOf(v.minimumWidth, v.measuredWidth) else v.measuredWidth).coerceAtMost(inner)
            need[v] = w
            val line = out.lastOrNull()?.takeIf { it.width + gap + w <= inner } ?: Line().also { out += it }
            line.width += w + if (line.views.isEmpty()) 0 else gap
            line.views += v
        }
        for (line in out) {
            val growing = line.views.filter(::grows)
            // Off a line of its own, a lone view with nothing beside it to grow takes the whole width.
            val takers = growing.ifEmpty { if (out.size > 1 && line !== out.first()) line.views else emptyList<View>() }
            val spare = if (MeasureSpec.getMode(widthSpec) == MeasureSpec.UNSPECIFIED) 0 else inner - line.width
            line.views.forEach { v ->
                val w = need.getValue(v) + if (v in takers) spare / takers.size else 0
                v.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), free)
            }
            line.height = line.views.maxOf { it.measuredHeight }
            line.width = line.views.sumOf { it.measuredWidth } + gap * (line.views.size - 1)
        }
        lines = out
        setMeasuredDimension(resolveSize((out.maxOfOrNull { it.width } ?: 0) + paddingLeft + paddingRight, widthSpec),
            resolveSize(out.sumOf { it.height } + gap * (out.size - 1).coerceAtLeast(0) + paddingTop + paddingBottom, heightSpec))
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val rtl = layoutDirection == LAYOUT_DIRECTION_RTL
        var y = paddingTop
        for (line in lines) {
            var x = paddingLeft
            for (v in line.views) {
                val top = y + (line.height - v.measuredHeight) / 2
                val left = if (rtl) width - x - v.measuredWidth else x
                v.layout(left, top, left + v.measuredWidth, top + v.measuredHeight)
                x += v.measuredWidth + gap
            }
            y += line.height + gap
        }
    }

    override fun generateDefaultLayoutParams(): LayoutParams = Params()
    override fun checkLayoutParams(p: LayoutParams?) = p is Params
    override fun generateLayoutParams(p: LayoutParams?): LayoutParams = Params()
}
