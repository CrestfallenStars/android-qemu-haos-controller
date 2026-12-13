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
                View("同步中", Tone.IDLE, "", "正在读取 QEMU 状态…")
            } else {
                View("连接异常", Tone.WARN, "", error)
            }
        }
        if (!st.qemuRunning) {
            val hint = error ?: "QEMU 未运行，点击下方「启动」拉起 HAOS"
            return View("已停止", if (error != null) Tone.WARN else Tone.IDLE, "", hint)
        }

        // Prefer guest kernel uptime when available (> 0); fall back to QEMU elapsed_sec if log scrolled past kernel timestamps (-1)
        val effectiveUp = when {
            st.guestUptimeSec > 0 -> st.guestUptimeSec
            st.elapsedSec > 0 -> st.elapsedSec
            else -> 0L
        }
        val up = if (effectiveUp > 0) fmt(effectiveUp) else ""

        // Boot grace period applies only when we actually know uptime is < 30 min (not when unknown -1 on long-running guest)
        val inBootWindow = (st.guestUptimeSec in 0 until 30 * 60) ||
            (st.guestUptimeSec < 0 && st.elapsedSec in 1 until 30 * 60)

        val base = when {
            st.uiHttp in 200..399 ->
                View("运行中", Tone.OK, up, "")
            st.uiHttp == 0 && inBootWindow ->
                View("启动中", Tone.INFO, up, "HAOS 已启动，等待 HA 网页就绪（TCG 模拟通常需要 10–20 分钟）")
            st.uiHttp == 0 && uiFailStreak < 3 ->
                View("运行中", Tone.OK, up, "HA 网页响应超时，正在重试（单次超时不代表故障）")
            st.uiHttp == 0 ->
                View("UI 无响应", Tone.WARN, up, "HAOS 进程在运行，但网页连续多次检查无响应")
            else ->
                View("异常", Tone.WARN, up, "Home Assistant 管理网页返回错误码 ${st.uiHttp}，服务暂不可用，请到「日志」页查看原因")
        }

        return if (error != null) {
            base.copy(tone = Tone.WARN, hint = "$error（以下为上次缓存状态）")
        } else {
            base
        }
    }

    fun fmt(sec: Long): String {
        if (sec < 60) return "${sec} 秒"
        val m = sec / 60
        if (m < 60) return "${m} 分钟"
        val h = m / 60
        if (h < 24) return "${h} 小时 ${m % 60} 分"
        val d = h / 24
        return "${d} 天 ${h % 24} 小时"
    }
}
