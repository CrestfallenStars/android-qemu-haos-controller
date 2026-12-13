package com.haos.ctl

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** Active execution backend mode between Android App and Termux. */
enum class TransportMode(val wireValue: String) {
    ROOT("root"),
    TERMUX_NON_ROOT("termux_non_root"),
    UNAVAILABLE("unavailable");

    companion object {
        fun parse(s: String): TransportMode = when (s.lowercase()) {
            "root" -> ROOT
            "termux_non_root" -> TERMUX_NON_ROOT
            else -> UNAVAILABLE
        }
    }
}

/** Backend capabilities reported by `haosctl capabilities --json`. */
data class CapabilitySet(
    val ok: Boolean,
    val haosctlVersion: String,
    val mode: TransportMode,
    val swap: Boolean,
    val oomProtect: Boolean,
    val phantomDisable: Boolean,
    val mdns: Boolean,
    val autostart: Boolean,
    val arch: String,
    val sdk: Int,
    val memTotalMb: Int,
    val diskFreeMb: Int
) {
    companion object {
        fun parse(s: String): CapabilitySet? = try {
            val o = JSONObject(s)
            val caps = o.optJSONObject("capabilities") ?: JSONObject()
            val dev = o.optJSONObject("device") ?: JSONObject()
            CapabilitySet(
                ok = o.optBoolean("ok", false),
                haosctlVersion = o.optString("haosctl_version", ""),
                mode = TransportMode.parse(o.optString("mode", "")),
                swap = caps.optBoolean("swap", false),
                oomProtect = caps.optBoolean("oom_protect", false),
                phantomDisable = caps.optBoolean("phantom_disable", false),
                mdns = caps.optBoolean("mdns", false),
                autostart = caps.optBoolean("autostart", false),
                arch = dev.optString("arch", ""),
                sdk = dev.optInt("sdk", 0),
                memTotalMb = dev.optInt("mem_total_mb", 0),
                diskFreeMb = dev.optInt("disk_free_mb", 0)
            )
        } catch (_: Exception) {
            null
        }
    }
}

/** Unified command execution transport (`RootTransport` or `TermuxNonRootTransport`). */
interface CommandTransport {
    val mode: TransportMode
    fun isAvailable(): Boolean
    fun ctl(vararg args: String, stdin: String? = null, timeoutSec: Long = 25): RootShell.Result
    fun readFile(path: String): RootShell.Result
}

/** Root execution transport via `su -c`. */
class RootTransport : CommandTransport {
    override val mode: TransportMode = TransportMode.ROOT

    private val rootCheckLock = Any()

    @Volatile
    private var cachedRoot: Boolean? = null

    /** Passive check for `su` binary presence without spawning `su` or triggering auth prompts. */
    fun hasSuBinary(): Boolean {
        val known = arrayOf(
            "/system/bin/su",
            "/system/xbin/su",
            "/sbin/su",
            "/su/bin/su",
            "/vendor/bin/su",
            "/data/adb/ksu/bin/su",
            "/data/adb/ap/bin/su",
            "/data/adb/magisk"
        )
        if (known.any { runCatching { File(it).exists() }.getOrDefault(false) }) {
            return true
        }
        val pathEnv = System.getenv("PATH") ?: return false
        for (dir in pathEnv.split(':')) {
            if (dir.isBlank()) continue
            if (runCatching { File(dir, "su").exists() }.getOrDefault(false)) {
                return true
            }
        }
        return false
    }

    fun cachedAvailable(): Boolean? = cachedRoot

    override fun isAvailable(): Boolean = verify(timeoutSec = 10, force = false)

    /**
     * Synchronized root verification via `su -c id -u`.
     * Serialized by [rootCheckLock] so concurrent callers never stack duplicate root prompts.
     */
    fun verify(timeoutSec: Long = 30, force: Boolean = false): Boolean {
        synchronized(rootCheckLock) {
            if (!force) {
                cachedRoot?.let { return it }
            }
            val r = raw("id -u", timeoutSec = timeoutSec)
            val ok = r.ok && r.out.trim() == "0"
            cachedRoot = ok
            return ok
        }
    }

    fun clearCache() {
        synchronized(rootCheckLock) {
            cachedRoot = null
        }
    }

