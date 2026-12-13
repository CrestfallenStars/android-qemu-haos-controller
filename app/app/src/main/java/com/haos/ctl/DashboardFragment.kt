package com.haos.ctl

import android.content.Intent
import android.content.res.ColorStateList
import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ProgressBar
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import com.google.android.material.button.MaterialButton
import com.google.android.material.progressindicator.LinearProgressIndicator

class DashboardFragment : Fragment(), StatusStore.Listener, ThemeAware {

    private lateinit var tvState: TextView
    private lateinit var tvHaBadge: TextView
    private lateinit var tvSub: TextView
    private lateinit var tvInfoGuestUp: TextView
    private lateinit var tvInfoPid: TextView
    private lateinit var tvInfoCpu: TextView
    private lateinit var tvInfoRss: TextView
    private lateinit var tvInfoHa: TextView
    private lateinit var tvInfoSshd: TextView
    private lateinit var tvInfoMdns: TextView
    private lateinit var tvInfoPorts: TextView
    private lateinit var tvInfoSwap: TextView
    private lateinit var tvPhoneSwap: TextView
    private lateinit var cardPerfMonitor: View
    private lateinit var tvPerfMem: TextView
    private lateinit var tvPerfSwap: TextView
    private lateinit var pbMemUsage: LinearProgressIndicator
    private lateinit var pbSwapUsage: LinearProgressIndicator
    private lateinit var llMemState: View
    private lateinit var tvMemState: TextView
    private lateinit var tvMemHint: TextView
    private lateinit var pbBusy: ProgressBar
    private lateinit var btnToggle: MaterialButton
    private lateinit var btnStatusRefresh: MaterialButton
    private lateinit var tvAction: TextView
    private lateinit var tvMem: TextView
    private lateinit var tvDisk: TextView
    private lateinit var tvImage: TextView
    private lateinit var tvBoot: TextView
    private lateinit var tvNet: TextView

