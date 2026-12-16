package com.haos.ctl

/**
 * Pure state-transition helpers for the transient control-card info strip
 * and formatted action result logs.
 */
object ControlActionNoticeLogic {

    enum class ActionKind { START, STOP, RESTART, RESET }

    data class PendingControlNotice(
        val kind: ActionKind,
        val actionLabel: String,
        val commandFinished: Boolean,
        val baselineAt: Long,
        val baselineError: String?,
        val baselinePhaseKind: StatusPhase.Kind,
        val baselineQemuRunning: Boolean?,
        val baselineQemuPid: Int?,
        val baselineReboots: Int?,
        val baselineRounds: Int?,
        val baselineGuestUptimeSec: Long?
    )

    /** Captures a status baseline immediately before running a control action. */
    fun captureBaseline(
        kind: ActionKind,
        actionLabel: String,
        snap: StatusStore.Snapshot
    ): PendingControlNotice {
        val st = snap.status
        val phase = StatusPhase.of(st, snap.error, snap.uiFailStreak)
        return PendingControlNotice(
            kind = kind,
            actionLabel = actionLabel,
            commandFinished = false,
            baselineAt = snap.at,
            baselineError = snap.error,
            baselinePhaseKind = phase.kind,
            baselineQemuRunning = st?.qemuRunning,
            baselineQemuPid = st?.qemuPid,
            baselineReboots = st?.reboots,
            baselineRounds = st?.rounds,
            baselineGuestUptimeSec = st?.guestUptimeSec
        )
    }

    /**
     * Returns true once a fresh poll arrives after [PendingControlNotice.commandFinished]
     * and shows startup, stopped/error/unresponsive status, or any runtime transition.
     */
    fun shouldDismissControlNotice(
        pending: PendingControlNotice,
        snap: StatusStore.Snapshot,
        phase: StatusPhase.View
    ): Boolean {
        if (!pending.commandFinished) return false
        val isFreshPoll = snap.at != pending.baselineAt ||
            (snap.error != null && snap.error != pending.baselineError)
        if (!isFreshPoll) return false

        if (phase.kind != pending.baselinePhaseKind) return true

        when (phase.kind) {
            StatusPhase.Kind.BOOTING,
            StatusPhase.Kind.STOPPED,
            StatusPhase.Kind.ERROR,
            StatusPhase.Kind.CONN_ERROR,
            StatusPhase.Kind.UI_UNRESPONSIVE -> return true
            else -> Unit
        }

        val st = snap.status ?: return false
        if (pending.baselineQemuRunning != null && st.qemuRunning != pending.baselineQemuRunning) return true
        if (pending.baselineQemuPid != null && st.qemuPid != pending.baselineQemuPid) return true
        if (pending.baselineReboots != null && st.reboots != pending.baselineReboots) return true
        if (pending.baselineRounds != null && st.rounds != pending.baselineRounds) return true
        if (st.guestUptimeSec >= 0 &&
            pending.baselineGuestUptimeSec != null &&
            st.guestUptimeSec < pending.baselineGuestUptimeSec
        ) {
            return true
        }
        return false
    }

    /** Trims command output and truncates safely with a fallback when empty. */
    fun formatSuccessLog(rawOut: String, emptyFallback: String, maxChars: Int = 2000): String {
        val trimmed = rawOut.trim()
        return if (trimmed.isEmpty()) emptyFallback else trimmed.take(maxChars)
    }
}
