package com.haos.ctl

import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import org.json.JSONArray
import org.json.JSONObject

class SettingsFragment : Fragment() {

    private data class Choice(val label: String, val value: String)

    private lateinit var root: View
    private lateinit var tvMemValue: TextView
    private lateinit var tvSmpValue: TextView
    private lateinit var tvCpuValue: TextView
    private lateinit var tvIcountValue: TextView
    private lateinit var tvAccelValue: TextView
    private lateinit var tvSwapValue: TextView
    private lateinit var cbAutostart: CheckBox
    private lateinit var cbKeepAwake: CheckBox
    private lateinit var cbSshd: CheckBox
    private lateinit var cbResetTry: CheckBox
    private lateinit var tvPortsSummary: TextView
    private lateinit var tvSettingsMsg: TextView

    private var cfg: JSONObject? = null
    private var refreshPortsOnResume = false

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?
    ): View = inflater.inflate(R.layout.fragment_settings, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        root = view
        tvMemValue = view.findViewById(R.id.tvMemValue)
        tvSmpValue = view.findViewById(R.id.tvSmpValue)
        tvCpuValue = view.findViewById(R.id.tvCpuValue)
        tvIcountValue = view.findViewById(R.id.tvIcountValue)
        tvAccelValue = view.findViewById(R.id.tvAccelValue)
        tvSwapValue = view.findViewById(R.id.tvSwapValue)
        cbAutostart = view.findViewById(R.id.cbAutostart)
        cbKeepAwake = view.findViewById(R.id.cbKeepAwake)
        cbSshd = view.findViewById(R.id.cbSshd)
        cbResetTry = view.findViewById(R.id.cbResetTry)
        tvPortsSummary = view.findViewById(R.id.tvPortsSummary)
        tvSettingsMsg = view.findViewById(R.id.tvSettingsMsg)

        view.findViewById<Button>(R.id.btnResetDefaults).setOnClickListener { confirmResetDefaults() }
        view.findViewById<Button>(R.id.btnOpenPorts).setOnClickListener {
            refreshPortsOnResume = true
            startActivity(Intent(requireContext(), PortsActivity::class.java))
        }
        view.findViewById<Button>(R.id.btnOpenAdvanced).setOnClickListener {
            startActivity(Intent(requireContext(), AdvancedActivity::class.java))
        }
        view.findViewById<Button>(R.id.btnOpenAppearance).setOnClickListener {
            startActivity(Intent(requireContext(), AppearanceActivity::class.java))
        }
        view.findViewById<Button>(R.id.btnReload).setOnClickListener { loadConfig() }
        view.findViewById<Button>(R.id.btnSave).setOnClickListener { save(restart = false) }
        view.findViewById<Button>(R.id.btnSaveRestart).setOnClickListener { save(restart = true) }

        loadConfig()
    }

    override fun onResume() {
        super.onResume()
        if (refreshPortsOnResume) {
            refreshPortsOnResume = false
            refreshPortsSummary()
        }
    }

    // ---------------- config ----------------

    private fun loadConfig() {
        tvSettingsMsg.text = "读取配置中…"
        Actions.read("读取配置", { HaosCtl.configGet() }) { r ->
            if (!isAdded) return@read
            if (!r.ok) {
                tvSettingsMsg.text = "读取配置失败 rc=${r.code}\n" + r.text()
                return@read
            }
            val o = try {
                JSONObject(r.out)
            } catch (e: Exception) {
                null
            }
            if (o == null) {
                tvSettingsMsg.text = "配置 JSON 解析失败"
                return@read
            }
            cfg = o
            bindConfig(o)
            tvSettingsMsg.text = "已从 app.config.json 重新载入配置；未保存的修改已丢弃。"
        }
    }

    private fun refreshPortsSummary() {
        Actions.read("读取端口摘要", { HaosCtl.configGet() }) { r ->
            if (!isAdded) return@read
            if (!r.ok) return@read
            val o = try {
                JSONObject(r.out)
            } catch (e: Exception) {
                null
            }
            o?.let { updatePortsSummary(it) }
        }
    }

    private fun bindConfig(o: JSONObject) {
        bindRow(R.id.rowMem, R.id.tvMemValue, "内存（MB）", memChoices(),
            o.optInt("memory_mb", 2048).toString())
        bindRow(R.id.rowSmp, R.id.tvSmpValue, "vCPU 数量（smp）", smpChoices(),
            o.optInt("smp", 1).toString())
        bindRow(R.id.rowCpu, R.id.tvCpuValue, "CPU 型号", cpuChoices(),
            o.optString("cpu", "cortex-a76"))
        bindRow(R.id.rowSwap, R.id.tvSwapValue, "swap（MB）", swapChoices(),
            o.optInt("swap_mb", 2048).toString())
        bindRow(R.id.rowIcount, R.id.tvIcountValue, "icount（时间基准）", icountChoices(),
            o.optString("icount", "shift=3"))
        bindRow(R.id.rowAccel, R.id.tvAccelValue, "线程模型 / 加速", accelChoices(),
            o.optString("accel", "tcg,thread=single,tb-size=512"))

        cbAutostart.isChecked = o.optBoolean("autostart", true)
        cbKeepAwake.isChecked = o.optBoolean("keep_awake", true)
        cbSshd.isChecked = o.optBoolean("start_sshd", true)
        cbResetTry.isChecked = o.optBoolean("reset_a_try_on_start", true)

        updatePortsSummary(o)
    }

    private fun updatePortsSummary(o: JSONObject) {
        val arr = o.optJSONArray("ports") ?: JSONArray()
        var enabled = 0
        for (i in 0 until arr.length()) {
            if (arr.optJSONObject(i)?.optBoolean("enabled", true) == true) enabled++
        }
        tvPortsSummary.text = "共 ${arr.length()} 条，$enabled 条启用"
    }

    private fun confirmResetDefaults() {
        AlertDialog.Builder(requireContext())
            .setTitle("恢复默认运行参数")
            .setMessage(
                "将把运行参数恢复为推荐值：\n" +
                    "内存 2048 MB、vCPU 1、cortex-a76、icount shift=3、单线程、swap 2048 MB。\n\n" +
                    "端口、启动开关和其他设置不变；点「保存配置（不重启）」后生效。"
            )
            .setNegativeButton("取消", null)
            .setPositiveButton("恢复") { _, _ ->
                bindRow(R.id.rowMem, R.id.tvMemValue, "内存（MB）", memChoices(), "2048")
                bindRow(R.id.rowSmp, R.id.tvSmpValue, "vCPU 数量（smp）", smpChoices(), "1")
                bindRow(R.id.rowCpu, R.id.tvCpuValue, "CPU 型号", cpuChoices(), "cortex-a76")
                bindRow(R.id.rowSwap, R.id.tvSwapValue, "swap（MB）", swapChoices(), "2048")
                bindRow(R.id.rowIcount, R.id.tvIcountValue, "icount（时间基准）", icountChoices(), "shift=3")
                bindRow(R.id.rowAccel, R.id.tvAccelValue, "线程模型 / 加速", accelChoices(),
                    "tcg,thread=single,tb-size=512")
                tvSettingsMsg.text = "已恢复默认运行参数；点「保存配置（不重启）」后生效。"
            }
            .show()
    }

    private fun buildConfig(): JSONObject? {
        val o = cfg ?: run {
            tvSettingsMsg.text = "请先成功加载配置"
            return null
        }
        return try {
            o.put("memory_mb", valueOf(tvMemValue).toInt())
            o.put("smp", valueOf(tvSmpValue).toInt())
            o.put("cpu", valueOf(tvCpuValue))
            o.put("icount", valueOf(tvIcountValue))
            o.put("accel", valueOf(tvAccelValue))
            o.put("swap_mb", valueOf(tvSwapValue).toInt())
            o.put("autostart", cbAutostart.isChecked)
            o.put("keep_awake", cbKeepAwake.isChecked)
            o.put("start_sshd", cbSshd.isChecked)
            o.put("reset_a_try_on_start", cbResetTry.isChecked)
            o
        } catch (e: Exception) {
            tvSettingsMsg.text = "输入有误：${e.message}"
            null
        }
    }

    private fun save(restart: Boolean) {
        val o = buildConfig() ?: return
        if (!restart) {
            doSave(o, false)
            return
        }
        AlertDialog.Builder(requireContext())
            .setTitle("保存并重启 HAOS")
            .setMessage("HA 会立即下线，约 10–20 分钟后恢复。确定继续？")
            .setNegativeButton("取消", null)
            .setPositiveButton("保存并重启 HAOS") { _, _ -> doSave(o, true) }
            .show()
    }

    private fun doSave(o: JSONObject, restart: Boolean) {
        val label = if (restart) "保存并重启 HAOS" else "保存配置"
        val started = Actions.run(label, {
            // 端口可能在独立页面被改过：保存前用磁盘上的最新 ports，避免被旧 cfg 覆盖
            val latest = HaosCtl.configGet()
            if (latest.ok) {
                try {
                    JSONObject(latest.out).optJSONArray("ports")?.let { o.put("ports", it) }
                } catch (e: Exception) {
                    // 保留原值
                }
            }
            val r = HaosCtl.configSet(o.toString())
            if (!r.ok || !restart) r else HaosCtl.restart()
        }) { r ->
            if (!isAdded) return@run
            tvSettingsMsg.text = if (r.ok) {
                if (restart) {
                    "已保存到 app.config.json，并已请求重启 HAOS；HA 会在约 10–20 分钟后恢复。"
                } else {
                    "已保存到 app.config.json；重启 HAOS 后生效。"
                }
            } else {
                "$label 失败 rc=${r.code}\n" + r.text()
            }
            StatusStore.refresh()
        }
        if (!started) {
            tvSettingsMsg.text = "有操作正在执行，请稍候"
            return
        }
        tvSettingsMsg.text = "$label 执行中…"
    }

    // ---------------- 设置行（点击弹出选择框） ----------------

    private fun memChoices() = numbers(listOf(1024, 1536, 1792, 2048, 2560, 3072))
    private fun smpChoices() = numbers(listOf(1, 2, 3, 4))
    private fun cpuChoices() = listOf("cortex-a76", "cortex-a72", "cortex-a53").map { Choice(it, it) }
    private fun icountChoices() = listOf(
        Choice("关闭", ""),
        Choice("shift=2", "shift=2"),
        Choice("shift=3（推荐）", "shift=3"),
        Choice("shift=4", "shift=4")
    )
    private fun accelChoices() = listOf(
        Choice("单线程（推荐）", "tcg,thread=single,tb-size=512"),
        Choice("多线程", "tcg,thread=multi,tb-size=512")
    )
    private fun swapChoices() = numbers(listOf(0, 1024, 2048, 3072))

    private fun numbers(values: List<Int>): List<Choice> = values.map { Choice(it.toString(), it.toString()) }

    /**
     * 把一行绑定成「当前值 + 点击弹选择框」。
     * 当前值不在候选表里时（例如手工改过 app.config.json），把它插到最前面，避免显示错位。
     */
    private fun bindRow(
        rowId: Int, valueId: Int, title: String, base: List<Choice>, current: String
    ) {
        val list = base.toMutableList()
        if (current.isNotEmpty() && list.none { it.value == current }) {
            list.add(0, Choice(current, current))
        }
        val cur = list.firstOrNull { it.value == current } ?: list.first()
        val value = root.findViewById<TextView>(valueId)
        value.text = cur.label
        value.tag = cur.value
        root.findViewById<View>(rowId).setOnClickListener { showPicker(title, list, value) }
    }

    private fun showPicker(title: String, list: List<Choice>, value: TextView) {
        val labels = list.map { it.label }.toTypedArray()
        val checked = list.indexOfFirst { it.value == (value.tag as? String ?: "") }.coerceAtLeast(0)
        AlertDialog.Builder(requireContext())
            .setTitle(title)
            .setSingleChoiceItems(labels, checked) { dialog, which ->
                val choice = list[which]
                value.text = choice.label
                value.tag = choice.value
                dialog.dismiss()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun valueOf(value: TextView): String = value.tag as? String ?: ""
}
