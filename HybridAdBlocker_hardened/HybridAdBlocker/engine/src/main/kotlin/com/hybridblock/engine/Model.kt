package com.hybridblock.engine

/** What the accessibility service may do when a package-specific rule matches. */
enum class NodeAction {
    /** Only count the detection. Nothing is touched. */
    DETECT,
    /** Press the matched control (or its clickable parent). Intended for "Skip ad" / "Close ad" controls only. */
    CLICK,
    /** Scroll the nearest scrollable parent forward so the matched item moves away. Opt-in ("aggressive mode"). */
    SCROLL,
    /** Send ACTION_DISMISS to the matched node or a parent that supports it. */
    DISMISS
}

/** The few node fields rules match on. Keeping this separate from Android classes makes rules unit-testable on the JVM. */
data class NodeInfoLite(
    val packageName: String?,
    val viewId: String?,
    val text: String?,
    val contentDescription: String?,
    val className: String?
)

/**
 * A package-specific (or "*" = any package) UI rule.
 * A node matches when ANY selector matches (view id / exact text / description contains) AND the optional class name matches.
 */
class NodeRule(
    val packageName: String,
    val viewIds: List<String>,
    val texts: List<String>,
    val descContains: List<String>,
    val className: String?,
    val action: NodeAction,
    val source: String
) {
    fun matches(n: NodeInfoLite): Boolean {
        if (packageName != "*" && packageName != n.packageName) return false
        if (className != null && className != n.className) return false
        val id = n.viewId
        if (id != null && id in viewIds) return true
        val t = n.text?.trim()
        val d = n.contentDescription?.trim()
        for (x in texts) {
            if (t.equals(x, ignoreCase = true) || d.equals(x, ignoreCase = true)) return true
        }
        if (d != null) {
            for (x in descContains) if (d.contains(x, ignoreCase = true)) return true
        }
        return false
    }
}

data class ParseStats(
    val totalLines: Int,
    val networkRules: Int,
    val cosmeticRules: Int,
    val nodeRules: Int,
    /** Lines that were read but cannot be honoured (regex rules, procedural cosmetic filters, resource-type options...). */
    val unsupported: Int
)
