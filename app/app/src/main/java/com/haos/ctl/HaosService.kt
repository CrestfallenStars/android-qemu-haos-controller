package com.haos.ctl

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import org.json.JSONObject

/**
 * Foreground service: keeps the controller alive, honors `keep_awake` from
 * app.config.json, holds Wi-Fi/multicast locks, and feeds StatusStore snapshots
 * into the persistent notification.
 */
class HaosService : Service(), StatusStore.Listener {

    companion object {
        const val CHANNEL_ID = "haos_status"
        const val NOTIF_ID = 1
        const val ACTION_BOOT = "com.haos.ctl.BOOT"
        const val ACTION_SYNC_CONFIG = "com.haos.ctl.SYNC_CONFIG"

        fun start(ctx: Context, boot: Boolean) {
            val i = Intent(ctx, HaosService::class.java)
            if (boot) i.action = ACTION_BOOT
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                ctx.startForegroundService(i)
            } else {
                ctx.startService(i)
            }
        }

        fun syncConfig(ctx: Context) {
            val i = Intent(ctx, HaosService::class.java).apply { action = ACTION_SYNC_CONFIG }
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    ctx.startForegroundService(i)
                } else {
                    ctx.startService(i)
                }
            }
        }
    }

    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var multicastLock: WifiManager.MulticastLock? = null
    private val lockGuard = Any()

    override fun onCreate() {
        super.onCreate()
        createChannel()
        acquireWifiAndMulticastLocks()
        startForeground(NOTIF_ID, buildNotification("正在读取状态…"))
        StatusStore.addListener(this)
        StatusStore.start()
        syncKeepAwakeFromConfig()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_BOOT -> Actions.enqueue("boot-sequence") { bootSequence() }
            ACTION_SYNC_CONFIG -> syncKeepAwakeFromConfig()
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStatus(s: StatusStore.Snapshot) {
        val text = when {
            s.error != null && s.status == null -> s.error
            s.error != null -> "${s.error}（缓存）"
            s.status == null -> "正在读取状态…"
            s.status.qemuRunning -> "运行中 · HTTP ${s.status.uiHttp} · PID ${s.status.qemuPid}"
            else -> "已停止"
        }
        updateNotification(text)
    }

    private fun syncKeepAwakeFromConfig() {
        Actions.read("读取保活配置", { HaosCtl.configGet() }) { r ->
            val keepAwake = if (r.ok) {
                runCatching { JSONObject(r.out).optBoolean("keep_awake", true) }.getOrDefault(true)
            } else {
                true
            }
            applyWakeLock(keepAwake)
        }
    }

    private fun bootSequence() {
        HaosCtl.swapOn()
        HaosCtl.protectOn()
        var autostart = false
        var keepAwake = true
        val cfg = HaosCtl.configGet()
        if (cfg.ok) {
            runCatching {
                val obj = JSONObject(cfg.out)
                autostart = obj.optBoolean("autostart", false)
                keepAwake = obj.optBoolean("keep_awake", true)
            }
        }
        applyWakeLock(keepAwake)
        if (autostart) {
            HaosCtl.start()
        }
        StatusStore.refresh()
    }

    private fun createChannel() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val ch = NotificationChannel(CHANNEL_ID, "HAOS 状态", NotificationManager.IMPORTANCE_LOW)
        ch.setShowBadge(false)
        nm.createNotificationChannel(ch)
    }

    private fun buildNotification(text: String): Notification {
        val piFlags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val pi = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            piFlags
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(pi)
            .build()
    }

    private fun updateNotification(text: String) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        runCatching { nm.notify(NOTIF_ID, buildNotification(text)) }
    }

    private fun applyWakeLock(enabled: Boolean) {
        synchronized(lockGuard) {
            if (enabled) {
                if (wakeLock == null) {
                    runCatching {
                        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
                        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "haos:ctl").apply {
                            setReferenceCounted(false)
                            acquire()
                        }
                    }
                }
            } else {
                runCatching { wakeLock?.let { if (it.isHeld) it.release() } }
                wakeLock = null
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun acquireWifiAndMulticastLocks() {
        synchronized(lockGuard) {
            runCatching {
                val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
                wifiLock = wm.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "haos:ctl").apply {
                    setReferenceCounted(false)
                    acquire()
                }
                multicastLock = wm.createMulticastLock("haos:mdns").apply {
                    setReferenceCounted(false)
                    acquire()
                }
            }
        }
    }

    private fun releaseLocks() {
        synchronized(lockGuard) {
            runCatching { wakeLock?.let { if (it.isHeld) it.release() } }
            runCatching { wifiLock?.let { if (it.isHeld) it.release() } }
            runCatching { multicastLock?.let { if (it.isHeld) it.release() } }
            wakeLock = null
            wifiLock = null
            multicastLock = null
        }
    }

    override fun onDestroy() {
        StatusStore.removeListener(this)
        StatusStore.stop()
        releaseLocks()
        super.onDestroy()
    }
}
