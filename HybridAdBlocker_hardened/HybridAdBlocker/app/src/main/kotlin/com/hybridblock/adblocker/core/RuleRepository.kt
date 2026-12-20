package com.hybridblock.adblocker.core

import android.content.Context
import android.net.Uri
import com.hybridblock.engine.RuleSet
import com.hybridblock.engine.RuleSetBuilder
import java.io.File
import java.util.concurrent.Executors

/**
 * Filter list manager: built-in list (assets), imported lists (internal storage) and the user's own rules.
 * Compiles everything into one immutable [RuleSet] on a background thread; readers just use [current].
 */
object RuleRepository {
    const val BUILTIN = "default_filters"
    private const val MAX_IMPORT_BYTES = 8L * 1024 * 1024

    class ListInfo(val name: String, val builtin: Boolean, val enabled: Boolean)

    @Volatile
    var current: RuleSet? = null
        private set

    private lateinit var app: Context
    private val executor = Executors.newSingleThreadExecutor { r -> Thread(r, "rule-loader").apply { isDaemon = true } }

    private val listDir: File get() = File(app.filesDir, "lists").apply { mkdirs() }
    private val userFile: File get() = File(app.filesDir, "user_rules.txt")

    fun init(ctx: Context) {
        app = ctx.applicationContext
        reload()
    }

    fun reload() {
        executor.execute {
            try {
                val b = RuleSetBuilder()
                if (AppSettings.listEnabled(BUILTIN)) {
                    app.assets.open("default_filters.txt").bufferedReader().useLines { it.forEach(b::add) }
                }
                listDir.listFiles { f -> f.isFile && f.name.endsWith(".txt") }?.sortedBy { it.name }?.forEach { f ->
                    if (AppSettings.listEnabled(f.name)) f.bufferedReader().useLines { it.forEach(b::add) }
                }
                if (userFile.exists()) userFile.bufferedReader().useLines { it.forEach(b::add) }
                current = b.build()
                StateBus.lastError = null
            } catch (t: Throwable) {
                StateBus.reportError("Could not load filter rules: ${t.message}")
            }
            StateBus.notifyChanged()
            Protection.requestTileUpdate(app)
        }
    }

    fun lists(): List<ListInfo> {
        val out = ArrayList<ListInfo>()
        out.add(ListInfo(BUILTIN, true, AppSettings.listEnabled(BUILTIN)))
        listDir.listFiles { f -> f.isFile && f.name.endsWith(".txt") }?.sortedBy { it.name }?.forEach {
            out.add(ListInfo(it.name, false, AppSettings.listEnabled(it.name)))
        }
        return out
    }

    fun setEnabled(name: String, on: Boolean) {
        AppSettings.setListEnabled(name, on)
        reload()
    }

    fun delete(name: String) {
        val dir = listDir
        val target = File(dir, File(name).name)
        if (target.parentFile == dir && target.isFile) {
            target.delete()
        }
        AppSettings.clearList(name)
        reload()
    }

    /** Copies a filter list chosen by the user into app storage. Returns an error message, or null on success. Call off the main thread. */
    fun importFrom(uri: Uri, displayName: String?): String? {
        return try {
            val safe = (displayName ?: "list").replace(Regex("[^A-Za-z0-9._-]"), "_").removeSuffix(".txt").ifEmpty { "list" } + ".txt"
            val target = File(listDir, safe)
            var copied = 0L
            app.contentResolver.openInputStream(uri)?.use { input ->
                target.outputStream().use { out ->
                    val buf = ByteArray(16 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        copied += n
                        if (copied > MAX_IMPORT_BYTES) {
                            target.delete()
                            return "File is larger than 8 MB, which is too big for a low-memory device."
                        }
                        out.write(buf, 0, n)
                    }
                }
            } ?: return "Could not open the selected file."
            AppSettings.setListEnabled(safe, true)
            reload()
            null
        } catch (t: Throwable) {
            "Import failed: ${t.message}"
        }
    }

    fun userRules(): String = if (userFile.exists()) userFile.readText() else ""

    fun saveUserRules(text: String) {
        userFile.writeText(text)
        reload()
    }

    /** Writes all currently enabled lists (built-in if enabled, imported lists, and user rules) to [uri]. Returns an error message or null. */
    fun exportTo(uri: Uri): String? {
        return try {
            app.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { w ->
                w.write("! Exported from AdShield Hybrid\n")
                if (AppSettings.listEnabled(BUILTIN)) {
                    w.write("! --- built-in list ---\n")
                    app.assets.open("default_filters.txt").bufferedReader().useLines { s -> s.forEach { w.write(it); w.write("\n") } }
                }
                listDir.listFiles { f -> f.isFile && f.name.endsWith(".txt") }?.sortedBy { it.name }?.forEach { f ->
                    if (AppSettings.listEnabled(f.name)) {
                        w.write("! --- ${f.name} ---\n")
                        f.bufferedReader().useLines { s -> s.forEach { w.write(it); w.write("\n") } }
                    }
                }
                if (userFile.exists()) {
                    w.write("! --- user rules ---\n")
                    w.write(userFile.readText())
                    w.write("\n")
                }
            } ?: return "Could not open the destination file."
            null
        } catch (t: Throwable) {
            "Export failed: ${t.message}"
        }
    }
}
