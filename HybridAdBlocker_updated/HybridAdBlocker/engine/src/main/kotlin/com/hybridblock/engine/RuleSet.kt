package com.hybridblock.engine

/** A URL pattern rule: optional host anchor plus a wildcard pattern (`*` and `^` act as wildcards). */
class UrlRule(
    private val hostAnchor: String?,
    pattern: String,
    private val thirdPartyOnly: Boolean
) {
    private val parts: List<String> = pattern.lowercase().split('*', '^').filter { it.isNotEmpty() }

    val isUsable: Boolean get() = parts.isNotEmpty()

    /** [lowerUrl] must already be lower-case (done once per request by the caller). */
    fun matches(lowerUrl: String, host: String, thirdParty: Boolean): Boolean {
        if (thirdPartyOnly && !thirdParty) return false
        if (hostAnchor != null && host != hostAnchor && !host.endsWith(".$hostAnchor")) return false
        var pos = 0
        for (p in parts) {
            val i = lowerUrl.indexOf(p, pos)
            if (i < 0) return false
            pos = i + p.length
        }
        return true
    }
}

/**
 * Immutable, compiled rule set. Host rules are hash lookups walking the host's suffixes, so the common
 * case (domain blocking) costs a handful of set lookups per request.
 */
class RuleSet(
    private val blockHosts: Set<String>,
    private val blockHostsThirdParty: Set<String>,
    private val allowHosts: Set<String>,
    private val allowHostsThirdParty: Set<String>,
    private val urlRules: List<UrlRule>,
    private val allowUrlRules: List<UrlRule>,
    private val cosmeticGlobal: List<String>,
    private val cosmeticByDomain: Map<String, List<String>>,
    private val nodeRules: Map<String, List<NodeRule>>,
    val stats: ParseStats
) {
    fun shouldBlockRequest(url: String, pageHost: String?): Boolean {
        val host = hostOf(url) ?: return false
        val thirdParty = pageHost != null && !sameSite(host, pageHost)
        if (matchesHost(allowHosts, host)) return false
        if (thirdParty && matchesHost(allowHostsThirdParty, host)) return false
        val lower = url.lowercase()
        for (r in allowUrlRules) if (r.matches(lower, host, thirdParty)) return false
        if (matchesHost(blockHosts, host)) return true
        if (thirdParty && matchesHost(blockHostsThirdParty, host)) return true
        for (r in urlRules) if (r.matches(lower, host, thirdParty)) return true
        return false
    }

    /** CSS selectors that apply to [host] (global ones plus those registered for the host or a parent domain), deduplicated. */
    fun cosmeticSelectorsFor(host: String?): List<String> {
        if (host == null) return cosmeticGlobal
        val out = LinkedHashSet<String>(cosmeticGlobal)
        var h: String = host.lowercase()
        while (true) {
            cosmeticByDomain[h]?.let { out.addAll(it) }
            val i = h.indexOf('.')
            if (i < 0) break
            h = h.substring(i + 1)
        }
        return out.toList()
    }

    fun nodeRulesFor(pkg: String): List<NodeRule> {
        val specific = nodeRules[pkg]
        val generic = nodeRules["*"]
        return when {
            specific == null && generic == null -> emptyList()
            specific == null -> generic!!
            generic == null -> specific
            else -> specific + generic
        }
    }

    private fun matchesHost(set: Set<String>, host: String): Boolean {
        if (set.isEmpty()) return false
        var h: String = host
        while (true) {
            if (h in set) return true
            val i = h.indexOf('.')
            if (i < 0) return false
            h = h.substring(i + 1)
        }
    }

    companion object {
        val EMPTY = RuleSetBuilder().build()
    }
}
