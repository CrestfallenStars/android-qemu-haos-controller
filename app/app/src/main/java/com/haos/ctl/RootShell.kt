package com.haos.ctl

import android.content.Context

/**
 * Facade over the active [CommandTransport] ([RootTransport] via `su -c` or
 * [TermuxNonRootTransport] via Termux `RUN_COMMAND` + authenticated localhost bridge).
 *
 * Only fixed, whitelisted arguments are ever passed: [quote] rejects anything
 * outside a conservative character set, so user input can never be injected
 * into shell strings. Structured payloads (`config set`, `mdns set`) go through stdin.
 */
object RootShell {

    const val H = "/data/data/com.termux/files/home/haos"
    const val CTL = "$H/haosctl"
    const val SERVICES_FILE = "$H/hk_mdns.services.txt"

    data class Result(val code: Int, val out: String, val err: String) {
        val ok: Boolean get() = code == 0
        fun text(): String = when {
            err.isBlank() -> out
            out.isBlank() -> err
            else -> "$out\n$err"
        }
    }

    private val SAFE = Regex("^[A-Za-z0-9_.,:=/\\-+?%~@ ]*$")

    private val rootTransport = RootTransport()

    @Volatile
    private var nonRootTransport: TermuxNonRootTransport? = null

    @Volatile
    private var overrideTransport: CommandTransport? = null

    fun init(context: Context) {
        if (nonRootTransport == null) {
            nonRootTransport = TermuxNonRootTransport(context.applicationContext)
        }
    }

    /** For unit tests or explicit mode selection. Pass null to restore auto-detection. */
    fun setTransportForTest(transport: CommandTransport?) {
        overrideTransport = transport
    }

    fun nonRoot(): TermuxNonRootTransport? = nonRootTransport

    fun activeTransport(): CommandTransport {
        overrideTransport?.let { return it }
        if (rootTransport.isAvailable()) return rootTransport
        val nr = nonRootTransport
        if (nr != null && nr.isAvailable()) return nr
        return nr ?: rootTransport
    }

    fun activeMode(): TransportMode {
        overrideTransport?.let { return it.mode }
        if (rootTransport.isAvailable()) return TransportMode.ROOT
        val nr = nonRootTransport
        if (nr != null && nr.isAvailable()) return TransportMode.TERMUX_NON_ROOT
        return TransportMode.UNAVAILABLE
    }

    fun resetModeCache() {
        rootTransport.clearCache()
    }

    fun quote(s: String): String {
        if (!SAFE.matches(s)) throw IllegalArgumentException("unsafe argument: $s")
        return "'$s'"
    }

    fun raw(cmd: String, stdin: String? = null, timeoutSec: Long = 25): Result =
        rootTransport.raw(cmd, stdin, timeoutSec)

    fun ctl(vararg args: String, stdin: String? = null, timeoutSec: Long = 25): Result =
        activeTransport().ctl(*args, stdin = stdin, timeoutSec = timeoutSec)

    fun readFile(path: String): Result = activeTransport().readFile(path)

    fun hasRoot(): Boolean = rootTransport.isAvailable()
}