    fun raw(cmd: String, stdin: String? = null, timeoutSec: Long = 25): RootShell.Result {
        val p = try {
            ProcessBuilder("su", "-c", cmd).start()
        } catch (e: Exception) {
            return RootShell.Result(-1, "", e.message ?: "failed to start su")
        }

        val out = StringBuilder()
        val err = StringBuilder()
        val tOut = Thread {
            runCatching { p.inputStream.bufferedReader().use { out.append(it.readText()) } }
        }.apply { isDaemon = true }
        val tErr = Thread {
            runCatching { p.errorStream.bufferedReader().use { err.append(it.readText()) } }
        }.apply { isDaemon = true }
        tOut.start()
        tErr.start()

        try {
            if (stdin != null) {
                p.outputStream.use { it.write(stdin.toByteArray(Charsets.UTF_8)) }
            } else {
                p.outputStream.close()
            }
        } catch (_: Exception) {
            // Process may have exited early; ignore
        }

        val finished = p.waitFor(timeoutSec, TimeUnit.SECONDS)
        if (!finished) {
            p.destroy()
            if (!p.waitFor(2, TimeUnit.SECONDS)) {
                p.destroyForcibly()
            }
            tOut.join(500)
            tErr.join(500)
            return RootShell.Result(-1, out.toString(), "timeout (${timeoutSec}s)")
        }
        tOut.join(2000)
        tErr.join(2000)
        return RootShell.Result(p.exitValue(), out.toString(), err.toString())
    }

    override fun ctl(vararg args: String, stdin: String?, timeoutSec: Long): RootShell.Result {
        val sb = StringBuilder(RootShell.CTL)
        for (a in args) {
            sb.append(' ').append(RootShell.quote(a))
        }
        return raw(sb.toString(), stdin, timeoutSec)
    }

    override fun readFile(path: String): RootShell.Result = raw("cat " + RootShell.quote(path))
}

/**
 * Receives `PendingIntent` callbacks from Termux `RunCommandService`.
 * Declared `exported="false"` in AndroidManifest so external apps cannot spoof results
 * (PendingIntent executes with creator identity).
 */
class TermuxResultReceiver : BroadcastReceiver() {

    data class RunResult(
        val exitCode: Int,
        val stdout: String,
        val stderr: String,
        val err: Int,
        val errmsg: String
    )

    companion object {
        private const val TAG = "haos-termux-rx"
        const val EXTRA_REQ_ID = "haos_req_id"

        private val nextId = AtomicInteger(100)
        private val pending = ConcurrentHashMap<Int, Pair<CountDownLatch, Array<RunResult?>>>()

        fun register(): Triple<Int, CountDownLatch, Array<RunResult?>> {
            val id = nextId.incrementAndGet()
            val latch = CountDownLatch(1)
            val box = arrayOfNulls<RunResult>(1)
            pending[id] = Pair(latch, box)
            return Triple(id, latch, box)
        }

        fun unregister(id: Int) {
            pending.remove(id)
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        val reqId = intent.getIntExtra(EXTRA_REQ_ID, -1)
        val bundle = intent.getBundleExtra("result")
        val stdout = bundle?.getString("stdout") ?: ""
        val stderr = bundle?.getString("stderr") ?: ""
        val exitCode = bundle?.getInt("exitCode", -1) ?: -1
        // Termux ResultConfig uses -1 (ERRNO_SUCCESS) when no internal Termux error occurred
        val err = bundle?.getInt("err", -1) ?: -1
        val errmsg = bundle?.getString("errmsg") ?: ""
        Log.d(TAG, "onReceive reqId=$reqId exitCode=$exitCode err=$err outLen=${stdout.length} errLen=${stderr.length}")
        val entry = pending.remove(reqId) ?: return
        entry.second[0] = RunResult(exitCode, stdout, stderr, err, errmsg)
        entry.first.countDown()
    }
}

/**
 * Non-root transport using Termux `RUN_COMMAND` solely for cold-starting/handshaking
 * the localhost-only authenticated `haos_bridge.py` daemon (`127.0.0.1:18443`), then
 * routing all subsequent polling, stdin payloads, and log streaming over loopback HTTP.
 */
class TermuxNonRootTransport(private val appContext: Context) : CommandTransport {

    companion object {
        private const val TAG = "haos-bridge"
        const val TERMUX_PKG = "com.termux"
        const val PERM_RUN_COMMAND = "com.termux.permission.RUN_COMMAND"
        const val ACTION_RUN_COMMAND = "com.termux.RUN_COMMAND"
        const val SERVICE_RUN_COMMAND = "com.termux.app.RunCommandService"
        const val TERMUX_USR_BIN = "/data/data/com.termux/files/usr/bin"
        const val TERMUX_HOME = "/data/data/com.termux/files/home"
        const val BRIDGE_SCRIPT = "${RootShell.H}/haos_bridge.py"
        const val DEFAULT_PORT = 18443

        private const val PREFS = "haos_termux_bridge"
        private const val KEY_PORT = "port"
        private const val KEY_TOKEN = "token"
    }

