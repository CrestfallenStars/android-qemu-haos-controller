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
        showMsg(getString(R.string.set_msg_loading_cfg))
        Actions.read("read-config", { HaosCtl.configGet() }) { r ->
            if (!isAdded || view == null) return@read
            if (!r.ok) {
                showMsg(getString(R.string.set_msg_load_failed, r.code, r.text()))
                return@read
            }
            val o = runCatching { JSONObject(r.out) }.getOrNull()
            if (o == null) {
                showMsg(getString(R.string.set_msg_json_invalid))
                return@read
            }
            cfg = o
            bindConfig(o)
            showMsg(getString(R.string.set_msg_reloaded))
        }
    }

    private fun refreshPortsSummary() {
        Actions.read("read-ports-summary", { HaosCtl.configGet() }) { r ->
            if (!isAdded || view == null || !r.ok) return@read
            runCatching { JSONObject(r.out) }.getOrNull()?.let { updatePortsSummary(it) }
        }
    }

    private fun bindConfig(o: JSONObject) {
        bindRow(R.id.rowMem, R.id.tvMemValue, getString(R.string.set_lbl_mem), memChoices(),
            o.optInt("memory_mb", 2048).toString())
        bindRow(R.id.rowSmp, R.id.tvSmpValue, getString(R.string.set_lbl_smp), smpChoices(),
            o.optInt("smp", 1).toString())
        bindRow(R.id.rowCpu, R.id.tvCpuValue, getString(R.string.set_lbl_cpu), cpuChoices(),
            o.optString("cpu", "cortex-a76"))
        bindRow(R.id.rowSwap, R.id.tvSwapValue, getString(R.string.set_lbl_swap), swapChoices(),
            o.optInt("swap_mb", 2048).toString())
        applyCapabilities(caps ?: CapabilityStore.latest())
        bindRow(R.id.rowIcount, R.id.tvIcountValue, getString(R.string.set_lbl_icount), icountChoices(),
            o.optString("icount", "shift=3"))
        bindRow(R.id.rowAccel, R.id.tvAccelValue, getString(R.string.set_lbl_accel), accelChoices(),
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
        tvPortsSummary.text = getString(R.string.set_ports_summary_fmt, arr.length(), enabled)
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
            tvSwapValue.text = getString(R.string.set_swap_nonroot_disabled)
            tvSwapValue.tag = "0"
        } else {
            rowSwap.alpha = 1f
            rowSwap.isEnabled = true
            rowSwap.isClickable = true
            cfg?.let {
                bindRow(
                    R.id.rowSwap, R.id.tvSwapValue, getString(R.string.set_lbl_swap), swapChoices(),
                    it.optInt("swap_mb", 2048).toString()
                )
            }
        }
    }

    private fun confirmResetDefaults() {
        val swapSupported = caps?.swap ?: true
        val defaultSwap = if (swapSupported) "2048" else "0"
        val swapDesc = getString(if (swapSupported) R.string.set_reset_swap_root else R.string.set_reset_swap_nonroot)
        alertDialogBuilder()
            .setTitle(R.string.set_reset_defaults_title)
            .setMessage(getString(R.string.set_reset_defaults_msg, swapDesc))
            .setNegativeButton(R.string.common_cancel, null)
            .setPositiveButton(R.string.common_restore) { _, _ ->
                bindRow(R.id.rowMem, R.id.tvMemValue, getString(R.string.set_lbl_mem), memChoices(), "2048")
                bindRow(R.id.rowSmp, R.id.tvSmpValue, getString(R.string.set_lbl_smp), smpChoices(), "1")
                bindRow(R.id.rowCpu, R.id.tvCpuValue, getString(R.string.set_lbl_cpu), cpuChoices(), "cortex-a76")
                if (swapSupported) {
                    bindRow(R.id.rowSwap, R.id.tvSwapValue, getString(R.string.set_lbl_swap), swapChoices(), defaultSwap)
                } else {
                    applyCapabilities(caps)
                }
                bindRow(R.id.rowIcount, R.id.tvIcountValue, getString(R.string.set_lbl_icount), icountChoices(), "shift=3")
                bindRow(R.id.rowAccel, R.id.tvAccelValue, getString(R.string.set_lbl_accel), accelChoices(),
                    "tcg,thread=single,tb-size=512")
                showMsg(getString(R.string.set_msg_defaults_filled))
            }
            .show()
    }

    /** Returns an independent copy of the config JSON so background threads never race UI state. */
    private fun buildConfigCopy(): JSONObject? {
        val base = cfg ?: run {
            showMsg(getString(R.string.set_msg_load_first))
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
            showMsg(getString(R.string.set_msg_invalid_input, e.message.orEmpty()))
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
            .setTitle(R.string.set_confirm_restart_title)
            .setMessage(R.string.set_confirm_restart_msg)
            .setNegativeButton(R.string.common_cancel, null)
            .setPositiveButton(R.string.set_confirm_restart_btn) { _, _ -> doSave(copy, true) }
            .show()
    }

    private fun doSave(copy: JSONObject, restart: Boolean) {
        val label = getString(if (restart) R.string.set_action_save_restart else R.string.set_action_save)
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
                    getString(
                        if (restart) R.string.set_msg_saved_restart else R.string.set_msg_saved_only
                    )
                )
            } else {
                showMsg(getString(R.string.dash_action_failed, label, r.code, r.text()))
            }
            StatusStore.refresh()
        }
        if (!started) {
            showMsg(getString(R.string.common_busy_wait))
            return
        }
        showMsg(getString(R.string.dash_action_running, label))
    }

    private fun memChoices() = numbers(listOf(1024, 1536, 1792, 2048, 2560, 3072))
    private fun smpChoices() = numbers(listOf(1, 2, 3, 4))
    private fun cpuChoices() = listOf("cortex-a76", "cortex-a72", "cortex-a53").map { Choice(it, it) }
    private fun icountChoices() = listOf(
        Choice(getString(R.string.common_off), ""),
        Choice("shift=2", "shift=2"),
        Choice(getString(R.string.set_choice_icount_rec), "shift=3"),
        Choice("shift=4", "shift=4")
    )
    private fun accelChoices() = listOf(
        Choice(getString(R.string.set_choice_accel_single), "tcg,thread=single,tb-size=512"),
        Choice(getString(R.string.set_choice_accel_multi), "tcg,thread=multi,tb-size=512")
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
            .setNegativeButton(R.string.common_cancel, null)
            .show()
    }

    private fun valueOf(value: TextView): String = value.tag as? String ?: ""
}
