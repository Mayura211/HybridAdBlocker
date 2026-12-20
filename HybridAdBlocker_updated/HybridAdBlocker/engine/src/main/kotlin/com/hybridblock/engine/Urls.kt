package com.hybridblock.engine

private val SECOND_LEVEL = setOf("co", "com", "org", "net", "gov", "edu", "ac")

/** Extracts the lower-case host from an absolute URL, or null when there is none. */
fun hostOf(url: String): String? {
    val s = url.indexOf("://")
    if (s < 0) return null
    val start = s + 3
    var end = url.length
    for (j in start until url.length) {
        val c = url[j]
        if (c == '/' || c == '?' || c == '#') {
            end = j
            break
        }
    }
    var authority = url.substring(start, end)
    val at = authority.lastIndexOf('@')
    if (at >= 0) authority = authority.substring(at + 1)
    val colon = authority.lastIndexOf(':')
    if (colon >= 0 && !authority.endsWith("]")) authority = authority.substring(0, colon)
    val host = authority.lowercase().trimEnd('.')
    return host.ifEmpty { null }
}

/** Approximation of the registrable domain (no public-suffix list, to stay small). */
fun registrableDomain(host: String): String {
    val parts = host.split('.')
    if (parts.size <= 2) return host
    val last = parts[parts.size - 1]
    val second = parts[parts.size - 2]
    return if (last.length == 2 && second in SECOND_LEVEL) {
        parts.takeLast(3).joinToString(".")
    } else {
        parts.takeLast(2).joinToString(".")
    }
}

fun sameSite(a: String, b: String): Boolean = registrableDomain(a) == registrableDomain(b)
