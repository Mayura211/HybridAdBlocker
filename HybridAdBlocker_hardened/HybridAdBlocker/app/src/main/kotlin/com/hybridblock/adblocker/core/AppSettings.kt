package com.hybridblock.adblocker.core

import android.content.Context
import android.content.SharedPreferences

/** Single source of truth for user choices. Everything is stored locally. */
object AppSettings {
    private lateinit var prefs: SharedPreferences
    private lateinit var appContext: Context

    fun init(ctx: Context) {
        appContext = ctx.applicationContext
        prefs = appContext.getSharedPreferences("settings", Context.MODE_PRIVATE)
    }

    private fun put(key: String, v: Boolean) {
        prefs.edit().putBoolean(key, v).apply()
        StateBus.notifyChanged()
        Protection.requestTileUpdate(appContext)
    }

    /** Master switch: when false no module scans, hides or blocks anything. */
    var masterEnabled: Boolean
        get() = prefs.getBoolean("master", false)
        set(v) {
            put("master", v)
        }

    var accessibilityModule: Boolean
        get() = prefs.getBoolean("mod_a11y", true)
        set(v) {
            put("mod_a11y", v)
        }

    var browserModule: Boolean
        get() = prefs.getBoolean("mod_browser", true)
        set(v) {
            put("mod_browser", v)
        }

    /** Allows SCROLL rules (moves sponsored items out of view). Off by default because it moves the user's feed. */
    var aggressiveMode: Boolean
        get() = prefs.getBoolean("aggressive", false)
        set(v) {
            put("aggressive", v)
        }

    fun listEnabled(name: String, default: Boolean = true): Boolean = prefs.getBoolean("list:$name", default)

    fun setListEnabled(name: String, on: Boolean) {
        prefs.edit().putBoolean("list:$name", on).apply()
    }

    fun clearList(name: String) {
        prefs.edit().remove("list:$name").apply()
    }
}