    override val mode: TransportMode = TransportMode.TERMUX_NON_ROOT

    private val prefs by lazy { appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE) }
    private val handshakeLock = Any()

    @Volatile
    private var bridgePort: Int = DEFAULT_PORT

    @Volatile
    private var bridgeToken: String = ""

    @Volatile
    var lastHandshakeError: String = ""
        private set

    init {
        bridgePort = prefs.getInt(KEY_PORT, DEFAULT_PORT)
        bridgeToken = prefs.getString(KEY_TOKEN, "") ?: ""
    }

    fun isTermuxInstalled(): Boolean = try {
        appContext.packageManager.getPackageInfo(TERMUX_PKG, 0)
        true
    } catch (_: PackageManager.NameNotFoundException) {
        false
    } catch (_: Exception) {
        false
    }

    fun hasRunCommandPermission(): Boolean =
        ContextCompat.checkSelfPermission(appContext, PERM_RUN_COMMAND) ==
            PackageManager.PERMISSION_GRANTED

    override fun isAvailable(): Boolean = isTermuxInstalled() && hasRunCommandPermission()

    /**
     * Lightweight non-destructive ping via Termux `RUN_COMMAND` to verify that
     * `allow-external-apps = true` is active and callbacks return cleanly.
     */
    fun pingExternalApps(timeoutSec: Long = 12): RootShell.Result {
        if (!isTermuxInstalled()) {
            return RootShell.Result(
                -1,
                "",
                HaosApp.str(
                    R.string.tr_termux_missing,
                    "Termux is not installed (install from F-Droid or GitHub Releases)"
                )
            )
        }
        if (!hasRunCommandPermission()) {
            return RootShell.Result(
                -1,
                "",
                HaosApp.str(
                    R.string.tr_runcmd_missing,
                    "Missing com.termux.permission.RUN_COMMAND permission"
                )
            )
        }
        return runTermuxCommand(
            executablePath = "$TERMUX_USR_BIN/true",
            arguments = emptyArray(),
            timeoutSec = timeoutSec
        )
    }

