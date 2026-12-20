package com.hybridblock.adblocker.service

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.hybridblock.adblocker.core.AppSettings
import com.hybridblock.adblocker.core.Protection
import com.hybridblock.adblocker.core.RuleRepository
import com.hybridblock.adblocker.core.StateBus
import com.hybridblock.adblocker.core.Stats
import com.hybridblock.engine.NodeAction
import com.hybridblock.engine.NodeInfoLite
import com.hybridblock.engine.NodeRule
import com.hybridblock.engine.RuleSet

/**
 * Accessibility-based ad detection.
 *
 * Cost control: events are coalesced (one scan per ~800 ms at most), only the active window is inspected, and
 * rules are evaluated with the system's own find-by-text / find-by-id searches instead of walking the whole tree.
 *
 * Safety:
 *  - Hidden/offscreen nodes are ignored so preloaded views do not cause false positives.
 *  - Editable inputs (search boxes, text fields) are never clicked or dismissed.
 *  - Click ancestor traversal stops before scrollable or oversized containers (prevents pausing video players).
 *  - Every intermediate parent AccessibilityNodeInfo is safely recycled for API < 33.
 *  - Pending verification nodes are tracked and recycled if the service unbinds/destroys mid-check.
 *
 * Honesty: "hidden" is only counted after the action was accepted AND a re-check shows the element is gone or no
 * longer visible. Otherwise the attempt is logged as unverified and not counted as hidden.
 */
class AdAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile
        var connected = false
            private set

        private const val SCAN_DELAY_MS = 800L
        private const val VERIFY_DELAY_MS = 700L
        private const val DEDUP_MS = 30_000L
        private const val MAX_CLICK_AREA_RATIO = 0.25f
    }

    private val handler = Handler(Looper.getMainLooper())
    private var scheduled = false
    private val pendingVerifyNodes = HashSet<AccessibilityNodeInfo>()

    private val seen = object : LinkedHashMap<String, Long>(64, 0.75f, false) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Long>?): Boolean = size > 200
    }

    private val scanRunnable = Runnable { scan() }

    override fun onServiceConnected() {
        super.onServiceConnected()
        connected = true
        Stats.log("Accessibility", if (Protection.a11yActive()) "Service connected (active)" else "Service connected (idle - protection is off)")
        StateBus.notifyChanged()
        Protection.requestTileUpdate(this)
    }

    override fun onUnbind(intent: Intent?): Boolean {
        connected = false
        clearPendingWork()
        StateBus.notifyChanged()
        Protection.requestTileUpdate(this)
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        connected = false
        clearPendingWork()
        StateBus.notifyChanged()
        Protection.requestTileUpdate(this)
        super.onDestroy()
    }

    override fun onInterrupt() {
        handler.removeCallbacks(scanRunnable)
        scheduled = false
    }

    private fun clearPendingWork() {
        handler.removeCallbacksAndMessages(null)
        scheduled = false
        val toRecycle = ArrayList(pendingVerifyNodes)
        pendingVerifyNodes.clear()
        for (n in toRecycle) recycleSafe(n)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val e = event ?: return
        if (!Protection.a11yActive()) return // master OFF or module OFF: do nothing at all
        val pkg = e.packageName?.toString() ?: return
        if (pkg == packageName || isIgnored(pkg)) return
        val rules = RuleRepository.current ?: return
        if (rules.nodeRulesFor(pkg).isEmpty()) return
        if (!scheduled) {
            scheduled = true
            handler.postDelayed(scanRunnable, SCAN_DELAY_MS)
        }
    }

    private fun isIgnored(pkg: String): Boolean =
        pkg == "android" ||
            pkg.startsWith("com.android.systemui") ||
            pkg.startsWith("com.android.settings") ||
            pkg.startsWith("com.android.phone") ||
            pkg.startsWith("com.android.dialer") ||
            pkg.startsWith("com.android.emergency") ||
            pkg.contains("packageinstaller") ||
            pkg.contains("permissioncontroller") ||
            pkg.contains("inputmethod") ||
            pkg.contains("launcher")

    private fun scan() {
        scheduled = false
        if (!Protection.a11yActive()) return
        val rules: RuleSet = RuleRepository.current ?: return
        val root = try {
            rootInActiveWindow
        } catch (t: Throwable) {
            null
        } ?: return
        try {
            val pkg = root.packageName?.toString() ?: return
            if (pkg == packageName || isIgnored(pkg)) return
            val nodeRules = rules.nodeRulesFor(pkg)
            if (nodeRules.isEmpty()) return
            val rootBounds = Rect()
            root.getBoundsInScreen(rootBounds)
            val rootArea = (rootBounds.width().toLong() * rootBounds.height().toLong()).coerceAtLeast(1L)
            for (rule in nodeRules) scanRule(root, rule, pkg, rootArea)
        } catch (t: Throwable) {
            StateBus.reportError("Accessibility scan failed: ${t.javaClass.simpleName}")
        } finally {
            recycleSafe(root)
        }
    }

    private fun scanRule(root: AccessibilityNodeInfo, rule: NodeRule, pkg: String, rootArea: Long) {
        val candidates = ArrayList<AccessibilityNodeInfo>()
        for (id in rule.viewIds) root.findAccessibilityNodeInfosByViewId(id)?.let { candidates.addAll(it) }
        for (t in rule.texts) root.findAccessibilityNodeInfosByText(t)?.let { candidates.addAll(it) }
        for (t in rule.descContains) root.findAccessibilityNodeInfosByText(t)?.let { candidates.addAll(it) }

        val handledKeys = HashSet<String>()
        for (node in candidates) {
            // Skip invisible/offscreen views to prevent false positives on preloaded items.
            val visible = try {
                node.isVisibleToUser
            } catch (t: Throwable) {
                false
            }
            val isPassword = try {
                node.isPassword
            } catch (t: Throwable) {
                false
            }
            if (!visible || isPassword) {
                recycleSafe(node)
                continue
            }

            val bounds = Rect()
            node.getBoundsInScreen(bounds)
            val lite = NodeInfoLite(
                node.packageName?.toString(),
                node.viewIdResourceName,
                node.text?.toString(),
                node.contentDescription?.toString(),
                node.className?.toString()
            )
            // Deduplicate overlapping nodes returned by multiple selectors in the same rule scan.
            val candidateKey = "${lite.viewId}|${lite.text}|${lite.contentDescription}|$bounds"
            if (!handledKeys.add(candidateKey) || !rule.matches(lite)) {
                recycleSafe(node)
                continue
            }
            handleMatch(node, rule, lite, pkg, bounds, rootArea)
        }
    }

    private fun handleMatch(
        node: AccessibilityNodeInfo,
        rule: NodeRule,
        lite: NodeInfoLite,
        pkg: String,
        bounds: Rect,
        rootArea: Long
    ) {
        val sig = "${rule.source}|${lite.viewId}|${lite.text}|${lite.contentDescription}|${bounds.width()}x${bounds.height()}"
        val now = System.currentTimeMillis()
        val last = seen[sig]
        if (last != null && now - last < DEDUP_MS) {
            recycleSafe(node)
            return
        }
        seen[sig] = now
        Stats.add(Stats.A_DET)

        val label = lite.text ?: lite.contentDescription ?: lite.viewId ?: "element"
        val isEditable = try {
            node.isEditable
        } catch (t: Throwable) {
            false
        }

        val performed: Boolean = try {
            when (rule.action) {
                NodeAction.DETECT -> false
                NodeAction.CLICK -> {
                    if (isEditable) false
                    else performOnAncestor(node, 5, skipRoot = false) { candidate ->
                        if (candidate.isScrollable) return@performOnAncestor AncestorDecision.STOP
                        if (candidate != node) {
                            val cb = Rect()
                            candidate.getBoundsInScreen(cb)
                            val area = cb.width().toLong() * cb.height().toLong()
                            if (area > rootArea * MAX_CLICK_AREA_RATIO) return@performOnAncestor AncestorDecision.STOP
                        }
                        if (candidate.isClickable && !candidate.isEditable) {
                            AncestorDecision.ACT(AccessibilityNodeInfo.ACTION_CLICK)
                        } else {
                            AncestorDecision.CONTINUE
                        }
                    }
                }
                NodeAction.SCROLL -> {
                    if (!AppSettings.aggressiveMode) false
                    else performOnAncestor(node, 10, skipRoot = true) { candidate ->
                        if (candidate.isScrollable) AncestorDecision.ACT(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
                        else AncestorDecision.CONTINUE
                    }
                }
                NodeAction.DISMISS -> {
                    if (isEditable) false
                    else performOnAncestor(node, 5, skipRoot = false) { candidate ->
                        if (candidate.actionList.any { it.id == AccessibilityNodeInfo.ACTION_DISMISS }) {
                            AncestorDecision.ACT(AccessibilityNodeInfo.ACTION_DISMISS)
                        } else {
                            AncestorDecision.CONTINUE
                        }
                    }
                }
            }
        } catch (t: Throwable) {
            false
        }

        if (!performed) {
            val why = when {
                isEditable && (rule.action == NodeAction.CLICK || rule.action == NodeAction.DISMISS) -> "skipped editable text field"
                rule.action == NodeAction.DETECT -> "detect-only rule"
                rule.action == NodeAction.SCROLL && !AppSettings.aggressiveMode -> "aggressive mode is off"
                else -> "no safe matching action accepted by the app"
            }
            Stats.log("Accessibility", "Detected \"$label\" in $pkg - not hidden ($why)")
            recycleSafe(node)
            return
        }

        // The action was dispatched. Only count it as hidden if a re-check shows it really worked.
        pendingVerifyNodes.add(node)
        val originalBounds = Rect(bounds)
        handler.postDelayed({
            pendingVerifyNodes.remove(node)
            if (!connected || !Protection.a11yActive()) {
                recycleSafe(node)
                return@postDelayed
            }
            val refreshed: Boolean = try {
                node.refresh()
            } catch (t: Throwable) {
                recycleSafe(node)
                Stats.add(Stats.A_UNV)
                Stats.log("Accessibility", "Sent ${rule.action.name.lowercase()} for \"$label\" in $pkg but could not verify it worked - not counted as hidden")
                return@postDelayed
            }
            val stillVisible: Boolean = if (!refreshed) {
                false // node is no longer present in the view hierarchy
            } else {
                try {
                    node.isVisibleToUser
                } catch (t: Throwable) {
                    recycleSafe(node)
                    Stats.add(Stats.A_UNV)
                    Stats.log("Accessibility", "Sent ${rule.action.name.lowercase()} for \"$label\" in $pkg but could not verify visibility - not counted as hidden")
                    return@postDelayed
                }
            }
            val scrolledOut: Boolean = refreshed && rule.action == NodeAction.SCROLL && try {
                val r = Rect()
                node.getBoundsInScreen(r)
                r != originalBounds && !stillVisible
            } catch (t: Throwable) {
                false
            }
            if (!stillVisible || scrolledOut) {
                Stats.add(Stats.A_HID)
                Stats.log("Accessibility", "Hidden (verified) \"$label\" in $pkg via ${rule.action.name.lowercase()}")
            } else {
                Stats.add(Stats.A_UNV)
                Stats.log("Accessibility", "Sent ${rule.action.name.lowercase()} for \"$label\" in $pkg but could not verify it worked - not counted as hidden")
            }
            recycleSafe(node)
        }, VERIFY_DELAY_MS)
    }

    private sealed class AncestorDecision {
        object CONTINUE : AncestorDecision()
        object STOP : AncestorDecision()
        class ACT(val actionId: Int) : AncestorDecision()
    }

    /**
     * Walks up the parent chain starting at [node] (or its parent when [skipRoot] is true),
     * safely recycling every intermediate parent node allocated during traversal.
     */
    private fun performOnAncestor(
        node: AccessibilityNodeInfo,
        maxDepth: Int,
        skipRoot: Boolean,
        decide: (AccessibilityNodeInfo) -> AncestorDecision
    ): Boolean {
        var current: AccessibilityNodeInfo? = if (skipRoot) node.parent else node
        var ownedCurrent = skipRoot
        try {
            repeat(maxDepth) {
                val target = current ?: return false
                when (val decision = decide(target)) {
                    is AncestorDecision.ACT -> return target.performAction(decision.actionId)
                    AncestorDecision.STOP -> return false
                    AncestorDecision.CONTINUE -> {
                        val next = target.parent
                        if (ownedCurrent) recycleSafe(target)
                        current = next
                        ownedCurrent = true
                    }
                }
            }
            return false
        } finally {
            val remaining = current
            if (ownedCurrent && remaining != null) recycleSafe(remaining)
        }
    }

    @Suppress("DEPRECATION")
    private fun recycleSafe(node: AccessibilityNodeInfo) {
        try {
            node.recycle() // no-op on Android 13+, needed on older versions
        } catch (t: Throwable) {
            // already recycled
        }
    }
}
