package com.haos.ctl

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Build
import android.os.IBinder
import rikka.shizuku.Shizuku
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Optional Android 11+ (API 30+) Shizuku (UID 2000 / shell) enhancement helper.
 *
 * Strictly gated to Android 11+ where native on-device Wireless Debugging pairing exists;
 * completely disabled on Android 9–10 to avoid legacy PC-tethered ADB setup complexity.
 */
object ShizukuHelper {

    const val MIN_SDK_VERSION = Build.VERSION_CODES.R // Android 11 (API 30)
    const val SHIZUKU_PKG = "moe.shizuku.privileged.api"
    const val SHIZUKU_DOWNLOAD_URL = "https://shizuku.rikka.app/download/"

    enum class State {
        UNSUPPORTED_OS,
        NOT_INSTALLED,
        NOT_RUNNING,
        NEED_PERMISSION,
        READY
    }

    private val bindLock = Any()

    /** Pure JVM-testable OS gate: Shizuku wireless-debugging enhancement requires Android 11+ (API 30+). */
    fun isSdkSupported(sdkInt: Int): Boolean = sdkInt >= MIN_SDK_VERSION

    fun isSystemSupported(): Boolean = isSdkSupported(Build.VERSION.SDK_INT)

    fun isInstalled(ctx: Context): Boolean = try {
        ctx.packageManager.getPackageInfo(SHIZUKU_PKG, 0)
        true
    } catch (_: Exception) {
        false
    }

    fun probeState(ctx: Context): State {
        if (!isSystemSupported()) return State.UNSUPPORTED_OS
        if (!isInstalled(ctx)) return State.NOT_INSTALLED
        val alive = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
        if (!alive) return State.NOT_RUNNING
        val granted = runCatching {
            !Shizuku.isPreV11() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)
        return if (granted) State.READY else State.NEED_PERMISSION
    }

    fun isReady(ctx: Context): Boolean = probeState(ctx) == State.READY

    fun requestPermission(requestCode: Int): Boolean {
        if (!isSystemSupported()) return false
        return runCatching {
            if (!Shizuku.pingBinder() || Shizuku.isPreV11()) return false
            Shizuku.requestPermission(requestCode)
            true
        }.getOrDefault(false)
    }

    fun execAction(ctx: Context, action: String): RootShell.Result {
        val state = probeState(ctx)
        if (state != State.READY) {
            val reason = when (state) {
                State.UNSUPPORTED_OS -> HaosApp.str(
                    R.string.shizuku_err_os,
                    "Shizuku helper requires Android 11+ with native Wireless Debugging"
                )
                State.NOT_INSTALLED -> HaosApp.str(
                    R.string.shizuku_err_not_inst,
                    "Shizuku is not installed"
                )
                State.NOT_RUNNING -> HaosApp.str(
                    R.string.shizuku_err_not_running,
                    "Shizuku service is not running (start it via Wireless Debugging inside Shizuku)"
                )
                State.NEED_PERMISSION -> HaosApp.str(
                    R.string.shizuku_err_need_perm,
                    "Shizuku permission has not been granted to this app"
                )
                State.READY -> ""
            }
            return RootShell.Result(-1, "", reason)
        }

        synchronized(bindLock) {
            val latch = CountDownLatch(1)
            val binderBox = arrayOfNulls<IPrivilegedShellService>(1)
            val conn = object : ServiceConnection {
                override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                    if (service != null && service.pingBinder()) {
                        binderBox[0] = IPrivilegedShellService.Stub.asInterface(service)
                    }
                    latch.countDown()
                }

                override fun onServiceDisconnected(name: ComponentName?) {
                    binderBox[0] = null
                }
            }

            val args = Shizuku.UserServiceArgs(
                ComponentName(ctx.packageName, PrivilegedShellUserService::class.java.name)
            )
                .daemon(false)
                .processNameSuffix("shizuku_helper")
                .debuggable(BuildConfig.DEBUG)
                .version(1)

            return try {
                Shizuku.bindUserService(args, conn)
                if (!latch.await(8, TimeUnit.SECONDS)) {
                    return RootShell.Result(
                        -1,
                        "",
                        HaosApp.str(R.string.shizuku_err_timeout, "Timed out connecting to Shizuku UserService")
                    )
                }
                val svc = binderBox[0] ?: return RootShell.Result(
                    -1,
                    "",
                    HaosApp.str(R.string.shizuku_err_binder, "Failed to establish Shizuku Binder connection")
                )
                val outArr = arrayOfNulls<String>(1)
                val rc = svc.execAction(action, ctx.packageName, outArr)
                val text = outArr[0].orEmpty()
                if (rc == 0) RootShell.Result(0, text, "") else RootShell.Result(rc, "", text)
            } catch (e: Exception) {
                RootShell.Result(
                    -1,
                    "",
                    HaosApp.str(R.string.shizuku_err_exec, "Shizuku execution error: %1\$s", e.message.orEmpty())
                )
            } finally {
                runCatching { Shizuku.unbindUserService(args, conn, true) }
            }
        }
    }

    fun phantomStatusJson(ctx: Context): RootShell.Result =
        execAction(ctx, PrivilegedShellUserService.ACTION_PHANTOM_STATUS)

    fun disablePhantomKiller(ctx: Context): RootShell.Result =
        execAction(ctx, PrivilegedShellUserService.ACTION_PHANTOM_DISABLE)

    fun autoGrantPermissions(ctx: Context): RootShell.Result =
        execAction(ctx, PrivilegedShellUserService.ACTION_GRANT_PERMS)

    fun optimizeKeepAlive(ctx: Context): RootShell.Result =
        execAction(ctx, PrivilegedShellUserService.ACTION_KEEPALIVE_OPT)

    fun inspectKeepAlive(ctx: Context): RootShell.Result =
        execAction(ctx, PrivilegedShellUserService.ACTION_KEEPALIVE_STATUS)

    /** Runs the full one-click Non-Root hardening bundle via Shizuku (permissions + dual whitelist + Android 12+ phantom). */
    fun runAllNonRootOptimizations(ctx: Context): RootShell.Result {
        val parts = mutableListOf<String>()
        var anyOk = false

        val doneLabel = HaosApp.str(R.string.common_done, "Done")
        val rGrant = autoGrantPermissions(ctx)
        if (rGrant.ok) anyOk = true
        parts.add(
            HaosApp.str(
                R.string.shizuku_sec_grant,
                "[Auto Permissions]\n%1\$s",
                rGrant.text().ifBlank { doneLabel }
            )
        )

        val rKeep = optimizeKeepAlive(ctx)
        if (rKeep.ok) anyOk = true
        parts.add(
            HaosApp.str(
                R.string.shizuku_sec_keepalive,
                "[Dual Battery Whitelist & Active Bucket]\n%1\$s",
                rKeep.text().ifBlank { doneLabel }
            )
        )

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val rPh = disablePhantomKiller(ctx)
            if (rPh.ok) anyOk = true
            val detail = if (rPh.ok) {
                "✓ " + HaosApp.str(R.string.shizuku_phantom_ok, "Disabled (%1\$s)", rPh.out)
            } else {
                "△ " + HaosApp.str(R.string.shizuku_phantom_warn, "Notice: %1\$s", rPh.text())
            }
            parts.add(
                HaosApp.str(
                    R.string.shizuku_sec_phantom,
                    "[Android 12+ Phantom Process Limit]\n%1\$s",
                    detail
                )
            )
        }

        val combined = parts.joinToString("\n\n")
        return if (anyOk) RootShell.Result(0, combined, "") else RootShell.Result(-1, "", combined)
    }
}
