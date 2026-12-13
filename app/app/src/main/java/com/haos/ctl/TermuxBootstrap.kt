package com.haos.ctl

import android.content.Context
import android.util.Log
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.SecureRandom
import java.util.concurrent.atomic.AtomicBoolean

/**
 * S1_BOOTSTRAP: Atomically deploys bundled `assets/termux/` control scripts
 * (`haosctl`, `haosctl_cfg.py`, `haosctl_install.py`, `haos_bridge.py`, `hk_mdns.c`,
 * default `hk_mdns.services.txt`) into Termux `$H/` with SHA-256 verification.
 *
 * - Root mode: checks existing SHA-256 and streams changed files atomically via `su -c`.
 * - Non-root mode: spins up a short-lived, single-token authenticated HTTP server strictly
 *   on `127.0.0.1:0` and invokes Termux `RUN_COMMAND` (`curl ... | bash`) so zero storage
 *   permissions or Binder payload limits apply.
 */
object TermuxBootstrap {

    private const val TAG = "haos-bootstrap"
    private const val ASSET_PREFIX = "termux"

    /** One-line setup command for non-root Termux users (enables allow-external-apps). */
    const val NON_ROOT_SETUP_CMD =
        "mkdir -p ~/.termux && (grep -q '^allow-external-apps *= *true' ~/.termux/termux.properties 2>/dev/null || echo 'allow-external-apps = true' >> ~/.termux/termux.properties) && termux-reload-settings"

    data class AssetSpec(
        val name: String,
        val sha256: String,
        val mode: String,
        val preserveExisting: Boolean
    )