    /** Returns the device's active Wi-Fi/Ethernet IPv4 address (excluding VPN fake-IP 198.18.0.0/15). */
    fun detectDeviceLanIp(): String? {
        return try {
            val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return null
            val networks = cm.allNetworks
            var fallback: String? = null
            for (net in networks) {
                val caps = cm.getNetworkCapabilities(net) ?: continue
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) continue
                val isLan = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
                val lp = cm.getLinkProperties(net) ?: continue
                for (la in lp.linkAddresses) {
                    val addr = la.address as? Inet4Address ?: continue
                    val ip = addr.hostAddress ?: continue
                    if (addr.isLoopbackAddress || ip.startsWith("198.18.") || ip.startsWith("198.19.")) {
                        continue
                    }
                    if (isLan) return ip
                    if (fallback == null) fallback = ip
                }
            }
            fallback
        } catch (_: Exception) {
            null
        }
    }

    /** Executes a one-shot command via Termux `RUN_COMMAND` and waits for PendingIntent output. */
    fun runTermuxCommand(
        executablePath: String,
        arguments: Array<String>,
        workDir: String = TERMUX_HOME,
        timeoutSec: Long = 15
    ): RootShell.Result {
        if (!isTermuxInstalled()) {
            return RootShell.Result(
                -1,
                "",
                HaosApp.str(
                    R.string.tr_termux_missing,
                    "Termux is not installed (install from F-Droid or GitHub Releases)"
                )
            )
        }
        if (!hasRunCommandPermission()) {
            return RootShell.Result(
                -1,
                "",
                HaosApp.str(
                    R.string.tr_runcmd_missing,
                    "Missing com.termux.permission.RUN_COMMAND permission"
                )
            )
        }

        val (reqId, latch, box) = TermuxResultReceiver.register()
        try {
            val cbIntent = Intent(appContext, TermuxResultReceiver::class.java).apply {
                putExtra(TermuxResultReceiver.EXTRA_REQ_ID, reqId)
            }
            val piFlags = PendingIntent.FLAG_UPDATE_CURRENT or
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
            val pi = PendingIntent.getBroadcast(appContext, reqId, cbIntent, piFlags)

            val svcIntent = Intent(ACTION_RUN_COMMAND).apply {
                setClassName(TERMUX_PKG, SERVICE_RUN_COMMAND)
                putExtra("com.termux.RUN_COMMAND_PATH", executablePath)
                putExtra("com.termux.RUN_COMMAND_ARGUMENTS", arguments)
                putExtra("com.termux.RUN_COMMAND_WORKDIR", workDir)
                putExtra("com.termux.RUN_COMMAND_BACKGROUND", true)
                putExtra("com.termux.RUN_COMMAND_SESSION_ACTION", "0")
                putExtra("com.termux.RUN_COMMAND_PENDING_INTENT", pi)
            }

            try {
                ContextCompat.startForegroundService(appContext, svcIntent)
            } catch (e: Exception) {
                Log.w(TAG, "startForegroundService failed, trying startService: ${e.message}")
                try {
                    appContext.startService(svcIntent)
                } catch (e2: Exception) {
                    return RootShell.Result(
                        -1,
                        "",
                        HaosApp.str(
                            R.string.tr_runcmd_start_err,
                            "Unable to start Termux RunCommandService: %1\$s",
                            e2.message.orEmpty()
                        )
                    )
                }
            }

            if (!latch.await(timeoutSec, TimeUnit.SECONDS)) {
                return RootShell.Result(
                    -1,
                    "",
                    HaosApp.str(
                        R.string.tr_runcmd_timeout,
                        "Timed out waiting for Termux RUN_COMMAND callback (%1\$ds). Ensure allow-external-apps = true in ~/.termux/termux.properties and restart Termux.",
                        timeoutSec
                    )
                )
            }

            val res = box[0] ?: return RootShell.Result(
                -1,
                "",
                HaosApp.str(R.string.tr_runcmd_empty, "Termux returned an empty result")
            )
            // Termux Errno.ERRNO_SUCCESS is -1; 0 also means unset/ok; > 0 indicates a Termux error
            if (res.err > 0 || res.errmsg.isNotBlank()) {
                return RootShell.Result(
                    -1,
                    res.stdout,
                    HaosApp.str(
                        R.string.tr_runcmd_denied,
                        "Termux rejected execution (err=%1\$d): %2\$s",
                        res.err,
                        res.errmsg.ifBlank { res.stderr }
                    )
                )
            }
            return RootShell.Result(res.exitCode, res.stdout, res.stderr)
        } finally {
            TermuxResultReceiver.unregister(reqId)
        }
    }

    /** Ensures `haos_bridge.py` is alive and we hold its valid Bearer token. */
    fun ensureBridge(forceHandshake: Boolean = false): Boolean {
        if (!forceHandshake && bridgeToken.isNotBlank() && checkHealth(bridgePort, bridgeToken)) {
            lastHandshakeError = ""
            return true
        }
        synchronized(handshakeLock) {
            if (!forceHandshake && bridgeToken.isNotBlank() && checkHealth(bridgePort, bridgeToken)) {
                lastHandshakeError = ""
                return true
            }
            val r = runTermuxCommand(
                executablePath = "$TERMUX_USR_BIN/python3",
                arguments = arrayOf(BRIDGE_SCRIPT, "--ensure", "--port", bridgePort.toString()),
                timeoutSec = 15
            )
            if (!r.ok) {
                lastHandshakeError = r.text().ifBlank { "bridge handshake failed rc=${r.code}" }
                Log.w(TAG, "ensureBridge failed: $lastHandshakeError")
                return false
            }
            val line = r.out.lineSequence().map { it.trim() }.lastOrNull { it.startsWith("{") } ?: ""
            val obj = runCatching { JSONObject(line) }.getOrNull()
            if (obj == null || !obj.optBoolean("ok", false)) {
                lastHandshakeError = HaosApp.str(
                    R.string.tr_bridge_err,
                    "Bridge returned an error: %1\$s",
                    r.text().take(300)
                )
                Log.w(TAG, lastHandshakeError)
                return false
            }
            val port = obj.optInt("port", DEFAULT_PORT)
            val tok = obj.optString("token", "")
            if (tok.isBlank()) {
                lastHandshakeError = HaosApp.str(
                    R.string.tr_bridge_no_token,
                    "Bridge did not return an auth token"
                )
                return false
            }
            bridgePort = port
            bridgeToken = tok
            prefs.edit().putInt(KEY_PORT, port).putString(KEY_TOKEN, tok).apply()
            lastHandshakeError = ""
            Log.i(TAG, "bridge connected port=$port started=${obj.optBoolean("started")} selinux=${obj.optString("selinux")}")
            return true
        }
    }

    private fun checkHealth(port: Int, token: String): Boolean {
        return try {
            val conn = (URL("http://127.0.0.1:$port/health").openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 1500
                readTimeout = 1500
                setRequestProperty("Authorization", "Bearer $token")
            }
            try {
                conn.responseCode == 200
            } finally {
                conn.disconnect()
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun postJson(path: String, payload: JSONObject, timeoutSec: Long): RootShell.Result {
        if (!ensureBridge(forceHandshake = false)) {
            return RootShell.Result(
                -1,
                "",
                lastHandshakeError.ifBlank {
                    HaosApp.str(R.string.tr_bridge_not_ready, "Termux local bridge service is not ready")
                }
            )
        }
        val first = doPostJson(path, payload, timeoutSec)
        if (first.first == 401 || first.first == -2) {
            // Token rotated or daemon restarted; re-handshake once and retry
            if (ensureBridge(forceHandshake = true)) {
                return doPostJson(path, payload, timeoutSec).second
            }
            return RootShell.Result(-1, "", lastHandshakeError.ifBlank { first.second.err })
        }
        return first.second
    }

    private fun doPostJson(
        path: String,
        payload: JSONObject,
        timeoutSec: Long
    ): Pair<Int, RootShell.Result> {
        val bytes = payload.toString().toByteArray(Charsets.UTF_8)
        return try {
            val conn = (URL("http://127.0.0.1:$bridgePort$path").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = 3000
                readTimeout = ((timeoutSec + 5).coerceAtMost(610) * 1000L).toInt()
                setRequestProperty("Authorization", "Bearer $bridgeToken")
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                setFixedLengthStreamingMode(bytes.size)
            }
            try {
                conn.outputStream.use { it.write(bytes) }
                val httpCode = conn.responseCode
                val stream = if (httpCode in 200..299) conn.inputStream else (conn.errorStream ?: conn.inputStream)
                val body = stream?.let {
                    BufferedReader(InputStreamReader(it, Charsets.UTF_8)).use { br -> br.readText() }
                } ?: ""
                if (httpCode == 401) {
                    return Pair(401, RootShell.Result(-1, "", "bridge unauthorized"))
                }
                val obj = runCatching { JSONObject(body) }.getOrNull()
                if (obj == null) {
                    return Pair(httpCode, RootShell.Result(-1, "", "bridge HTTP $httpCode: ${body.take(300)}"))
                }
                val code = obj.optInt("code", if (obj.optBoolean("ok")) 0 else -1)
                val out = obj.optString("out", "")
                val err = obj.optString("err", "")
                Pair(httpCode, RootShell.Result(code, out, err))
            } finally {
                conn.disconnect()
            }
        } catch (e: Exception) {
            Pair(
                -2,
                RootShell.Result(
                    -1,
                    "",
                    HaosApp.str(
                        R.string.tr_bridge_conn_err,
                        "Bridge connection failed: %1\$s",
                        e.message.orEmpty()
                    )
                )
            )
        }
    }

    override fun ctl(vararg args: String, stdin: String?, timeoutSec: Long): RootShell.Result {
        val arr = JSONArray()
        for (a in args) arr.put(a)
        val payload = JSONObject().apply {
            put("args", arr)
            if (stdin != null) put("stdin", stdin)
            put("timeout", timeoutSec)
            detectDeviceLanIp()?.let { put("lan_ip", it) }
        }
        val res = postJson("/exec", payload, timeoutSec)
        if (!res.ok && res.code == -1 && stdin == null && args.isNotEmpty() &&
            (args[0] == "capabilities" || args[0] == "install")
        ) {
            // Fallback for brand-new Termux before python3 is installed (S0 preflight / capabilities / S2 bootstrap)
            val directArgs = arrayOf(RootShell.CTL, *args)
            val fallback = runTermuxCommand(
                executablePath = "$TERMUX_USR_BIN/bash",
                arguments = directArgs,
                timeoutSec = timeoutSec.coerceIn(10, 120)
            )
            if (fallback.ok || fallback.code >= 0) return fallback
        }
        return res
    }

    override fun readFile(path: String): RootShell.Result {
        val payload = JSONObject().put("path", path)
        return postJson("/read", payload, 15)
    }
}
