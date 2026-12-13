package com.haos.ctl

/** Derives a human-friendly phase from a status snapshot. */
object StatusPhase {

    enum class Tone { OK, INFO, WARN, IDLE }

    enum class Kind { SYNCING, CONN_ERROR, STOPPED, RUNNING, BOOTING, UI_UNRESPONSIVE, ERROR }

    data class View(
        val label: String,
        val tone: Tone,
        val uptime: String,
        val hint: String,
        val kind: Kind = Kind.SYNCING
    )

    fun of(st: Status?, error: String? = null, uiFailStreak: Int = 0): View {
        if (st == null) {
            return if (error == null) {
                View(
                    label = HaosApp.str(R.string.phase_syncing, "Syncing"),
                    tone = Tone.IDLE,
                    uptime = "",
                    hint = HaosApp.str(R.string.phase_syncing_hint, "Reading QEMU status…"),
                    kind = Kind.SYNCING
                )
            } else {
                View(
                    label = HaosApp.str(R.string.phase_conn_error, "Connection error"),
                    tone = Tone.WARN,
                    uptime = "",
                    hint = error,
                    kind = Kind.CONN_ERROR
                )
            }
        }
        if (!st.qemuRunning) {
            val hint = error ?: HaosApp.str(
                R.string.phase_stopped_hint,
                "QEMU is not running. Tap Start below to launch HAOS."
            )
            return View(
                label = HaosApp.str(R.string.phase_stopped, "Stopped"),
                tone = if (error != null) Tone.WARN else Tone.IDLE,
                uptime = "",
                hint = hint,
                kind = Kind.STOPPED
            )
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
                View(
                    label = HaosApp.str(R.string.phase_running, "Running"),
                    tone = Tone.OK,
                    uptime = up,
                    hint = "",
                    kind = Kind.RUNNING
                )
            st.uiHttp == 0 && inBootWindow ->
                View(
                    label = HaosApp.str(R.string.phase_booting, "Starting"),
                    tone = Tone.INFO,
                    uptime = up,
                    hint = HaosApp.str(
                        R.string.phase_booting_hint,
                        "HAOS has started. Waiting for Home Assistant web UI (typically 10–20 min under TCG emulation)."
                    ),
                    kind = Kind.BOOTING
                )
            st.uiHttp == 0 && uiFailStreak < 3 ->
                View(
                    label = HaosApp.str(R.string.phase_running, "Running"),
                    tone = Tone.OK,
                    uptime = up,
                    hint = HaosApp.str(
                        R.string.phase_ui_timeout_hint,
                        "HA web check timed out, retrying (a single timeout does not indicate a failure)."
                    ),
                    kind = Kind.RUNNING
                )
            st.uiHttp == 0 ->
                View(
                    label = HaosApp.str(R.string.phase_ui_unresponsive, "UI unresponsive"),
                    tone = Tone.WARN,
                    uptime = up,
                    hint = HaosApp.str(
                        R.string.phase_ui_unresponsive_hint,
                        "QEMU is running, but the web UI failed consecutive health checks."
                    ),
                    kind = Kind.UI_UNRESPONSIVE
                )
            else ->
                View(
                    label = HaosApp.str(R.string.phase_error, "Error"),
                    tone = Tone.WARN,
                    uptime = up,
                    hint = HaosApp.str(
                        R.string.phase_http_error_hint,
                        "Home Assistant web UI returned HTTP %1\$d and is temporarily unavailable. Check the Logs tab for details.",
                        st.uiHttp
                    ),
                    kind = Kind.ERROR
                )
        }

        return if (error != null) {
            base.copy(
                tone = Tone.WARN,
                hint = HaosApp.str(R.string.phase_cached_suffix, "%1\$s (showing last cached state)", error)
            )
        } else {
            base
        }
    }

    fun fmt(sec: Long): String {
        if (sec < 60) return HaosApp.str(R.string.fmt_sec, "%1\$ds", sec)
        val m = sec / 60
        if (m < 60) return HaosApp.str(R.string.fmt_min, "%1\$dm", m)
        val h = m / 60
        if (h < 24) return HaosApp.str(R.string.fmt_hour_min, "%1\$dh %2\$dm", h, m % 60)
        val d = h / 24
        return HaosApp.str(R.string.fmt_day_hour, "%1\$dd %2\$dh", d, h % 24)
    }
}
