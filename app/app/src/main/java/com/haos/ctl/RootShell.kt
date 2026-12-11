package com.haos.ctl

import java.util.concurrent.TimeUnit

/**
 * Runs commands as root through `su -c`.
 *
 * Only fixed, whitelisted arguments are ever passed: [quote] rejects anything
 * outside a conservative character set, so user input can never be injected
 * into the shell string. JSON payloads (config set) go through stdin instead.
 */
object RootShell {

    const val H = "/data/data/com.termux/files/home/haos"
    const val CTL = "$H/haosctl"
    const val SERVICES_FILE = "$H/hk_mdns.services.txt"

    data class Result(val code: Int, val out: String, val err: String) {
        val ok: Boolean get() = code == 0
        fun text(): String = if (err.isBlank()) out else out + "\n" + err
    }

    private val SAFE = Regex("^[A-Za-z0-9_.,:=/\\- ]*$")

    fun quote(s: String): String {
        if (!SAFE.matches(s)) throw IllegalArgumentException("unsafe argument: $s")
        return "'" + s + "'"
    }

    fun raw(cmd: String, stdin: String? = null, timeoutSec: Long = 25): Result {
        val p = ProcessBuilder("su", "-c", cmd).start()
        val out = StringBuilder()
        val err = StringBuilder()
        val tOut = Thread { p.inputStream.bufferedReader().use { out.append(it.readText()) } }
        val tErr = Thread { p.errorStream.bufferedReader().use { err.append(it.readText()) } }
        tOut.isDaemon = true
        tErr.isDaemon = true
        tOut.start()
        tErr.start()

        try {
            if (stdin != null) {
                p.outputStream.use { it.write(stdin.toByteArray()) }
            } else {
                p.outputStream.close()
            }
        } catch (_: Exception) {
            // process may have exited early; ignore
        }

        val finished = p.waitFor(timeoutSec, TimeUnit.SECONDS)
        if (!finished) {
            p.destroy()
            tOut.join(500)
            tErr.join(500)
            return Result(-1, out.toString(), "timeout")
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

    fun writeFile(path: String, content: String): Result =
        raw("cat > " + quote(path), stdin = content)

    fun hasRoot(): Boolean {
        val r = raw("id -u", timeoutSec = 10)
        return r.ok && r.out.trim() == "0"
    }
}
