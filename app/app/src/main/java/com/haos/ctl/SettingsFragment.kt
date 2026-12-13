package com.haos.ctl

import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import com.google.android.material.materialswitch.MaterialSwitch
import org.json.JSONArray
import org.json.JSONObject

class SettingsFragment : Fragment(), SetupStateStore.Listener, ThemeAware {

    private data class Choice(val label: String, val value: String)

    private lateinit var root: View
    private lateinit var tvMemValue: TextView
    private lateinit var tvSmpValue: TextView
    private lateinit var tvCpuValue: TextView
    private lateinit var tvIcountValue: TextView
    private lateinit var tvAccelValue: TextView
    private lateinit var tvSwapValue: TextView
    private lateinit var cbAutostart: MaterialSwitch
    private lateinit var cbKeepAwake: MaterialSwitch
    private lateinit var cbSshd: MaterialSwitch
    private lateinit var cbResetTry: MaterialSwitch
    private lateinit var tvPortsSummary: TextView
    private lateinit var tvSetupStatusPill: TextView
    private lateinit var tvSettingsMsg: TextView

    private var cfg: JSONObject? = null
    private var caps: CapabilitySet? = null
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
        tvSetupStatusPill = view.findViewById(R.id.tvSetupStatusPill)
        tvSettingsMsg = view.findViewById(R.id.tvSettingsMsg)

        view.findViewById<View>(R.id.btnResetDefaults).setOnClickListener { confirmResetDefaults() }
        view.findViewById<View>(R.id.btnOpenPorts).setOnClickListener {
            refreshPortsOnResume = true
            startActivity(Intent(requireContext(), PortsActivity::class.java))
        }
        view.findViewById<View>(R.id.btnOpenSetupWizard).setOnClickListener {
            startActivity(
                Intent(requireContext(), SetupWizardActivity::class.java)
                    .putExtra(SetupWizardActivity.EXTRA_FROM_SETTINGS, true)
            )
        }
        view.findViewById<View>(R.id.btnOpenAdvanced).setOnClickListener {
            startActivity(Intent(requireContext(), AdvancedActivity::class.java))
        }
        view.findViewById<View>(R.id.btnOpenAppearance).setOnClickListener {
            startActivity(Intent(requireContext(), AppearanceActivity::class.java))
        }
        view.findViewById<View>(R.id.btnReload).setOnClickListener { loadConfig() }
        view.findViewById<View>(R.id.btnSave).setOnClickListener { save(restart = false) }
        view.findViewById<View>(R.id.btnSaveRestart).setOnClickListener { save(restart = true) }

