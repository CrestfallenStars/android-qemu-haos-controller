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
        pillLabel = HaosApp.str(R.string.setup_pill_checking, "Checking"),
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
                pillLabel = if (pct > 0) {
                    HaosApp.str(R.string.setup_pill_deploying_pct, "Deploying %1\$d%%", pct)
                } else {
                    HaosApp.str(R.string.setup_pill_deploying, "Deploying")
                },
                bannerTitle = HaosApp.str(
                    R.string.setup_banner_deploying_title,
                    "HAOS deployment is running"
                ),
                bannerDetail = HaosApp.str(
                    R.string.setup_banner_deploying_detail,
                    "Progress %1\$d%%. Open the setup wizard to follow live stages and logs.",
                    pct
                ),
                progressPct = pct
            )
        }
        if (!preferredModeSet) {
            return Snapshot(
                health = Health.NEED_AUTH,
                pillLabel = HaosApp.str(R.string.setup_pill_pending, "Setup needed"),
                bannerTitle = HaosApp.str(
                    R.string.setup_banner_pending_title,
                    "HAOS setup is not finished"
                ),
                bannerDetail = HaosApp.str(
                    R.string.setup_banner_pending_detail,
                    "Choose a launch mode (Root or Non-Root), run the environment check, and deploy Home Assistant OS on this device."
                )
            )
        }
        if (activeMode == TransportMode.UNAVAILABLE) {
            return Snapshot(
                health = Health.NEED_AUTH,
                pillLabel = HaosApp.str(R.string.setup_pill_auth_broken, "Auth invalid"),
                bannerTitle = HaosApp.str(
                    R.string.setup_banner_auth_title,
                    "Runtime permissions are not ready"
                ),
                bannerDetail = HaosApp.str(
                    R.string.setup_banner_auth_detail,
                    "The selected mode cannot reach Termux. Open Setup & Repair to re-authorize or switch modes."
                )
            )
        }
        if (installStatus?.state == "failed" || installStatus?.state == "cancelled") {
            return Snapshot(
                health = Health.NEED_REPAIR,
                pillLabel = if (installStatus.state == "cancelled") {
                    HaosApp.str(R.string.setup_pill_cancelled, "Cancelled")
                } else {
                    HaosApp.str(R.string.setup_pill_repair, "Needs repair")
                },
                bannerTitle = HaosApp.str(
                    R.string.setup_banner_interrupted_title,
                    "Previous HAOS installation did not finish"
                ),
                bannerDetail = HaosApp.str(
                    R.string.setup_banner_interrupted_detail,
                    "Completed stages and downloaded files were preserved. Open Setup & Repair to resume from the last checkpoint."
                )
            )
        }
        if (preflight != null) {
            return when {
                !preflight.existingInstall -> Snapshot(
                    health = Health.NOT_INSTALLED,
                    pillLabel = HaosApp.str(R.string.setup_pill_not_installed, "Not installed"),
                    bannerTitle = HaosApp.str(
                        R.string.setup_banner_no_image_title,
                        "HAOS system image is not installed"
                    ),
                    bannerDetail = HaosApp.str(
                        R.string.setup_banner_no_image_detail,
                        "Permissions are ready, but no HAOS image was found. Open the setup wizard to download, configure, and boot Home Assistant."
                    )
                )
                !preflight.ready -> Snapshot(
                    health = Health.NEED_REPAIR,
                    pillLabel = HaosApp.str(R.string.setup_pill_repair, "Needs repair"),
                    bannerTitle = HaosApp.str(
                        R.string.setup_banner_repair_title,
                        "HAOS environment has blocking issues"
                    ),
                    bannerDetail = HaosApp.str(
                        R.string.setup_banner_repair_detail,
                        "Preflight checks found items that need attention. Open Setup & Repair to review fix instructions."
                    )
                )
                else -> Snapshot(
                    health = Health.READY,
                    pillLabel = HaosApp.str(R.string.setup_pill_ready, "Ready"),
                    bannerTitle = "",
                    bannerDetail = ""
                )
            }
        }
        if (liveStatus != null && (liveStatus.qemuRunning || liveStatus.imageMb > 0)) {
            return Snapshot(
                health = Health.READY,
                pillLabel = HaosApp.str(R.string.setup_pill_ready, "Ready"),
                bannerTitle = "",
                bannerDetail = ""
            )
        }
        return Snapshot(
            health = Health.NOT_INSTALLED,
            pillLabel = HaosApp.str(R.string.setup_pill_unconfigured, "Unconfigured"),
            bannerTitle = HaosApp.str(
                R.string.setup_banner_unconfigured_title,
                "HAOS environment is not configured"
            ),
            bannerDetail = HaosApp.str(
                R.string.setup_banner_unconfigured_detail,
                "No usable HAOS image or control scripts were detected. Open Setup & Repair to set up the environment."
            )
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
