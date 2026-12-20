package com.hybridblock.engine

/**
 * Parses a documented subset of Adblock Plus syntax plus this app's own `app:` rules.
 *
 * Supported:
 *  - `! comment`, `[Adblock Plus ...]` headers (ignored)
 *  - `||host.example^`            block host and its subdomains
 *  - `||host.example/path*`       block URLs on that host matching the wildcard pattern
 *  - `/ads/banner*`               plain URL pattern (`*` and `^` are wildcards, min. 4 literal characters)
 *  - `@@||host^`, `@@||host/p^`   exceptions
 *  - `$third-party` / `$3p`       the only supported option (case-insensitive)
 *  - `##.selector`, `domain.com##.selector`   CSS cosmetic rules (standard CSS only)
 *  - `app:com.pkg##text=A,B;id=pkg:id/x;desc=C;class=android.widget.Button;action=CLICK|SCROLL|DISMISS|DETECT`
 *
 * Everything else (regex rules, resource-type options, procedural cosmetic filters, scriptlets) is counted
 * as unsupported instead of being silently pretended to work.
 */
class RuleSetBuilder {
    private val blockHosts = HashSet<String>()
    private val blockHostsThirdParty = HashSet<String>()
    private val allowHosts = HashSet<String>()
    private val allowHostsThirdParty = HashSet<String>()
    private val urlRules = ArrayList<UrlRule>()
    private val allowUrlRules = ArrayList<UrlRule>()
    private val cosmeticGlobal = LinkedHashSet<String>()
    private val cosmeticByDomain = HashMap<String, LinkedHashSet<String>>()
    private val nodeRules = HashMap<String, MutableList<NodeRule>>()

    private var total = 0
    private var network = 0
    private var cosmetic = 0
    private var node = 0
    private var unsupported = 0

    fun add(raw: String) {
        val line = raw.trim()
        if (line.isEmpty() || line.startsWith("!") || line.startsWith("[")) return
        total++
        if (line.startsWith("app:")) {
            addNodeRule(line)
            return
        }
        if (line.contains("#?#") || line.contains("#\$#") || line.contains("#%#") || line.contains("#@#")) {
            unsupported++
            return
        }
        val cos = line.indexOf("##")
        if (cos >= 0) {
            addCosmetic(line.substring(0, cos), line.substring(cos + 2))
            return
        }
        addNetwork(line)
    }

    fun build(): RuleSet = RuleSet(
        blockHosts.toSet(),
        blockHostsThirdParty.toSet(),
        allowHosts.toSet(),
        allowHostsThirdParty.toSet(),
        urlRules.toList(),
        allowUrlRules.toList(),
        cosmeticGlobal.toList(),
        cosmeticByDomain.mapValues { it.value.toList() },
        nodeRules.mapValues { it.value.toList() },
        ParseStats(total, network, cosmetic, node, unsupported)
    )

    private val proceduralMarkers = listOf(
        ":has-text(", ":-abp-", ":xpath(", ":matches-css", ":contains(", ":nth-ancestor",
        ":upward(", ":remove(", ":style(", ":min-text-length(", ":watch-attr("
    )

    private fun addCosmetic(domains: String, selectorRaw: String) {
        val selector = selectorRaw.trim()
        if (selector.isEmpty() || proceduralMarkers.any { selector.contains(it) } || selector.contains('{') || selector.contains('}')) {
            unsupported++
            return
        }
        if (domains.isBlank()) {
            cosmeticGlobal.add(selector)
            cosmetic++
            return
        }
        val positive = domains.split(',').map { it.trim().lowercase() }.filter { it.isNotEmpty() && !it.startsWith("~") }
        if (positive.isEmpty()) {
            unsupported++
            return
        }
        for (d in positive) cosmeticByDomain.getOrPut(d) { LinkedHashSet() }.add(selector)
        cosmetic++
    }

    private fun addNetwork(line: String) {
        var l = line
        var exception = false
        if (l.startsWith("@@")) {
            exception = true
            l = l.substring(2)
        }
        var thirdParty = false
        val dollar = l.lastIndexOf('$')
        if (dollar >= 0) {
            val opts = l.substring(dollar + 1).split(',').map { it.trim().lowercase() }
            if (opts.isNotEmpty() && opts.all { it == "third-party" || it == "3p" }) {
                thirdParty = true
                l = l.substring(0, dollar)
            } else {
                unsupported++
                return
            }
        }
        if (l.length >= 2 && l.startsWith("/") && l.endsWith("/")) {
            unsupported++ // regex rule
            return
        }
        if (l.startsWith("||")) {
            val rest = l.substring(2)
            var hostEnd = rest.length
            for (i in rest.indices) {
                val c = rest[i]
                if (c == '^' || c == '/' || c == '*' || c == ':' || c == '?') {
                    hostEnd = i
                    break
                }
            }
            val host = rest.substring(0, hostEnd).lowercase()
            val tail = rest.substring(hostEnd).trimEnd('|')
            if (host.isEmpty() || !host.contains('.')) {
                unsupported++
                return
            }
            if (tail.isEmpty() || tail == "^") {
                when {
                    exception && thirdParty -> allowHostsThirdParty.add(host)
                    exception -> allowHosts.add(host)
                    thirdParty -> blockHostsThirdParty.add(host)
                    else -> blockHosts.add(host)
                }
                network++
                return
            }
            val rule = UrlRule(host, tail, thirdParty)
            if (!rule.isUsable) {
                unsupported++
                return
            }
            (if (exception) allowUrlRules else urlRules).add(rule)
            network++
            return
        }
        val pattern = l.trim('|')
        if (pattern.replace("*", "").replace("^", "").length < 4) {
            unsupported++ // too broad to be safe
            return
        }
        val rule = UrlRule(null, pattern, thirdParty)
        if (!rule.isUsable) {
            unsupported++
            return
        }
        (if (exception) allowUrlRules else urlRules).add(rule)
        network++
    }

    private fun addNodeRule(line: String) {
        val idx = line.indexOf("##")
        if (idx < 0) {
            unsupported++
            return
        }
        val pkg = line.substring(4, idx).trim()
        if (pkg.isEmpty() || (pkg != "*" && !pkg.contains('.'))) {
            unsupported++
            return
        }
        val ids = ArrayList<String>()
        val texts = ArrayList<String>()
        val descs = ArrayList<String>()
        var cls: String? = null
        var action = NodeAction.DETECT
        var bad = false
        for (seg in line.substring(idx + 2).split(';')) {
            val eq = seg.indexOf('=')
            if (eq < 0) continue
            val k = seg.substring(0, eq).trim().lowercase()
            val v = seg.substring(eq + 1).trim()
            fun list() = v.split(',').map { it.trim() }.filter { it.isNotEmpty() }
            when (k) {
                "id" -> ids.addAll(list())
                "text" -> texts.addAll(list())
                "desc" -> descs.addAll(list())
                "class" -> cls = v.ifEmpty { null }
                "action" -> action = when (v.uppercase()) {
                    "DETECT" -> NodeAction.DETECT
                    "CLICK" -> NodeAction.CLICK
                    "SCROLL" -> NodeAction.SCROLL
                    "DISMISS" -> NodeAction.DISMISS
                    else -> {
                        bad = true
                        NodeAction.DETECT
                    }
                }
                else -> bad = true
            }
        }
        if (bad || (ids.isEmpty() && texts.isEmpty() && descs.isEmpty())) {
            unsupported++
            return
        }
        nodeRules.getOrPut(pkg) { ArrayList() }.add(NodeRule(pkg, ids, texts, descs, cls, action, line))
        node++
    }
}
