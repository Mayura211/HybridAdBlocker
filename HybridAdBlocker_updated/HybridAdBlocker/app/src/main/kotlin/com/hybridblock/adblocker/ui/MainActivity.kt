package com.hybridblock.adblocker.ui

import android.animation.ArgbEvaluator
import android.animation.ValueAnimator
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.text.format.DateFormat
import android.view.View
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import com.hybridblock.adblocker.R
import com.hybridblock.adblocker.core.AppSettings
import com.hybridblock.adblocker.core.Protection
import com.hybridblock.adblocker.core.RuleRepository
import com.hybridblock.adblocker.core.StateBus
import com.hybridblock.adblocker.core.Stats
import com.hybridblock.adblocker.core.Status
import java.text.NumberFormat
import java.util.Date

class MainActivity : AppCompatActivity() {

    private lateinit var cardMaster: MaterialCardView
    private lateinit var masterSwitch: MaterialSwitch
    private lateinit var statusTitle: TextView
    private lateinit var statusDetail: TextView
    private lateinit var switchA11y: MaterialSwitch
    private lateinit var switchBrowser: MaterialSwitch
    private lateinit var switchAggressive: MaterialSwitch
    private lateinit var a11yState: TextView
    private lateinit var browserState: TextView
    private lateinit var engineState: TextView
    private lateinit var errorText: TextView
    private lateinit var activityLog: TextView

