package com.haos.ctl

import java.util.concurrent.TimeUnit

/**
 * Runs commands as root through `su -c`.
 *
 * Only fixed, whitelisted arguments are ever passed: [quote] rejects anything
 * outside a conservative character set, so user input can never be injected
 * into the shell string. Structured payloads (config set, mdns set) go through stdin.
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

    private val SAFE = Regex("^[A-Za-z0-9_.,:=/\\- ]*$")

    fun quote(s: String): String {
        if (!SAFE.matches(s)) throw IllegalArgumentException("unsafe argument: $s")
        return "'$s'"
    }

    fun raw(cmd: String, stdin: String? = null, timeoutSec: Long = 25): Result {
        val p = try {
            ProcessBuilder("su", "-c", cmd).start()
        } catch (e: Exception) {
            return Result(-1, "", e.message ?: "failed to start su")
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
            return Result(-1, out.toString(), "timeout (${timeoutSec}s)")
        }
        tOut.join(2000)
        tErr.join(2000)
        return Result(p.exitValue(), out.toString(), err.toString())
    }

    fun ctl(vararg args: String, stdin: String? = null, timeoutSec: Long = 25): Result {
        val sb = StringBuilder(CTL)
        for (a in args) {
            sb.append(' ').append(quote(a))
        }
        return raw(sb.toString(), stdin, timeoutSec)
    }

    fun readFile(path: String): Result = raw("cat " + quote(path))

    fun hasRoot(): Boolean {
        val r = raw("id -u", timeoutSec = 10)
        return r.ok && r.out.trim() == "0"
    }
}
