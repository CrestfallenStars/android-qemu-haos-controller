package com.haos.ctl

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.materialswitch.MaterialSwitch
import org.json.JSONObject
import java.util.Locale

/** Advanced diagnostic and maintenance tools. */
class AdvancedActivity : BaseActivity() {

    private data class Cmd(val label: String, val value: String)
    private data class Finding(val tone: String, val title: String, val detail: String, val hint: String)

    private lateinit var tvDoctorResult: TextView
    private lateinit var tvBatteryResult: TextView
    private lateinit var btnShizukuKeepAlive: MaterialButton
    private lateinit var tvShizukuKeepAliveResult: TextView
    private lateinit var tvPhantomStatus: TextView
    private lateinit var btnPhantomDisable: MaterialButton
    private lateinit var tvMonitorResult: TextView
    private lateinit var etCmd: EditText
    private lateinit var etServices: EditText
    private lateinit var tvEditorMsg: TextView
    private lateinit var tvDiskInfo: TextView
    private lateinit var tvDiskResult: TextView
    private lateinit var tvDiagSummary: TextView
    private lateinit var tvDiagReport: TextView
    private lateinit var llDiagFindings: LinearLayout
    private lateinit var btnDiagDetail: MaterialButton
    private lateinit var swDnsFallback: MaterialSwitch
    private lateinit var tvDnsFallbackStatus: TextView
    private lateinit var btnDnsFallbackRefresh: MaterialButton
    private var diagRunning = false
    private var diagRaw = ""
    private var dnsBusy = false
    private var dnsLoaded = false
    private var dnsFallbackCurrent = true
    private var dnsSwitchUpdating = false

