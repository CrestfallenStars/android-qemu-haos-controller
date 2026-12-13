package com.haos.ctl

import android.os.Build
import androidx.annotation.Keep
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import kotlin.system.exitProcess

/**
 * Runs inside Shizuku's privileged `shell` (UID 2000) process via [rikka.shizuku.Shizuku.UserServiceArgs].
 * Strictly restricted to whitelisted system-hardening actions (never accepts arbitrary shell strings).
 */
@Keep
class PrivilegedShellUserService : IPrivilegedShellService.Stub() {

    private val pkgRegex = Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+$")

    override fun destroy() {
        exitProcess(0)
    }

    override fun execAction(action: String?, selfPkg: String?, output: Array<String?>?): Int {
        val pkg = selfPkg?.trim().orEmpty()
        if (!pkgRegex.matches(pkg)) {
            setOut(output, "invalid package name")
            return 2
        }
        return when (action) {
            ACTION_PHANTOM_STATUS -> handlePhantomStatus(output)
            ACTION_PHANTOM_DISABLE -> handlePhantomDisable(output)
            ACTION_GRANT_PERMS -> handleGrantPermissions(pkg, output)
            ACTION_KEEPALIVE_OPT -> handleKeepAliveOptimize(pkg, output)
            ACTION_KEEPALIVE_STATUS -> handleKeepAliveStatus(pkg, output)
            else -> {
                setOut(output, "unknown action: $action")
                1
            }
        }
    }

    private fun handlePhantomStatus(output: Array<String?>?): Int {
        val maxProc = runCmd("device_config", "get", "activity_manager", "max_phantom_processes")
        val monitor = runCmd("settings", "get", "global", "settings_enable_monitor_phantom_procs")
        val maxVal = maxProc.second.trim().toLongOrNull() ?: -1L
        val monVal = monitor.second.trim()
        val disabled = (maxVal >= 65536L) || monVal.equals("false", ignoreCase = true) || monVal == "0"
        val json = JSONObject().apply {
            put("ok", true)
            put("disabled", disabled)
            put("known", true)
            put("source", "shizuku")
            put("max_phantom_processes", maxProc.second.trim())
            put("monitor_flag", monVal)
        }.toString()
        setOut(output, json)
        return 0
    }

    private fun handlePhantomDisable(output: Array<String?>?): Int {
        val log = StringBuilder()
        val steps = listOf(
            arrayOf("device_config", "set_sync_disabled_for_tests", "persistent"),
            arrayOf("device_config", "put", "activity_manager", "max_phantom_processes", "2147483647"),
            arrayOf("settings", "put", "global", "settings_enable_monitor_phantom_procs", "false")
        )
        var anyFail = false
        for (cmd in steps) {
            val (rc, text) = runCmd(*cmd)
            if (rc != 0) anyFail = true
            if (text.isNotBlank()) log.append(text.trim()).append('\n')
        }
        val check = runCmd("device_config", "get", "activity_manager", "max_phantom_processes")
        val valNow = check.second.trim()
        log.append("max_phantom_processes=").append(valNow)
        setOut(output, log.toString().trim())
        return if (!anyFail || (valNow.toLongOrNull() ?: 0L) >= 65536L) 0 else 1
    }

    private fun handleGrantPermissions(selfPkg: String, output: Array<String?>?): Int {
        val lines = mutableListOf<String>()
        val r1 = runCmd("pm", "grant", selfPkg, TermuxNonRootTransport.PERM_RUN_COMMAND)
        lines.add(if (r1.first == 0) "RUN_COMMAND: granted" else "RUN_COMMAND: ${r1.second.trim().ifBlank { "rc=${r1.first}" }}")
        if (Build.VERSION.SDK_INT >= 33) {
            val r2 = runCmd("pm", "grant", selfPkg, "android.permission.POST_NOTIFICATIONS")
            lines.add(if (r2.first == 0) "POST_NOTIFICATIONS: granted" else "POST_NOTIFICATIONS: ${r2.second.trim().ifBlank { "rc=${r2.first}" }}")
        }
        setOut(output, lines.joinToString("\n"))
        return if (r1.first == 0) 0 else 1
    }