    private var syncing = false
    private var lastCardColor: Int? = null
    private val listener = Runnable { render() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        findViewById<View>(R.id.root).applySystemBarInsets()

        cardMaster = findViewById(R.id.card_master)
        masterSwitch = findViewById(R.id.master_switch)
        statusTitle = findViewById(R.id.status_title)
        statusDetail = findViewById(R.id.status_detail)
        switchA11y = findViewById(R.id.switch_a11y)
        switchBrowser = findViewById(R.id.switch_browser)
        switchAggressive = findViewById(R.id.switch_aggressive)
        a11yState = findViewById(R.id.a11y_state)
        browserState = findViewById(R.id.browser_state)
        engineState = findViewById(R.id.engine_state)
        errorText = findViewById(R.id.error_text)
        activityLog = findViewById(R.id.activity_log)

        masterSwitch.setOnCheckedChangeListener { _, checked ->
            if (syncing) return@setOnCheckedChangeListener
            AppSettings.masterEnabled = checked
            if (checked && AppSettings.accessibilityModule && !Protection.a11yPermissionGranted(this)) showPermissionDialog()
        }
        switchA11y.setOnCheckedChangeListener { _, checked ->
            if (syncing) return@setOnCheckedChangeListener
            AppSettings.accessibilityModule = checked
            if (checked && AppSettings.masterEnabled && !Protection.a11yPermissionGranted(this)) showPermissionDialog()
        }
        switchBrowser.setOnCheckedChangeListener { _, checked ->
            if (!syncing) AppSettings.browserModule = checked
        }
        switchAggressive.setOnCheckedChangeListener { _, checked ->
            if (!syncing) AppSettings.aggressiveMode = checked
        }

        findViewById<MaterialButton>(R.id.btn_a11y_settings).setOnClickListener { showPermissionDialog() }
        findViewById<MaterialButton>(R.id.btn_open_browser).setOnClickListener {
            startActivity(Intent(this, BrowserActivity::class.java))
        }
        findViewById<MaterialButton>(R.id.btn_filters).setOnClickListener {
            startActivity(Intent(this, FiltersActivity::class.java))
        }
        findViewById<MaterialButton>(R.id.btn_reset).setOnClickListener {
            MaterialAlertDialogBuilder(this)
                .setTitle(R.string.reset_title)
                .setMessage(R.string.reset_message)
                .setPositiveButton(R.string.reset_confirm) { _, _ ->
                    Stats.reset()
                    render()
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }
        findViewById<MaterialButton>(R.id.btn_about).setOnClickListener {
            MaterialAlertDialogBuilder(this)
                .setTitle(R.string.about_title)
                .setMessage(R.string.about_message)
                .setPositiveButton(android.R.string.ok, null)
                .show()
        }
    }

    override fun onStart() {
        super.onStart()
        StateBus.add(listener)
        render()
    }

    override fun onResume() {
        super.onResume()
        render() // permission may have changed in system settings
    }

    override fun onStop() {
        StateBus.remove(listener)
        super.onStop()
    }

    private fun showPermissionDialog() {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.perm_title)
            .setMessage(R.string.perm_message)
            .setPositiveButton(R.string.perm_open) { _, _ ->
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }
            .setNeutralButton(R.string.perm_app_info) { _, _ ->
                startActivity(
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))
                )
            }
            .setNegativeButton(R.string.perm_not_now, null)
            .show()
    }

    private fun render() {
        val snap = Protection.snapshot(this)
        val nf = NumberFormat.getIntegerInstance()

        syncing = true
        masterSwitch.isChecked = snap.master
        switchA11y.isChecked = AppSettings.accessibilityModule
        switchBrowser.isChecked = AppSettings.browserModule
        switchAggressive.isChecked = AppSettings.aggressiveMode
        syncing = false

        statusTitle.setText(
            when (snap.status) {
                Status.OFF -> R.string.status_off
                Status.ACTIVE -> R.string.status_on
                Status.PARTIAL -> R.string.status_partial
                Status.NOTHING_ENABLED -> R.string.status_none
            }
        )
        val problems = snap.modules.filter { it.enabled && !it.running }.joinToString("\n") { "${it.title}: ${it.detail}" }
        statusDetail.text = when (snap.status) {
            Status.OFF -> getString(R.string.status_off_detail)
            Status.ACTIVE -> getString(R.string.status_on_detail)
            Status.PARTIAL -> problems
            Status.NOTHING_ENABLED -> getString(R.string.status_none_detail)
        }

        val attr = when (snap.status) {
            Status.ACTIVE -> com.google.android.material.R.attr.colorPrimaryContainer
            Status.PARTIAL, Status.NOTHING_ENABLED -> com.google.android.material.R.attr.colorTertiaryContainer
            Status.OFF -> com.google.android.material.R.attr.colorSurfaceVariant
        }
        animateCard(MaterialColors.getColor(cardMaster, attr))

        val a = snap.modules.first { it.key == "a11y" }
        val b = snap.modules.first { it.key == "browser" }
        a11yState.text = getString(
            R.string.module_state,
            if (snap.a11yPermission) getString(R.string.perm_granted) else getString(R.string.perm_missing),
            a.detail
        )
        browserState.text = b.detail
        val rs = RuleRepository.current
        engineState.text = if (rs == null) {
            getString(R.string.engine_loading)
        } else {
            val s = rs.stats
            getString(R.string.engine_ready, nf.format(s.networkRules), nf.format(s.cosmeticRules), nf.format(s.nodeRules), nf.format(s.unsupported))
        }
        val err = StateBus.lastError
        errorText.visibility = if (err == null) View.GONE else View.VISIBLE
        errorText.text = err

        findViewById<TextView>(R.id.stat_detected).text = nf.format(Stats.totalDetected)
        findViewById<TextView>(R.id.stat_hidden).text = nf.format(Stats.totalHidden)
        findViewById<TextView>(R.id.stat_breakdown).text = getString(
            R.string.stat_breakdown,
            nf.format(Stats.get(Stats.A_HID)), nf.format(Stats.get(Stats.A_DET)),
            nf.format(Stats.get(Stats.W_REQ)), nf.format(Stats.get(Stats.W_EL)),
            nf.format(Stats.get(Stats.A_UNV))
        )

        val events = Stats.recent(8)
        activityLog.text = if (events.isEmpty()) {
            getString(R.string.no_activity)
        } else {
            val fmt = DateFormat.getTimeFormat(this)
            events.joinToString("\n") { "${fmt.format(Date(it.time))}  ${it.module}: ${it.text}" }
        }
    }

    private fun animateCard(target: Int) {
        val from = lastCardColor
        lastCardColor = target
        if (from == null || from == target) {
            cardMaster.setCardBackgroundColor(target)
            return
        }
        ValueAnimator.ofObject(ArgbEvaluator(), from, target).apply {
            duration = 300
            addUpdateListener { cardMaster.setCardBackgroundColor(it.animatedValue as Int) }
            start()
        }
    }
}