    private lateinit var commands: List<Cmd>

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_advanced)

        commands = listOf(
            Cmd(getString(R.string.adv_cmd_usernet), "info usernet"),
            Cmd(getString(R.string.adv_cmd_status), "info status"),
            Cmd(getString(R.string.adv_cmd_cpus), "info cpus"),
            Cmd(getString(R.string.adv_cmd_reset), "system_reset"),
            Cmd(getString(R.string.adv_cmd_stop), "stop"),
            Cmd(getString(R.string.adv_cmd_quit), "quit"),
            Cmd(getString(R.string.adv_cmd_fwd_add), "hostfwd_add "),
            Cmd(getString(R.string.adv_cmd_fwd_rm), "hostfwd_remove ")
        )

        tvDoctorResult = findViewById(R.id.tvDoctorResult)
        tvBatteryResult = findViewById(R.id.tvBatteryResult)
        btnShizukuKeepAlive = findViewById(R.id.btnShizukuKeepAlive)
        tvShizukuKeepAliveResult = findViewById(R.id.tvShizukuKeepAliveResult)
        tvPhantomStatus = findViewById(R.id.tvPhantomStatus)
        btnPhantomDisable = findViewById(R.id.btnPhantomDisable)
        tvMonitorResult = findViewById(R.id.tvMonitorResult)
        etCmd = findViewById(R.id.etCmd)
        etServices = findViewById(R.id.etServices)
        tvEditorMsg = findViewById(R.id.tvEditorMsg)
        tvDiskInfo = findViewById(R.id.tvDiskInfo)
        tvDiskResult = findViewById(R.id.tvDiskResult)
        tvDiagSummary = findViewById(R.id.tvDiagSummary)
        tvDiagReport = findViewById(R.id.tvDiagReport)
        llDiagFindings = findViewById(R.id.llDiagFindings)
        btnDiagDetail = findViewById(R.id.btnDiagDetail)
        swDnsFallback = findViewById(R.id.swDnsFallback)
        tvDnsFallbackStatus = findViewById(R.id.tvDnsFallbackStatus)
        btnDnsFallbackRefresh = findViewById(R.id.btnDnsFallbackRefresh)

        findViewById<View>(R.id.btnBack).setOnClickListener { finish() }
        findViewById<View>(R.id.btnDoctor).setOnClickListener { doctor() }
        findViewById<View>(R.id.btnBattery).setOnClickListener { requestBattery() }
        btnShizukuKeepAlive.setOnClickListener { runShizukuKeepAlive() }
        btnPhantomDisable.setOnClickListener { disablePhantomKiller() }
        findViewById<View>(R.id.btnSend).setOnClickListener { sendMonitor() }
        findViewById<View>(R.id.btnLoadTable).setOnClickListener { loadServicesTable() }
        findViewById<View>(R.id.btnReloadMdns).setOnClickListener { reloadMdns() }
        findViewById<View>(R.id.btnSaveReload).setOnClickListener { saveServicesReload() }
        findViewById<View>(R.id.btnDiskRefresh).setOnClickListener { loadDiskInfo() }
        findViewById<View>(R.id.btnDiskTrim).setOnClickListener { trimDisk() }
        findViewById<View>(R.id.btnDiagRun).setOnClickListener { runNetDiag(deep = false) }
        findViewById<View>(R.id.btnDiagDeep).setOnClickListener { runNetDiag(deep = true) }
        btnDiagDetail.setOnClickListener {
            val show = tvDiagReport.visibility != View.VISIBLE
            tvDiagReport.visibility = if (show) View.VISIBLE else View.GONE
            btnDiagDetail.text = getString(if (show) R.string.adv_btn_diag_hide else R.string.adv_btn_diag_show)
        }
        btnDnsFallbackRefresh.setOnClickListener { loadDnsFallbackStatus() }
        swDnsFallback.setOnCheckedChangeListener { _, isChecked ->
            if (dnsSwitchUpdating) return@setOnCheckedChangeListener
            if (dnsBusy || !dnsLoaded) {
                setDnsSwitchSilently(dnsFallbackCurrent)
                return@setOnCheckedChangeListener
            }
            if (isChecked == dnsFallbackCurrent) return@setOnCheckedChangeListener
            alertDialogBuilder()
                .setTitle(getString(R.string.adv_dns_fb_confirm_title))
                .setMessage(
                    getString(
                        if (isChecked) R.string.adv_dns_fb_confirm_on else R.string.adv_dns_fb_confirm_off
                    )
                )
                .setNegativeButton(getString(R.string.common_cancel)) { _, _ ->
                    setDnsSwitchSilently(dnsFallbackCurrent)
                }
                .setOnCancelListener { setDnsSwitchSilently(dnsFallbackCurrent) }
                .setPositiveButton(getString(R.string.common_confirm)) { _, _ ->
                    applyDnsFallback(isChecked)
                }
                .show()
        }
        loadServicesTable()
        loadDiskInfo()
        loadPhantomStatus()
        updateShizukuKeepAliveButton()

        val sp = findViewById<Spinner>(R.id.spCommonCmd)
        val labels = mutableListOf(getString(R.string.adv_monitor_pick))
        labels.addAll(commands.map { it.label })
        val adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, labels)
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        sp.adapter = adapter
        sp.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (position in 1..commands.size) {
                    etCmd.setText(commands[position - 1].value)
                    etCmd.setSelection(etCmd.text.length)
                }
            }

            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
    }

    private fun doctor() {
        tvDoctorResult.visibility = View.VISIBLE
        tvDoctorResult.text = getString(R.string.adv_doctor_running)
        Actions.read("doctor", { HaosCtl.doctor() }) { r ->
            if (isFinishing || isDestroyed) return@read
            tvDoctorResult.text = if (r.ok) r.out else getString(R.string.adv_doctor_failed, r.code, r.text())
        }
    }

    private fun requestBattery() {
        tvBatteryResult.visibility = View.VISIBLE
        try {
            val pm = getSystemService(POWER_SERVICE) as PowerManager
            if (pm.isIgnoringBatteryOptimizations(packageName)) {
                tvBatteryResult.text = getString(R.string.adv_battery_already)
                return
            }
            startActivity(
                Intent(
                    Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:$packageName")
                )
            )
            tvBatteryResult.text = getString(R.string.adv_battery_opened)
        } catch (e: Exception) {
            tvBatteryResult.text = getString(R.string.adv_battery_failed, e.message ?: "")
        }
    }

    private fun updateShizukuKeepAliveButton() {
        // Strictly gated to Android 11+ Non-Root mode when Shizuku is installed/ready
        if (!ShizukuHelper.isSystemSupported() || RootShell.activeMode() == TransportMode.ROOT) {
            btnShizukuKeepAlive.visibility = View.GONE
            return
        }
        val st = ShizukuHelper.probeState(this)
        if (st == ShizukuHelper.State.READY) {
            btnShizukuKeepAlive.visibility = View.VISIBLE
            btnShizukuKeepAlive.isEnabled = true
            btnShizukuKeepAlive.text = getString(R.string.adv_btn_shizuku_keepalive_full)
        } else {
            btnShizukuKeepAlive.visibility = View.GONE
        }
    }

    private fun runShizukuKeepAlive() {
        btnShizukuKeepAlive.isEnabled = false
        tvShizukuKeepAliveResult.visibility = View.VISIBLE
        tvShizukuKeepAliveResult.text = getString(R.string.adv_shizuku_keepalive_running)
        val appCtx = applicationContext
        Actions.compute({
            ShizukuHelper.optimizeKeepAlive(appCtx)
        }) { r ->
            if (isFinishing || isDestroyed) return@compute
            btnShizukuKeepAlive.isEnabled = true
            tvShizukuKeepAliveResult.text = r.text().ifBlank {
                if (r.ok) getString(R.string.common_done) else getString(R.string.adv_shizuku_exec_failed, r.code)
            }
        }
    }

    private fun loadPhantomStatus() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            tvPhantomStatus.text = getString(R.string.adv_phantom_not_affected, Build.VERSION.RELEASE, Build.VERSION.SDK_INT)
            tvPhantomStatus.setTextColor(color(R.color.ok))
            btnPhantomDisable.visibility = View.GONE
            return
        }
        tvPhantomStatus.text = getString(R.string.adv_phantom_checking, Build.VERSION.RELEASE, Build.VERSION.SDK_INT)
        val useShizuku = RootShell.activeMode() != TransportMode.ROOT && ShizukuHelper.isReady(this)
        val appCtx = applicationContext
        Actions.read("phantom-status", {
            if (useShizuku) ShizukuHelper.phantomStatusJson(appCtx) else HaosCtl.phantomStatus()
        }) { r ->
            if (isFinishing || isDestroyed) return@read
            if (!r.ok) {
                val nonRoot = RootShell.activeMode() != TransportMode.ROOT
                if (nonRoot) {
                    val hint = if (Build.VERSION.SDK_INT >= 34) {
                        getString(R.string.adv_phantom_nonroot_13)
                    } else {
                        getString(R.string.adv_phantom_nonroot_12, Build.VERSION.RELEASE)
                    }
                    tvPhantomStatus.text = hint
                    tvPhantomStatus.setTextColor(color(R.color.caution))
                    btnPhantomDisable.isEnabled = false
                    btnPhantomDisable.text = getString(R.string.adv_btn_phantom_need_priv)
                } else {
                    tvPhantomStatus.text = getString(R.string.adv_phantom_check_failed, r.code)
                    tvPhantomStatus.setTextColor(color(R.color.caution))
                }
                return@read
            }
            val obj = runCatching { JSONObject(r.out) }.getOrNull()
            val disabled = obj?.optBoolean("disabled", false) ?: false
            val known = obj?.optBoolean("known", true) ?: true
            if (disabled) {
                val via = if (useShizuku) getString(R.string.adv_phantom_via_shizuku) else ""
                tvPhantomStatus.text = getString(R.string.adv_phantom_disabled, via, Build.VERSION.RELEASE)
                tvPhantomStatus.setTextColor(color(R.color.ok))
                btnPhantomDisable.isEnabled = true
                btnPhantomDisable.text = getString(
                    if (useShizuku) R.string.adv_btn_phantom_reapply_shizuku else R.string.adv_btn_phantom_reapply
                )
            } else if (!known) {
                val hint = if (Build.VERSION.SDK_INT >= 34) {
                    getString(R.string.adv_phantom_nonroot_13)
                } else {
                    getString(R.string.adv_phantom_nonroot_12, Build.VERSION.RELEASE)
                }
                tvPhantomStatus.text = hint
                tvPhantomStatus.setTextColor(color(R.color.caution))
                btnPhantomDisable.isEnabled = false
                btnPhantomDisable.text = getString(R.string.adv_btn_phantom_need_priv)
            } else {
                tvPhantomStatus.text = getString(R.string.adv_phantom_enabled)
                tvPhantomStatus.setTextColor(color(R.color.warn))
                btnPhantomDisable.isEnabled = true
                btnPhantomDisable.text = getString(
                    if (useShizuku) R.string.adv_btn_phantom_shizuku else R.string.adv_btn_phantom
                )
            }
        }
    }

    private fun disablePhantomKiller() {
        btnPhantomDisable.isEnabled = false
        val useShizuku = RootShell.activeMode() != TransportMode.ROOT && ShizukuHelper.isReady(this)
        tvPhantomStatus.text = getString(
            if (useShizuku) R.string.adv_phantom_writing_shizuku else R.string.adv_phantom_writing
        )
        val appCtx = applicationContext
        val started = Actions.run("phantom-disable", {
            if (useShizuku) ShizukuHelper.disablePhantomKiller(appCtx) else HaosCtl.phantomDisable()
        }) { r ->
            if (isFinishing || isDestroyed) return@run
            btnPhantomDisable.isEnabled = true
            if (r.ok) {
                loadPhantomStatus()
            } else {
                tvPhantomStatus.text = getString(R.string.adv_shizuku_exec_failed, r.code) + "\n" + r.text()
                tvPhantomStatus.setTextColor(color(R.color.warn))
            }
        }
        if (!started) {
            btnPhantomDisable.isEnabled = true
            tvPhantomStatus.text = getString(R.string.common_busy_wait)
        }
    }

    private fun sendMonitor() {
        val cmd = etCmd.text.toString().trim()
        if (cmd.isEmpty()) {
            tvMonitorResult.visibility = View.VISIBLE
            tvMonitorResult.text = getString(R.string.adv_monitor_empty)
            return
        }
        val verb = cmd.substringBefore(' ')
        val destructive = verb == "system_reset" || verb == "system_powerdown" ||
            verb == "quit" || verb == "stop" || verb == "hostfwd_remove"
        if (!destructive) {
            runMonitor(cmd, null)
            return
        }
        alertDialogBuilder()
            .setTitle(getString(R.string.adv_monitor_danger_title))
            .setMessage(getString(R.string.adv_monitor_danger_msg, cmd))
            .setNegativeButton(getString(R.string.common_cancel), null)
            .setPositiveButton(getString(R.string.common_confirm)) { _, _ ->
                val token = if (verb == "hostfwd_remove") HaosCtl.TOKEN_REMOVE_PORT else HaosCtl.TOKEN_STOP_QEMU
                runMonitor(cmd, token)
            }
            .show()
    }

    private fun runMonitor(cmd: String, token: String?) {
        tvMonitorResult.visibility = View.VISIBLE
        tvMonitorResult.text = getString(R.string.adv_monitor_running)
        val started = Actions.run("monitor", { HaosCtl.monitor(cmd, token) }) { r ->
            if (isFinishing || isDestroyed) return@run
            tvMonitorResult.text = (if (r.ok) "" else "rc=${r.code}\n") + cleanMonitor(r.text())
        }
        if (!started) tvMonitorResult.text = getString(R.string.common_busy_wait)
    }

    // ---------------- HAOS DNS Fallback (CoreDNS DoT) ----------------

    private fun setDnsSwitchSilently(checked: Boolean) {
        dnsSwitchUpdating = true
        swDnsFallback.isChecked = checked
        dnsSwitchUpdating = false
    }

    private fun formatDnsStateSummary(st: DnsFallbackStatus): String {
        val upstreams = if (st.servers.isEmpty()) {
            getString(R.string.adv_dns_fb_servers_none)
        } else {
            st.servers.joinToString(", ") { it.removePrefix("dns://") }
        }
        return getString(
            if (st.fallback) R.string.adv_dns_fb_state_on else R.string.adv_dns_fb_state_off,
            upstreams
        )
    }

    private fun updateDnsControlsEnabled() {
        btnDnsFallbackRefresh.isEnabled = !dnsBusy
        swDnsFallback.isEnabled = dnsLoaded && !dnsBusy
    }

    private fun loadDnsFallbackStatus() {
        if (dnsBusy) return
        dnsBusy = true
        updateDnsControlsEnabled()
        tvDnsFallbackStatus.setTextColor(color(R.color.text_secondary))
        tvDnsFallbackStatus.text = getString(R.string.adv_dns_fb_reading)
        val started = Actions.run("dns-status", { HaosCtl.dnsStatus() }) { r ->
            if (isFinishing || isDestroyed) return@run
            dnsBusy = false
            val st = if (r.ok) DnsFallbackStatus.parse(r.out) else null
            if (st == null) {
                tvDnsFallbackStatus.setTextColor(color(R.color.warn))
                tvDnsFallbackStatus.text = getString(R.string.adv_dns_fb_read_failed, r.code, r.text())
                updateDnsControlsEnabled()
                return@run
            }
            dnsLoaded = true
            dnsFallbackCurrent = st.fallback
            setDnsSwitchSilently(st.fallback)
            tvDnsFallbackStatus.setTextColor(color(if (st.fallback) R.color.primary else R.color.ok))
            tvDnsFallbackStatus.text = formatDnsStateSummary(st)
            updateDnsControlsEnabled()
        }
        if (!started) {
            dnsBusy = false
            updateDnsControlsEnabled()
            tvDnsFallbackStatus.setTextColor(color(R.color.caution))
            tvDnsFallbackStatus.text = getString(R.string.common_busy_wait)
        }
    }

    private fun applyDnsFallback(target: Boolean) {
        if (dnsBusy) {
            setDnsSwitchSilently(dnsFallbackCurrent)
            return
        }
        dnsBusy = true
        updateDnsControlsEnabled()
        tvDnsFallbackStatus.setTextColor(color(R.color.text_secondary))
        tvDnsFallbackStatus.text = getString(R.string.adv_dns_fb_applying, if (target) "true" else "false")
        val started = Actions.run("dns-fallback", { HaosCtl.dnsFallback(target) }) { r ->
            if (isFinishing || isDestroyed) return@run
            dnsBusy = false
            val st = if (r.ok) DnsFallbackStatus.parse(r.out) else null
            if (st == null) {
                setDnsSwitchSilently(dnsFallbackCurrent)
                tvDnsFallbackStatus.setTextColor(color(R.color.warn))
                tvDnsFallbackStatus.text = getString(R.string.adv_dns_fb_apply_failed, r.code, r.text())
                updateDnsControlsEnabled()
                return@run
            }
            dnsLoaded = true
            dnsFallbackCurrent = st.fallback
            setDnsSwitchSilently(st.fallback)
            tvDnsFallbackStatus.setTextColor(color(R.color.ok))
            tvDnsFallbackStatus.text = getString(R.string.adv_dns_fb_apply_ok, formatDnsStateSummary(st))
            updateDnsControlsEnabled()
        }
        if (!started) {
            dnsBusy = false
            setDnsSwitchSilently(dnsFallbackCurrent)
            updateDnsControlsEnabled()
            tvDnsFallbackStatus.setTextColor(color(R.color.caution))
            tvDnsFallbackStatus.text = getString(R.string.common_busy_wait)
        }
    }

    // ---------------- Network Diagnostics ----------------

    private fun runNetDiag(deep: Boolean) {
        if (diagRunning) return
        val quickBtn = findViewById<View>(R.id.btnDiagRun)
        val deepBtn = findViewById<View>(R.id.btnDiagDeep)

        val onFinish: (RootShell.Result) -> Unit = { r ->
            if (!isFinishing && !isDestroyed) {
                diagRunning = false
                quickBtn.isEnabled = true
                deepBtn.isEnabled = true
                val text = r.text()
                if (!r.ok) {
                    tvDiagSummary.visibility = View.VISIBLE
                    tvDiagSummary.text = getString(R.string.adv_diag_failed, r.code)
                    tvDiagSummary.setTextColor(color(R.color.warn))
                    tvDiagReport.text = text
                    tvDiagReport.visibility = View.VISIBLE
                    btnDiagDetail.visibility = View.GONE
                } else {
                    renderDiagnosis(text)
                }
            }
        }

        if (deep) {
            // Deep diagnostics uses guest serial console: run exclusively via Actions.run
            val started = Actions.run("diag-network-deep", { HaosCtl.diagNetwork(true) }, onFinish)
            if (!started) {
                tvDiagSummary.visibility = View.VISIBLE
                tvDiagSummary.text = getString(R.string.common_busy_wait)
                tvDiagSummary.setTextColor(color(R.color.caution))
                return
            }
        } else {
            Actions.read("diag-network-quick", { HaosCtl.diagNetwork(false) }, onFinish)
        }

        diagRunning = true
        quickBtn.isEnabled = false
        deepBtn.isEnabled = false
        tvDiagSummary.visibility = View.VISIBLE
        tvDiagSummary.text = getString(
            if (deep) R.string.adv_diag_running_deep else R.string.adv_diag_running_quick
        )
        tvDiagSummary.setTextColor(color(R.color.text_secondary))
        llDiagFindings.removeAllViews()
        diagRaw = ""
        tvDiagReport.text = ""
        tvDiagReport.visibility = View.GONE
        btnDiagDetail.visibility = View.GONE
    }

    private fun renderDiagnosis(text: String) {
        var summary = getString(R.string.adv_diag_done)
        val findings = mutableListOf<Finding>()
        val raw = StringBuilder()

        for (line in text.lineSequence()) {
            when {
                line.startsWith("SUMMARY|") -> summary = line.removePrefix("SUMMARY|")
                line.startsWith("FINDING|") -> {
                    val p = line.split("|", limit = 5)
                    if (p.size >= 5) findings.add(Finding(p[1], p[2], p[3], p[4]))
                }
                line.startsWith("SECTION|") -> {
                    val p = line.split("|", limit = 3)
                    val name = p.getOrNull(2)?.ifBlank { p.getOrNull(1) } ?: ""
                    if (raw.isNotEmpty()) raw.append('\n')
                    raw.append("== ").append(name).append(" ==\n")
                }
                line.startsWith("DETAIL|") -> raw.append(line.removePrefix("DETAIL|")).append('\n')
                line.isNotBlank() -> raw.append(line).append('\n')
            }
        }

        tvDiagSummary.visibility = View.VISIBLE
        tvDiagSummary.text = summary
        val summaryLower = summary.lowercase(Locale.ROOT)
        val noIssue = summary.startsWith("未发现") || summaryLower.contains("no issue")
        tvDiagSummary.setTextColor(
            when {
                !noIssue && (summary.contains("异常") || summaryLower.contains("error") || summaryLower.contains("issue")) -> color(R.color.warn)
                summary.contains("注意") || summaryLower.contains("warn") || summaryLower.contains("notice") -> color(R.color.caution)
                noIssue -> color(R.color.ok)
                else -> color(R.color.primary)
            }
        )

        llDiagFindings.removeAllViews()
        if (findings.isEmpty()) {
            addFindingView(
                "info",
                getString(R.string.adv_diag_no_findings_title),
                getString(R.string.adv_diag_no_findings_body),
                ""
            )
        } else {
            findings.forEach { addFindingView(it.tone, it.title, it.detail, it.hint) }
        }

        diagRaw = raw.toString().trimEnd()
        tvDiagReport.text = diagRaw
        btnDiagDetail.visibility = if (diagRaw.isBlank()) View.GONE else View.VISIBLE
        btnDiagDetail.text = getString(R.string.adv_btn_diag_show)
        tvDiagReport.visibility = View.GONE
    }

    private fun addFindingView(tone: String, title: String, detail: String, hint: String) {
        val toneColor = when (tone) {
            "bad" -> color(R.color.warn)
            "warn" -> color(R.color.caution)
            "ok" -> color(R.color.ok)
            else -> color(R.color.primary)
        }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = themeDrawable(R.drawable.bg_metric_tile)
            setPadding(dp(10), dp(8), dp(12), dp(8))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        }
        row.addView(View(this).apply {
            setBackgroundColor(toneColor)
            layoutParams = LinearLayout.LayoutParams(dp(3), LinearLayout.LayoutParams.MATCH_PARENT)
                .apply { marginEnd = dp(10) }
        })
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        box.addView(TextView(this).apply {
            text = title
            setTextColor(toneColor)
            TypographyApplier.styleText(this, weight = 600, baseSp = 13f)
        })
        if (detail.isNotBlank()) {
            box.addView(TextView(this).apply {
                text = detail
                setTextColor(color(R.color.text_primary))
                setPadding(0, dp(2), 0, 0)
                TypographyApplier.styleText(this, weight = 400, baseSp = 12f)
            })
        }
        if (hint.isNotBlank()) {
            box.addView(TextView(this).apply {
                text = getString(R.string.common_suggestion, hint)
                setTextColor(color(R.color.text_secondary))
                setPadding(0, dp(3), 0, 0)
                TypographyApplier.styleText(this, weight = 400, baseSp = 11.5f)
            })
        }
        row.addView(box)
        llDiagFindings.addView(row)
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    // ---------------- Virtual Disk ----------------

    private fun loadDiskInfo() {
        tvDiskInfo.text = getString(R.string.common_reading)
        Actions.read("disk-info", { HaosCtl.diskInfo() }) { r ->
            if (isFinishing || isDestroyed) return@read
            if (!r.ok) {
                tvDiskInfo.text = getString(R.string.common_read_failed, r.code, r.text())
                return@read
            }
            try {
                val o = JSONObject(r.out)
                val fmt = o.optString("format", "unknown")
                val vmb = o.optInt("virtual_mb", 0)
                val amb = o.optInt("allocated_mb", 0)
                val hfree = o.optInt("host_free_mb", 0)
                val discard = o.optBoolean("discard", false)
                val discardStr = if (discard) "on" else "off"
                val noDiscardNote = if (!discard) getString(R.string.adv_disk_no_discard) else ""
                tvDiskInfo.text = getString(
                    R.string.adv_disk_info_fmt,
                    fmt,
                    Labels.gb(vmb),
                    Labels.gb(amb),
                    Labels.gb(hfree),
                    discardStr,
                    noDiscardNote
                )
            } catch (e: Exception) {
                tvDiskInfo.text = getString(R.string.common_parse_failed, e.message ?: "", r.out.take(1000))
            }
        }
    }

    private fun trimDisk() {
        alertDialogBuilder()
            .setTitle(getString(R.string.adv_disk_trim_title))
            .setMessage(getString(R.string.adv_disk_trim_msg))
            .setNegativeButton(getString(R.string.common_cancel), null)
            .setPositiveButton(getString(R.string.adv_disk_trim_btn)) { _, _ -> doTrim() }
            .show()
    }

    private fun doTrim() {
        tvDiskResult.visibility = View.VISIBLE
        tvDiskResult.text = getString(R.string.adv_disk_trim_running)
        val started = Actions.run("disk-trim", { HaosCtl.diskTrim() }) { r ->
            if (isFinishing || isDestroyed) return@run
            if (!r.ok) {
                tvDiskResult.text = getString(R.string.adv_disk_trim_failed, r.code, r.text())
                loadDiskInfo()
                return@run
            }
            try {
                val o = JSONObject(r.out)
                val rec = o.optInt("reclaimed_mb", 0)
                val before = o.optInt("before_mb", 0)
                val after = o.optInt("after_mb", 0)
                val guest = o.optString("guest", "").take(1200)
                tvDiskResult.text = if (rec > 0) {
                    getString(R.string.adv_disk_trim_reclaimed, rec, Labels.gb(before), Labels.gb(after), guest)
                } else {
                    getString(R.string.adv_disk_trim_zero, guest)
                }
            } catch (e: Exception) {
                tvDiskResult.text = getString(R.string.common_parse_failed, e.message ?: "", r.out.take(1200))
            }
            loadDiskInfo()
        }
        if (!started) tvDiskResult.text = getString(R.string.common_busy_wait)
    }

    // ---------------- mDNS Services Table (atomic validate-before-write) ----------------

    private fun loadServicesTable() {
        tvEditorMsg.text = getString(R.string.adv_mdns_loading)
        Actions.read("mdns-read", { RootShell.readFile(RootShell.SERVICES_FILE) }) { r ->
            if (isFinishing || isDestroyed) return@read
            if (r.ok) {
                etServices.setText(r.out)
                tvEditorMsg.text = getString(R.string.adv_mdns_loaded)
            } else {
                tvEditorMsg.text = getString(R.string.common_read_failed, r.code, r.text())
            }
        }
    }

    private fun reloadMdns() {
        val started = Actions.run("mdns-reload", { HaosCtl.mdnsReload() }) { r ->
            if (isFinishing || isDestroyed) return@run
            tvEditorMsg.text = if (r.ok) {
                getString(R.string.adv_mdns_reloaded, r.out.take(800))
            } else {
                getString(R.string.adv_mdns_reload_failed, r.code, r.text())
            }
            StatusStore.refresh()
        }
        if (!started) tvEditorMsg.text = getString(R.string.common_busy_wait)
    }

    private fun saveServicesReload() {
        val content = etServices.text.toString()
        val started = Actions.run("mdns-set", { HaosCtl.mdnsSet(content) }) { r ->
            if (isFinishing || isDestroyed) return@run
            tvEditorMsg.text = if (r.ok) {
                getString(R.string.adv_mdns_saved, r.out.take(800))
            } else {
                getString(R.string.adv_mdns_save_failed, r.code, r.text())
            }
            if (r.ok) loadServicesTable()
            StatusStore.refresh()
        }
        if (!started) tvEditorMsg.text = getString(R.string.common_busy_wait)
    }

    private fun color(res: Int): Int = themeColor(res)

    private fun cleanMonitor(s: String): String {
        return s
            .replace("\u001B", "")
            .replace(Regex("\\[(?:K|D|C|A|B|J|H|2J|\\?25[lh])"), "")
            .replace("\r", "")
            .trim()
    }
}
