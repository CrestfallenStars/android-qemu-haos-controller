package com.haos.ctl

import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject

/**
 * Standalone port-forward editor: the list is read-only until "编辑" is tapped,
 * so the delete controls cannot be hit by accident.
 */
class PortsActivity : BaseActivity() {

    private data class PortRow(var proto: String, var host: Int, var guest: Int, var enabled: Boolean)

    private lateinit var llPorts: LinearLayout
    private lateinit var tvPortsSummary: TextView
    private lateinit var tvMsg: TextView
    private lateinit var btnEdit: Button
    private lateinit var btnAddPort: Button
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

        findViewById<View>(R.id.btnBack).setOnClickListener { onBackPressed() }
        btnEdit.setOnClickListener { enterEdit() }
        btnAddPort.setOnClickListener { addPort() }
        findViewById<Button>(R.id.btnCancel).setOnClickListener { cancelEdit() }
        findViewById<Button>(R.id.btnSave).setOnClickListener { save() }

        loadConfig()
    }

    private fun loadConfig() {
        tvMsg.text = "读取配置…"
        Actions.read("读取端口配置", { HaosCtl.configGet() }) { r ->
            if (isFinishing || isDestroyed) return@read
            if (!r.ok) {
                tvMsg.text = "读取配置失败 rc=${r.code}\n" + r.text()
                return@read
            }
            val o = try {
                JSONObject(r.out)
            } catch (e: Exception) {
                null
            }
            if (o == null) {
                tvMsg.text = "配置 JSON 解析失败"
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
            tvMsg.text = "点击右上角「编辑」可添加、启停或删除端口。修改后点「保存到配置」才写入。"
        }
    }

    private fun enterEdit() {
        editing = true
        dirty = false
        render()
        tvMsg.text = "编辑模式：修改端口后点「保存到配置」生效；点「取消」放弃修改。"
    }

    private fun cancelEdit() {
        if (dirty) {
            AlertDialog.Builder(this)
                .setTitle("放弃修改")
                .setMessage("确定放弃当前未保存的端口修改？")
                .setNegativeButton("继续编辑", null)
                .setPositiveButton("放弃") { _, _ -> loadConfig() }
                .show()
        } else {
            loadConfig()
        }
    }

    private fun save() {
        val o = cfg ?: run {
            tvMsg.text = "配置尚未加载，无法保存"
            return
        }
        if (!dirty) {
            tvMsg.text = "没有修改需要保存"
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
        o.put("ports", arr)
        Actions.run("保存端口转发", { HaosCtl.configSet(o.toString()) }) { r ->
            if (isFinishing || isDestroyed) return@run
            if (r.ok) {
                dirty = false
                editing = false
                render()
                tvMsg.text = "已保存到 app.config.json；重启 QEMU 后生效。"
            } else {
                tvMsg.text = "保存失败 rc=${r.code}\n" + r.text()
            }
        }
    }

    private fun render() {
        llPorts.removeAllViews()
        tvPortsSummary.text = "共 ${ports.size} 条，${ports.count { it.enabled }} 条启用"
        if (ports.isEmpty()) {
            llPorts.addView(TextView(this).apply {
                text = "（无）"
                textSize = 13f
                setTextColor(color(R.color.text_secondary))
                setPadding(0, dp(6), 0, dp(6))
            })
        }
        ports.forEachIndexed { index, p ->
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), dp(10), dp(12), dp(10))
                background = ContextCompat.getDrawable(this@PortsActivity, R.drawable.bg_row)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(8) }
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
                setTextAppearance(this@PortsActivity, R.style.TextWeightSemiBold)
                textSize = 14f
                setTextColor(color(R.color.text_primary))
            })
            left.addView(TextView(this).apply {
                text = "${p.proto}  ${p.host} → ${p.guest}"
                textSize = 12f
                setTextColor(color(R.color.text_secondary))
                setPadding(0, dp(2), 0, 0)
            })
            top.addView(left)

            if (!editing) {
                top.addView(TextView(this).apply {
                    text = if (p.enabled) "启用" else "停用"
                    setTextAppearance(this@PortsActivity, R.style.PillText)
                    setTextColor(color(if (p.enabled) R.color.ok else R.color.text_secondary))
                    setPadding(dp(12), dp(4), dp(12), dp(4))
                    setBackgroundResource(if (p.enabled) R.drawable.bg_pill_ok else R.drawable.bg_pill_idle)
                })
            } else {
                top.addView(TextView(this).apply {
                    text = "启用"
                    textSize = 11f
                    setTextColor(color(R.color.text_secondary))
                    setPadding(0, 0, dp(6), 0)
                })
                top.addView(Switch(this).apply {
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
                    text = "删除"
                    setTextAppearance(this@PortsActivity, R.style.PillText)
                    setTextColor(color(R.color.warn))
                    setPadding(dp(12), dp(4), dp(12), dp(4))
                    setBackgroundResource(R.drawable.bg_pill_bad)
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
        AlertDialog.Builder(this)
            .setTitle("删除端口转发")
            .setMessage("${p.proto} ${p.host} → ${p.guest}\n\n只修改当前编辑中的列表，点「保存到配置」后才会写入。")
            .setNegativeButton("取消", null)
            .setPositiveButton("删除") { _, _ ->
                if (index in ports.indices) {
                    ports.removeAt(index)
                    dirty = true
                    render()
                }
            }
            .show()
    }

    private fun addPort() {
        val v = layoutInflater.inflate(R.layout.dialog_add_port, null)
        val spProto = v.findViewById<Spinner>(R.id.spProto)
        val adapter = android.widget.ArrayAdapter(
            this, android.R.layout.simple_spinner_item, listOf("tcp", "udp")
        )
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        spProto.adapter = adapter
        val etHost = v.findViewById<EditText>(R.id.etHost)
        val etGuest = v.findViewById<EditText>(R.id.etGuest)

        val dlg = AlertDialog.Builder(this)
            .setTitle("添加端口转发")
            .setMessage("宿主端口是手机侧监听端口；guest 端口是 HAOS 内部服务端口。")
            .setView(v)
            .setNegativeButton("取消", null)
            .setPositiveButton("添加", null)
            .create()
        dlg.setOnShowListener {
            dlg.getButton(android.content.DialogInterface.BUTTON_POSITIVE).setOnClickListener {
                val h = etHost.text.toString().trim().toIntOrNull()
                val g = etGuest.text.toString().trim().toIntOrNull()
                if (h == null || h !in 1..65535 || g == null || g !in 1..65535) {
                    Toast.makeText(this, "端口必须是 1–65535", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                val proto = if (spProto.selectedItemPosition == 1) "udp" else "tcp"
                ports.add(PortRow(proto, h, g, true))
                dirty = true
                render()
                dlg.dismiss()
            }
        }
        dlg.show()
    }

    override fun onBackPressed() {
        if (editing) {
            cancelEdit()
        } else {
            super.onBackPressed()
        }
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
    private fun color(res: Int): Int = ContextCompat.getColor(this, res)
}
