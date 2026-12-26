package com.parchipos.app.ui

import android.content.Context
import android.text.TextPaint
import android.text.TextUtils
import android.util.TypedValue
import android.widget.TextView
import com.parchipos.app.R
import kotlin.math.ceil

/**
 * The type scale for text set from code. Sizes are dimens (res/values*),
 * so they step up on wider screens and follow the font-size setting; faces
 * are the portal's (Fonts). Rupees use tabular figures, so a column of
 * amounts lines up digit under digit.
 */
object Type {
    enum class Role(val dimen: Int) {
        FIGURE(R.dimen.type_figure), AMOUNT(R.dimen.type_amount), TITLE(R.dimen.type_title),
        SCREEN(R.dimen.type_screen), HEADING(R.dimen.type_heading),
        BODY(R.dimen.type_body), META(R.dimen.type_meta), LABEL(R.dimen.type_label), PILL(R.dimen.type_pill),
    }

    fun px(c: Context, role: Role): Float = c.resources.getDimension(role.dimen)

    /** Just the size of a role, keeping the view's face and weight. */
    fun size(v: TextView, role: Role) = v.setTextSize(TypedValue.COMPLEX_UNIT_PX, px(v.context, role))

    /** One line of text in a role; [lines] above 1 wraps, then ends in "…". */
    fun text(
        c: Context, s: CharSequence, role: Role, colour: Int = R.color.ink, bold: Boolean = false,
        mono: Boolean = false, figures: Boolean = false, lines: Int = 1,
    ) = TextView(c).apply {
        text = s
        style(this, role, bold, mono, figures)
        setTextColor(c.getColor(colour))
        maxLines = lines
        ellipsize = TextUtils.TruncateAt.END
    }

    fun style(v: TextView, role: Role, bold: Boolean = false, mono: Boolean = false, figures: Boolean = false) {
        v.setTextSize(TypedValue.COMPLEX_UNIT_PX, px(v.context, role))
        v.typeface = if (mono) Fonts.mono(v.context, bold) else Fonts.sans(v.context, bold)
        v.fontFeatureSettings = if (figures) "tnum" else null
    }

    /** How wide the widest of [texts] sets in that role, in px: a column sized to its content. */
    fun widest(c: Context, texts: List<String>, role: Role, bold: Boolean = false, mono: Boolean = false, figures: Boolean = false): Int {
        val p = TextPaint(TextPaint.ANTI_ALIAS_FLAG).apply {
            textSize = px(c, role)
            typeface = if (mono) Fonts.mono(c, bold) else Fonts.sans(c, bold)
            if (figures) fontFeatureSettings = "tnum"
        }
        return ceil(texts.maxOfOrNull { p.measureText(it) } ?: 0f).toInt()
    }

    /** Smaller until it fits [width] px on one line, down to 75%: a big amount shrinks rather than wraps. */
    fun fit(v: TextView, width: Int) {
        val start = v.textSize
        var size = start
        val p = TextPaint(v.paint)
        while (size > start * 0.75f) {
            p.textSize = size
            if (p.measureText(v.text.toString()) <= width) break
            size -= start * 0.05f
        }
        v.setTextSize(TypedValue.COMPLEX_UNIT_PX, size)
        v.maxLines = 1
    }
}
