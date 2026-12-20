package com.hybridblock.adblocker.core

import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import android.service.quicksettings.TileService
import com.hybridblock.adblocker.service.AdAccessibilityService
import com.hybridblock.adblocker.tile.ProtectionTileService

enum class Status { OFF, ACTIVE, PARTIAL, NOTHING_ENABLED }

class ModuleState(val key: String, val title: String, val enabled: Boolean, val running: Boolean, val detail: String)

class Snapshot(val master: Boolean, val status: Status, val modules: List<ModuleState>, val a11yPermission: Boolean)

/** Computes what is REALLY running, so the UI never claims more than is true. */
object Protection {
    fun a11yActive(): Boolean = AppSettings.masterEnabled && AppSettings.accessibilityModule
    fun browserActive(): Boolean = AppSettings.masterEnabled && AppSettings.browserModule

    fun a11yPermissionGranted(ctx: Context): Boolean {
        val enabled = Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
        val me = ComponentName(ctx, AdAccessibilityService::class.java)
        return enabled.split(':').any { ComponentName.unflattenFromString(it) == me }
    }

    /** Asks Android to refresh the Quick Settings tile when settings or service state change. */
    fun requestTileUpdate(ctx: Context) {
        try {
            TileService.requestListeningState(
                ctx.applicationContext,
                ComponentName(ctx.applicationContext, ProtectionTileService::class.java)
            )
        } catch (t: Throwable) {
            // Safe to ignore on devices that disallow tile refresh outside active shade
        }
    }

    fun snapshot(ctx: Context): Snapshot {
        val master = AppSettings.masterEnabled
        val permission = a11yPermissionGranted(ctx)
        val rs = RuleRepository.current
        val rulesReady = rs != null
        val hasNodeRules = rs != null && rs.stats.nodeRules > 0
        val hasBrowserRules = rs != null && (rs.stats.networkRules > 0 || rs.stats.cosmeticRules > 0)

        val a11yEnabled = master && AppSettings.accessibilityModule
        val a11yRunning = a11yEnabled && permission && AdAccessibilityService.connected && rulesReady && hasNodeRules
        val a11yDetail = when {
            !master -> "Off"
            !AppSettings.accessibilityModule -> "Module switched off"
            !permission -> "Accessibility permission needed"
            !AdAccessibilityService.connected -> "Service not running yet"
            !rulesReady -> "Loading filter rules"
            !hasNodeRules -> "No active app rules loaded"
            else -> "Watching apps for ad labels"
        }

        val browserEnabled = master && AppSettings.browserModule
        val browserRunning = browserEnabled && rulesReady && hasBrowserRules
        val browserDetail = when {
            !master -> "Off"
            !AppSettings.browserModule -> "Module switched off"
            !rulesReady -> "Loading filter rules"
            !hasBrowserRules -> "No active browser rules loaded"
            else -> "Filtering in the built-in browser"
        }

        val modules = listOf(
            ModuleState("a11y", "Accessibility detection", a11yEnabled, a11yRunning, a11yDetail),
            ModuleState("browser", "Browser filtering", browserEnabled, browserRunning, browserDetail)
        )
        val enabledModules = modules.filter { it.enabled }
        val status = when {
            !master -> Status.OFF
            enabledModules.isEmpty() -> Status.NOTHING_ENABLED
            enabledModules.all { it.running } -> Status.ACTIVE
            else -> Status.PARTIAL
        }
        return Snapshot(master, status, modules, permission)
    }
}