    fun loadManifest(ctx: Context): List<AssetSpec> {
        val raw = ctx.assets.open("$ASSET_PREFIX/manifest.json").bufferedReader().use { it.readText() }
        val arr = JSONObject(raw).getJSONArray("files")
        val out = ArrayList<AssetSpec>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            out.add(
                AssetSpec(
                    name = o.getString("name"),
                    sha256 = o.getString("sha256"),
                    mode = o.optString("mode", "0644"),
                    preserveExisting = o.optBoolean("preserve_existing", false)
                )
            )
        }
        return out
    }

    /** Deploys bundled `assets/termux/` control files into `$H/` using the active transport mode. */
    fun deploy(ctx: Context): RootShell.Result {
        val specs = try {
            loadManifest(ctx)
        } catch (e: Exception) {
            return RootShell.Result(
                -1,
                "",
                HaosApp.str(
                    R.string.bs_manifest_read_err,
                    "Unable to read bundled assets/termux/manifest.json: %1\$s",
                    e.message.orEmpty()
                )
            )
        }
        if (specs.isEmpty()) {
            return RootShell.Result(
                -1,
                "",
                HaosApp.str(R.string.bs_manifest_empty, "assets/termux/manifest.json is empty")
            )
        }
        return when (RootShell.activeMode()) {
            TransportMode.ROOT -> deployViaRoot(ctx, specs)
            TransportMode.TERMUX_NON_ROOT -> deployViaNonRoot(ctx, specs)
            TransportMode.UNAVAILABLE -> RootShell.Result(
                -1,
                "",
                HaosApp.str(
                    R.string.bs_no_mode,
                    "No authorized launch mode selected. Complete mode setup in the wizard first."
                )
            )
        }
    }

    private fun deployViaRoot(ctx: Context, specs: List<AssetSpec>): RootShell.Result {
        val h = RootShell.H
        val mk = RootShell.raw("mkdir -p '$h/work'", timeoutSec = 10)
        if (!mk.ok) return mk
        val termuxUid = RootShell.raw("stat -c '%u:%g' /data/data/com.termux/files/home 2>/dev/null", timeoutSec = 5)
            .out.trim().takeIf { Regex("^\\d+:\\d+$").matches(it) && !it.startsWith("0:") }

        val updated = mutableListOf<String>()
        val skipped = mutableListOf<String>()

        for (spec in specs) {
            val dst = "$h/${spec.name}"
            if (spec.preserveExisting) {
                val exists = RootShell.raw("[ -f '$dst' ]", timeoutSec = 5)
                if (exists.ok) {
                    skipped.add(spec.name)
                    continue
                }
            } else {
                val chk = RootShell.raw("sha256sum '$dst' 2>/dev/null | awk '{print \$1}'", timeoutSec = 8)
                if (chk.ok && chk.out.trim().equals(spec.sha256, ignoreCase = true)) {
                    skipped.add(spec.name)
                    continue
                }
            }
            val content = ctx.assets.open("$ASSET_PREFIX/${spec.name}").bufferedReader().use { it.readText() }
            val tmp = "$h/.${spec.name}.tmp.$$"
            val cmd = "cat > '$tmp' && echo '${spec.sha256}  $tmp' | sha256sum -c - >/dev/null 2>&1 && chmod ${spec.mode} '$tmp' && mv -f '$tmp' '$dst' || { rm -f '$tmp'; exit 1; }"
            val res = RootShell.raw(cmd, stdin = content, timeoutSec = 20)
            if (!res.ok) {
                return RootShell.Result(
                    res.code,
                    res.out,
                    HaosApp.str(
                        R.string.bs_deploy_file_err,
                        "Failed to deploy %1\$s: %2\$s",
                        spec.name,
                        res.err
                    )
                )
            }
            updated.add(spec.name)
        }
        // Preserve Termux UID/GID so Termux interactive shell & Non-Root switching remain writable
        if (termuxUid != null) {
            RootShell.raw("chown -R $termuxUid '$h'", timeoutSec = 10)
        }
        val summary = JSONObject().apply {
            put("ok", true)
            put("mode", "root")
            put("updated", updated)
            put("skipped", skipped)
        }.toString()
        return RootShell.Result(0, summary, "")
    }

    private fun deployViaNonRoot(ctx: Context, specs: List<AssetSpec>): RootShell.Result {
        val nr = RootShell.nonRoot() ?: TermuxNonRootTransport(ctx.applicationContext)
        if (!nr.isAvailable()) {
            return RootShell.Result(
                -1,
                "",
                HaosApp.str(
                    R.string.bs_termux_unready,
                    "Termux is not installed or RUN_COMMAND permission is missing"
                )
            )
        }

        val token = ByteArray(32).also { SecureRandom().nextBytes(it) }
            .joinToString("") { "%02x".format(it) }
        val filesMap = HashMap<String, ByteArray>(specs.size)
        for (spec in specs) {
            filesMap[spec.name] = ctx.assets.open("$ASSET_PREFIX/${spec.name}").use { it.readBytes() }
        }

        val server = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        val port = server.localPort
        val scriptBytes = buildBootstrapScript(port, token, specs).toByteArray(Charsets.UTF_8)
        val stopped = AtomicBoolean(false)

        val srvThread = Thread({
            server.soTimeout = 30_000
            while (!stopped.get()) {
                val sock = try {
                    server.accept()
                } catch (_: Exception) {
                    break
                }
                Thread({
                    handleOneRequest(sock, token, scriptBytes, filesMap)
                }, "haos-bs-req").apply { isDaemon = true }.start()
            }
        }, "haos-bs-srv").apply { isDaemon = true }
        srvThread.start()

        return try {
            val bashCmd =
                "curl -fsSL --connect-timeout 5 -H 'Authorization: Bearer $token' http://127.0.0.1:$port/bootstrap.sh | /data/data/com.termux/files/usr/bin/bash"
            val r = nr.runTermuxCommand(
                executablePath = "${TermuxNonRootTransport.TERMUX_USR_BIN}/bash",
                arguments = arrayOf("-c", bashCmd),
                timeoutSec = 30
            )
            if (r.ok) {
                // Refresh bridge handshake right after deploying updated haos_bridge.py
                runCatching { nr.ensureBridge(forceHandshake = true) }
            }
            r
        } finally {
            stopped.set(true)
            runCatching { server.close() }
        }
    }

    private fun handleOneRequest(
        sock: Socket,
        token: String,
        scriptBytes: ByteArray,
        filesMap: Map<String, ByteArray>
    ) {
        try {
            sock.soTimeout = 8000
            val br = BufferedReader(InputStreamReader(sock.getInputStream(), Charsets.ISO_8859_1))
            val reqLine = br.readLine() ?: return
            val parts = reqLine.split(' ')
            if (parts.size < 2 || parts[0] != "GET") {
                writeHttp(sock, 405, "text/plain", ByteArray(0))
                return
            }
            val path = parts[1]
            var auth = ""
            while (true) {
                val line = br.readLine() ?: break
                if (line.isEmpty()) break
                if (line.startsWith("Authorization:", ignoreCase = true)) {
                    auth = line.substringAfter(':').trim()
                }
            }
            if (auth != "Bearer $token") {
                writeHttp(sock, 401, "text/plain", "unauthorized".toByteArray())
                return
            }
            when {
                path == "/bootstrap.sh" -> writeHttp(sock, 200, "text/x-shellscript", scriptBytes)
                path.startsWith("/file/") -> {
                    val name = path.removePrefix("/file/")
                    val body = filesMap[name]
                    if (body != null) {
                        writeHttp(sock, 200, "application/octet-stream", body)
                    } else {
                        writeHttp(sock, 404, "text/plain", "not found".toByteArray())
                    }
                }
                else -> writeHttp(sock, 404, "text/plain", "not found".toByteArray())
            }
        } catch (e: Exception) {
            Log.w(TAG, "bootstrap request error: ${e.message}")
        } finally {
            runCatching { sock.close() }
        }
    }

    private fun writeHttp(sock: Socket, code: Int, contentType: String, body: ByteArray) {
        val status = when (code) {
            200 -> "200 OK"
            401 -> "401 Unauthorized"
            404 -> "404 Not Found"
            else -> "$code Error"
        }
        val hdr = "HTTP/1.1 $status\r\nContent-Type: $contentType\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n"
        val out = sock.getOutputStream()
        out.write(hdr.toByteArray(Charsets.ISO_8859_1))
        if (body.isNotEmpty()) out.write(body)
        out.flush()
    }

    private fun buildBootstrapScript(port: Int, token: String, specs: List<AssetSpec>): String {
        val sb = StringBuilder()
        sb.append("#!/data/data/com.termux/files/usr/bin/bash\n")
        sb.append("set -euo pipefail\n")
        sb.append("export HOME=/data/data/com.termux/files/home\n")
        sb.append("export PREFIX=/data/data/com.termux/files/usr\n")
        sb.append("export PATH=\"\$PREFIX/bin:/system/bin:/system/xbin:\$PATH\"\n")
        sb.append("H=\"\$HOME/haos\"\n")
        sb.append("mkdir -p \"\$H/work\"\n")
        sb.append("UPDATED=0; SKIPPED=0\n")
        sb.append("fetch_one() {\n")
        sb.append("  local name=\$1 sha=\$2 mode=\$3 preserve=\$4 dst=\"\$H/\$1\" tmp=\"\$H/.\$1.tmp.\$\$\"\n")
        sb.append("  if [ \"\$preserve\" = 1 ] && [ -f \"\$dst\" ]; then SKIPPED=\$((SKIPPED+1)); return 0; fi\n")
        sb.append("  if [ -f \"\$dst\" ] && [ \"\$(sha256sum \"\$dst\" 2>/dev/null | awk '{print \$1}')\" = \"\$sha\" ]; then\n")
        sb.append("    chmod \"\$mode\" \"\$dst\" 2>/dev/null || true\n")
        sb.append("    SKIPPED=\$((SKIPPED+1)); return 0\n")
        sb.append("  fi\n")
        sb.append("  curl -fsSL --connect-timeout 5 -H 'Authorization: Bearer $token' \"http://127.0.0.1:$port/file/\$name\" -o \"\$tmp\"\n")
        sb.append("  if [ \"\$(sha256sum \"\$tmp\" | awk '{print \$1}')\" != \"\$sha\" ]; then\n")
        sb.append("    rm -f \"\$tmp\"; echo \"SHA-256 mismatch for \$name\" >&2; exit 1\n")
        sb.append("  fi\n")
        sb.append("  chmod \"\$mode\" \"\$tmp\"\n")
        sb.append("  mv -f \"\$tmp\" \"\$dst\"\n")
        sb.append("  UPDATED=\$((UPDATED+1))\n")
        sb.append("}\n")
        for (s in specs) {
            val pres = if (s.preserveExisting) "1" else "0"
            sb.append("fetch_one '${s.name}' '${s.sha256}' '${s.mode}' '$pres'\n")
        }
        sb.append("printf '{\"ok\":true,\"mode\":\"termux_non_root\",\"updated\":%d,\"skipped\":%d}\\n' \"\$UPDATED\" \"\$SKIPPED\"\n")
        return sb.toString()
    }
}
