package com.haos.ctl

import org.junit.Assert.assertEquals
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
        assertThrows(IllegalArgumentException::class.java) { RootShell.quote("status; id") }
        assertThrows(IllegalArgumentException::class.java) { RootShell.quote("$(whoami)") }
        assertThrows(IllegalArgumentException::class.java) { RootShell.quote("a'b") }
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
        assertEquals("UI 无响应", phase.label)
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
}
