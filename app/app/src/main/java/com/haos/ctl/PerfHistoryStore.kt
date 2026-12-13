package com.haos.ctl

import java.util.ArrayDeque

/**
 * In-memory ring buffer storing recent HAOS / QEMU / host telemetry snapshots sampled
 * by [StatusStore] (up to [MAX_SAMPLES] points = ~10 minutes at 10s intervals).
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
        val qemuSwapPressurePct: Int,
        val hostMemUsedPct: Int,
        val hostSwapUsedPct: Int,
        val serviceHealthPct: Int,
        val portsReachablePct: Int,
        val serialRateKbMin: Float,
        val diskFreeMb: Int,
        val imageMb: Int
    )

    private val lock = Any()
    private val ring = ArrayDeque<Sample>(MAX_SAMPLES)
    private var lastSerialSize: Long = -1L
    private var lastSampleAtMs: Long = 0L

    fun record(st: Status, nowMs: Long = System.currentTimeMillis()) {
        val memUsedMb = (st.memTotalMb - st.memAvailMb).coerceAtLeast(0)
        val hostMemPct = if (st.memTotalMb > 0) (memUsedMb * 100 / st.memTotalMb).coerceIn(0, 100) else 0
        val swapUsedMb = (st.swapTotalMb - st.swapFreeMb).coerceAtLeast(0)
        val hostSwapPct = if (st.swapTotalMb > 0) (swapUsedMb * 100 / st.swapTotalMb).coerceIn(0, 100) else 0

        val rss = if (st.qemuRunning) st.rssMb.coerceAtLeast(0) else 0
        val qSwap = if (st.qemuRunning) st.qemuSwapMb.coerceAtLeast(0) else 0
        val swapPressure = if (rss + qSwap > 0) (qSwap * 100 / (rss + qSwap)).coerceIn(0, 100) else 0

        val portsPct = if (st.ports.isNotEmpty()) {
            (st.ports.count { it.listening } * 100 / st.ports.size).coerceIn(0, 100)
        } else if (st.qemuRunning && st.uiHttp in 200..399) {
            100
        } else {
            0
        }
        val webScore = if (st.qemuRunning && st.uiHttp in 200..399) 50 else 0
        val portScore = (portsPct * 30) / 100
        val mdnsScore = if (st.mdnsRunning) 10 else 0
        val sshScore = if (st.sshdRunning) 10 else 0
        val healthPct = (webScore + portScore + mdnsScore + sshScore).coerceIn(0, 100)

        synchronized(lock) {
            val serialRate = if (lastSerialSize >= 0L && nowMs > lastSampleAtMs && st.serialSize >= lastSerialSize) {
                val deltaBytes = (st.serialSize - lastSerialSize).toFloat()
                val dtMin = ((nowMs - lastSampleAtMs).toFloat() / 60_000f).coerceAtLeast(0.05f)
                (deltaBytes / 1024f) / dtMin
            } else {
                0f
            }
            lastSerialSize = st.serialSize
            lastSampleAtMs = nowMs

            val sample = Sample(
                atMs = nowMs,
                qemuRunning = st.qemuRunning,
                cpuPct = if (st.qemuRunning) st.cpuPct.coerceAtLeast(0) else 0,
                qemuRssMb = rss,
                qemuSwapMb = qSwap,
                qemuMemMaxMb = st.memMaxMb.coerceAtLeast(0),
                qemuSwapPressurePct = swapPressure,
                hostMemUsedPct = hostMemPct,
                hostSwapUsedPct = hostSwapPct,
                serviceHealthPct = healthPct,
                portsReachablePct = portsPct,
                serialRateKbMin = serialRate,
                diskFreeMb = st.diskFreeMb.coerceAtLeast(0),
                imageMb = st.imageMb.coerceAtLeast(0)
            )
            if (ring.size >= MAX_SAMPLES) {
                ring.removeFirst()
            }
            ring.addLast(sample)
        }
    }

    fun snapshot(): List<Sample> = synchronized(lock) { ArrayList(ring) }

    fun clear() = synchronized(lock) {
        ring.clear()
        lastSerialSize = -1L
        lastSampleAtMs = 0L
    }
}