        applyCapabilities(CapabilityStore.latest())
        CapabilityStore.refresh { cap ->
            if (isAdded && getView() != null) applyCapabilities(cap)
        }
        loadConfig()
        SetupStateStore.refresh()
    }

    override fun onStart() {
        super.onStart()
        SetupStateStore.addListener(this)
    }

    override fun onStop() {
        SetupStateStore.removeListener(this)
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        if (refreshPortsOnResume) {
            refreshPortsOnResume = false
            refreshPortsSummary()
        }
        SetupStateStore.refresh()
    }

    override fun onHiddenChanged(hidden: Boolean) {
        super.onHiddenChanged(hidden)
        if (!hidden && view != null) SetupStateStore.refresh()
    }

    override fun onSetupState(s: SetupStateStore.Snapshot) {
        if (!isAdded || view == null) return
        tvSetupStatusPill.text = s.pillLabel
        val (bgRes, fgRes) = when (s.health) {
            SetupStateStore.Health.READY -> R.drawable.bg_pill_ok to R.color.ok
            SetupStateStore.Health.DEPLOYING -> R.drawable.bg_pill_info to R.color.primary
            SetupStateStore.Health.NEED_AUTH, SetupStateStore.Health.NOT_INSTALLED -> R.drawable.bg_pill_bad to R.color.warn
            SetupStateStore.Health.NEED_REPAIR -> R.drawable.bg_pill_caution to R.color.caution
            SetupStateStore.Health.CHECKING -> R.drawable.bg_pill_idle to R.color.text_secondary
        }
        tvSetupStatusPill.background = themeDrawable(bgRes)
        tvSetupStatusPill.setTextColor(themeColor(fgRes))
    }

    override fun onThemeUpdated(palette: ThemePalette) {
        onSetupState(SetupStateStore.latest())
    }

    private fun showMsg(msg: String) {
        tvSettingsMsg.text = msg
        tvSettingsMsg.visibility = if (msg.isBlank()) View.GONE else View.VISIBLE
    }

    private fun loadConfig() {
        showMsg("读取配置中…")
        Actions.read("读取配置", { HaosCtl.configGet() }) { r ->
            if (!isAdded || view == null) return@read
            if (!r.ok) {
                showMsg("读取配置失败 rc=${r.code}\n" + r.text())
                return@read
            }
            val o = runCatching { JSONObject(r.out) }.getOrNull()
            if (o == null) {
                showMsg("配置 JSON 解析失败")
                return@read
            }
            cfg = o
            bindConfig(o)
            showMsg("已从 app.config.json 重新载入配置；未保存的修改已丢弃。")
        }
    }

    private fun refreshPortsSummary() {
        Actions.read("读取端口摘要", { HaosCtl.configGet() }) { r ->
            if (!isAdded || view == null || !r.ok) return@read
            runCatching { JSONObject(r.out) }.getOrNull()?.let { updatePortsSummary(it) }
        }
    }

    private fun bindConfig(o: JSONObject) {
        bindRow(R.id.rowMem, R.id.tvMemValue, "内存（MB）", memChoices(),
            o.optInt("memory_mb", 2048).toString())
        bindRow(R.id.rowSmp, R.id.tvSmpValue, "vCPU 数量（smp）", smpChoices(),
            o.optInt("smp", 1).toString())
        bindRow(R.id.rowCpu, R.id.tvCpuValue, "CPU 型号", cpuChoices(),
            o.optString("cpu", "cortex-a76"))
        bindRow(R.id.rowSwap, R.id.tvSwapValue, "Swap 大小（MB）", swapChoices(),
            o.optInt("swap_mb", 2048).toString())
        applyCapabilities(caps ?: CapabilityStore.latest())
        bindRow(R.id.rowIcount, R.id.tvIcountValue, "icount 时间基准", icountChoices(),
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
        tvPortsSummary.text = "共 ${arr.length()} 条规则，$enabled 条已启用"
    }

    private fun applyCapabilities(cap: CapabilitySet?) {
        caps = cap
        val swapSupported = cap?.swap ?: true
        val rowSwap = root.findViewById<View>(R.id.rowSwap)
        if (!swapSupported) {
            rowSwap.alpha = 0.5f
            rowSwap.isEnabled = false
            rowSwap.isClickable = false
            rowSwap.setOnClickListener(null)
            tvSwapValue.text = "非 Root 已禁用"
            tvSwapValue.tag = "0"
        } else {
            rowSwap.alpha = 1f
            rowSwap.isEnabled = true
            rowSwap.isClickable = true
            cfg?.let {
                bindRow(
                    R.id.rowSwap, R.id.tvSwapValue, "Swap 大小（MB）", swapChoices(),
                    it.optInt("swap_mb", 2048).toString()
                )
            }
        }
    }

    private fun confirmResetDefaults() {
        val swapSupported = caps?.swap ?: true
        val defaultSwap = if (swapSupported) "2048" else "0"
        val swapDesc = if (swapSupported) "swap 2048 MB" else "swap 0 MB（非 Root）"
        alertDialogBuilder()
            .setTitle("恢复默认运行参数")
            .setMessage(
                "将恢复为推荐参数：\n" +
                    "内存 2048 MB、vCPU 1、cortex-a76、icount shift=3、单线程、$swapDesc。\n\n" +
                    "端口、启动开关不变；点击保存后写入。"
            )
            .setNegativeButton("取消", null)
            .setPositiveButton("恢复") { _, _ ->
                bindRow(R.id.rowMem, R.id.tvMemValue, "内存（MB）", memChoices(), "2048")
                bindRow(R.id.rowSmp, R.id.tvSmpValue, "vCPU 数量（smp）", smpChoices(), "1")
                bindRow(R.id.rowCpu, R.id.tvCpuValue, "CPU 型号", cpuChoices(), "cortex-a76")
                if (swapSupported) {
                    bindRow(R.id.rowSwap, R.id.tvSwapValue, "Swap 大小（MB）", swapChoices(), defaultSwap)
                } else {
                    applyCapabilities(caps)
                }
                bindRow(R.id.rowIcount, R.id.tvIcountValue, "icount 时间基准", icountChoices(), "shift=3")
                bindRow(R.id.rowAccel, R.id.tvAccelValue, "线程模型 / 加速", accelChoices(),
                    "tcg,thread=single,tb-size=512")
                showMsg("已填入推荐参数，请点击保存生效。")
            }
            .show()
    }

    /** Returns an independent copy of the config JSON so background threads never race UI state. */
    private fun buildConfigCopy(): JSONObject? {
        val base = cfg ?: run {
            showMsg("请先成功加载配置")
            return null
        }
        return try {
            val copy = JSONObject(base.toString())
            copy.put("memory_mb", valueOf(tvMemValue).toInt())
            copy.put("smp", valueOf(tvSmpValue).toInt())
            copy.put("cpu", valueOf(tvCpuValue))
            copy.put("icount", valueOf(tvIcountValue))
            copy.put("accel", valueOf(tvAccelValue))
            copy.put("swap_mb", valueOf(tvSwapValue).toInt())
            copy.put("autostart", cbAutostart.isChecked)
            copy.put("keep_awake", cbKeepAwake.isChecked)
            copy.put("start_sshd", cbSshd.isChecked)
            copy.put("reset_a_try_on_start", cbResetTry.isChecked)
            copy
        } catch (e: Exception) {
            showMsg("输入有误：${e.message}")
            null
        }
    }

    private fun save(restart: Boolean) {
        val copy = buildConfigCopy() ?: return
        if (!restart) {
            doSave(copy, false)
            return
        }
        alertDialogBuilder()
            .setTitle("保存并重启 HAOS")
            .setMessage("将停止当前 QEMU 并按最新配置重新启动，HA 约 10–20 分钟恢复。确定继续？")
            .setNegativeButton("取消", null)
            .setPositiveButton("保存并重启") { _, _ -> doSave(copy, true) }
            .show()
    }

    private fun doSave(copy: JSONObject, restart: Boolean) {
        val label = if (restart) "保存并重启 HAOS" else "保存配置"
        val appCtx = requireContext().applicationContext
        val started = Actions.run(label, {
            // Preserve latest ports edited on PortsActivity
            val latest = HaosCtl.configGet()
            if (latest.ok) {
                runCatching {
                    JSONObject(latest.out).optJSONArray("ports")?.let { copy.put("ports", it) }
                }
            }
            val r = HaosCtl.configSet(copy.toString())
            if (!r.ok) {
                r
            } else {
                HaosService.syncConfig(appCtx)
                if (restart) HaosCtl.restart() else r
            }
        }) { r ->
            if (!isAdded || view == null) return@run
            if (r.ok) {
                cfg = copy
                showMsg(
                    if (restart) {
                        "已保存并按新配置重建 QEMU；HA 约 10–20 分钟恢复。"
                    } else {
                        "已保存到 app.config.json；keep_awake 已即时同步，QEMU 参数需重启后生效。"
                    }
                )
            } else {
                showMsg("$label 失败 rc=${r.code}\n" + r.text())
            }
            StatusStore.refresh()
        }
        if (!started) {
            showMsg("有操作正在执行，请稍候")
            return
        }
        showMsg("$label 执行中…")
    }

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
        alertDialogBuilder()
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
