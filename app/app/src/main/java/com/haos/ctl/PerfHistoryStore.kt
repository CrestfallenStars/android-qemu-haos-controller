package com.haos.ctl

import java.util.ArrayDeque

/**
 * In-memory ring buffer storing recent performance snapshots sampled by [StatusStore]
 * (up to [MAX_SAMPLES] points = ~10 minutes at 10s intervals) for live Dashboard charts.
 */
object PerfHistoryStore {

    const val MAX_SAMPLES = 60

    data class Sample(
        val atMs: Long,
        val qemuRunning: Boolean,
        val cpuPct: Int,
        val qemuRssMb: Int,
        val qemuSwapMb: Int,
        val qemuMemMaxMb: Int,
        val hostMemUsedPct: Int,
        val hostSwapUsedPct: Int
    )

    private val lock = Any()
    private val ring = ArrayDeque<Sample>(MAX_SAMPLES)

    fun record(st: Status, nowMs: Long = System.currentTimeMillis()) {
        val memUsedMb = (st.memTotalMb - st.memAvailMb).coerceAtLeast(0)
        val hostMemPct = if (st.memTotalMb > 0) (memUsedMb * 100 / st.memTotalMb).coerceIn(0, 100) else 0
        val swapUsedMb = (st.swapTotalMb - st.swapFreeMb).coerceAtLeast(0)
        val hostSwapPct = if (st.swapTotalMb > 0) (swapUsedMb * 100 / st.swapTotalMb).coerceIn(0, 100) else 0

        val sample = Sample(
            atMs = nowMs,
            qemuRunning = st.qemuRunning,
            cpuPct = if (st.qemuRunning) st.cpuPct.coerceAtLeast(0) else 0,
            qemuRssMb = if (st.qemuRunning) st.rssMb.coerceAtLeast(0) else 0,
            qemuSwapMb = if (st.qemuRunning) st.qemuSwapMb.coerceAtLeast(0) else 0,
            qemuMemMaxMb = st.memMaxMb.coerceAtLeast(0),
            hostMemUsedPct = hostMemPct,
            hostSwapUsedPct = hostSwapPct
        )
        synchronized(lock) {
            if (ring.size >= MAX_SAMPLES) {
                ring.removeFirst()
            }
            ring.addLast(sample)
        }
    }

    fun snapshot(): List<Sample> = synchronized(lock) { ArrayList(ring) }

    fun clear() = synchronized(lock) { ring.clear() }
}
