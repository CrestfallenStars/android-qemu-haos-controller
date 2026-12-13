package com.haos.ctl

import java.util.Locale

/** Pure logic helpers for [SetupWizardActivity] and cold-start routing (JVM-testable). */
object SetupWizardLogic {

    enum class StartupAction {
        NONE,
        LAUNCH_WIZARD,
        RESUME_RUNNING
    }

    data class BootMilestone(
        val stage: String,
        val title: String,
        val detail: String
    )

    val DEPLOY_STAGES = listOf(
        "S1_BOOTSTRAP",
        "S2_PACKAGES",
        "S3_BUILD_MDNS",
        "S4_ACQUIRE_IMAGE",
        "S5_PREPARE_IMAGE",
        "S6_CONFIGURE"
    )

    val BOOT_MILESTONES = listOf(
        BootMilestone("uefi", "UEFI / GRUB 引导", "加载 UEFI 固件并选择启动槽位"),
        BootMilestone("kernel", "Linux 内核启动", "初始化虚拟硬件与串口控制台"),
        BootMilestone("first_boot_resize", "数据分区自动扩容", "首次启动会扩容并自动重启一次（正常现象）"),
        BootMilestone("multi_user", "HAOS 与 Docker 就绪", "系统服务启动完成，唤醒 Supervisor"),
        BootMilestone("supervisor_pulling", "拉取 HA Core 镜像", "TCG 模拟下下载解包约需 30–90 分钟"),
        BootMilestone("ready", "Home Assistant 就绪", "Web UI 返回 HTTP 200，可打开配置向导")
    )

    fun stageTitle(id: String): String = when (id) {
        "S0_PREFLIGHT" -> "S0 · 环境预检"
        "S1_BOOTSTRAP" -> "S1 · 部署控制脚本"
        "S2_PACKAGES" -> "S2 · 安装 Termux 依赖"
        "S3_BUILD_MDNS" -> "S3 · 编译 mDNS 广播器"
        "S4_ACQUIRE_IMAGE" -> "S4 · 获取 HAOS 镜像"
        "S5_PREPARE_IMAGE" -> "S5 · 转换镜像与 UEFI 引导"
        "S6_CONFIGURE" -> "S6 · 生成配置与自检"
        "S7_FIRST_BOOT" -> "S7 · 首次启动"
        else -> id
    }

    fun stageStatusLabel(status: String, progressPct: Int): String = when (status) {
        "done" -> "完成"
        "skipped" -> "跳过"
        "warn" -> "警告"
        "failed" -> "失败"
        "cancelled" -> "已取消"
        "running" -> if (progressPct in 1..99) "进行中 $progressPct%" else "进行中"
        else -> "等待"
    }

    /** Computes overall 0..100 percentage across S1–S6 stages. */
    fun overallDeployProgressPct(stages: List<InstallStage>): Int {
        val byId = stages.associateBy { it.id }
        var sum = 0
        for (id in DEPLOY_STAGES) {
            val st = byId[id]
            val p = when (st?.status) {
                "done", "skipped", "warn" -> 100
                "running" -> st.progressPct.coerceIn(0, 99)
                else -> 0
            }
            sum += p
        }
        return (sum / DEPLOY_STAGES.size).coerceIn(0, 100)
    }

    /** Formats download progress & throughput cleanly, e.g. `128.4 / 327.5 MB · 4.2 MB/s`. */
    fun formatBytesProgress(done: Long, total: Long, speedBytesPerSec: Long): String {
        if (done <= 0L && total <= 0L) return ""
        val doneMb = done / 1048576.0
        val sb = StringBuilder()
        if (total > 0L) {
            val totalMb = total / 1048576.0
            val pct = ((done * 100L) / total).coerceIn(0L, 100L)
            sb.append(String.format(Locale.US, "%.1f / %.1f MB (%d%%)", doneMb, totalMb, pct))
        } else {
            sb.append(String.format(Locale.US, "已下载 %.1f MB", doneMb))
        }
        if (speedBytesPerSec > 0L) {
            if (speedBytesPerSec >= 1048576L) {
                sb.append(String.format(Locale.US, " · %.2f MB/s", speedBytesPerSec / 1048576.0))
            } else {
                sb.append(String.format(Locale.US, " · %.0f KB/s", speedBytesPerSec / 1024.0))
            }
        }
        return sb.toString()
    }

    /** Maps `status.boot.stage` (and HTTP status) to milestone index 0..5, or -1 stopped / -2 rescue. */
    fun bootMilestoneIndex(bootStage: String, qemuRunning: Boolean, uiHttp: Int): Int {
        if (!qemuRunning) return -1
        if (uiHttp in 200..399 || bootStage == "ready") return 5
        return when (bootStage) {
            "rescue" -> -2
            "supervisor_pulling" -> 4
            "multi_user" -> 3
            "first_boot_resize" -> 2
            "kernel" -> 1
            "uefi" -> 0
            "stopped" -> -1
            else -> 0
        }
    }

    data class ModeProbe(
        val suBinaryDetected: Boolean,
        val rootVerified: Boolean,
        val termuxInstalled: Boolean,
        val hasRunCommandPerm: Boolean
    )

    /** Recommends the best default launch mode based purely on passive detection signals. */
    fun recommendLaunchMode(probe: ModeProbe, previousMode: TransportMode? = null): TransportMode {
        if (previousMode == TransportMode.ROOT && (probe.rootVerified || probe.suBinaryDetected)) {
            return TransportMode.ROOT
        }
        if (previousMode == TransportMode.TERMUX_NON_ROOT && probe.termuxInstalled) {
            return TransportMode.TERMUX_NON_ROOT
        }
        return if (probe.rootVerified || probe.suBinaryDetected) {
            TransportMode.ROOT
        } else {
            TransportMode.TERMUX_NON_ROOT
        }
    }

    /**
     * Determines cold-start wizard routing:
     * 1) Always resume an actively running background install.
     * 2) Always launch wizard if launch mode is unset or existing permission environment broke (even if skipped).
     * 3) Otherwise guide unready/fresh environments unless previously skipped.
     */
    fun decideStartupAction(
        mode: TransportMode,
        installStatus: InstallStatus?,
        preflight: InstallPreflight?,
        skipped: Boolean,
        preferredModeSet: Boolean = true,
        permissionBroken: Boolean = false
    ): StartupAction {
        if (installStatus?.state == "running") {
            return StartupAction.RESUME_RUNNING
        }
        if (permissionBroken || !preferredModeSet) {
            return StartupAction.LAUNCH_WIZARD
        }
        if (skipped) return StartupAction.NONE
        if (mode == TransportMode.UNAVAILABLE) return StartupAction.LAUNCH_WIZARD
        if (preflight == null) return StartupAction.LAUNCH_WIZARD
        if (!preflight.ready || !preflight.existingInstall) return StartupAction.LAUNCH_WIZARD
        return StartupAction.NONE
    }

    /** Converts Android ExternalStorage DocumentsContract docId (e.g. `primary:Download/a.xz`) to `/sdcard/...`. */
    fun resolveExternalStoragePath(authority: String?, docId: String?): String? {
        if (authority != "com.android.externalstorage.documents" || docId.isNullOrBlank()) return null
        val idx = docId.indexOf(':')
        if (idx <= 0) return null
        val volume = docId.substring(0, idx)
        val rel = docId.substring(idx + 1).trimStart('/')
        return if (volume.equals("primary", ignoreCase = true)) {
            "/sdcard/$rel"
        } else {
            "/storage/$volume/$rel"
        }
    }
}
