package com.haos.ctl

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import org.json.JSONObject

/** Infrequent tools moved out of Settings, each with a plain-language description. */
class AdvancedActivity : BaseActivity() {

    private data class Cmd(val label: String, val value: String)
    private data class Finding(val tone: String, val title: String, val detail: String, val hint: String)

    private lateinit var tvDoctorResult: TextView
    private lateinit var tvBatteryResult: TextView
    private lateinit var tvMonitorResult: TextView
    private lateinit var etCmd: EditText
    private lateinit var etServices: EditText
    private lateinit var tvEditorMsg: TextView
    private lateinit var tvDiskInfo: TextView
    private lateinit var tvDiskResult: TextView
    private lateinit var tvDiagSummary: TextView
    private lateinit var tvDiagReport: TextView
    private lateinit var llDiagFindings: LinearLayout
    private lateinit var btnDiagDetail: Button
    private var diagRunning = false
    private var diagRaw = ""

    private val commands = listOf(
        Cmd("info usernet — 查看端口转发", "info usernet"),
        Cmd("info status — QEMU 运行状态", "info status"),
        Cmd("info cpus — vCPU 状态", "info cpus"),
        Cmd("system_reset — 强制复位（危险）", "system_reset"),
        Cmd("quit — 退出 QEMU（危险）", "quit"),
        Cmd("hostfwd_add — 添加端口转发", "hostfwd_add "),
        Cmd("hostfwd_remove — 删除端口转发（危险）", "hostfwd_remove ")
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_advanced)

        tvDoctorResult = findViewById(R.id.tvDoctorResult)
        tvBatteryResult = findViewById(R.id.tvBatteryResult)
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