    private fun handleKeepAliveOptimize(selfPkg: String, output: Array<String?>?): Int {
        val lines = mutableListOf<String>()
        val cmds = listOf(
            "App battery whitelist" to arrayOf("dumpsys", "deviceidle", "whitelist", "+$selfPkg"),
            "Termux battery whitelist" to arrayOf("dumpsys", "deviceidle", "whitelist", "+${TermuxNonRootTransport.TERMUX_PKG}"),
            "App background allow" to arrayOf("appops", "set", selfPkg, "RUN_ANY_IN_BACKGROUND", "allow"),
            "Termux RUN_IN_BACKGROUND" to arrayOf("appops", "set", TermuxNonRootTransport.TERMUX_PKG, "RUN_IN_BACKGROUND", "allow"),
            "Termux RUN_ANY_IN_BACKGROUND" to arrayOf("appops", "set", TermuxNonRootTransport.TERMUX_PKG, "RUN_ANY_IN_BACKGROUND", "allow"),
            "App active bucket" to arrayOf("am", "set-standby-bucket", selfPkg, "active"),
            "Termux active bucket" to arrayOf("am", "set-standby-bucket", TermuxNonRootTransport.TERMUX_PKG, "active")
        )
        var okCount = 0
        for ((label, cmd) in cmds) {
            val (rc, text) = runCmd(*cmd)
            if (rc == 0) {
                okCount++
                lines.add("✓ $label")
            } else {
                lines.add("△ $label (${text.trim().ifBlank { "rc=$rc" }})")
            }
        }
        setOut(output, lines.joinToString("\n"))
        return if (okCount >= 2) 0 else 1
    }

    private fun handleKeepAliveStatus(selfPkg: String, output: Array<String?>?): Int {
        val wl = runCmd("dumpsys", "deviceidle", "whitelist").second
        val selfInWl = wl.contains(",$selfPkg,") || wl.contains("$selfPkg,")
        val termuxInWl = wl.contains(",${TermuxNonRootTransport.TERMUX_PKG},") ||
            wl.contains("${TermuxNonRootTransport.TERMUX_PKG},")
        val bucket = runCmd("am", "get-standby-bucket", TermuxNonRootTransport.TERMUX_PKG).second.trim()
        val msg = buildString {
            append("App battery whitelist: ").append(if (selfInWl) "granted" else "not in whitelist").append('\n')
            append("Termux battery whitelist: ").append(if (termuxInWl) "granted" else "not in whitelist").append('\n')
            if (bucket.isNotBlank()) {
                append("Termux Standby Bucket: ").append(bucket)
            }
        }
        setOut(output, msg.trim())
        return 0
    }

    private fun runCmd(vararg args: String): Pair<Int, String> {
        return try {
            val p = ProcessBuilder(*args).redirectErrorStream(true).start()
            val out = StringBuilder()
            val reader = Thread {
                runCatching { p.inputStream.bufferedReader().use { out.append(it.readText()) } }
            }.apply { isDaemon = true }
            reader.start()
            val done = p.waitFor(8, TimeUnit.SECONDS)
            if (!done) {
                p.destroyForcibly()
                reader.join(300)
                return Pair(-1, "timeout")
            }
            reader.join(1000)
            Pair(p.exitValue(), out.toString())
        } catch (e: Exception) {
            Pair(-1, e.message ?: "exec error")
        }
    }

    private fun setOut(output: Array<String?>?, text: String) {
        if (output != null && output.isNotEmpty()) {
            output[0] = text
        }
    }

    companion object {
        const val ACTION_PHANTOM_STATUS = "phantom_status"
        const val ACTION_PHANTOM_DISABLE = "phantom_disable"
        const val ACTION_GRANT_PERMS = "grant_permissions"
        const val ACTION_KEEPALIVE_OPT = "keepalive_optimize"
        const val ACTION_KEEPALIVE_STATUS = "keepalive_status"
    }
}
