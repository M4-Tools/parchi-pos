package com.parchipos.app.till

import android.content.Context
import com.parchipos.app.R
import com.parchipos.app.settings.Prefs
import com.parchipos.app.sync.Cloud

/**
 * Where an order came from when it isn't the counter: Swiggy, Zomato or
 * another platform (plan §17). On Parchi Cloud the outlet lists the ones it
 * takes (portal → Bill header); a device of its own sets them in Settings.
 */
object Channels {
    const val SWIGGY = "SWIGGY"
    const val ZOMATO = "ZOMATO"
    const val OTHER = "OTHER"
    val ALL = listOf(SWIGGY, ZOMATO, OTHER)
    private const val PREF = "channels"

    fun label(c: Context, ch: String?): String = c.getString(when (ch) {
        SWIGGY -> R.string.channel_swiggy
        ZOMATO -> R.string.channel_zomato
        else -> R.string.channel_other
    })

    fun available(c: Context): List<String> {
        if (Cloud.connected(c)) {
            val a = Cloud.outlet(c)?.optJSONArray("channels") ?: return emptyList()
            return (0 until a.length()).map { a.optString(it) }.filter { it in ALL }
        }
        return Prefs.p(c).getString(PREF, "").orEmpty().split(',').filter { it in ALL }
    }

    fun setLocal(c: Context, chs: List<String>) = Prefs.p(c).edit().putString(PREF, chs.filter { it in ALL }.joinToString(",")).apply()
}