        findViewById<View>(R.id.btnBack).setOnClickListener { finish() }
        findViewById<View>(R.id.btnDoctor).setOnClickListener { doctor() }
        findViewById<View>(R.id.btnBattery).setOnClickListener { requestBattery() }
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
            btnDiagDetail.text = if (show) "隐藏详细数据" else "显示详细数据"
        }
        loadServicesTable()
        loadDiskInfo()

        val sp = findViewById<Spinner>(R.id.spCommonCmd)
        val labels = mutableListOf("选择常用命令…")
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
        tvDoctorResult.text = "自检中…"
        Actions.read("环境自检", { HaosCtl.doctor() }) { r ->
            if (isFinishing || isDestroyed) return@read
            tvDoctorResult.text = if (r.ok) r.out else "自检失败 rc=${r.code}\n" + r.text()
        }
    }

    private fun requestBattery() {
        try {
            val pm = getSystemService(POWER_SERVICE) as PowerManager
            if (pm.isIgnoringBatteryOptimizations(packageName)) {
                tvBatteryResult.text = "已在电池优化白名单中。"
                return
            }
            startActivity(
                Intent(
                    Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:$packageName")
                )
            )
            tvBatteryResult.text = "已打开系统授权页面；请在弹窗中允许。"
        } catch (e: Exception) {
            tvBatteryResult.text = "无法请求白名单：${e.message}"
        }
    }

    private fun sendMonitor() {
        val cmd = etCmd.text.toString().trim()
        if (cmd.isEmpty()) {
            tvMonitorResult.text = "请输入命令，或从上方选择一个常用命令。"
            return
        }
        val verb = cmd.substringBefore(' ')
        val destructive = verb == "system_reset" || verb == "system_powerdown" ||
            verb == "quit" || verb == "hostfwd_remove"
        if (!destructive) {
            runMonitor(cmd, null)
            return
        }
        AlertDialog.Builder(this)
            .setTitle("确认执行危险命令")
            .setMessage("$cmd\n\n这会影响正在运行的 QEMU / HA。确定继续？")
            .setNegativeButton("取消", null)
            .setPositiveButton("确定") { _, _ ->
                val token = if (verb == "hostfwd_remove") HaosCtl.TOKEN_REMOVE_PORT else HaosCtl.TOKEN_STOP_QEMU
                runMonitor(cmd, token)
            }
            .show()
    }

    private fun runMonitor(cmd: String, token: String?) {
        tvMonitorResult.text = "执行中…"
        Actions.run("monitor", { HaosCtl.monitor(cmd, token) }) { r ->
            if (isFinishing || isDestroyed) return@run
            tvMonitorResult.text = (if (r.ok) "" else "rc=${r.code}\n") + cleanMonitor(r.text())
        }
    }

    // ---------------- 网络与解析诊断 ----------------

    private fun runNetDiag(deep: Boolean) {
        if (diagRunning) return
        diagRunning = true
        val quickBtn = findViewById<View>(R.id.btnDiagRun)
        val deepBtn = findViewById<View>(R.id.btnDiagDeep)
        quickBtn.isEnabled = false
        deepBtn.isEnabled = false

        tvDiagSummary.text = if (deep) {
            "深入诊断中（读取 guest 配置，约 30–120 秒）…"
        } else {
            "快速诊断中（只读）…"
        }
        tvDiagSummary.setTextColor(color(R.color.text_secondary))
        llDiagFindings.removeAllViews()
        diagRaw = ""
        tvDiagReport.text = ""
        tvDiagReport.visibility = View.GONE
        btnDiagDetail.visibility = View.GONE

        Actions.read("网络诊断", { HaosCtl.diagNetwork(deep) }) { r ->
            if (isFinishing || isDestroyed) return@read
            diagRunning = false
            quickBtn.isEnabled = true
            deepBtn.isEnabled = true
            val text = r.text()
            if (!r.ok) {
                tvDiagSummary.text = "诊断失败 rc=${r.code}"
                tvDiagSummary.setTextColor(color(R.color.warn))
                tvDiagReport.text = text
                tvDiagReport.visibility = View.VISIBLE
                btnDiagDetail.visibility = View.GONE
                return@read
            }
            renderDiagnosis(text)
        }
    }

    private fun renderDiagnosis(text: String) {
        var summary = "诊断完成"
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

        tvDiagSummary.text = summary
        tvDiagSummary.setTextColor(
            when {
                summary.contains("异常") -> color(R.color.warn)
                summary.contains("注意") -> color(R.color.caution)
                summary.startsWith("未发现") -> color(R.color.ok)
                else -> color(R.color.primary)
            }
        )

        llDiagFindings.removeAllViews()
        if (findings.isEmpty()) {
            addFindingView("info", "诊断输出", "没有解析到结构化发现，请查看详细数据。", "")
        } else {
            findings.forEach { addFindingView(it.tone, it.title, it.detail, it.hint) }
        }

        diagRaw = raw.toString().trimEnd()
        tvDiagReport.text = diagRaw
        btnDiagDetail.visibility = if (diagRaw.isBlank()) View.GONE else View.VISIBLE
        btnDiagDetail.text = "显示详细数据"
        tvDiagReport.visibility = View.GONE
    }

    private fun addFindingView(tone: String, title: String, detail: String, hint: String) {
        val toneColor = when (tone) {
            "bad" -> color(R.color.warn)
            "warn" -> color(R.color.caution)
            "ok" -> color(R.color.ok)
            else -> color(R.color.primary)
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        }
        box.addView(TextView(this).apply {
            text = "● $title"
            textSize = 13f
            setTextAppearance(this@AdvancedActivity, R.style.TextWeightSemiBold)
            setTextColor(toneColor)
        })
        if (detail.isNotBlank()) {
            box.addView(TextView(this).apply {
                text = detail
                textSize = 12f
                setTextColor(color(R.color.text_primary))
                setPadding(0, dp(2), 0, 0)
            })
        }
        if (hint.isNotBlank()) {
            box.addView(TextView(this).apply {
                text = "建议：$hint"
                textSize = 12f
                setTextColor(color(R.color.text_secondary))
                setPadding(0, dp(3), 0, 0)
            })
        }
        llDiagFindings.addView(box)
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    // ---------------- 虚拟磁盘 ----------------

    private fun loadDiskInfo() {
        tvDiskInfo.text = "读取中…"
        Actions.read("磁盘信息", { HaosCtl.diskInfo() }) { r ->
            if (isFinishing || isDestroyed) return@read
            if (!r.ok) {
                tvDiskInfo.text = "读取失败 rc=${r.code}\n" + r.text()
                return@read
            }
            try {
                val o = JSONObject(r.out)
                val fmt = o.optString("format", "unknown")
                val vmb = o.optInt("virtual_mb", 0)
                val amb = o.optInt("allocated_mb", 0)
                val hfree = o.optInt("host_free_mb", 0)
                val discard = o.optBoolean("discard", false)
                val sb = StringBuilder()
                sb.append("格式 ").append(fmt)
                    .append(" · 虚拟 ").append(Labels.gb(vmb)).append(" GB")
                    .append(" · 实际占用 ").append(Labels.gb(amb)).append(" GB\n")
                sb.append("手机剩余 ").append(Labels.gb(hfree)).append(" GB · discard=")
                    .append(if (discard) "on" else "off")
                if (!discard) sb.append("（未启用时 fstrim 不会缩小宿主文件）")
                tvDiskInfo.text = sb.toString()
            } catch (e: Exception) {
                tvDiskInfo.text = "解析失败：${e.message}\n" + r.out.take(1000)
            }
        }
    }

    private fun trimDisk() {
        AlertDialog.Builder(this)
            .setTitle("回收虚拟磁盘空间")
            .setMessage(
                "将让 HAOS guest 执行 fstrim：只丢弃文件系统标记为未使用的块，不会删除数据。\n\n" +
                    "在线执行，通常无需停机；串口被其它调试会话占用时会失败。继续？"
            )
            .setNegativeButton("取消", null)
            .setPositiveButton("开始回收") { _, _ -> doTrim() }
            .show()
    }

    private fun doTrim() {
        tvDiskResult.text = "回收中（几秒到一分钟）…"
        val started = Actions.run("回收磁盘", { HaosCtl.diskTrim() }) { r ->
            if (isFinishing || isDestroyed) return@run
            if (!r.ok) {
                tvDiskResult.text = "回收失败 rc=${r.code}\n" + r.text()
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
                    "已回收 ${rec} MB（${Labels.gb(before)} → ${Labels.gb(after)} GB）。\n${guest}"
                } else {
                    "未回收（0 MB）。若 guest 已执行 fstrim，说明空闲块本来就是稀疏空洞；" +
                        "只有先删除 guest 内的数据，再回收才会缩小镜像。\n${guest}"
                }
            } catch (e: Exception) {
                tvDiskResult.text = "解析失败：${e.message}\n" + r.out.take(1200)
            }
            loadDiskInfo()
        }
        if (!started) tvDiskResult.text = "有操作正在执行，请稍候"
    }

    // ---------------- mDNS 服务表（高级） ----------------

    private fun loadServicesTable() {
        tvEditorMsg.text = "读取服务表…"
        Actions.read("读取服务表", { RootShell.readFile(RootShell.SERVICES_FILE) }) { r ->
            if (isFinishing || isDestroyed) return@read
            if (r.ok) {
                etServices.setText(r.out)
                tvEditorMsg.text = "已载入当前服务表"
            } else {
                tvEditorMsg.text = "读取失败 rc=${r.code}\n" + r.text()
            }
        }
    }

    private fun reloadMdns() {
        val started = Actions.run("重载 mDNS", { HaosCtl.mdnsReload() }) { r ->
            if (isFinishing || isDestroyed) return@run
            tvEditorMsg.text = if (r.ok) {
                "mDNS 已重载\n" + r.out.take(800)
            } else {
                "重载失败 rc=${r.code}\n" + r.text()
            }
            StatusStore.refresh()
        }
        if (!started) tvEditorMsg.text = "有操作正在执行，请稍候"
    }

    private fun saveServicesReload() {
        val content = etServices.text.toString()
        val started = Actions.run("保存服务表", {
            val w = RootShell.writeFile(RootShell.SERVICES_FILE, content)
            if (!w.ok) w else HaosCtl.mdnsReload()
        }) { r ->
            if (isFinishing || isDestroyed) return@run
            tvEditorMsg.text = if (r.ok) {
                "已保存并重载 mDNS\n" + r.out.take(800)
            } else {
                "保存/重载失败 rc=${r.code}\n" + r.text()
            }
            loadServicesTable()
            StatusStore.refresh()
        }
        if (!started) tvEditorMsg.text = "有操作正在执行，请稍候"
    }

    private fun color(res: Int): Int = ContextCompat.getColor(this, res)

    /** 串口回显会带 ESC 光标控制序列，直接显示会变成 [K[D 堆叠。 */
    private fun cleanMonitor(s: String): String {
        return s
            .replace("\u001B", "")
            .replace(Regex("\\[(?:K|D|C|A|B|J|H|2J|\\?25[lh])"), "")
            .replace("\r", "")
            .trim()
    }
}
