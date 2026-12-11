package com.haos.ctl

import android.os.Handler
import android.os.Looper
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

/**
 * Single source of truth for `haosctl status --json`.
 *
 * The foreground service starts it; every screen subscribes and gets the same
 * snapshot, so we poll once per interval instead of once per page.
 */
object StatusStore {

    data class Snapshot(
        val status: Status?,
        val error: String?,
        val loading: Boolean,
        val at: Long,
        val uiFailStreak: Int = 0
    )

    interface Listener {
        fun onStatus(s: Snapshot)
    }

    private val listeners = CopyOnWriteArrayList<Listener>()
    private val main = Handler(Looper.getMainLooper())
    private val lock = Any()
    private var exec: ScheduledExecutorService? = null

    @Volatile
    private var latest = Snapshot(null, null, true, 0)

    fun start() {
        synchronized(lock) { ensureLocked() }
    }

    fun stop() {
        synchronized(lock) {
            exec?.shutdownNow()
            exec = null
        }
    }

    fun refresh() {
        synchronized(lock) { ensureLocked() }
        exec?.execute { poll() }
    }

    fun latest(): Snapshot = latest

    fun addListener(l: Listener) {
        listeners.addIfAbsent(l)
        main.post { l.onStatus(latest) }
    }

    fun removeListener(l: Listener) {
        listeners.remove(l)
    }

    private fun ensureLocked() {
        if (exec != null) return
        val e = Executors.newSingleThreadScheduledExecutor { r ->
            Thread(r, "haos-status").apply { isDaemon = true }
        }
        exec = e
        e.scheduleWithFixedDelay({ poll() }, 0, 10, TimeUnit.SECONDS)
    }

    private fun poll() {
        if (latest.status == null) {
            publish(Snapshot(null, latest.error, true, latest.at, latest.uiFailStreak))
        }
        val prev = latest
        val status = try {
            HaosCtl.status()
        } catch (e: Exception) {
            null
        }
        // Debounce HA UI timeouts: one failed curl should not turn a running
        // system into "UI 未响应"; require a few consecutive failures.
        val streak = if (status != null && status.qemuRunning && status.uiHttp == 0) {
            prev.uiFailStreak + 1
        } else {
            0
        }
        val snap = if (status != null) {
            Snapshot(status, null, false, System.currentTimeMillis(), streak)
        } else {
            Snapshot(prev.status, "无法读取状态（检查 root / Termux）", false, System.currentTimeMillis(), 0)
        }
        publish(snap)
    }

    private fun publish(s: Snapshot) {
        latest = s
        main.post {
            for (l in listeners) l.onStatus(s)
        }
    }
}
