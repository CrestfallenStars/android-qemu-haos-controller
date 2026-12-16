package com.haos.ctl

import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import com.google.android.material.button.MaterialButton
import com.google.android.material.progressindicator.LinearProgressIndicator

class DashboardFragment : Fragment(), StatusStore.Listener, SetupStateStore.Listener, ThemeAware {

    private lateinit var cardSetupBanner: NoticeBannerView
    private lateinit var cardActionNotice: NoticeBannerView
    private lateinit var bannerControlAction: NoticeBannerView
    private lateinit var llDashboardCards: LinearLayout
    private lateinit var cardControl: View
    private lateinit var cardStatus: View
    private lateinit var cardPhone: View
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
    private lateinit var tvPerfPanelSub: TextView
    private lateinit var llChartBars: View
    private lateinit var llChartCpu: View
    private lateinit var llChartQemuMem: View
    private lateinit var llChartHostMem: View
    private lateinit var llChartSwapPressure: View
    private lateinit var llChartServiceHealth: View
    private lateinit var llChartLogActivity: View
    private lateinit var llChartStorage: View
    private lateinit var tvPerfEmptyHint: View
    private lateinit var tvChartCpuLegend: TextView
    private lateinit var tvChartQemuLegend: TextView
    private lateinit var tvChartHostLegend: TextView
    private lateinit var tvChartSwapPressureLegend: TextView
    private lateinit var tvChartServiceHealthLegend: TextView
    private lateinit var tvChartLogActivityLegend: TextView
    private lateinit var tvChartStorageLegend: TextView
    private lateinit var chartCpu: PerfChartView
    private lateinit var chartQemuMem: PerfChartView
    private lateinit var chartHostMem: PerfChartView
    private lateinit var chartSwapPressure: PerfChartView
    private lateinit var chartServiceHealth: PerfChartView
    private lateinit var chartLogActivity: PerfChartView
    private lateinit var chartStorage: PerfChartView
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
    private lateinit var tvMem: TextView
    private lateinit var tvDisk: TextView
    private lateinit var tvImage: TextView
    private lateinit var tvBoot: TextView
    private lateinit var tvNet: TextView

