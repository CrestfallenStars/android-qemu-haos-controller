package com.haos.ctl

import org.json.JSONObject

data class PortInfo(
    val proto: String,
    val host: Int,
    val guest: Int,
    val listening: Boolean
)

/** Parsed `haosctl logs tail <source> <offset> <lines>` result. */
data class LogDelta(
    val offset: Long,
    val size: Long,
    val reset: Boolean,
    val truncated: Boolean,
    val text: String
) {
    companion object {
        fun parse(s: String): LogDelta? {
            return try {
                val o = JSONObject(s)
                LogDelta(
                    o.optLong("offset", -1),
                    o.optLong("size", -1),
                    o.optBoolean("reset", false),
                    o.optBoolean("truncated", false),
                    o.optString("text", "")
                )
            } catch (_: Exception) {
                null
            }
        }
    }
}

/** Parsed `haosctl status --json`. */
data class Status(
    val ok: Boolean,
    val haosctl: String,
    val time: String,
    val qemuRunning: Boolean,
    val qemuPid: Int,
    val elapsedSec: Long,
    val rssMb: Int,
    val qemuSwapMb: Int,
    val memMaxMb: Int,
    val cpuPct: Int,
    val uiHttp: Int,
    val uiPort: Int,
    val ports: List<PortInfo>,
    val portsSource: String,
    val mdnsRunning: Boolean,
    val mdnsPid: Int,
    val mdnsServices: Int,
    val mdnsSource: String,
    val memAvailMb: Int,
    val memTotalMb: Int,
    val swapTotalMb: Int,
    val swapFreeMb: Int,
    val diskFreeMb: Int,
    val diskMinFreeMb: Int,
    val imageMb: Int,
    val lanIp: String,
    val rounds: Int,
    val reboots: Int,
    val guestUptimeSec: Long,
    val aTry: Int,
    val sshdRunning: Boolean,
    val serialSize: Long
) {
    companion object {
        fun parse(s: String): Status? {
            return try {
                val o = JSONObject(s)
                val q = o.getJSONObject("qemu")
                val ha = o.getJSONObject("ha")
                val m = o.getJSONObject("mdns")
                val sys = o.getJSONObject("system")
                val boot = o.getJSONObject("boot")
                val sshd = o.getJSONObject("sshd")
                val logs = o.getJSONObject("logs")
                val arr = o.getJSONArray("ports")
                val ports = ArrayList<PortInfo>(arr.length())
                for (i in 0 until arr.length()) {
                    val p = arr.getJSONObject(i)
                    ports.add(
                        PortInfo(
                            p.optString("proto", "tcp"),
                            p.optInt("host", 0),
                            p.optInt("guest", 0),
                            p.optBoolean("listening", false)
                        )
                    )
                }
                Status(
                    ok = o.optBoolean("ok", false),
                    haosctl = o.optString("haosctl", ""),
                    time = o.optString("time", ""),
                    qemuRunning = q.optBoolean("running", false),
                    qemuPid = q.optInt("pid", 0),
                    elapsedSec = q.optLong("elapsed_sec", 0),
                    rssMb = q.optInt("rss_mb", 0),
                    qemuSwapMb = q.optInt("swap_mb", 0),
                    memMaxMb = q.optInt("mem_max_mb", 0),
                    cpuPct = q.optInt("cpu_pct", 0),
                    uiHttp = ha.optInt("ui_http", 0),
                    uiPort = ha.optInt("ui_port", 8123),
                    ports = ports,
                    portsSource = o.optString("ports_source", ""),
                    mdnsRunning = m.optBoolean("running", false),
                    mdnsPid = m.optInt("pid", 0),
                    mdnsServices = m.optInt("services", 0),
                    mdnsSource = m.optString("services_source", ""),
                    memAvailMb = sys.optInt("mem_available_mb", 0),
                    memTotalMb = sys.optInt("mem_total_mb", 0),
                    swapTotalMb = sys.optInt("swap_total_mb", 0),
                    swapFreeMb = sys.optInt("swap_free_mb", 0),
                    diskFreeMb = sys.optInt("disk_free_mb", 0),
                    diskMinFreeMb = sys.optInt("disk_min_free_mb", 1536),
                    imageMb = sys.optInt("image_mb", 0),
                    lanIp = sys.optString("lan_ip", ""),
                    rounds = boot.optInt("rounds", 0),
                    reboots = boot.optInt("reboots", 0),
                    guestUptimeSec = boot.optLong("guest_uptime_sec", -1),
                    aTry = if (boot.isNull("a_try")) -1 else boot.optInt("a_try", -1),
                    sshdRunning = sshd.optBoolean("running", false),
                    serialSize = logs.optLong("serial_size", 0)
                )
            } catch (_: Exception) {
                null
            }
        }
    }

    fun summary(): String {
        if (!qemuRunning) return "已停止"
        return "运行中 · UI $uiHttp · pid $qemuPid"
    }
}
