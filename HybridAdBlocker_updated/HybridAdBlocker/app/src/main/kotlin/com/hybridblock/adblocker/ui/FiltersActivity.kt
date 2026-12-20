package com.hybridblock.adblocker.ui

import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import com.hybridblock.adblocker.R
import com.hybridblock.adblocker.core.RuleRepository
import com.hybridblock.adblocker.core.StateBus

class FiltersActivity : AppCompatActivity() {
    private lateinit var container: LinearLayout
    private lateinit var summary: TextView
    private lateinit var userRules: EditText
    private val listener = Runnable { renderLists() }

    private val importLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) importList(uri)
    }
    private val exportLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri != null) {
            Thread {
                val err = RuleRepository.exportTo(uri)
                runOnUiThread { toast(err ?: getString(R.string.export_done)) }
            }.start()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_filters)
        findViewById<View>(R.id.root).applySystemBarInsets()
        container = findViewById(R.id.lists_container)
        summary = findViewById(R.id.rules_summary)
        userRules = findViewById(R.id.user_rules)
        userRules.setText(RuleRepository.userRules())

        findViewById<MaterialButton>(R.id.btn_import).setOnClickListener {
            importLauncher.launch(arrayOf("text/plain", "application/octet-stream", "*/*"))
        }
        findViewById<MaterialButton>(R.id.btn_export).setOnClickListener {
            exportLauncher.launch("adshield-filters.txt")
        }
        findViewById<MaterialButton>(R.id.btn_save_rules).setOnClickListener {
            RuleRepository.saveUserRules(userRules.text.toString())
            toast(getString(R.string.rules_saved))
        }
    }

    override fun onStart() {
        super.onStart()
        StateBus.add(listener)
        renderLists()
    }

    override fun onStop() {
        StateBus.remove(listener)
        super.onStop()
    }

    private fun importList(uri: Uri) {
        val name = try {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) it.getString(0) else null
            }
        } catch (t: Throwable) {
            null
        }
        Thread {
            val err = RuleRepository.importFrom(uri, name)
            runOnUiThread { toast(err ?: getString(R.string.import_done)) }
        }.start()
    }

    private fun renderLists() {
        container.removeAllViews()
        for (info in RuleRepository.lists()) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            }
            val sw = MaterialSwitch(this).apply {
                text = if (info.builtin) getString(R.string.list_builtin) else info.name
                isChecked = info.enabled
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                setOnCheckedChangeListener { _, on -> RuleRepository.setEnabled(info.name, on) }
            }
            row.addView(sw)
            if (!info.builtin) {
                row.addView(MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                    text = getString(R.string.delete)
                    setOnClickListener {
                        MaterialAlertDialogBuilder(this@FiltersActivity)
                            .setTitle(R.string.delete_list_title)
                            .setMessage(getString(R.string.delete_list_message, info.name))
                            .setPositiveButton(R.string.delete) { _, _ -> RuleRepository.delete(info.name) }
                            .setNegativeButton(android.R.string.cancel, null)
                            .show()
                    }
                })
            }
            container.addView(row)
        }
        val rs = RuleRepository.current
        summary.text = if (rs == null) {
            getString(R.string.engine_loading)
        } else {
            val s = rs.stats
            getString(R.string.rules_summary, s.totalLines, s.networkRules, s.cosmeticRules, s.nodeRules, s.unsupported)
        }
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
}
