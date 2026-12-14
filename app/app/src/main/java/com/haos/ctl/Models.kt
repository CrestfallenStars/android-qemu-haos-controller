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
    val serialSize: Long,
    val bootStage: String = "stopped"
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
                    serialSize = logs.optLong("serial_size", 0),
                    bootStage = boot.optString("stage", if (q.optBoolean("running", false)) "uefi" else "stopped")
                )
            } catch (_: Exception) {
                null
            }
        }
    }

    fun summary(): String {
        if (!qemuRunning) return HaosApp.str(R.string.common_stopped, "Stopped")
        return HaosApp.str(
            R.string.model_running_summary,
            "Running · UI %1\$d · pid %2\$d",
            uiHttp,
            qemuPid
        )
    }
}

/** Single preflight check item from `haosctl install preflight --json`. */
data class InstallCheck(
    val id: String,
    val title: String,
    val status: String, // pass | warn | fail
    val detail: String,
    val fixHint: String
)

/** Parsed `haosctl install preflight --json`. */
data class InstallPreflight(
    val ok: Boolean,
    val ready: Boolean,
    val existingInstall: Boolean,
    val existingImageMb: Int,
    val mode: TransportMode,
    val recommendedMemMb: Int,
    val recommendedSwapMb: Int,
    val checks: List<InstallCheck>
) {
    companion object {
        fun parse(s: String): InstallPreflight? = try {
            val o = JSONObject(s)
            val detail = o.optJSONObject("existing_detail") ?: JSONObject()
            val rec = o.optJSONObject("recommended") ?: JSONObject()
            val arr = o.optJSONArray("checks")
            val list = ArrayList<InstallCheck>(arr?.length() ?: 0)
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val c = arr.optJSONObject(i) ?: continue
                    list.add(
                        InstallCheck(
                            id = c.optString("id", ""),
                            title = c.optString("title", ""),
                            status = c.optString("status", "warn"),
                            detail = c.optString("detail", ""),
                            fixHint = c.optString("fix_hint", "")
                        )
                    )
                }
            }
            InstallPreflight(
                ok = o.optBoolean("ok", false),
                ready = o.optBoolean("ready", false),
                existingInstall = o.optBoolean("existing_install", false),
                existingImageMb = detail.optInt("image_mb", 0),
                mode = TransportMode.parse(o.optString("mode", "")),
                recommendedMemMb = rec.optInt("memory_mb", 2048),
                recommendedSwapMb = rec.optInt("swap_mb", 0),
                checks = list
            )
        } catch (_: Exception) {
            null
        }
    }
}

/** Single stage entry from `haosctl install status --json`. */
data class InstallStage(
    val id: String,
    val status: String, // pending | running | done | warn | skipped | failed | cancelled
    val progressPct: Int,
    val message: String
)

/** Parsed `haosctl install status --json`. */
data class InstallStatus(
    val ok: Boolean,
    val state: String, // idle | running | done | failed | cancelled
    val jobId: String,
    val currentStage: String,
    val stages: List<InstallStage>,
    val bytesDone: Long,
    val bytesTotal: Long,
    val error: String,
    val logSize: Long
) {
    companion object {
        fun parse(s: String): InstallStatus? = try {
            val o = JSONObject(s)
            val arr = o.optJSONArray("stages")
            val list = ArrayList<InstallStage>(arr?.length() ?: 0)
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val st = arr.optJSONObject(i) ?: continue
                    list.add(
                        InstallStage(
                            id = st.optString("id", ""),
                            status = st.optString("status", "pending"),
                            progressPct = st.optInt("progress_pct", 0),
                            message = st.optString("message", "")
                        )
                    )
                }
            }
            InstallStatus(
                ok = o.optBoolean("ok", false),
                state = o.optString("state", "idle"),
                jobId = o.optString("job_id", ""),
                currentStage = o.optString("current_stage", ""),
                stages = list,
                bytesDone = o.optLong("bytes_done", 0L),
                bytesTotal = o.optLong("bytes_total", 0L),
                error = o.optString("error", ""),
                logSize = o.optLong("log_size", 0L)
            )
        } catch (_: Exception) {
            null
        }
    }
}

/** Parsed `haosctl dns status --json` or `haosctl dns fallback <on|off>`. */
data class DnsFallbackStatus(
    val fallback: Boolean,
    val servers: List<String>,
    val locals: List<String>,
    val version: String,
    val restarted: Boolean = false
) {
    companion object {
        fun parse(s: String): DnsFallbackStatus? {
            return try {
                val o = JSONObject(s)
                if (!o.optBoolean("ok", false) || !o.has("fallback")) return null
                fun arrList(key: String): List<String> {
                    val arr = o.optJSONArray(key) ?: return emptyList()
                    val out = ArrayList<String>(arr.length())
                    for (i in 0 until arr.length()) {
                        val v = arr.optString(i, "").trim()
                        if (v.isNotEmpty()) out.add(v)
                    }
                    return out
                }
                DnsFallbackStatus(
                    fallback = o.optBoolean("fallback", true),
                    servers = arrList("servers"),
                    locals = arrList("locals"),
                    version = o.optString("version", ""),
                    restarted = o.optBoolean("restarted", false)
                )
            } catch (_: Exception) {
                null
            }
        }
    }
}