    private var actionBusy = false

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?
    ): View = inflater.inflate(R.layout.fragment_dashboard, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        tvState = view.findViewById(R.id.tvState)
        tvHaBadge = view.findViewById(R.id.tvHaBadge)
        tvSub = view.findViewById(R.id.tvSub)
        tvInfoGuestUp = view.findViewById(R.id.tvInfoGuestUp)
        tvInfoPid = view.findViewById(R.id.tvInfoPid)
        tvInfoCpu = view.findViewById(R.id.tvInfoCpu)
        tvInfoRss = view.findViewById(R.id.tvInfoRss)
        tvInfoHa = view.findViewById(R.id.tvInfoHa)
        tvInfoSshd = view.findViewById(R.id.tvInfoSshd)
        tvInfoMdns = view.findViewById(R.id.tvInfoMdns)
        tvInfoPorts = view.findViewById(R.id.tvInfoPorts)
        tvInfoSwap = view.findViewById(R.id.tvInfoSwap)
        tvPhoneSwap = view.findViewById(R.id.tvPhoneSwap)
        cardPerfMonitor = view.findViewById(R.id.cardPerfMonitor)
        tvPerfMem = view.findViewById(R.id.tvPerfMem)
        tvPerfSwap = view.findViewById(R.id.tvPerfSwap)
        pbMemUsage = view.findViewById(R.id.pbMemUsage)
        pbSwapUsage = view.findViewById(R.id.pbSwapUsage)
        llMemState = view.findViewById(R.id.llMemState)
        tvMemState = view.findViewById(R.id.tvMemState)
        tvMemHint = view.findViewById(R.id.tvMemHint)
        pbBusy = view.findViewById(R.id.pbBusy)
        btnToggle = view.findViewById(R.id.btnToggle)
        btnStatusRefresh = view.findViewById(R.id.btnStatusRefresh)
        tvAction = view.findViewById(R.id.tvAction)
        tvMem = view.findViewById(R.id.tvMem)
        tvDisk = view.findViewById(R.id.tvDisk)
        tvImage = view.findViewById(R.id.tvImage)
        tvBoot = view.findViewById(R.id.tvBoot)
        tvNet = view.findViewById(R.id.tvNet)

        btnStatusRefresh.setOnClickListener {
            btnStatusRefresh.text = "刷新中…"
            StatusStore.refresh()
        }
        btnToggle.setOnClickListener { toggle() }
        view.findViewById<View>(R.id.btnOpenUi).setOnClickListener { openUi() }
        view.findViewById<View>(R.id.btnRestart).setOnClickListener {
            confirm(
                "重启 HAOS（重建 QEMU）",
                "将停止当前 QEMU 并按最新 app.config.json 重新启动，HA 约需 10–20 分钟恢复。",
                "重启"
            ) {
                runAction("重启") { HaosCtl.restart() }
            }
        }
        view.findViewById<View>(R.id.btnReset).setOnClickListener {
            confirm(
                "强制复位",
                "等价于 monitor system_reset（不重建 QEMU 进程，不加载新启动参数），会立即中断当前 HA 会话。",
                "复位"
            ) {
                runAction("强制复位") { HaosCtl.reset() }
            }
        }
        render(StatusStore.latest())
    }

    override fun onStart() {
        super.onStart()
        StatusStore.addListener(this)
    }

    override fun onStop() {
        StatusStore.removeListener(this)
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        if (view != null) render(StatusStore.latest())
    }

    override fun onHiddenChanged(hidden: Boolean) {
        super.onHiddenChanged(hidden)
        if (!hidden && view != null) render(StatusStore.latest())
    }

    override fun onStatus(s: StatusStore.Snapshot) {
        if (isAdded && view != null) render(s)
    }

    override fun onThemeUpdated(palette: ThemePalette) {
        if (!isAdded || view == null) return
        pbMemUsage.trackColor = palette.progressTrack
        pbSwapUsage.trackColor = palette.progressTrack
        render(StatusStore.latest())
    }

    private fun render(s: StatusStore.Snapshot) {
        val st = s.status
        val phase = StatusPhase.of(st, s.error, s.uiFailStreak)

        tvState.text = phase.label
        tvState.setTextColor(toneColor(phase.tone))
        tvSub.text = phase.hint
        tvSub.visibility = if (phase.hint.isBlank()) View.GONE else View.VISIBLE
        btnStatusRefresh.text = "立即刷新"

        val showPerf = UiPrefs.showPerfMonitor(requireContext())
        cardPerfMonitor.visibility = if (showPerf) View.VISIBLE else View.GONE

        if (st == null) {
            tvHaBadge.text = "HA 网页 —"
            haPill(tvHaBadge, 0)
            clearGrid()
            if (!actionBusy) pbBusy.visibility = if (s.loading) View.VISIBLE else View.GONE
            return
        }

        if (!actionBusy) pbBusy.visibility = View.GONE

        tvHaBadge.text = when {
            !st.qemuRunning -> "HA 网页未启动"
            st.uiHttp in 200..399 -> "HA 网页正常 (${st.uiHttp})"
            st.uiHttp == 0 && phase.label == "启动中" -> "HA 网页未就绪"
            st.uiHttp == 0 -> "HA 网页无响应"
            else -> "HA 网页异常 (${st.uiHttp})"
        }
        haPill(tvHaBadge, if (st.qemuRunning) st.uiHttp else 0)

        tvInfoGuestUp.text = phase.uptime.ifBlank { "—" }
        tvInfoPid.text = if (st.qemuRunning) st.qemuPid.toString() else "—"
        tvInfoCpu.text = if (st.qemuRunning) "${st.cpuPct}%" else "—"
        val memMax = st.memMaxMb
        tvInfoRss.text = when {
            !st.qemuRunning -> "—"
            memMax > 0 -> "${st.rssMb} / $memMax MB"
            else -> "${st.rssMb} MB"
        }
        tvInfoHa.text = when {
            !st.qemuRunning -> "—"
            st.uiHttp == 0 -> "无响应"
            st.uiHttp in 200..399 -> "正常 (${st.uiHttp})"
            else -> "异常 (${st.uiHttp})"
        }
        tvInfoSshd.text = if (st.sshdRunning) "运行" else "停止"
        tvInfoMdns.text = if (st.mdnsRunning) "运行 · ${st.mdnsServices} 条" else "已停止"

        val listening = st.ports.count { it.listening }
        tvInfoPorts.text = if (st.ports.isEmpty()) "—" else "$listening/${st.ports.size} 可达"

        val swapUsed = (st.swapTotalMb - st.swapFreeMb).coerceAtLeast(0)
        tvInfoSwap.text = when {
            !st.qemuRunning -> "—"
            memMax > 0 -> "${st.qemuSwapMb} / $memMax MB"
            else -> "${st.qemuSwapMb} MB"
        }
        tvPhoneSwap.text = if (st.swapTotalMb <= 0) {
            "未启用"
        } else {
            "${Labels.gb(swapUsed)} / ${Labels.gb(st.swapTotalMb)} GB"
        }

        val memUsedMb = (st.memTotalMb - st.memAvailMb).coerceAtLeast(0)
        val memUsedPct = if (st.memTotalMb > 0) {
            (memUsedMb * 100 / st.memTotalMb).coerceIn(0, 100)
        } else 0
        tvPerfMem.text = if (st.memTotalMb > 0) "$memUsedMb / ${st.memTotalMb} MB ($memUsedPct%)" else "—"
        pbMemUsage.trackColor = color(R.color.progress_track)
        pbMemUsage.setProgressCompat(memUsedPct, true)
        pbMemUsage.setIndicatorColor(higherIsWorse(memUsedPct, 75, 88))

        val swapPct = if (st.swapTotalMb > 0) (swapUsed * 100 / st.swapTotalMb).coerceIn(0, 100) else 0
        tvPerfSwap.text = if (st.swapTotalMb > 0) {
            "${Labels.gb(swapUsed)} / ${Labels.gb(st.swapTotalMb)} GB ($swapPct%)"
        } else {
            "未启用"
        }
        pbSwapUsage.trackColor = color(R.color.progress_track)
        pbSwapUsage.setProgressCompat(swapPct, true)
        pbSwapUsage.setIndicatorColor(higherIsWorse(swapPct, 35, 65))

        renderMemState(st, swapUsed, swapPct)

        btnToggle.text = if (st.qemuRunning) "停止" else "启动"
        btnToggle.backgroundTintList = ColorStateList.valueOf(
            color(if (st.qemuRunning) R.color.button_danger else R.color.button_primary)
        )

        tvMem.text = "可用 ${st.memAvailMb} MB / 总 ${st.memTotalMb} MB"
        tvDisk.text = "${st.diskFreeMb} MB"
        tvImage.text = "${st.imageMb} MB"
        tvBoot.text = "${st.rounds} 轮 · 重启 ${st.reboots} 次 · A_TRY ${if (st.aTry < 0) "n/a" else st.aTry}"
        tvNet.text = st.lanIp.ifBlank { "未检测到" }
        renderHealthColors(st, listening)
    }

    private fun renderHealthColors(st: Status, listening: Int) {
        val neutral = color(R.color.text_primary)
        val muted = color(R.color.text_secondary)

        tvInfoPid.setTextColor(neutral)
        tvInfoRss.setTextColor(neutral)
        tvInfoGuestUp.setTextColor(neutral)
        // SSH / mDNS：正常运行为中性灰，仅异常（停止）时标红，避免界面颜色滥用
        tvInfoSshd.setTextColor(if (st.sshdRunning) muted else color(R.color.warn))
        tvInfoMdns.setTextColor(if (st.mdnsRunning) muted else color(R.color.warn))
        tvPhoneSwap.setTextColor(neutral)
        tvPerfMem.setTextColor(neutral)
        tvPerfSwap.setTextColor(neutral)
        tvImage.setTextColor(neutral)
        tvBoot.setTextColor(neutral)
        tvNet.setTextColor(neutral)

        val diskMin = st.diskMinFreeMb.coerceAtLeast(512)
        tvDisk.setTextColor(lowerIsWorse(st.diskFreeMb, diskMin * 2, diskMin))

        if (!st.qemuRunning) {
            tvInfoCpu.setTextColor(muted)
            tvInfoHa.setTextColor(muted)
            tvInfoPorts.setTextColor(muted)
            tvInfoSwap.setTextColor(muted)
            tvMem.setTextColor(muted)
            return
        }

        tvInfoCpu.setTextColor(higherIsWorse(st.cpuPct, 60, 85))
        tvInfoSwap.setTextColor(higherIsWorse(st.qemuSwapMb, 256, 768))
        tvInfoPorts.setTextColor(
            when {
                st.ports.isEmpty() -> neutral
                listening == st.ports.size -> color(R.color.ok)
                listening == 0 -> color(R.color.warn)
                else -> color(R.color.caution)
            }
        )
        tvInfoHa.setTextColor(
            if (st.uiHttp in 200..399) color(R.color.ok) else color(R.color.warn)
        )
        val availPct = if (st.memTotalMb > 0) st.memAvailMb * 100 / st.memTotalMb else 100
        tvMem.setTextColor(lowerIsWorse(availPct, 25, 12))
    }

    private fun higherIsWorse(value: Int, cautionAt: Int, warnAt: Int): Int = when {
        value >= warnAt -> color(R.color.warn)
        value >= cautionAt -> color(R.color.caution)
        else -> color(R.color.ok)
    }

    private fun lowerIsWorse(value: Int, cautionAt: Int, warnAt: Int): Int = when {
        value <= warnAt -> color(R.color.warn)
        value <= cautionAt -> color(R.color.caution)
        else -> color(R.color.ok)
    }

    private fun renderMemState(st: Status, swapUsed: Int, swapPct: Int) {
        val show = UiPrefs.showMemoryIndicator(requireContext())
        if (!show || !st.qemuRunning) {
            llMemState.visibility = View.GONE
            return
        }
        llMemState.visibility = View.VISIBLE

        val availPct = if (st.memTotalMb > 0) st.memAvailMb * 100 / st.memTotalMb else 0
        val tight = availPct < 12 || swapPct >= 60 || st.qemuSwapMb >= 768
        val normal = availPct < 25 || swapPct >= 30 || st.qemuSwapMb >= 256

        when {
            tight -> {
                tvMemState.text = "内存紧张"
                tvMemState.background = themeDrawable(R.drawable.bg_pill_bad)
                tvMemState.setTextColor(color(R.color.warn))
                tvMemHint.text = "QEMU 已换出 ${st.qemuSwapMb} MB；手机可用 ${st.memAvailMb} MB，swap 已用 $swapPct%。性能可能下降。"
                tvMemHint.setTextColor(color(R.color.warn))
            }
            normal -> {
                tvMemState.text = "状况一般"
                tvMemState.background = themeDrawable(R.drawable.bg_pill_caution)
                tvMemState.setTextColor(color(R.color.caution))
                tvMemHint.text = "QEMU 已换出 ${st.qemuSwapMb} MB；内存尚可，但 swap 已开始使用。"
                tvMemHint.setTextColor(color(R.color.caution))
            }
            else -> {
                tvMemState.text = "内存宽松"
                tvMemState.background = themeDrawable(R.drawable.bg_pill_ok)
                tvMemState.setTextColor(color(R.color.ok))
                tvMemHint.text = "QEMU 已换出 ${st.qemuSwapMb} MB；手机可用 ${st.memAvailMb} MB，内存宽松。"
                tvMemHint.setTextColor(color(R.color.text_secondary))
            }
        }
    }

    private fun clearGrid() {
        val muted = color(R.color.text_secondary)
        for (v in listOf(
            tvInfoGuestUp, tvInfoPid, tvInfoCpu, tvInfoRss, tvInfoHa, tvInfoSshd,
            tvInfoMdns, tvInfoPorts, tvInfoSwap, tvPhoneSwap, tvPerfMem, tvPerfSwap,
            tvMem, tvDisk, tvImage, tvBoot, tvNet
        )) {
            v.text = "—"
            v.setTextColor(muted)
        }
        pbMemUsage.setProgressCompat(0, false)
        pbSwapUsage.setProgressCompat(0, false)
        llMemState.visibility = View.GONE
    }

    private fun toggle() {
        val st = StatusStore.latest().status
        if (st?.qemuRunning == true) {
            confirm("停止 HAOS", "将执行优雅关机（最长等待 60 秒后强制关闭）。确定继续？", "停止") {
                runAction("停止") { HaosCtl.stop(false) }
            }
        } else {
            runAction("启动") { HaosCtl.start() }
        }
    }

    private fun openUi() {
        val st = StatusStore.latest().status
        val ip = st?.lanIp?.takeIf { it.isNotBlank() } ?: "127.0.0.1"
        val port = st?.uiPort?.takeIf { it in 1..65535 } ?: 8123
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("http://$ip:$port/")))
        } catch (e: Exception) {
            showActionText("无法打开浏览器：${e.message}")
        }
    }

    private fun showActionText(msg: String) {
        tvAction.text = msg
        tvAction.visibility = if (msg.isBlank()) View.GONE else View.VISIBLE
    }

    private fun runAction(
        label: String,
        formatter: ((RootShell.Result) -> String)? = null,
        block: () -> RootShell.Result
    ) {
        val started = Actions.run(label, block) { r ->
            actionBusy = false
            if (!isAdded || view == null) return@run
            pbBusy.visibility = View.GONE
            showActionText(formatter?.invoke(r) ?: formatResult(label, r))
            StatusStore.refresh()
        }
        if (!started) {
            showActionText("有操作正在执行，请稍候")
            return
        }
        actionBusy = true
        pbBusy.visibility = View.VISIBLE
        showActionText("$label 执行中…")
    }

    private fun formatResult(label: String, r: RootShell.Result): String {
        if (!r.ok) return "$label 失败 rc=${r.code}\n" + r.text()
        val out = r.out.trim()
        return if (out.isEmpty()) "$label 完成" else "$label 完成\n" + out.take(4000)
    }

    private fun confirm(title: String, message: String, positive: String, action: () -> Unit) {
        alertDialogBuilder()
            .setTitle(title)
            .setMessage(message)
            .setNegativeButton("取消", null)
            .setPositiveButton(positive) { _, _ -> action() }
            .show()
    }

    private fun haPill(tv: TextView, uiHttp: Int) {
        when {
            uiHttp in 200..399 -> {
                tv.background = themeDrawable(R.drawable.bg_pill_ok)
                tv.setTextColor(color(R.color.ok))
            }
            uiHttp == 0 -> {
                tv.background = themeDrawable(R.drawable.bg_pill_idle)
                tv.setTextColor(color(R.color.text_secondary))
            }
            else -> {
                tv.background = themeDrawable(R.drawable.bg_pill_bad)
                tv.setTextColor(color(R.color.warn))
            }
        }
    }

    private fun toneColor(tone: StatusPhase.Tone): Int = when (tone) {
        StatusPhase.Tone.OK -> color(R.color.ok)
        StatusPhase.Tone.INFO -> color(R.color.primary)
        StatusPhase.Tone.WARN -> color(R.color.warn)
        StatusPhase.Tone.IDLE -> color(R.color.text_secondary)
    }

    private fun color(res: Int): Int = themeColor(res)
}