    private var actionBusy = false
    private var pendingControlNotice: ControlActionNoticeLogic.PendingControlNotice? = null

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?
    ): View = inflater.inflate(R.layout.fragment_dashboard, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        cardSetupBanner = view.findViewById(R.id.cardSetupBanner)
        cardActionNotice = view.findViewById(R.id.cardActionNotice)
        bannerControlAction = view.findViewById(R.id.bannerControlAction)
        llDashboardCards = view.findViewById(R.id.llDashboardCards)
        cardControl = view.findViewById(R.id.cardControl)
        cardStatus = view.findViewById(R.id.cardStatus)
        cardPhone = view.findViewById(R.id.cardPhone)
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
        tvPerfPanelSub = view.findViewById(R.id.tvPerfPanelSub)
        llChartBars = view.findViewById(R.id.llChartBars)
        llChartCpu = view.findViewById(R.id.llChartCpu)
        llChartQemuMem = view.findViewById(R.id.llChartQemuMem)
        llChartHostMem = view.findViewById(R.id.llChartHostMem)
        llChartSwapPressure = view.findViewById(R.id.llChartSwapPressure)
        llChartServiceHealth = view.findViewById(R.id.llChartServiceHealth)
        llChartLogActivity = view.findViewById(R.id.llChartLogActivity)
        llChartStorage = view.findViewById(R.id.llChartStorage)
        tvPerfEmptyHint = view.findViewById(R.id.tvPerfEmptyHint)
        tvChartCpuLegend = view.findViewById(R.id.tvChartCpuLegend)
        tvChartQemuLegend = view.findViewById(R.id.tvChartQemuLegend)
        tvChartHostLegend = view.findViewById(R.id.tvChartHostLegend)
        tvChartSwapPressureLegend = view.findViewById(R.id.tvChartSwapPressureLegend)
        tvChartServiceHealthLegend = view.findViewById(R.id.tvChartServiceHealthLegend)
        tvChartLogActivityLegend = view.findViewById(R.id.tvChartLogActivityLegend)
        tvChartStorageLegend = view.findViewById(R.id.tvChartStorageLegend)
        chartCpu = view.findViewById(R.id.chartCpu)
        chartQemuMem = view.findViewById(R.id.chartQemuMem)
        chartHostMem = view.findViewById(R.id.chartHostMem)
        chartSwapPressure = view.findViewById(R.id.chartSwapPressure)
        chartServiceHealth = view.findViewById(R.id.chartServiceHealth)
        chartLogActivity = view.findViewById(R.id.chartLogActivity)
        chartStorage = view.findViewById(R.id.chartStorage)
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
        tvMem = view.findViewById(R.id.tvMem)
        tvDisk = view.findViewById(R.id.tvDisk)
        tvImage = view.findViewById(R.id.tvImage)
        tvBoot = view.findViewById(R.id.tvBoot)
        tvNet = view.findViewById(R.id.tvNet)

        btnStatusRefresh.setOnClickListener {
            btnStatusRefresh.text = getString(R.string.dash_btn_refreshing)
            StatusStore.refresh()
        }
        btnToggle.setOnClickListener { toggle() }
        view.findViewById<View>(R.id.btnOpenUi).setOnClickListener { openUi() }
        view.findViewById<View>(R.id.btnRestart).setOnClickListener {
            confirm(
                getString(R.string.dash_confirm_restart_title),
                getString(R.string.dash_confirm_restart_msg),
                getString(R.string.dash_confirm_restart_btn)
            ) {
                runAction(
                    ControlActionNoticeLogic.ActionKind.RESTART,
                    getString(R.string.dash_confirm_restart_btn)
                ) { HaosCtl.restart() }
            }
        }
        view.findViewById<View>(R.id.btnReset).setOnClickListener {
            confirm(
                getString(R.string.dash_confirm_reset_title),
                getString(R.string.dash_confirm_reset_msg),
                getString(R.string.dash_confirm_reset_btn)
            ) {
                runAction(
                    ControlActionNoticeLogic.ActionKind.RESET,
                    getString(R.string.dash_btn_reset)
                ) { HaosCtl.reset() }
            }
        }
        applyDashboardCardLayout()
        render(StatusStore.latest())
    }

    override fun onStart() {
        super.onStart()
        StatusStore.addListener(this)
        SetupStateStore.addListener(this)
        SetupStateStore.refresh()
    }

    override fun onStop() {
        SetupStateStore.removeListener(this)
        StatusStore.removeListener(this)
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        if (view != null) {
            render(StatusStore.latest())
            SetupStateStore.refresh()
        }
    }

    override fun onHiddenChanged(hidden: Boolean) {
        super.onHiddenChanged(hidden)
        if (!hidden && view != null) {
            render(StatusStore.latest())
            renderSetupBanner(SetupStateStore.latest())
        }
    }

    override fun onStatus(s: StatusStore.Snapshot) {
        if (isAdded && view != null) render(s)
    }

    override fun onSetupState(s: SetupStateStore.Snapshot) {
        if (isAdded && view != null) renderSetupBanner(s)
    }

    private fun renderSetupBanner(s: SetupStateStore.Snapshot) {
        val show = s.needsSetupBanner && !SetupStateStore.bannerDismissedThisSession
        if (show) {
            cardSetupBanner.bind(
                NoticeBannerView.Spec(
                    style = NoticeBannerView.Style.ERROR,
                    title = s.bannerTitle,
                    body = s.bannerDetail,
                    compact = false,
                    dismissible = true,
                    dismissContentDescription = getString(R.string.dash_banner_cd_dismiss),
                    selectableBody = false,
                    actionText = getString(R.string.dash_banner_cta),
                    onDismiss = {
                        SetupStateStore.bannerDismissedThisSession = true
                        cardSetupBanner.hide()
                    },
                    onAction = {
                        startActivity(
                            Intent(requireContext(), SetupWizardActivity::class.java)
                                .putExtra(SetupWizardActivity.EXTRA_FROM_SETTINGS, false)
                        )
                    }
                )
            )
        } else {
            cardSetupBanner.hide()
        }
    }

    override fun onThemeUpdated(palette: ThemePalette) {
        if (!isAdded || view == null) return
        pbMemUsage.trackColor = palette.progressTrack
        pbSwapUsage.trackColor = palette.progressTrack
        cardSetupBanner.applyPalette(palette)
        cardActionNotice.applyPalette(palette)
        bannerControlAction.applyPalette(palette)
        applyDashboardCardLayout()
        render(StatusStore.latest())
    }

    private fun render(s: StatusStore.Snapshot) {
        val st = s.status
        val phase = StatusPhase.of(st, s.error, s.uiFailStreak)

        val pending = pendingControlNotice
        if (pending != null && ControlActionNoticeLogic.shouldDismissControlNotice(pending, s, phase)) {
            pendingControlNotice = null
            bannerControlAction.hide()
        }

        tvState.text = phase.label
        tvState.setTextColor(toneColor(phase.tone))
        tvSub.text = phase.hint
        tvSub.visibility = if (phase.hint.isBlank()) View.GONE else View.VISIBLE
        btnStatusRefresh.text = getString(R.string.dash_btn_refresh_now)

        applyDashboardCardLayout()

        if (st == null) {
            tvHaBadge.text = getString(R.string.dash_ha_web_dash)
            haPill(tvHaBadge, 0)
            clearGrid()
            renderPerfCharts(null)
            if (!actionBusy) pbBusy.visibility = if (s.loading) View.VISIBLE else View.GONE
            return
        }

        if (!actionBusy) pbBusy.visibility = View.GONE

        tvHaBadge.text = when {
            !st.qemuRunning -> getString(R.string.dash_ha_web_stopped)
            st.uiHttp in 200..399 -> getString(R.string.dash_ha_web_ok, st.uiHttp)
            st.uiHttp == 0 && phase.kind == StatusPhase.Kind.BOOTING -> getString(R.string.dash_ha_web_booting)
            st.uiHttp == 0 -> getString(R.string.dash_ha_web_unresponsive)
            else -> getString(R.string.dash_ha_web_error, st.uiHttp)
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
            st.uiHttp == 0 -> getString(R.string.dash_web_no_resp)
            st.uiHttp in 200..399 -> getString(R.string.dash_web_ok, st.uiHttp)
            else -> getString(R.string.dash_web_err, st.uiHttp)
        }
        tvInfoSshd.text = getString(if (st.sshdRunning) R.string.common_running else R.string.common_stopped)
        tvInfoMdns.text = if (st.mdnsRunning) {
            getString(R.string.dash_mdns_running_count, st.mdnsServices)
        } else {
            getString(R.string.common_stopped)
        }

        val listening = st.ports.count { it.listening }
        tvInfoPorts.text = if (st.ports.isEmpty()) "—" else getString(R.string.dash_ports_reachable, listening, st.ports.size)

        val swapUsed = (st.swapTotalMb - st.swapFreeMb).coerceAtLeast(0)
        tvInfoSwap.text = when {
            !st.qemuRunning -> "—"
            memMax > 0 -> "${st.qemuSwapMb} / $memMax MB"
            else -> "${st.qemuSwapMb} MB"
        }
        tvPhoneSwap.text = if (st.swapTotalMb <= 0) {
            getString(R.string.common_not_enabled)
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
            getString(R.string.common_not_enabled)
        }
        pbSwapUsage.trackColor = color(R.color.progress_track)
        pbSwapUsage.setProgressCompat(swapPct, true)
        pbSwapUsage.setIndicatorColor(higherIsWorse(swapPct, 35, 65))

        renderMemState(st, swapUsed, swapPct)

        btnToggle.text = getString(if (st.qemuRunning) R.string.dash_btn_stop else R.string.dash_btn_start)
        btnToggle.backgroundTintList = ColorStateList.valueOf(
            color(if (st.qemuRunning) R.color.button_danger else R.color.button_primary)
        )

        tvMem.text = getString(R.string.dash_mem_avail_total, st.memAvailMb, st.memTotalMb)
        tvDisk.text = "${st.diskFreeMb} MB"
        tvImage.text = "${st.imageMb} MB"
        tvBoot.text = getString(
            R.string.dash_boot_rounds_val,
            st.rounds,
            st.reboots,
            if (st.aTry < 0) "n/a" else st.aTry.toString()
        )
        tvNet.text = st.lanIp.ifBlank { getString(R.string.common_not_detected) }
        renderHealthColors(st, listening)
        renderPerfCharts(st)
    }

    /** Reorders and shows/hides Dashboard cards & perf chart items per [UiPrefs] in real time. */
    private fun applyDashboardCardLayout() {
        val ctx = context ?: return
        val order = UiPrefs.dashboardCardOrder(ctx)
        val map = mapOf(
            UiPrefs.CARD_CONTROL to cardControl,
            UiPrefs.CARD_STATUS to cardStatus,
            UiPrefs.CARD_PHONE to cardPhone,
            UiPrefs.CARD_PERF to cardPerfMonitor
        )
        val gapPx = (12 * resources.displayMetrics.density).toInt()

        // Reorder cards in place before the trailing bottom spacer
        var firstVisible = true
        order.forEachIndexed { idx, id ->
            val v = map[id] ?: return@forEachIndexed
            val visible = UiPrefs.isDashboardCardVisible(ctx, id)
            v.visibility = if (visible) View.VISIBLE else View.GONE
            if (llDashboardCards.indexOfChild(v) != idx) {
                llDashboardCards.removeView(v)
                llDashboardCards.addView(v, idx)
            }
            val lp = v.layoutParams as? LinearLayout.LayoutParams
            if (lp != null) {
                val targetTop = if (!visible || firstVisible) 0 else gapPx
                if (lp.topMargin != targetTop) {
                    lp.topMargin = targetTop
                    v.layoutParams = lp
                }
            }
            if (visible) firstVisible = false
        }

        // Per-chart visibility inside Performance Monitor Panel
        val showBars = UiPrefs.isPerfChartEnabled(ctx, UiPrefs.CHART_BARS)
        val showCpu = UiPrefs.isPerfChartEnabled(ctx, UiPrefs.CHART_CPU)
        val showQemu = UiPrefs.isPerfChartEnabled(ctx, UiPrefs.CHART_QEMU_MEM)
        val showHost = UiPrefs.isPerfChartEnabled(ctx, UiPrefs.CHART_HOST_MEM)
        val showSwapP = UiPrefs.isPerfChartEnabled(ctx, UiPrefs.CHART_SWAP_PRESSURE)
        val showHealth = UiPrefs.isPerfChartEnabled(ctx, UiPrefs.CHART_SERVICE_HEALTH)
        val showLog = UiPrefs.isPerfChartEnabled(ctx, UiPrefs.CHART_LOG_ACTIVITY)
        val showStorage = UiPrefs.isPerfChartEnabled(ctx, UiPrefs.CHART_STORAGE)

        llChartBars.visibility = if (showBars) View.VISIBLE else View.GONE
        llChartCpu.visibility = if (showCpu) View.VISIBLE else View.GONE
        llChartQemuMem.visibility = if (showQemu) View.VISIBLE else View.GONE
        llChartHostMem.visibility = if (showHost) View.VISIBLE else View.GONE
        llChartSwapPressure.visibility = if (showSwapP) View.VISIBLE else View.GONE
        llChartServiceHealth.visibility = if (showHealth) View.VISIBLE else View.GONE
        llChartLogActivity.visibility = if (showLog) View.VISIBLE else View.GONE
        llChartStorage.visibility = if (showStorage) View.VISIBLE else View.GONE

        val anyChart = showBars || showCpu || showQemu || showHost || showSwapP || showHealth || showLog || showStorage
        tvPerfEmptyHint.visibility = if (!anyChart) View.VISIBLE else View.GONE
    }

    private fun renderPerfCharts(st: Status?) {
        val ctx = context ?: return
        val xScale = UiPrefs.perfChartXScale(ctx)
        tvPerfPanelSub.text = getString(R.string.dash_perf_sub, xScale.shortLabel)

        val samples = PerfHistoryStore.snapshot()
        val label = color(R.color.text_secondary)

        // Vivid high-contrast curve colors tailored for dark chart canvas (#0F172A)
        val skyBlue = Color.parseColor("#38BDF8")
        val coralRed = Color.parseColor("#FB7185")
        val emerald = Color.parseColor("#34D399")
        val amber = Color.parseColor("#FBBF24")
        val violet = Color.parseColor("#A78BFA")
        val teal = Color.parseColor("#2DD4BF")

        if (samples.isEmpty()) {
            tvChartCpuLegend.text = "—"
            tvChartQemuLegend.text = "—"
            tvChartHostLegend.text = "—"
            tvChartSwapPressureLegend.text = "—"
            tvChartServiceHealthLegend.text = "—"
            tvChartLogActivityLegend.text = "—"
            tvChartStorageLegend.text = "—"
            chartCpu.setData(emptyList(), emptyList(), xScale.windowSec, xScale.stepSec, unit = "%", hardCeiling = 100f)
            chartQemuMem.setData(emptyList(), emptyList(), xScale.windowSec, xScale.stepSec, unit = "MB", hardCeiling = null)
            chartHostMem.setData(emptyList(), emptyList(), xScale.windowSec, xScale.stepSec, unit = "%", hardCeiling = 100f)
            chartSwapPressure.setData(emptyList(), emptyList(), xScale.windowSec, xScale.stepSec, unit = "%", hardCeiling = 100f)
            chartServiceHealth.setData(emptyList(), emptyList(), xScale.windowSec, xScale.stepSec, unit = "%", hardCeiling = 100f)
            chartLogActivity.setData(emptyList(), emptyList(), xScale.windowSec, xScale.stepSec, unit = "KB/m", hardCeiling = null)
            chartStorage.setData(emptyList(), emptyList(), xScale.windowSec, xScale.stepSec, unit = "MB", hardCeiling = null)
            return
        }

        val ts = samples.map { it.atMs }
        val last = samples.last()

        // 1. QEMU CPU %
        val cpuVals = samples.map { it.cpuPct.toFloat() }
        val cpuNow = last.cpuPct
        val cpuPeak = samples.maxOf { it.cpuPct }
        tvChartCpuLegend.text = if (st?.qemuRunning == false) {
            getString(R.string.common_stopped)
        } else {
            getString(R.string.dash_legend_cpu, cpuNow, cpuPeak)
        }
        tvChartCpuLegend.setTextColor(if (st?.qemuRunning == false) label else higherIsWorse(cpuNow, 60, 85))
        chartCpu.setData(
            timestamps = ts,
            series = listOf(PerfChartView.Series(cpuVals, skyBlue, fillArea = true)),
            windowSec = xScale.windowSec,
            stepSec = xScale.stepSec,
            unit = "%",
            hardCeiling = if (cpuPeak > 100) null else 100f
        )

        // 2. QEMU RSS vs Swap (MB)
        val rssVals = samples.map { it.qemuRssMb.toFloat() }
        val qSwapVals = samples.map { it.qemuSwapMb.toFloat() }
        tvChartQemuLegend.text = if (st?.qemuRunning == false) {
            getString(R.string.common_stopped)
        } else {
            getString(R.string.dash_legend_qemu_mem, last.qemuRssMb, last.qemuSwapMb)
        }
        chartQemuMem.setData(
            timestamps = ts,
            series = listOf(
                PerfChartView.Series(rssVals, skyBlue, fillArea = true),
                PerfChartView.Series(qSwapVals, coralRed, fillArea = false)
            ),
            windowSec = xScale.windowSec,
            stepSec = xScale.stepSec,
            unit = "MB",
            hardCeiling = null
        )

        // 3. Host RAM % vs Swap %
        val hostMemVals = samples.map { it.hostMemUsedPct.toFloat() }
        val hostSwapVals = samples.map { it.hostSwapUsedPct.toFloat() }
        tvChartHostLegend.text = getString(R.string.dash_legend_host_mem, last.hostMemUsedPct, last.hostSwapUsedPct)
        chartHostMem.setData(
            timestamps = ts,
            series = listOf(
                PerfChartView.Series(hostMemVals, emerald, fillArea = true),
                PerfChartView.Series(hostSwapVals, amber, fillArea = false)
            ),
            windowSec = xScale.windowSec,
            stepSec = xScale.stepSec,
            unit = "%",
            hardCeiling = 100f
        )

        // 4. QEMU Swap Pressure % (Swap / (RSS + Swap))
        val spVals = samples.map { it.qemuSwapPressurePct.toFloat() }
        tvChartSwapPressureLegend.text = if (st?.qemuRunning == false) {
            getString(R.string.common_stopped)
        } else {
            getString(R.string.dash_legend_swap_pressure, last.qemuSwapPressurePct)
        }
        tvChartSwapPressureLegend.setTextColor(
            if (st?.qemuRunning == false) label else higherIsWorse(last.qemuSwapPressurePct, 35, 60)
        )
        chartSwapPressure.setData(
            timestamps = ts,
            series = listOf(PerfChartView.Series(spVals, violet, fillArea = true)),
            windowSec = xScale.windowSec,
            stepSec = xScale.stepSec,
            unit = "%",
            hardCeiling = 100f
        )

        // 5. HA Service Health & Port Reachability %
        val healthVals = samples.map { it.serviceHealthPct.toFloat() }
        val portVals = samples.map { it.portsReachablePct.toFloat() }
        tvChartServiceHealthLegend.text = getString(
            R.string.dash_legend_service_health,
            last.serviceHealthPct,
            last.portsReachablePct
        )
        chartServiceHealth.setData(
            timestamps = ts,
            series = listOf(
                PerfChartView.Series(healthVals, emerald, fillArea = true),
                PerfChartView.Series(portVals, skyBlue, fillArea = false)
            ),
            windowSec = xScale.windowSec,
            stepSec = xScale.stepSec,
            unit = "%",
            hardCeiling = 100f
        )

        // 6. HAOS Serial Log Activity Rate (KB/min)
        val logRates = samples.map { it.serialRateKbMin }
        val peakLog = logRates.maxOrNull() ?: 0f
        tvChartLogActivityLegend.text = getString(R.string.dash_legend_log_rate, last.serialRateKbMin, peakLog)
        chartLogActivity.setData(
            timestamps = ts,
            series = listOf(PerfChartView.Series(logRates, teal, fillArea = true)),
            windowSec = xScale.windowSec,
            stepSec = xScale.stepSec,
            unit = "KB/m",
            hardCeiling = null
        )

        // 7. Storage Free vs HAOS Image Size (MB)
        val freeVals = samples.map { it.diskFreeMb.toFloat() }
        val imgVals = samples.map { it.imageMb.toFloat() }
        tvChartStorageLegend.text = getString(
            R.string.dash_legend_storage,
            Labels.gb(last.diskFreeMb),
            Labels.gb(last.imageMb)
        )
        chartStorage.setData(
            timestamps = ts,
            series = listOf(
                PerfChartView.Series(freeVals, skyBlue, fillArea = true),
                PerfChartView.Series(imgVals, amber, fillArea = false)
            ),
            windowSec = xScale.windowSec,
            stepSec = xScale.stepSec,
            unit = "MB",
            hardCeiling = null
        )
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
                tvMemState.text = getString(R.string.dash_mem_tight)
                tvMemState.background = themeDrawable(R.drawable.bg_pill_bad)
                tvMemState.setTextColor(color(R.color.warn))
                tvMemHint.text = getString(R.string.dash_mem_tight_hint, st.qemuSwapMb, st.memAvailMb, swapPct)
                tvMemHint.setTextColor(color(R.color.warn))
            }
            normal -> {
                tvMemState.text = getString(R.string.dash_mem_moderate)
                tvMemState.background = themeDrawable(R.drawable.bg_pill_caution)
                tvMemState.setTextColor(color(R.color.caution))
                tvMemHint.text = getString(R.string.dash_mem_moderate_hint, st.qemuSwapMb)
                tvMemHint.setTextColor(color(R.color.caution))
            }
            else -> {
                tvMemState.text = getString(R.string.dash_mem_healthy)
                tvMemState.background = themeDrawable(R.drawable.bg_pill_ok)
                tvMemState.setTextColor(color(R.color.ok))
                tvMemHint.text = getString(R.string.dash_mem_healthy_hint, st.qemuSwapMb, st.memAvailMb)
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
            confirm(
                getString(R.string.dash_confirm_stop_title),
                getString(R.string.dash_confirm_stop_msg),
                getString(R.string.dash_btn_stop)
            ) {
                runAction(
                    ControlActionNoticeLogic.ActionKind.STOP,
                    getString(R.string.dash_btn_stop)
                ) { HaosCtl.stop(false) }
            }
        } else {
            runAction(
                ControlActionNoticeLogic.ActionKind.START,
                getString(R.string.dash_btn_start)
            ) { HaosCtl.start() }
        }
    }

    private fun openUi() {
        val st = StatusStore.latest().status
        val ip = st?.lanIp?.takeIf { it.isNotBlank() } ?: "127.0.0.1"
        val port = st?.uiPort?.takeIf { it in 1..65535 } ?: 8123
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("http://$ip:$port/")))
        } catch (e: Exception) {
            cardActionNotice.bind(
                NoticeBannerView.Spec(
                    style = NoticeBannerView.Style.ERROR,
                    title = getString(R.string.dash_notice_open_browser_failed_title),
                    body = e.message.orEmpty().ifBlank { getString(R.string.common_open_browser_failed, "") },
                    compact = false,
                    dismissible = true,
                    selectableBody = true
                )
            )
        }
    }

    private fun waitingBodyFor(kind: ControlActionNoticeLogic.ActionKind): String = when (kind) {
        ControlActionNoticeLogic.ActionKind.START -> getString(R.string.dash_ctrl_waiting_start)
        ControlActionNoticeLogic.ActionKind.STOP -> getString(R.string.dash_ctrl_waiting_stop)
        ControlActionNoticeLogic.ActionKind.RESTART -> getString(R.string.dash_ctrl_waiting_restart)
        ControlActionNoticeLogic.ActionKind.RESET -> getString(R.string.dash_ctrl_waiting_reset)
    }

    private fun runAction(
        kind: ControlActionNoticeLogic.ActionKind,
        label: String,
        block: () -> RootShell.Result
    ) {
        val baseline = ControlActionNoticeLogic.captureBaseline(kind, label, StatusStore.latest())
        val started = Actions.run(label, block) { r ->
            actionBusy = false
            if (!isAdded || view == null) {
                pendingControlNotice = null
                return@run
            }
            pbBusy.visibility = View.GONE
            if (r.ok) {
                val logBody = ControlActionNoticeLogic.formatSuccessLog(
                    r.out,
                    getString(R.string.dash_notice_action_done_empty)
                )
                cardActionNotice.bind(
                    NoticeBannerView.Spec(
                        style = NoticeBannerView.Style.SUCCESS,
                        title = getString(R.string.dash_notice_action_success, label),
                        body = logBody,
                        compact = false,
                        dismissible = true,
                        selectableBody = true
                    )
                )
                val updated = pendingControlNotice?.copy(commandFinished = true)
                val latestSnap = StatusStore.latest()
                val latestPhase = StatusPhase.of(latestSnap.status, latestSnap.error, latestSnap.uiFailStreak)
                if (updated != null && ControlActionNoticeLogic.shouldDismissControlNotice(updated, latestSnap, latestPhase)) {
                    pendingControlNotice = null
                    bannerControlAction.hide()
                } else {
                    pendingControlNotice = updated
                    bannerControlAction.bind(
                        NoticeBannerView.Spec(
                            style = NoticeBannerView.Style.INFO,
                            title = getString(R.string.dash_ctrl_triggered_title, label),
                            body = waitingBodyFor(kind),
                            compact = true,
                            dismissible = false,
                            selectableBody = false
                        )
                    )
                }
            } else {
                pendingControlNotice = null
                bannerControlAction.hide()
                cardActionNotice.bind(
                    NoticeBannerView.Spec(
                        style = NoticeBannerView.Style.ERROR,
                        title = getString(R.string.dash_notice_action_failed, label, r.code),
                        body = r.text().take(2000),
                        compact = false,
                        dismissible = true,
                        selectableBody = true
                    )
                )
            }
            StatusStore.refresh()
        }
        if (!started) {
            cardActionNotice.bind(
                NoticeBannerView.Spec(
                    style = NoticeBannerView.Style.INFO,
                    title = getString(R.string.dash_notice_busy_title),
                    body = getString(R.string.common_busy_wait),
                    compact = false,
                    dismissible = true,
                    selectableBody = false
                )
            )
            return
        }
        actionBusy = true
        pbBusy.visibility = View.VISIBLE
        cardActionNotice.hide()
        pendingControlNotice = baseline
        bannerControlAction.bind(
            NoticeBannerView.Spec(
                style = NoticeBannerView.Style.INFO,
                title = getString(R.string.dash_ctrl_running_title, label),
                body = getString(R.string.dash_ctrl_running_body),
                compact = true,
                dismissible = false,
                selectableBody = false
            )
        )
    }

    private fun confirm(title: String, message: String, positive: String, action: () -> Unit) {
        alertDialogBuilder()
            .setTitle(title)
            .setMessage(message)
            .setNegativeButton(R.string.common_cancel, null)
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
