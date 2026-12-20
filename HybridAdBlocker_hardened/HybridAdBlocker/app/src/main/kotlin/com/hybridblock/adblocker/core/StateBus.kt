package com.hybridblock.adblocker.core

import android.os.Handler
import android.os.Looper
import java.util.concurrent.CopyOnWriteArraySet

/** Tiny in-process pub/sub so the dashboard, the tile and the browser banner stay in sync. Listeners run on the main thread. */
object StateBus {
    private val main = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArraySet<Runnable>()

    /** Last error from any module, shown on the dashboard. */
    @Volatile
    var lastError: String? = null

    fun add(l: Runnable) {
        listeners.add(l)
    }

    fun remove(l: Runnable) {
        listeners.remove(l)
    }

    fun notifyChanged() {
        main.post { for (l in listeners) l.run() }
    }

    fun reportError(message: String) {
        lastError = message
        notifyChanged()
    }
}
