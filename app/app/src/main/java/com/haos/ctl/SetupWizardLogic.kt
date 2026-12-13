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

    val BOOT_MILESTONES: List<BootMilestone>
        get() = listOf(
            BootMilestone(
                "uefi",
                HaosApp.str(R.string.wiz_ms_uefi_title, "UEFI / GRUB Boot"),
                HaosApp.str(R.string.wiz_ms_uefi_sub, "Loading UEFI firmware and selecting boot slot")
            ),
            BootMilestone(
                "kernel",
                HaosApp.str(R.string.wiz_ms_kernel_title, "Linux Kernel Boot"),
                HaosApp.str(R.string.wiz_ms_kernel_sub, "Initializing virtual hardware and serial console")
            ),
            BootMilestone(
                "first_boot_resize",
                HaosApp.str(R.string.wiz_ms_resize_title, "Data Partition Auto-Resize"),
                HaosApp.str(R.string.wiz_ms_resize_sub, "First boot expands storage and reboots once automatically")
            ),
            BootMilestone(
                "multi_user",
                HaosApp.str(R.string.wiz_ms_multi_title, "HAOS & Docker Ready"),
                HaosApp.str(R.string.wiz_ms_multi_sub, "System services up; waking Supervisor")
            ),
            BootMilestone(
                "supervisor_pulling",
                HaosApp.str(R.string.wiz_ms_pull_title, "Pulling HA Core Image"),
                HaosApp.str(R.string.wiz_ms_pull_sub, "Downloading and unpacking (~30–90 min under TCG)")
            ),
            BootMilestone(
                "ready",
                HaosApp.str(R.string.wiz_ms_ready_title, "Home Assistant Ready"),
                HaosApp.str(R.string.wiz_ms_ready_sub, "Web UI returned HTTP 200; ready for onboarding")
            )
        )

    fun stageTitle(id: String): String = when (id) {
        "S0_PREFLIGHT" -> HaosApp.str(R.string.wiz_stage_s0, "S0 · Preflight Check")
        "S1_BOOTSTRAP" -> HaosApp.str(R.string.wiz_stage_s1, "S1 · Deploy Control Scripts")
        "S2_PACKAGES" -> HaosApp.str(R.string.wiz_stage_s2, "S2 · Install Termux Packages")
        "S3_BUILD_MDNS" -> HaosApp.str(R.string.wiz_stage_s3, "S3 · Build mDNS Responder")
        "S4_ACQUIRE_IMAGE" -> HaosApp.str(R.string.wiz_stage_s4, "S4 · Acquire HAOS Image")
        "S5_PREPARE_IMAGE" -> HaosApp.str(R.string.wiz_stage_s5, "S5 · Convert Image & UEFI Boot")
        "S6_CONFIGURE" -> HaosApp.str(R.string.wiz_stage_s6, "S6 · Generate Config & Check")
        "S7_FIRST_BOOT" -> HaosApp.str(R.string.wiz_stage_s7, "S7 · First Boot")
        else -> id
    }

    fun stageStatusLabel(status: String, progressPct: Int): String = when (status) {
        "done" -> HaosApp.str(R.string.wiz_st_done, "Done")
        "skipped" -> HaosApp.str(R.string.wiz_st_skipped, "Skipped")
        "warn" -> HaosApp.str(R.string.wiz_st_warn, "Warning")
        "failed" -> HaosApp.str(R.string.wiz_st_failed, "Failed")
        "cancelled" -> HaosApp.str(R.string.wiz_st_cancelled, "Cancelled")
        "running" -> if (progressPct in 1..99) {
            HaosApp.str(R.string.wiz_st_running_pct, "Running %d%%", progressPct)
        } else {
            HaosApp.str(R.string.wiz_st_running, "Running")
        }
        else -> HaosApp.str(R.string.wiz_st_pending, "Waiting")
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
            sb.append(HaosApp.str(R.string.wiz_dl_done_mb, "Downloaded %.1f MB", doneMb))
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
