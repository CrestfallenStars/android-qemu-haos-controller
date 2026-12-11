package com.haos.ctl

/** Derives a human-friendly phase from a status snapshot. */
object StatusPhase {

    enum class Tone { OK, INFO, WARN, IDLE }

    data class View(
        val label: String,
        val tone: Tone,
        val uptime: String,
        val hint: String
    )

    fun of(st: Status?, error: String? = null, uiFailStreak: Int = 0): View {
        if (st == null) {
            return if (error == null) {
                View("读取中…", Tone.IDLE, "", "正在读取 QEMU 状态…")
            } else {
                View("离线", Tone.WARN, "", error)
            }
        }
        if (!st.qemuRunning) {
            return View("已停止", Tone.IDLE, "", "QEMU 未运行，点击下方「启动」")
        }
        // 用 guest 自身的内核时间戳，而不是 QEMU 进程 etime：
        // guest 重启（system_reset / reboot）后会归零。
        val up = if (st.guestUptimeSec > 0) fmt(st.guestUptimeSec) else ""
        return when {
            st.uiHttp in 200..399 ->
                View("运行中", Tone.OK, up, "")
            st.uiHttp == 0 && st.guestUptimeSec < 30 * 60 ->
                View("启动中", Tone.INFO, up, "HAOS 已启动，HA 网页尚未就绪（TCG 下通常需要 10–20 分钟）")
            st.uiHttp == 0 && uiFailStreak < 3 ->
                View("运行中", Tone.OK, up, "HA 网页检查超时，正在重试（单次超时不代表故障）")
            st.uiHttp == 0 ->
                View("UI 未响应", Tone.WARN, up, "HAOS 在运行，但 HA 网页连续多次检查都没有响应")
            else ->
                View("异常", Tone.WARN, up, "HA 网页返回 HTTP ${st.uiHttp}，可到「日志」页查看原因")
        }
    }

    fun fmt(sec: Long): String {
        if (sec < 60) return "${sec} 秒"
        val m = sec / 60
        if (m < 60) return "${m} 分钟"
        val h = m / 60
        return "${h} 小时 ${m % 60} 分"
    }
}
