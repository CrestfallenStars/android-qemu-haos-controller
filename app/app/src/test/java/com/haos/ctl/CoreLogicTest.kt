package com.haos.ctl

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class CoreLogicTest {

    @Test
    fun rootShellQuoteRejectsShellMetacharacters() {
        assertEquals("'status'", RootShell.quote("status"))
        assertEquals("'info usernet'", RootShell.quote("info usernet"))
        assertEquals(
            "'https://github.com/home-assistant/operating-system/releases/download/18.4/haos_generic-aarch64-18.4.qcow2.xz'",
            RootShell.quote("https://github.com/home-assistant/operating-system/releases/download/18.4/haos_generic-aarch64-18.4.qcow2.xz")
        )
        assertThrows(IllegalArgumentException::class.java) { RootShell.quote("status; id") }
        assertThrows(IllegalArgumentException::class.java) { RootShell.quote("$(whoami)") }
        assertThrows(IllegalArgumentException::class.java) { RootShell.quote("a'b") }
        assertThrows(IllegalArgumentException::class.java) { RootShell.quote("a|b") }
    }

    @Test
    fun statusParsesStrictJsonAndUnknownGuestUptime() {
        val json = """
            {
              "ok": true,
              "version": 1,
              "haosctl": "3.0.0",
              "time": "2026-12-12 15:00:00 +0800",
              "qemu": {"running": true, "pid": 4242, "count": 1, "elapsed_sec": 7200, "rss_mb": 980, "swap_mb": 120, "mem_max_mb": 2048, "cpu_pct": 40, "threads": 4, "oom_score_adj": -1000},
              "ha": {"ui_http": 0, "ui_port": 8123},
              "ports": [{"proto": "tcp", "host": 8123, "guest": 8123, "listening": true}],
              "ports_source": "monitor",
              "mdns": {"running": true, "pid": 4300, "rss_kb": 1800, "oom_score_adj": -1000, "services": 2, "services_source": "file"},
              "system": {"mem_available_mb": 1200, "mem_total_mb": 3800, "swap_total_mb": 2048, "swap_free_mb": 1800, "swap_file_active": true, "disk_free_mb": 5000, "disk_min_free_mb": 1536, "image_mb": 4200, "lan_ip": "10.0.0.5"},
              "boot": {"rounds": 1, "reboots": 0, "a_try": null, "guest_uptime_sec": -1},
              "sshd": {"running": true, "pid": 4100, "port": 8022},
              "logs": {"serial_size": 102400}
            }
        """.trimIndent()

        val st = Status.parse(json)
        assertNotNull(st)
        st!!
        assertEquals(-1L, st.guestUptimeSec)
        assertEquals(-1, st.aTry)
        assertEquals("10.0.0.5", st.lanIp)

        // When guestUptimeSec is unknown (-1) and elapsedSec >= 30min, 3 consecutive uiHttp==0 MUST report UI 无响应
        val phase = StatusPhase.of(st, error = null, uiFailStreak = 3)
        assertEquals("UI unresponsive", phase.label)
        assertEquals(StatusPhase.Tone.WARN, phase.tone)
    }

    @Test
    fun statusPhaseSurfacesPollErrorEvenWithCachedStatus() {
        val st = Status(
            ok = true, haosctl = "3.0.0", time = "", qemuRunning = true, qemuPid = 100,
            elapsedSec = 5000, rssMb = 500, qemuSwapMb = 0, memMaxMb = 2048, cpuPct = 20,
            uiHttp = 200, uiPort = 8123, ports = emptyList(), portsSource = "monitor",
            mdnsRunning = true, mdnsPid = 200, mdnsServices = 1, mdnsSource = "file",
            memAvailMb = 1000, memTotalMb = 4000, swapTotalMb = 2048, swapFreeMb = 2048,
            diskFreeMb = 4000, diskMinFreeMb = 1536, imageMb = 3000, lanIp = "10.0.0.5",
            rounds = 1, reboots = 0, guestUptimeSec = 5000, aTry = 0, sshdRunning = true, serialSize = 100
        )
        val view = StatusPhase.of(st, error = "无法读取状态", uiFailStreak = 0)
        assertEquals(StatusPhase.Tone.WARN, view.tone)
        assertTrue(view.hint.contains("无法读取状态"))
    }

    @Test
    fun logDeltaParsesValidAndRejectsInvalid() {
        val ok = LogDelta.parse("""{"offset":123,"size":123,"reset":true,"truncated":false,"text":"hello\n"}""")
        assertNotNull(ok)
        assertEquals(123L, ok!!.offset)
        assertEquals("hello\n", ok.text)
        assertNull(LogDelta.parse("not json"))
    }

    @Test
    fun capabilitySetAndInstallModelsParseContractV31() {
        val capJson = """
            {
              "ok": true,
              "haosctl_version": "3.1.0",
              "mode": "termux_non_root",
              "capabilities": {"swap": false, "oom_protect": false, "phantom_disable": false, "mdns": true, "autostart": true},
              "device": {"arch": "aarch64", "sdk": 31, "mem_total_mb": 7289, "disk_free_mb": 164000}
            }
        """.trimIndent()
        val cap = CapabilitySet.parse(capJson)
        assertNotNull(cap)
        cap!!
        assertEquals(TransportMode.TERMUX_NON_ROOT, cap.mode)
        assertEquals("3.1.0", cap.haosctlVersion)
        assertEquals(false, cap.swap)
        assertEquals(true, cap.mdns)
        assertEquals(31, cap.sdk)

        val pfJson = """
            {
              "ok": true,
              "ready": true,
              "existing_install": false,
              "existing_detail": {"image_exists": false, "image_mb": 0},
              "mode": "termux_non_root",
              "recommended": {"memory_mb": 2560, "swap_mb": 0},
              "checks": [{"id": "arch", "title": "CPU 架构", "status": "pass", "detail": "aarch64", "fix_hint": ""}]
            }
        """.trimIndent()
        val pf = InstallPreflight.parse(pfJson)
        assertNotNull(pf)
        assertTrue(pf!!.ready)
        assertEquals(2560, pf.recommendedMemMb)
        assertEquals(1, pf.checks.size)

        val stJson = """
            {
              "ok": true,
              "state": "running",
              "job_id": "inst_1",
              "current_stage": "S4_ACQUIRE_IMAGE",
              "stages": [{"id": "S4_ACQUIRE_IMAGE", "status": "running", "progress_pct": 42, "message": "downloading"}],
              "bytes_done": 1000,
              "bytes_total": 2500,
              "error": "",
              "log_size": 512
            }
        """.trimIndent()
        val ist = InstallStatus.parse(stJson)
        assertNotNull(ist)
        assertEquals("running", ist!!.state)
        assertEquals(42, ist.stages[0].progressPct)
        assertEquals(1000L, ist.bytesDone)
    }

    @Test
    fun typographySnapWeightAndColorLerpAreExact() {
        assertEquals(400, TypographyApplier.snapWeight(300))
        assertEquals(400, TypographyApplier.snapWeight(400))
        assertEquals(500, TypographyApplier.snapWeight(500))
        assertEquals(600, TypographyApplier.snapWeight(600))
        assertEquals(700, TypographyApplier.snapWeight(700))
        assertEquals(700, TypographyApplier.snapWeight(900))

        val white = 0xFFFFFFFF.toInt()
        val black = 0xFF000000.toInt()
        assertEquals(white, ThemePalette.lerpColor(white, black, 0f))
        assertEquals(black, ThemePalette.lerpColor(white, black, 1f))
        val mid = ThemePalette.lerpColor(0xFF000000.toInt(), 0xFFFEFEFE.toInt(), 0.5f)
        assertEquals(0xFF7F7F7F.toInt(), mid)
    }

    @Test
    fun logViewBufferZeroDeltaClearAndTruncationPreserveOffset() {
        val buf = LogViewBuffer(maxChars = 20)

        // 1. Initial baseline load (offset = -1)
        val u1 = buf.applyDelta(LogDelta(offset = 100L, size = 100L, reset = true, truncated = false, text = "line1\nline2\n"), -1L)
        assertTrue(u1 is LogViewBuffer.Update.Replace)
        assertEquals(100L, buf.offset)
        assertEquals("line1\nline2\n", buf.text())

        // 2. Zero-delta incremental refresh must short-circuit to Noop
        val u2 = buf.applyDelta(LogDelta(offset = 100L, size = 100L, reset = false, truncated = false, text = ""), 100L)
        assertTrue(u2 is LogViewBuffer.Update.Noop)
        assertEquals(100L, buf.offset)

        // 3. Normal incremental append within maxChars
        val u3 = buf.applyDelta(LogDelta(offset = 106L, size = 106L, reset = false, truncated = false, text = "line3\n"), 100L)
        assertTrue(u3 is LogViewBuffer.Update.Append)
        assertEquals("line3\n", (u3 as LogViewBuffer.Update.Append).deltaText)
        assertEquals(18, buf.length)
        assertEquals(106L, buf.offset)

        // 4. Overflow maxChars=20 triggers head truncation with exact removedHeadChars
        val u4 = buf.applyDelta(LogDelta(offset = 116L, size = 116L, reset = false, truncated = false, text = "0123456789"), 106L)
        assertTrue(u4 is LogViewBuffer.Update.Replace)
        val rep = u4 as LogViewBuffer.Update.Replace
        assertEquals(8, rep.removedHeadChars)
        assertEquals(0, rep.prevPrefixLen)
        assertTrue(rep.newlyTrimmed)
        assertTrue(buf.trimmed)
        assertEquals(20, buf.length)

        // 5. Local clear preserves offset=116, resets trimmed, clears buffer
        buf.clearLocalView()
        assertEquals(116L, buf.offset)
        assertTrue(buf.isEmpty)
        assertTrue(buf.clearedView)
        assertEquals(false, buf.trimmed)
        assertEquals(LogViewBuffer.CLEARED_PLACEHOLDER, buf.displayText())

        // 6. Zero-delta refresh after clear stays Noop and cleared
        val u5 = buf.applyDelta(LogDelta(offset = 116L, size = 116L, reset = false, truncated = false, text = ""), 116L)
        assertTrue(u5 is LogViewBuffer.Update.Noop)
        assertTrue(buf.clearedView)

        // 7. New bytes after clear replace placeholder with only new bytes
        val u6 = buf.applyDelta(LogDelta(offset = 121L, size = 121L, reset = false, truncated = false, text = "new!\n"), 116L)
        assertTrue(u6 is LogViewBuffer.Update.Replace)
        assertEquals(false, buf.clearedView)
        assertEquals("new!\n", buf.text())
        assertEquals(121L, buf.offset)

        // 8. Reload resets offset to -1
        buf.prepareReload()
        assertEquals(-1L, buf.offset)
        assertTrue(buf.isEmpty)
    }

    @Test
    fun setupWizardLogicCoversStartupRoutingProgressBootMilestonesAndPaths() {
        val runningStatus = InstallStatus(
            ok = true, state = "running", jobId = "j1", currentStage = "S4_ACQUIRE_IMAGE",
            stages = listOf(
                InstallStage("S1_BOOTSTRAP", "done", 100, ""),
                InstallStage("S2_PACKAGES", "done", 100, ""),
                InstallStage("S3_BUILD_MDNS", "warn", 100, ""),
                InstallStage("S4_ACQUIRE_IMAGE", "running", 60, ""),
                InstallStage("S5_PREPARE_IMAGE", "pending", 0, ""),
                InstallStage("S6_CONFIGURE", "pending", 0, "")
            ),
            bytesDone = 104857600L, bytesTotal = 314572800L, error = "", logSize = 100L
        )
        val readyExisting = InstallPreflight(
            ok = true, ready = true, existingInstall = true, existingImageMb = 4000,
            mode = TransportMode.TERMUX_NON_ROOT, recommendedMemMb = 2560, recommendedSwapMb = 0, checks = emptyList()
        )
        val freshReady = readyExisting.copy(existingInstall = false, existingImageMb = 0)

        // Running install ALWAYS takes over even if user previously skipped wizard
        assertEquals(
            SetupWizardLogic.StartupAction.RESUME_RUNNING,
            SetupWizardLogic.decideStartupAction(TransportMode.TERMUX_NON_ROOT, runningStatus, readyExisting, skipped = true)
        )
        // Ready + existing install does NOT nag user
        assertEquals(
            SetupWizardLogic.StartupAction.NONE,
            SetupWizardLogic.decideStartupAction(TransportMode.TERMUX_NON_ROOT, null, readyExisting, skipped = false)
        )
        // Fresh environment launches wizard unless skipped
        assertEquals(
            SetupWizardLogic.StartupAction.LAUNCH_WIZARD,
            SetupWizardLogic.decideStartupAction(TransportMode.TERMUX_NON_ROOT, null, freshReady, skipped = false)
        )
        assertEquals(
            SetupWizardLogic.StartupAction.NONE,
            SetupWizardLogic.decideStartupAction(TransportMode.TERMUX_NON_ROOT, null, freshReady, skipped = true)
        )
        // Broken permission environment or unset launch mode ALWAYS launches wizard even if previously skipped
        assertEquals(
            SetupWizardLogic.StartupAction.LAUNCH_WIZARD,
            SetupWizardLogic.decideStartupAction(
                TransportMode.UNAVAILABLE, null, null, skipped = true,
                preferredModeSet = false, permissionBroken = false
            )
        )
        assertEquals(
            SetupWizardLogic.StartupAction.LAUNCH_WIZARD,
            SetupWizardLogic.decideStartupAction(
                TransportMode.UNAVAILABLE, null, null, skipped = true,
                preferredModeSet = true, permissionBroken = true
            )
        )

        // Passive launch mode recommendation
        assertEquals(
            TransportMode.ROOT,
            SetupWizardLogic.recommendLaunchMode(
                SetupWizardLogic.ModeProbe(suBinaryDetected = true, rootVerified = false, termuxInstalled = true, hasRunCommandPerm = false)
            )
        )
        assertEquals(
            TransportMode.TERMUX_NON_ROOT,
            SetupWizardLogic.recommendLaunchMode(
                SetupWizardLogic.ModeProbe(suBinaryDetected = false, rootVerified = false, termuxInstalled = true, hasRunCommandPerm = false)
            )
        )
        assertEquals(
            TransportMode.TERMUX_NON_ROOT,
            SetupWizardLogic.recommendLaunchMode(
                SetupWizardLogic.ModeProbe(suBinaryDetected = true, rootVerified = false, termuxInstalled = true, hasRunCommandPerm = true),
                previousMode = TransportMode.TERMUX_NON_ROOT
            )
        )

        // Deploy progress: (100+100+100+60+0+0)/6 = 60%
        assertEquals(60, SetupWizardLogic.overallDeployProgressPct(runningStatus.stages))

        // Download formatting
        val fmt = SetupWizardLogic.formatBytesProgress(104857600L, 314572800L, 2 * 1048576L)
        assertTrue(fmt.contains("100.0 / 300.0 MB"))
        assertTrue(fmt.contains("2.00 MB/s"))

        // Boot milestones
        assertEquals(-1, SetupWizardLogic.bootMilestoneIndex("stopped", qemuRunning = false, uiHttp = 0))
        assertEquals(0, SetupWizardLogic.bootMilestoneIndex("uefi", qemuRunning = true, uiHttp = 0))
        assertEquals(2, SetupWizardLogic.bootMilestoneIndex("first_boot_resize", qemuRunning = true, uiHttp = 0))
        assertEquals(4, SetupWizardLogic.bootMilestoneIndex("supervisor_pulling", qemuRunning = true, uiHttp = 0))
        assertEquals(5, SetupWizardLogic.bootMilestoneIndex("supervisor_pulling", qemuRunning = true, uiHttp = 200))
        assertEquals(-2, SetupWizardLogic.bootMilestoneIndex("rescue", qemuRunning = true, uiHttp = 0))

        // External storage path mapping
        assertEquals(
            "/sdcard/Download/haos_generic-aarch64-18.4.qcow2.xz",
            SetupWizardLogic.resolveExternalStoragePath(
                "com.android.externalstorage.documents",
                "primary:Download/haos_generic-aarch64-18.4.qcow2.xz"
            )
        )
        assertNull(SetupWizardLogic.resolveExternalStoragePath("com.other.provider", "1234"))

        // Capability fallback
        val nrCap = CapabilityStore.fallbackForMode(TransportMode.TERMUX_NON_ROOT)
        assertEquals(false, nrCap.swap)
        assertEquals(false, nrCap.phantomDisable)
        assertEquals(true, nrCap.mdns)
        val rootCap = CapabilityStore.fallbackForMode(TransportMode.ROOT)
        assertEquals(true, rootCap.swap)
        assertEquals(true, rootCap.phantomDisable)
    }

    @Test
    fun dashboardCardOrderNormalizerAndPerfHistoryRingBufferWork() {
        assertEquals(
            listOf("control", "status", "phone", "perf"),
            UiPrefs.normalizeCardOrder(null)
        )
        assertEquals(
            listOf("perf", "control", "status", "phone"),
            UiPrefs.normalizeCardOrder("perf,control,unknown,perf")
        )

        PerfHistoryStore.clear()
        val st = Status(
            ok = true, haosctl = "3.1.0", time = "", qemuRunning = true, qemuPid = 100,
            elapsedSec = 5000, rssMb = 960, qemuSwapMb = 1200, memMaxMb = 2048, cpuPct = 65,
            uiHttp = 200, uiPort = 8123, ports = emptyList(), portsSource = "monitor",
            mdnsRunning = true, mdnsPid = 200, mdnsServices = 1, mdnsSource = "file",
            memAvailMb = 1000, memTotalMb = 4000, swapTotalMb = 2048, swapFreeMb = 1024,
            diskFreeMb = 4000, diskMinFreeMb = 1536, imageMb = 3000, lanIp = "10.0.0.5",
            rounds = 1, reboots = 0, guestUptimeSec = 5000, aTry = 0, sshdRunning = true, serialSize = 100
        )
        for (i in 1..(PerfHistoryStore.MAX_SAMPLES + 5)) {
            PerfHistoryStore.record(st.copy(cpuPct = i), nowMs = i * 1000L)
        }
        val snap = PerfHistoryStore.snapshot()
        assertEquals(PerfHistoryStore.MAX_SAMPLES, snap.size)
        assertEquals(6, snap.first().cpuPct)
        assertEquals(PerfHistoryStore.MAX_SAMPLES + 5, snap.last().cpuPct)
        assertEquals(75, snap.last().hostMemUsedPct)
        assertEquals(50, snap.last().hostSwapUsedPct)
        PerfHistoryStore.clear()

        // Shizuku optional enhancement OS gate: strictly Android 11+ (API 30+)
        assertEquals(false, ShizukuHelper.isSdkSupported(28))
        assertEquals(false, ShizukuHelper.isSdkSupported(29))
        assertEquals(true, ShizukuHelper.isSdkSupported(30))
        assertEquals(true, ShizukuHelper.isSdkSupported(34))

        // Chart X-axis formatting & auto-zoomed Y-axis math
        assertEquals("Now", PerfChartView.formatTimeOffset(0))
        assertEquals("-30s", PerfChartView.formatTimeOffset(30))
        assertEquals("-2m", PerfChartView.formatTimeOffset(120))
        assertEquals(10, UiPrefs.chartXScaleForStep(10).stepSec)
        assertEquals(30, UiPrefs.chartXScaleForStep(999).stepSec)
        val zoomedCpu = PerfChartView.computeYRange(listOf(61f, 64f, 62f), "%", 100f)
        assertTrue(zoomedCpu.min >= 40f && zoomedCpu.min < 61f)
        assertTrue(zoomedCpu.max > 64f && zoomedCpu.max <= 85f)

        // SetupStateStore banner & status capsule logic
        val sUnset = SetupStateStore.resolve(false, TransportMode.UNAVAILABLE, null, null, null)
        assertEquals(SetupStateStore.Health.NEED_AUTH, sUnset.health)
        assertTrue(sUnset.needsSetupBanner)

        val pfFresh = InstallPreflight(
            ok = true, ready = true, existingInstall = false, existingImageMb = 0,
            mode = TransportMode.ROOT, recommendedMemMb = 2048, recommendedSwapMb = 2048, checks = emptyList()
        )
        val sNotInst = SetupStateStore.resolve(true, TransportMode.ROOT, null, pfFresh, null)
        assertEquals(SetupStateStore.Health.NOT_INSTALLED, sNotInst.health)
        assertTrue(sNotInst.needsSetupBanner)

        val pfReady = pfFresh.copy(existingInstall = true, existingImageMb = 4000)
        val sReady = SetupStateStore.resolve(true, TransportMode.ROOT, null, pfReady, null)
        assertEquals(SetupStateStore.Health.READY, sReady.health)
        assertEquals(false, sReady.needsSetupBanner)
        assertEquals("Ready", sReady.pillLabel)

        // DnsFallbackStatus JSON parsing
        val dnsOff = DnsFallbackStatus.parse(
            """{"ok":true,"fallback":false,"servers":["dns://223.5.5.5","dns://119.29.29.29"],"locals":["dns://10.0.2.3"],"version":"2026.10.0"}"""
        )
        assertNotNull(dnsOff)
        assertEquals(false, dnsOff!!.fallback)
        assertEquals(listOf("dns://223.5.5.5", "dns://119.29.29.29"), dnsOff.servers)
        assertEquals("2026.10.0", dnsOff.version)

        val dnsOn = DnsFallbackStatus.parse("""{"ok":true,"fallback":true,"restarted":true,"servers":[],"locals":[],"version":"2026.10.0"}""")
        assertNotNull(dnsOn)
        assertEquals(true, dnsOn!!.fallback)
        assertEquals(true, dnsOn.restarted)
        assertNull(DnsFallbackStatus.parse("""{"ok":false,"fallback":true}"""))
        assertNull(DnsFallbackStatus.parse("""{"ok":true}"""))
    }

    @Test
    fun controlActionNoticeDismissalAndLogFormattingWork() {
        val baseStatus = Status(
            ok = true, haosctl = "3.1.0", time = "", qemuRunning = true, qemuPid = 100,
            elapsedSec = 5000, rssMb = 960, qemuSwapMb = 0, memMaxMb = 2048, cpuPct = 20,
            uiHttp = 200, uiPort = 8123, ports = emptyList(), portsSource = "monitor",
            mdnsRunning = true, mdnsPid = 200, mdnsServices = 1, mdnsSource = "file",
            memAvailMb = 1000, memTotalMb = 4000, swapTotalMb = 2048, swapFreeMb = 2048,
            diskFreeMb = 4000, diskMinFreeMb = 1536, imageMb = 3000, lanIp = "10.0.0.5",
            rounds = 1, reboots = 0, guestUptimeSec = 5000, aTry = 0, sshdRunning = true, serialSize = 100
        )
        val baseSnap = StatusStore.Snapshot(baseStatus, error = null, loading = false, at = 1000L, uiFailStreak = 0)
        val pending = ControlActionNoticeLogic.captureBaseline(
            ControlActionNoticeLogic.ActionKind.RESTART,
            "Restart",
            baseSnap
        )

        // Never dismisses while command is still executing
        val bootingSt = baseStatus.copy(qemuPid = 101, uiHttp = 0, guestUptimeSec = 10)
        val bootingSnap = StatusStore.Snapshot(bootingSt, error = null, loading = false, at = 2000L, uiFailStreak = 0)
        val bootingPhase = StatusPhase.of(bootingSt, null, 0)
        assertFalse(ControlActionNoticeLogic.shouldDismissControlNotice(pending, bootingSnap, bootingPhase))

        val finished = pending.copy(commandFinished = true)

        // Never dismisses on stale pre-action snapshot
        assertFalse(
            ControlActionNoticeLogic.shouldDismissControlNotice(
                finished,
                baseSnap,
                StatusPhase.of(baseStatus, null, 0)
            )
        )

        // Stays visible on fresh poll if phase & runtime metrics are unchanged
        val unchangedSnap = StatusStore.Snapshot(baseStatus, error = null, loading = false, at = 2000L, uiFailStreak = 0)
        assertFalse(
            ControlActionNoticeLogic.shouldDismissControlNotice(
                finished,
                unchangedSnap,
                StatusPhase.of(baseStatus, null, 0)
            )
        )

        // Dismisses on phase transition RUNNING -> BOOTING
        assertTrue(ControlActionNoticeLogic.shouldDismissControlNotice(finished, bootingSnap, bootingPhase))

        // Dismisses on STOPPED
        val stoppedSt = baseStatus.copy(qemuRunning = false, qemuPid = 0, uiHttp = 0, guestUptimeSec = 0)
        val stoppedSnap = StatusStore.Snapshot(stoppedSt, error = null, loading = false, at = 2000L, uiFailStreak = 0)
        assertTrue(
            ControlActionNoticeLogic.shouldDismissControlNotice(
                finished,
                stoppedSnap,
                StatusPhase.of(stoppedSt, null, 0)
            )
        )

        // Dismisses on ERROR / CONN_ERROR / UI_UNRESPONSIVE
        val httpErrSt = baseStatus.copy(uiHttp = 502)
        val httpErrSnap = StatusStore.Snapshot(httpErrSt, error = null, loading = false, at = 2000L, uiFailStreak = 0)
        assertTrue(
            ControlActionNoticeLogic.shouldDismissControlNotice(
                finished,
                httpErrSnap,
                StatusPhase.of(httpErrSt, null, 0)
            )
        )
        val connErrSnap = StatusStore.Snapshot(null, error = "bridge down", loading = false, at = 1000L, uiFailStreak = 0)
        assertTrue(
            ControlActionNoticeLogic.shouldDismissControlNotice(
                finished,
                connErrSnap,
                StatusPhase.of(null, "bridge down", 0)
            )
        )
        val unresponsiveSt = baseStatus.copy(uiHttp = 0, guestUptimeSec = 4000)
        val unresponsiveSnap = StatusStore.Snapshot(unresponsiveSt, error = null, loading = false, at = 2000L, uiFailStreak = 3)
        assertTrue(
            ControlActionNoticeLogic.shouldDismissControlNotice(
                finished,
                unresponsiveSnap,
                StatusPhase.of(unresponsiveSt, null, 3)
            )
        )

        // Dismisses on PID change, reboot/round increment, or guest uptime reset even while phase stays RUNNING
        val newPidSt = baseStatus.copy(qemuPid = 999)
        assertTrue(
            ControlActionNoticeLogic.shouldDismissControlNotice(
                finished,
                StatusStore.Snapshot(newPidSt, null, false, 2000L, 0),
                StatusPhase.of(newPidSt, null, 0)
            )
        )
        val rebootedSt = baseStatus.copy(reboots = 1)
        assertTrue(
            ControlActionNoticeLogic.shouldDismissControlNotice(
                finished,
                StatusStore.Snapshot(rebootedSt, null, false, 2000L, 0),
                StatusPhase.of(rebootedSt, null, 0)
            )
        )
        val roundIncSt = baseStatus.copy(rounds = 2)
        assertTrue(
            ControlActionNoticeLogic.shouldDismissControlNotice(
                finished,
                StatusStore.Snapshot(roundIncSt, null, false, 2000L, 0),
                StatusPhase.of(roundIncSt, null, 0)
            )
        )
        val uptimeDropSt = baseStatus.copy(guestUptimeSec = 100)
        assertTrue(
            ControlActionNoticeLogic.shouldDismissControlNotice(
                finished,
                StatusStore.Snapshot(uptimeDropSt, null, false, 2000L, 0),
                StatusPhase.of(uptimeDropSt, null, 0)
            )
        )

        // formatSuccessLog trims, falls back on blank, and truncates long logs
        assertEquals("fallback", ControlActionNoticeLogic.formatSuccessLog("   \n ", "fallback"))
        assertEquals("ok output", ControlActionNoticeLogic.formatSuccessLog("  ok output \n", "fallback"))
        assertEquals("abcde", ControlActionNoticeLogic.formatSuccessLog("abcdefgh", "fallback", maxChars = 5))
    }
}
