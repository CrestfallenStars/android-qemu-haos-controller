package com.haos.ctl

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.Spinner
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import org.json.JSONArray
import org.json.JSONObject

class SettingsFragment : Fragment() {

    private data class Choice(val label: String, val value: String)

    private lateinit var spMem: Spinner
    private lateinit var spSmp: Spinner
    private lateinit var spCpu: Spinner
    private lateinit var spIcount: Spinner
    private lateinit var spAccel: Spinner
    private lateinit var spSwap: Spinner
    private lateinit var cbAutostart: CheckBox
    private lateinit var cbKeepAwake: CheckBox
    private lateinit var cbSshd: CheckBox
    private lateinit var cbResetTry: CheckBox
    private lateinit var cbMemIndicator: CheckBox
    private lateinit var tvPortsSummary: TextView
    private lateinit var tvSettingsMsg: TextView

    private var cfg: JSONObject? = null
    private var refreshPortsOnResume = false

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?
    ): View = inflater.inflate(R.layout.fragment_settings, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        spMem = view.findViewById(R.id.spMem)
        spSmp = view.findViewById(R.id.spSmp)
        spCpu = view.findViewById(R.id.spCpu)
        spIcount = view.findViewById(R.id.spIcount)
        spAccel = view.findViewById(R.id.spAccel)
        spSwap = view.findViewById(R.id.spSwap)
        cbAutostart = view.findViewById(R.id.cbAutostart)
        cbKeepAwake = view.findViewById(R.id.cbKeepAwake)
        cbSshd = view.findViewById(R.id.cbSshd)
        cbResetTry = view.findViewById(R.id.cbResetTry)
        cbMemIndicator = view.findViewById(R.id.cbMemIndicator)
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
        view.findViewById<Button>(R.id.btnReload).setOnClickListener { loadConfig() }
        view.findViewById<Button>(R.id.btnSave).setOnClickListener { save(restart = false) }
        view.findViewById<Button>(R.id.btnSaveRestart).setOnClickListener { save(restart = true) }

        val uiPrefs = requireContext().getSharedPreferences("ui", Context.MODE_PRIVATE)
        cbMemIndicator.isChecked = uiPrefs.getBoolean("show_memory_indicator", true)
        cbMemIndicator.setOnCheckedChangeListener { _, checked ->
            uiPrefs.edit().putBoolean("show_memory_indicator", checked).apply()
        }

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
        setChoices(spMem, memChoices(), o.optInt("memory_mb", 2048).toString())
        setChoices(spSmp, smpChoices(), o.optInt("smp", 1).toString())
        setChoices(spCpu, cpuChoices(), o.optString("cpu", "cortex-a76"))
        setChoices(spIcount, icountChoices(), o.optString("icount", "shift=3"))
        setChoices(spAccel, accelChoices(), o.optString("accel", "tcg,thread=single,tb-size=512"))
        setChoices(spSwap, swapChoices(), o.optInt("swap_mb", 2048).toString())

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
                    "端口、启动开关和其他设置不变；点「保存到配置」后生效。"
            )
            .setNegativeButton("取消", null)
            .setPositiveButton("恢复") { _, _ ->
                setChoices(spMem, memChoices(), "2048")
                setChoices(spSmp, smpChoices(), "1")
                setChoices(spCpu, cpuChoices(), "cortex-a76")
                setChoices(spIcount, icountChoices(), "shift=3")
                setChoices(spAccel, accelChoices(), "tcg,thread=single,tb-size=512")
                setChoices(spSwap, swapChoices(), "2048")
                tvSettingsMsg.text = "已恢复默认运行参数；点「保存到配置」后生效。"
            }
            .show()
    }

    private fun buildConfig(): JSONObject? {
        val o = cfg ?: run {
            tvSettingsMsg.text = "请先成功加载配置"
            return null
        }
        return try {
            o.put("memory_mb", valueOf(spMem).toInt())
            o.put("smp", valueOf(spSmp).toInt())
            o.put("cpu", valueOf(spCpu))
            o.put("icount", valueOf(spIcount))
            o.put("accel", valueOf(spAccel))
            o.put("swap_mb", valueOf(spSwap).toInt())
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
            .setTitle("保存并重启 QEMU")
            .setMessage("HA 会下线，约 10–20 分钟后恢复。确定继续？")
            .setNegativeButton("取消", null)
            .setPositiveButton("保存并重启") { _, _ -> doSave(o, true) }
            .show()
    }

    private fun doSave(o: JSONObject, restart: Boolean) {
        val label = if (restart) "保存并重启" else "保存配置"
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
                    "已保存到 app.config.json，并请求重启 QEMU；HA 会在约 10–20 分钟后恢复。"
                } else {
                    "已保存到 app.config.json；重启 QEMU 后生效。"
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

    // ---------------- spinners ----------------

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

    private fun setChoices(sp: Spinner, base: List<Choice>, current: String) {
        val list = base.toMutableList()
        if (current.isNotEmpty() && list.none { it.value == current }) {
            list.add(0, Choice(current, current))
        }
        val adapter = android.widget.ArrayAdapter(
            requireContext(), android.R.layout.simple_spinner_item, list.map { it.label }
        )
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        sp.adapter = adapter
        sp.tag = list
        val idx = list.indexOfFirst { it.value == current }
        if (idx >= 0) sp.setSelection(idx)
    }

    @Suppress("UNCHECKED_CAST")
    private fun valueOf(sp: Spinner): String {
        val list = sp.tag as? List<Choice> ?: return ""
        val pos = sp.selectedItemPosition
        return list.getOrNull(pos)?.value ?: ""
    }
}
