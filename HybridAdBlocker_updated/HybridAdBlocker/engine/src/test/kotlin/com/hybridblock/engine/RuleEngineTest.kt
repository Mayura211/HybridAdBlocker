package com.hybridblock.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RuleEngineTest {

    private fun rules(vararg lines: String): RuleSet {
        val b = RuleSetBuilder()
        lines.forEach { b.add(it) }
        return b.build()
    }

    @Test
    fun hostRuleBlocksDomainAndSubdomainsOnly() {
        val rs = rules("||doubleclick.net^")
        assertTrue(rs.shouldBlockRequest("https://ad.doubleclick.net/x.js", "example.com"))
        assertTrue(rs.shouldBlockRequest("https://doubleclick.net/", "example.com"))
        assertFalse(rs.shouldBlockRequest("https://notdoubleclick.net/", "example.com"))
        assertFalse(rs.shouldBlockRequest("https://example.com/doubleclick.net", "example.com"))
    }

    @Test
    fun exceptionRulesWin() {
        val rs = rules("||example.com^", "@@||example.com/ok^")
        assertTrue(rs.shouldBlockRequest("https://example.com/banner.png", null))
        assertFalse(rs.shouldBlockRequest("https://example.com/ok/page.js", null))
    }

    @Test
    fun thirdPartyOptionOnlyBlocksThirdParty() {
        val rs = rules("||tracker.com^\$third-party")
        assertTrue(rs.shouldBlockRequest("https://tracker.com/p.gif", "news.org"))
        assertFalse(rs.shouldBlockRequest("https://tracker.com/p.gif", "tracker.com"))
        assertFalse(rs.shouldBlockRequest("https://cdn.tracker.com/p.gif", "www.tracker.com"))
    }

    @Test
    fun thirdPartyExceptionOnlyAllowsThirdParty() {
        val rs = rules("||cdn.example.com^", "@@||cdn.example.com^\$Third-Party")
        assertFalse(rs.shouldBlockRequest("https://cdn.example.com/lib.js", "news.org"))
        assertTrue(rs.shouldBlockRequest("https://cdn.example.com/lib.js", "example.com"))
    }

    @Test
    fun urlPatternsWithWildcards() {
        val rs = rules("/ads/banner*", "||cdn.site.com/promo/*.gif")
        assertTrue(rs.shouldBlockRequest("https://x.com/ads/banner1.png", "x.com"))
        assertFalse(rs.shouldBlockRequest("https://x.com/news/story", "x.com"))
        assertTrue(rs.shouldBlockRequest("https://cdn.site.com/promo/a/b.gif", "x.com"))
        assertFalse(rs.shouldBlockRequest("https://cdn.site.com/promo/a/b.png", "x.com"))
        assertFalse(rs.shouldBlockRequest("https://other.com/promo/a/b.gif", "x.com"))
    }

    @Test
    fun tooBroadPatternsAreRejected() {
        val rs = rules("/ad", "*")
        assertEquals(2, rs.stats.unsupported)
        assertFalse(rs.shouldBlockRequest("https://x.com/ad/1", "x.com"))
    }

    @Test
    fun cosmeticRulesApplyPerDomainAndGloballyWithoutDuplicates() {
        val rs = rules("##.ad-box", "example.com##.promo", "example.com##.ad-box", "~other.com##.neg")
        val onExample = rs.cosmeticSelectorsFor("WWW.EXAMPLE.COM")
        assertEquals(listOf(".ad-box", ".promo"), onExample)
        val elsewhere = rs.cosmeticSelectorsFor("news.org")
        assertEquals(listOf(".ad-box"), elsewhere)
        // a rule with only negative domains is not honoured, and says so
        assertEquals(1, rs.stats.unsupported)
    }

    @Test
    fun unsupportedSyntaxIsCountedNotFaked() {
        val rs = rules(
            "example.com#?#div:-abp-has(.x)",
            "example.com##div:has-text(Sponsored)",
            "/banner[0-9]+/",
            "||x.com^\$script",
            "! comment",
            "[Adblock Plus 2.0]"
        )
        assertEquals(4, rs.stats.unsupported)
        assertEquals(4, rs.stats.totalLines)
        assertEquals(0, rs.stats.networkRules + rs.stats.cosmeticRules)
    }

    @Test
    fun nodeRulesParseAndMatch() {
        val rs = rules(
            "app:com.google.android.youtube##text=Skip ads,Skip ad;action=CLICK",
            "app:*##text=Close ad;action=CLICK",
            "app:com.facebook.katana##text=Sponsored;action=SCROLL",
            "app:com.example.app##desc=sponsored post;class=android.view.View;action=DETECT"
        )
        assertEquals(4, rs.stats.nodeRules)
        val yt = rs.nodeRulesFor("com.google.android.youtube")
        assertEquals(2, yt.size)
        val skip = NodeInfoLite("com.google.android.youtube", null, "Skip ads", null, "android.widget.TextView")
        assertTrue(yt.any { it.matches(skip) && it.action == NodeAction.CLICK })
        val notSkip = NodeInfoLite("com.google.android.youtube", null, "Skipping stones", null, null)
        assertFalse(yt.any { it.matches(notSkip) })
        val fb = rs.nodeRulesFor("com.facebook.katana")
        assertTrue(fb.any { it.matches(NodeInfoLite("com.facebook.katana", null, "sponsored", null, null)) })
        // package-specific rule must not fire in another package
        assertFalse(rs.nodeRulesFor("com.other").any { it.action == NodeAction.SCROLL })
        // generic rule applies everywhere, matches content description too
        val close = NodeInfoLite("com.other", null, null, "Close Ad", null)
        assertTrue(rs.nodeRulesFor("com.other").any { it.matches(close) })
        // class filter prevents wrong widget class from matching
        val ex = rs.nodeRulesFor("com.example.app")
        assertTrue(ex.any { it.matches(NodeInfoLite("com.example.app", null, null, "This is a Sponsored Post", "android.view.View")) })
        assertFalse(ex.any { it.matches(NodeInfoLite("com.example.app", null, null, "This is a Sponsored Post", "android.widget.EditText")) })
    }

    @Test
    fun badNodeRulesAreUnsupported() {
        val rs = rules("app:com.x##action=CLICK", "app:com.x##text=A;action=EXPLODE", "app:##text=A", "app:youtube##text=Skip")
        assertEquals(4, rs.stats.unsupported)
        assertEquals(0, rs.stats.nodeRules)
    }

    @Test
    fun urlHelpers() {
        assertEquals("a.b.com", hostOf("https://user:pw@A.b.com:8443/x?y#z"))
        assertEquals(null, hostOf("data:text/plain,hi"))
        assertEquals("b.co.uk", registrableDomain("a.b.co.uk"))
        assertTrue(sameSite("cdn.example.com", "www.example.com"))
        assertFalse(sameSite("example.com", "example.org"))
    }
}
