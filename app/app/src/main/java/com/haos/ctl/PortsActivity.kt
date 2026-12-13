package com.haos.ctl

import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.materialswitch.MaterialSwitch
import org.json.JSONArray
import org.json.JSONObject

/**
 * Standalone port-forward editor: read-only until "编辑" is tapped, merges
 * latest config from disk before writing, validates duplicates immediately,
 * and properly surfaces busy-action feedback.
 */
class PortsActivity : BaseActivity() {

    private data class PortRow(var proto: String, var host: Int, var guest: Int, var enabled: Boolean)

    private lateinit var llPorts: LinearLayout
    private lateinit var tvPortsSummary: TextView
    private lateinit var tvMsg: TextView
    private lateinit var btnEdit: MaterialButton
    private lateinit var btnAddPort: MaterialButton
    private lateinit var llEditActions: LinearLayout

    private var cfg: JSONObject? = null
    private val ports = mutableListOf<PortRow>()
    private var editing = false
    private var dirty = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_ports)

        llPorts = findViewById(R.id.llPorts)
        tvPortsSummary = findViewById(R.id.tvPortsSummary)
        tvMsg = findViewById(R.id.tvMsg)
        btnEdit = findViewById(R.id.btnEdit)
        btnAddPort = findViewById(R.id.btnAddPort)
        llEditActions = findViewById(R.id.llEditActions)

        findViewById<View>(R.id.btnBack).setOnClickListener { onBackPressedDispatcher.onBackPressed() }
        btnEdit.setOnClickListener { enterEdit() }
        btnAddPort.setOnClickListener { addPort() }
        findViewById<View>(R.id.btnCancel).setOnClickListener { cancelEdit() }
        findViewById<View>(R.id.btnSave).setOnClickListener { save() }

        loadConfig()
    }

    private fun loadConfig() {
        tvMsg.text = getString(R.string.set_msg_loading_cfg)
        Actions.read("ports-get", { HaosCtl.configGet() }) { r ->
            if (isFinishing || isDestroyed) return@read
            if (!r.ok) {
                tvMsg.text = getString(R.string.set_msg_load_failed, r.code, r.text())
                return@read
            }
            val o = runCatching { JSONObject(r.out) }.getOrNull()
            if (o == null) {
                tvMsg.text = getString(R.string.set_msg_json_invalid)
                return@read
            }
            cfg = o
            ports.clear()
            val arr = o.optJSONArray("ports") ?: JSONArray()
            for (i in 0 until arr.length()) {
                val p = arr.optJSONObject(i) ?: continue
                ports.add(
                    PortRow(
                        p.optString("proto", "tcp"),
                        p.optInt("host", 0),
                        p.optInt("guest", 0),
                        p.optBoolean("enabled", true)
                    )
                )
            }
            editing = false
            dirty = false
            render()
            tvMsg.text = getString(R.string.ports_msg_readonly)
        }
    }

    private fun enterEdit() {
        editing = true
        dirty = false
        render()
        tvMsg.text = getString(R.string.ports_msg_editing)
    }

    private fun cancelEdit() {
        if (dirty) {
            alertDialogBuilder()
                .setTitle(getString(R.string.ports_discard_title))
                .setMessage(getString(R.string.ports_discard_msg))
                .setNegativeButton(getString(R.string.ports_discard_keep), null)
                .setPositiveButton(getString(R.string.ports_discard_btn)) { _, _ -> loadConfig() }
                .show()
        } else {
            loadConfig()
        }
    }

    private fun save() {
        val base = cfg ?: run {
            tvMsg.text = getString(R.string.ports_msg_not_loaded)
            return
        }
        if (!dirty) {
            tvMsg.text = getString(R.string.ports_msg_no_changes)
            return
        }
        val arr = JSONArray()
        for (p in ports) {
            arr.put(
                JSONObject()
                    .put("proto", p.proto)
                    .put("host", p.host)
                    .put("guest", p.guest)
                    .put("enabled", p.enabled)
            )
        }
        val fallbackJson = base.toString()
        val started = Actions.run("ports-save", {
            // Re-read latest config from disk so other settings changed concurrently are preserved
            val latest = HaosCtl.configGet()
            val target = if (latest.ok) {
                runCatching { JSONObject(latest.out) }.getOrElse { JSONObject(fallbackJson) }
            } else {
                JSONObject(fallbackJson)
            }
            target.put("ports", arr)
            HaosCtl.configSet(target.toString())
        }) { r ->
            if (isFinishing || isDestroyed) return@run
            if (r.ok) {
                dirty = false
                editing = false
                loadConfig()
                tvMsg.text = getString(R.string.ports_msg_saved)
            } else {
                tvMsg.text = getString(R.string.ports_msg_save_failed, r.code, r.text())
            }
        }
        if (!started) {
            tvMsg.text = getString(R.string.common_busy_retry)
        } else {
            tvMsg.text = getString(R.string.ports_msg_saving)
        }
    }

    private fun render() {
        llPorts.removeAllViews()
        tvPortsSummary.text = getString(R.string.ports_summary_fmt, ports.size, ports.count { it.enabled })
        if (ports.isEmpty()) {
            llPorts.addView(TextView(this).apply {
                text = getString(R.string.ports_empty)
                setTextColor(color(R.color.text_secondary))
                setPadding(0, dp(6), 0, dp(6))
                TypographyApplier.styleText(this, weight = 400, baseSp = 13f)
            })
        }
        ports.forEachIndexed { index, p ->
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(14), dp(12), dp(14), dp(12))
                background = themeDrawable(R.drawable.bg_card)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(10) }
            }

            val top = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val left = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            left.addView(TextView(this).apply {
                text = Labels.port(p.host).name
                setTextColor(color(R.color.text_primary))
                TypographyApplier.styleText(this, weight = 600, baseSp = 14.5f)
            })
            val detailRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(4), 0, 0)
            }
            detailRow.addView(TextView(this).apply {
                text = p.proto.uppercase()
                setTextColor(color(R.color.text_secondary))
                background = themeDrawable(R.drawable.bg_proto_badge)
                setPadding(dp(6), dp(1), dp(6), dp(1))
                TypographyApplier.styleText(this, weight = 500, baseSp = 11f, monospace = true)
            })
            detailRow.addView(TextView(this).apply {
                text = "${p.host} → ${p.guest}"
                setTextColor(color(R.color.text_secondary))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { marginStart = dp(8) }
                TypographyApplier.styleText(this, weight = 400, baseSp = 12.5f, monospace = false)
            })
            left.addView(detailRow)
            top.addView(left)

            if (!editing) {
                top.addView(TextView(this).apply {
                    text = getString(if (p.enabled) R.string.common_enabled else R.string.common_disabled)
                    setTextColor(color(if (p.enabled) R.color.ok else R.color.text_secondary))
                    setPadding(dp(10), dp(4), dp(10), dp(4))
                    background = themeDrawable(if (p.enabled) R.drawable.bg_pill_ok else R.drawable.bg_pill_idle)
                    TypographyApplier.styleText(this, weight = 600, baseSp = 12f)
                })
            } else {
                top.addView(TextView(this).apply {
                    text = getString(R.string.common_enable)
                    setTextColor(color(R.color.text_secondary))
                    setPadding(0, 0, dp(6), 0)
                    TypographyApplier.styleText(this, weight = 400, baseSp = 12f)
                })
                top.addView(MaterialSwitch(this).apply {
                    isChecked = p.enabled
                    setOnCheckedChangeListener { _, v ->
                        p.enabled = v
                        dirty = true
                    }
                })
            }
            card.addView(top)

            if (editing) {
                val bottom = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.END
                    setPadding(0, dp(6), 0, 0)
                }
                bottom.addView(TextView(this).apply {
                    text = getString(R.string.common_delete)
                    setTextColor(color(R.color.warn))
                    setPadding(dp(12), dp(4), dp(12), dp(4))
                    background = themeDrawable(R.drawable.bg_pill_bad)
                    TypographyApplier.styleText(this, weight = 500, baseSp = 12f)
                    setOnClickListener { confirmDelete(index, p) }
                })
                card.addView(bottom)
            }
            llPorts.addView(card)
        }

        btnEdit.visibility = if (editing) View.GONE else View.VISIBLE
        btnAddPort.visibility = if (editing) View.VISIBLE else View.GONE
        llEditActions.visibility = if (editing) View.VISIBLE else View.GONE
    }

    private fun confirmDelete(index: Int, p: PortRow) {
        alertDialogBuilder()
            .setTitle(getString(R.string.ports_del_title))
            .setMessage(getString(R.string.ports_del_msg, p.proto.uppercase(), p.host, p.guest))
            .setNegativeButton(getString(R.string.common_cancel), null)
            .setPositiveButton(getString(R.string.common_delete)) { _, _ ->
                if (index in ports.indices) {
                    ports.removeAt(index)
                    dirty = true
                    render()
                }
            }
            .show()
    }

    private fun addPort() {
        val dlgCtx = themedDialogContext()
        val v = layoutInflater.cloneInContext(dlgCtx).inflate(R.layout.dialog_add_port, null)
        val spProto = v.findViewById<Spinner>(R.id.spProto)
        val adapter = android.widget.ArrayAdapter(
            dlgCtx, android.R.layout.simple_spinner_item, listOf("tcp", "udp")
        )
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        spProto.adapter = adapter
        val etHost = v.findViewById<EditText>(R.id.etHost)
        val etGuest = v.findViewById<EditText>(R.id.etGuest)

        val dlg = alertDialogBuilder()
            .setTitle(getString(R.string.ports_add_title))
            .setMessage(getString(R.string.ports_add_msg))
            .setView(v)
            .setNegativeButton(getString(R.string.common_cancel), null)
            .setPositiveButton(getString(R.string.common_add), null)
            .create()
        dlg.setOnShowListener {
            dlg.getButton(android.content.DialogInterface.BUTTON_POSITIVE).setOnClickListener {
                val h = etHost.text.toString().trim().toIntOrNull()
                val g = etGuest.text.toString().trim().toIntOrNull()
                if (h == null || h !in 1..65535 || g == null || g !in 1..65535) {
                    Toast.makeText(this, getString(R.string.ports_err_range), Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                val proto = if (spProto.selectedItemPosition == 1) "udp" else "tcp"
                if (ports.any { it.proto == proto && it.host == h }) {
                    Toast.makeText(this, getString(R.string.ports_err_dup, proto, h), Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                ports.add(PortRow(proto, h, g, true))
                dirty = true
                render()
                dlg.dismiss()
            }
        }
        dlg.show()
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (editing) {
            cancelEdit()
        } else {
            super.onBackPressed()
        }
    }

    override fun onThemeUpdated(palette: ThemePalette) {
        if (cfg != null) render()
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
    private fun color(res: Int): Int = themeColor(res)
}
