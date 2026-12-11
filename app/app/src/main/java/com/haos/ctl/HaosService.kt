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
import java.util.concurrent.Executors

/**
 * Foreground service: keeps the app alive, holds the locks, and feeds the
 * single StatusStore snapshot into the notification.
 *
 * It never stops or restarts QEMU on its own. The only automatic action is the
 * boot sequence, and only when app.config.json says autostart=true.
 */
class HaosService : Service(), StatusStore.Listener {

    companion object {
        const val CHANNEL_ID = "haos_status"
        const val NOTIF_ID = 1
        const val ACTION_BOOT = "com.haos.ctl.BOOT"

        fun start(ctx: Context, boot: Boolean) {
            val i = Intent(ctx, HaosService::class.java)
            if (boot) i.action = ACTION_BOOT
            if (Build.VERSION.SDK_INT >= 26) {
                ctx.startForegroundService(i)
            } else {
                ctx.startService(i)
            }
        }
    }

    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var multicastLock: WifiManager.MulticastLock? = null
    private val bootExec = Executors.newSingleThreadExecutor { r ->
        Thread(r, "haos-boot").apply { isDaemon = true }
    }

    override fun onCreate() {
        super.onCreate()
        createChannel()
        acquireLocks()
        startForeground(NOTIF_ID, buildNotification("正在读取状态…"))
        StatusStore.addListener(this)
        StatusStore.start()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_BOOT) {
            bootExec.execute { bootSequence() }
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStatus(s: StatusStore.Snapshot) {
        val text = when {
            s.status == null -> s.error ?: "正在读取状态…"
            s.status.qemuRunning -> "运行中 · UI ${s.status.uiHttp} · pid ${s.status.qemuPid}"
            else -> "已停止"
        }
        updateNotification(text)
    }

    private fun bootSequence() {
        HaosCtl.swapOn()
        HaosCtl.protectOn()
        var autostart = false
        val cfg = HaosCtl.configGet()
        if (cfg.ok) {
            autostart = try {
                JSONObject(cfg.out).optBoolean("autostart", false)
            } catch (e: Exception) {
                false
            }
        }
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
        val pi = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle("HAOS 控制器")
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(pi)
            .build()
    }

    private fun updateNotification(text: String) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIF_ID, buildNotification(text))
    }

    private fun acquireLocks() {
        try {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "haos:ctl").apply {
                setReferenceCounted(false)
                acquire()
            }
        } catch (_: Exception) {
        }
        try {
            val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            wifiLock = wm.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "haos:ctl").apply {
                setReferenceCounted(false)
                acquire()
            }
            multicastLock = wm.createMulticastLock("haos:mdns").apply {
                setReferenceCounted(false)
                acquire()
            }
        } catch (_: Exception) {
        }
    }

    private fun releaseLocks() {
        try { wakeLock?.let { if (it.isHeld) it.release() } } catch (_: Exception) {}
        try { wifiLock?.let { if (it.isHeld) it.release() } } catch (_: Exception) {}
        try { multicastLock?.let { if (it.isHeld) it.release() } } catch (_: Exception) {}
        wakeLock = null
        wifiLock = null
        multicastLock = null
    }

    override fun onDestroy() {
        StatusStore.removeListener(this)
        StatusStore.stop()
        bootExec.shutdownNow()
        releaseLocks()
        super.onDestroy()
    }
}
