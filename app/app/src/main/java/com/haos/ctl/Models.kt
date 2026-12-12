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
            } catch (e: Exception) {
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
                val ports = ArrayList<PortInfo>()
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
                    imageMb = sys.optInt("image_mb", 0),
                    lanIp = sys.optString("lan_ip", ""),
                    rounds = boot.optInt("rounds", 0),
                    reboots = boot.optInt("reboots", 0),
                    guestUptimeSec = boot.optLong("guest_uptime_sec", 0),
                    aTry = boot.optInt("a_try", -1),
                    sshdRunning = sshd.optBoolean("running", false),
                    serialSize = logs.optLong("serial_size", 0)
                )
            } catch (e: Exception) {
                null
            }
        }
    }

    private fun dur(sec: Long): String {
        val h = sec / 3600
        val m = (sec % 3600) / 60
        return "${h}h${m}m"
    }

    fun format(): String {
        val sb = StringBuilder()
        sb.append("时间    : ").append(time).append("  (").append(haosctl).append(")\n")
        if (qemuRunning) {
            sb.append("QEMU    : 运行中 pid=").append(qemuPid)
                .append(" 已运行 ").append(dur(elapsedSec))
                .append(" RSS=").append(rssMb).append("MB")
                .append(" swap=").append(qemuSwapMb).append("MB")
                .append(" CPU=").append(cpuPct).append("%\n")
        } else {
            sb.append("QEMU    : 已停止\n")
        }
        sb.append("HA UI   : HTTP ").append(uiHttp).append(" (端口 ").append(uiPort).append(")\n")
        sb.append("端口    : [").append(portsSource).append("]\n")
        for (p in ports) {
            sb.append("          ").append(p.proto).append(' ').append(p.host)
                .append(" -> ").append(p.guest)
                .append(if (p.listening) "  可达" else "  未监听").append('\n')
        }
        sb.append("mDNS    : ").append(if (mdnsRunning) "运行中 pid=$mdnsPid" else "已停止")
            .append(" 服务数=").append(mdnsServices).append(" (").append(mdnsSource).append(")\n")
        sb.append("内存    : 可用 ").append(memAvailMb).append("MB  swap ")
            .append(swapFreeMb).append('/').append(swapTotalMb).append("MB\n")
        sb.append("磁盘    : 剩余 ").append(diskFreeMb).append("MB  镜像 ").append(imageMb).append("MB\n")
        sb.append("启动    : rounds=").append(rounds).append(" reboots=").append(reboots)
            .append(" A_TRY=").append(if (aTry < 0) "n/a" else aTry.toString()).append('\n')
        sb.append("网络    : ").append(lanIp).append("  sshd=")
            .append(if (sshdRunning) "运行" else "停止").append('\n')
        sb.append("串口日志: ").append(serialSize).append(" 字节\n")
        if (diskFreeMb < 1536) {
            sb.append("\n!! 磁盘剩余不足 1536MB，禁止启动\n")
        }
        return sb.toString()
    }

    fun summary(): String {
        if (!qemuRunning) return "已停止"
        return "运行中 · UI $uiHttp · pid $qemuPid"
    }
}
