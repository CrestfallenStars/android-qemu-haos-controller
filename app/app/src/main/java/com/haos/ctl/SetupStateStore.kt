package com.haos.ctl

import android.os.Handler
import android.os.Looper
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Shared setup/installation readiness state powering both:
 * 1) The cold-start dismissible pale-red setup banner at the top of Dashboard
 * 2) The live status capsule on the standalone "环境安装与修复" card in Settings
 */
object SetupStateStore {

    enum class Health {
        CHECKING,
        READY,
        DEPLOYING,
        NEED_AUTH,
        NOT_INSTALLED,
        NEED_REPAIR
    }

    data class Snapshot(
        val health: Health,
        val pillLabel: String,
        val bannerTitle: String,
        val bannerDetail: String,
        val progressPct: Int = 0
    ) {
        val needsSetupBanner: Boolean
            get() = health == Health.NEED_AUTH ||
                health == Health.NOT_INSTALLED ||
                health == Health.NEED_REPAIR
    }

    interface Listener {
        fun onSetupState(s: Snapshot)
    }

    private val main = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArrayList<Listener>()

    @Volatile
    private var latest = Snapshot(
        health = Health.CHECKING,
        pillLabel = "检测中",
        bannerTitle = "",
        bannerDetail = ""
    )

    /** Reset on every cold app start so unconfigured installs remind once per session unless dismissed. */
    @Volatile
    var bannerDismissedThisSession: Boolean = false

    fun latest(): Snapshot = latest

    fun addListener(l: Listener) {
        listeners.addIfAbsent(l)
        main.post { l.onSetupState(latest) }
    }

    fun removeListener(l: Listener) {
        listeners.remove(l)
    }

    /** Pure JVM-testable resolver mapping transport, install job, preflight & live status into UI state. */
    fun resolve(
        preferredModeSet: Boolean,
        activeMode: TransportMode,
        installStatus: InstallStatus?,
        preflight: InstallPreflight?,
        liveStatus: Status?
    ): Snapshot {
        if (installStatus?.state == "running") {
            val pct = SetupWizardLogic.overallDeployProgressPct(installStatus.stages)
            return Snapshot(
                health = Health.DEPLOYING,
                pillLabel = if (pct > 0) "部署中 $pct%" else "部署中",
                bannerTitle = "HAOS 环境正在后台部署",
                bannerDetail = "当前进度 $pct%，可前往向导查看实时阶段与日志。",
                progressPct = pct
            )
        }
        if (!preferredModeSet) {
            return Snapshot(
                health = Health.NEED_AUTH,
                pillLabel = "待配置",
                bannerTitle = "尚未完成 HAOS 初始化配置",
                bannerDetail = "请先选择启动模式（Root / 非 Root）并完成环境体检与一键部署，即可在手机上运行 Home Assistant。"
            )
        }
        if (activeMode == TransportMode.UNAVAILABLE) {
            return Snapshot(
                health = Health.NEED_AUTH,
                pillLabel = "权限失效",
                bannerTitle = "当前运行权限未就绪或已失效",
                bannerDetail = "所选模式无法连接 Termux 控制通道，请前往「环境安装与修复」重新授权或切换模式。"
            )
        }
        if (installStatus?.state == "failed" || installStatus?.state == "cancelled") {
            return Snapshot(
                health = Health.NEED_REPAIR,
                pillLabel = if (installStatus.state == "cancelled") "已中断" else "待修复",
                bannerTitle = "上次 HAOS 安装流程尚未完成",
                bannerDetail = "已完成的阶段与下载缓存均已保留，前往「环境安装与修复」即可一键断点续跑。"
            )
        }
        if (preflight != null) {
            return when {
                !preflight.existingInstall -> Snapshot(
                    health = Health.NOT_INSTALLED,
                    pillLabel = "未安装",
                    bannerTitle = "尚未安装 HAOS 系统镜像",
                    bannerDetail = "权限已就绪，但未检测到 HAOS 镜像文件。点击下方按钮即可一键下载、配置并启动 Home Assistant。"
                )
                !preflight.ready -> Snapshot(
                    health = Health.NEED_REPAIR,
                    pillLabel = "待修复",
                    bannerTitle = "HAOS 运行环境存在阻断项",
                    bannerDetail = "环境体检发现待处理项，建议前往「环境安装与修复」查看具体修复建议。"
                )
                else -> Snapshot(
                    health = Health.READY,
                    pillLabel = "已就绪",
                    bannerTitle = "",
                    bannerDetail = ""
                )
            }
        }
        if (liveStatus != null && (liveStatus.qemuRunning || liveStatus.imageMb > 0)) {
            return Snapshot(
                health = Health.READY,
                pillLabel = "已就绪",
                bannerTitle = "",
                bannerDetail = ""
            )
        }
        return Snapshot(
            health = Health.NOT_INSTALLED,
            pillLabel = "未配置",
            bannerTitle = "HAOS 环境尚未配置完成",
            bannerDetail = "未检测到可用的 HAOS 镜像或控制脚本，点击前往「环境安装与修复」按步骤完成安装。"
        )
    }

    /** Refreshes setup state asynchronously without triggering unwanted permission prompts. */
    fun refresh() {
        Actions.compute({
            val prefSet = RootShell.preferredMode() != null
            if (!prefSet) {
                return@compute resolve(
                    preferredModeSet = false,
                    activeMode = TransportMode.UNAVAILABLE,
                    installStatus = null,
                    preflight = null,
                    liveStatus = StatusStore.latest().status
                )
            }
            val mode = RootShell.activeMode()
            val ist = if (mode != TransportMode.UNAVAILABLE) {
                runCatching { HaosCtl.installStatus() }.getOrNull()
            } else null
            val pf = if (mode != TransportMode.UNAVAILABLE) {
                runCatching { HaosCtl.installPreflight() }.getOrNull()
            } else null
            resolve(
                preferredModeSet = true,
                activeMode = mode,
                installStatus = ist,
                preflight = pf,
                liveStatus = StatusStore.latest().status
            )
        }) { snap ->
            latest = snap
            for (l in listeners) l.onSetupState(snap)
        }
    }
}
