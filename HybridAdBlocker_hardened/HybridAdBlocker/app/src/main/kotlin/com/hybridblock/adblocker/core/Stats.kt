package com.hybridblock.adblocker.core

import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper

/**
 * Local-only counters and a short activity log. Writes are batched (at most one disk write per second)
 * so counting never costs a disk write per event.
 *
 * Meaning of the counters:
 *  - A_DET  UI ad elements matched by an accessibility rule
 *  - A_HID  of those, actions that were sent AND verified afterwards (element gone / no longer visible)
 *  - A_UNV  actions that were sent but could not be verified, so they are NOT counted as hidden
 *  - W_REQ  requests blocked in the built-in browser (counted when the empty response is returned)
 *  - W_EL   page elements matched and hidden by cosmetic rules in the built-in browser
 */
object Stats {
    const val A_DET = "a_det"
    const val A_HID = "a_hid"
    const val A_UNV = "a_unv"
    const val W_REQ = "w_req"
    const val W_EL = "w_el"

    private val KEYS = listOf(A_DET, A_HID, A_UNV, W_REQ, W_EL)
    private const val MAX_EVENTS = 40

    class Event(val time: Long, val module: String, val text: String)

    private lateinit var prefs: SharedPreferences
    private val lock = Any()
    private val counters = HashMap<String, Long>()
    private val events = ArrayDeque<Event>()
    private var dirty = false
    private val handler = Handler(Looper.getMainLooper())
    private val flushRunnable = Runnable { flushNow() }

    fun init(ctx: Context) {
        prefs = ctx.applicationContext.getSharedPreferences("stats", Context.MODE_PRIVATE)
        synchronized(lock) {
            for (k in KEYS) counters[k] = prefs.getLong(k, 0L)
            val raw = prefs.getString("events", "") ?: ""
            for (line in raw.split('\n')) {
                val p = line.split('|', limit = 3)
                if (p.size == 3) {
                    val t = p[0].toLongOrNull() ?: continue
                    events.addLast(Event(t, p[1], p[2]))
                }
            }
        }
    }

    fun add(key: String, n: Long = 1) {
        if (n <= 0) return
        synchronized(lock) {
            counters[key] = (counters[key] ?: 0L) + n
            markDirty()
        }
    }

    fun get(key: String): Long = synchronized(lock) { counters[key] ?: 0L }

    val totalDetected: Long get() = get(A_DET) + get(W_REQ) + get(W_EL)
    val totalHidden: Long get() = get(A_HID) + get(W_REQ) + get(W_EL)

    fun log(module: String, text: String) {
        synchronized(lock) {
            events.addFirst(Event(System.currentTimeMillis(), module.replace('|', ' '), text.replace('|', ' ').replace('\n', ' ')))
            while (events.size > MAX_EVENTS) events.removeLast()
            markDirty()
        }
    }

    fun recent(n: Int): List<Event> = synchronized(lock) { events.take(n) }

    fun reset() {
        handler.removeCallbacks(flushRunnable)
        synchronized(lock) {
            for (k in KEYS) counters[k] = 0L
            events.clear()
        }
        flushNow()
    }

    private fun markDirty() {
        if (!dirty) {
            dirty = true
            handler.postDelayed(flushRunnable, 1000)
        }
    }

    private fun flushNow() {
        synchronized(lock) {
            val e = prefs.edit()
            for ((k, v) in counters) e.putLong(k, v)
            e.putString("events", events.joinToString("\n") { "${it.time}|${it.module}|${it.text}" })
            e.apply()
            dirty = false
        }
        StateBus.notifyChanged()
    }
}
