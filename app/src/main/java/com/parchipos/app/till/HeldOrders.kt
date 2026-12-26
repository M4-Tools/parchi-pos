package com.parchipos.app.till

import android.content.Context
import com.parchipos.app.data.Store
import com.parchipos.app.menu.Menu
import org.json.JSONArray
import org.json.JSONObject

/**
 * Orders the till keeps on this device before they are bills: the one being
 * rung up, so it is still there if Android closes the app, and any put on
 * hold while someone else is served. Each is the till's own snapshot of the
 * order ([MainActivity]). A PIN is never kept: what it allowed is asked for
 * again when the order is charged.
 */
object HeldOrders {
    private const val KEY_CURRENT = "till.order"
    private const val KEY_HELD = "till.held"
    /** An order left longer than this was given up, not interrupted. */
    private const val KEEP_MS = 12 * 60 * 60 * 1000L

    class Held(val id: String, val at: Long, val order: JSONObject)

    /** The order that was being rung up, or null. */
    fun current(c: Context): JSONObject? {
        val o = runCatching { JSONObject(Store.get(c, KEY_CURRENT) ?: return null) }.getOrNull() ?: return null
        if (System.currentTimeMillis() - o.optLong("at") > KEEP_MS) { saveCurrent(c, null); return null }
        return o.optJSONObject("order")
    }

    fun saveCurrent(c: Context, order: JSONObject?) =
        Store.put(c, KEY_CURRENT, order?.let { JSONObject().put("at", System.currentTimeMillis()).put("order", it).toString() })

    /** Orders on hold, the longest waiting first. */
    fun all(c: Context): List<Held> {
        val a = runCatching { JSONArray(Store.get(c, KEY_HELD) ?: "[]") }.getOrDefault(JSONArray())
        return (0 until a.length()).map { i -> a.getJSONObject(i).let { Held(it.getString("id"), it.getLong("at"), it.getJSONObject("order")) } }
    }

    /** Puts [order] on hold; its id. */
    fun hold(c: Context, order: JSONObject): String {
        val id = Menu.newId()
        save(c, all(c) + Held(id, System.currentTimeMillis(), order))
        return id
    }

    fun remove(c: Context, id: String) = save(c, all(c).filter { it.id != id })

    private fun save(c: Context, list: List<Held>) = Store.put(c, KEY_HELD, if (list.isEmpty()) null else
        JSONArray().apply { list.forEach { put(JSONObject().put("id", it.id).put("at", it.at).put("order", it.order)) } }.toString())
}
