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
 * Keeps [Snapshot.at] pinned to the last *successful* fetch so failed polls never
 * fabricate a fresh timestamp, and surfaces [Snapshot.error] even when stale data exists.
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
        synchronized(lock) {
            ensureLocked()
            exec?.execute { poll() }
        }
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
        val prev = latest
        if (prev.status == null) {
            publish(Snapshot(null, prev.error, true, prev.at, prev.uiFailStreak))
        }
        val status = try {
            HaosCtl.status()
        } catch (_: Exception) {
            null
        }
        val streak = if (status != null && status.qemuRunning && status.uiHttp == 0) {
            prev.uiFailStreak + 1
        } else {
            0
        }
        val snap = if (status != null) {
            val now = System.currentTimeMillis()
            PerfHistoryStore.record(status, now)
            Snapshot(status, null, false, now, streak)
        } else {
            // Preserve prev.at so UI accurately shows when data was last fresh
            val errMsg = when (RootShell.activeMode()) {
                TransportMode.ROOT -> "无法读取状态（检查 Root / Termux）"
                TransportMode.TERMUX_NON_ROOT -> "无法连接 Termux 桥接（请确认已启用 allow-external-apps）"
                TransportMode.UNAVAILABLE -> if (RootShell.preferredMode() == null) {
                    "请先在「环境安装与修复」中选择启动模式并完成授权"
                } else {
                    "当前运行模式权限已失效，请前往「环境安装与修复」重新授权或切换模式"
                }
            }
            Snapshot(
                status = prev.status,
                error = errMsg,
                loading = false,
                at = prev.at,
                uiFailStreak = prev.uiFailStreak
            )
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
