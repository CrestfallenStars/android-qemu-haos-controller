package com.haos.ctl

/** Thin wrappers around haosctl. Destructive calls carry the confirmation token. */
object HaosCtl {

    const val TOKEN_STOP_QEMU = "stop-qemu"
    const val TOKEN_REMOVE_PORT = "remove-port"
    const val TOKEN_MDNS_DOWN = "mdns-down"

    fun status(): Status? {
        val r = RootShell.ctl("status", "--json", timeoutSec = 20)
        if (!r.ok) return null
        return Status.parse(r.out)
    }

    fun statusText(): String = RootShell.ctl("status", timeoutSec = 20).text()

    fun start(): RootShell.Result = RootShell.ctl("start", timeoutSec = 60)

    /** Graceful powerdown in haosctl waits up to 60s + 10s quit + 2s kill; allow generous timeout. */
    fun stop(force: Boolean): RootShell.Result =
        if (force) {
            RootShell.ctl("stop", "--force", "--confirm", TOKEN_STOP_QEMU, timeoutSec = 40)
        } else {
            RootShell.ctl("stop", "--confirm", TOKEN_STOP_QEMU, timeoutSec = 100)
        }

    /** Full QEMU process restart (stop + start) so updated config parameters take effect. */
    fun restart(force: Boolean = false): RootShell.Result =
        if (force) {
            RootShell.ctl("restart", "--force", "--confirm", TOKEN_STOP_QEMU, timeoutSec = 90)
        } else {
            RootShell.ctl("restart", "--confirm", TOKEN_STOP_QEMU, timeoutSec = 150)
        }

    /** Fast guest reset via QEMU monitor system_reset (does not relaunch QEMU). */
    fun reset(): RootShell.Result = RootShell.ctl("reset", "--confirm", TOKEN_STOP_QEMU, timeoutSec = 25)

    fun logs(which: String, lines: Int): RootShell.Result =
        RootShell.ctl("logs", which, lines.toString(), timeoutSec = 40)

    /** Incremental tail: offset < 0 loads a baseline of [lines]; otherwise returns bytes after offset. */
    fun logTail(source: String, offset: Long, lines: Int): RootShell.Result =
        RootShell.ctl("logs", "tail", source, offset.toString(), lines.toString(), timeoutSec = 40)

    fun monitor(cmd: String, confirm: String? = null): RootShell.Result =
        if (confirm == null) {
            RootShell.ctl("monitor", cmd, timeoutSec = 25)
        } else {
            RootShell.ctl("monitor", cmd, "--confirm", confirm, timeoutSec = 25)
        }

    fun doctor(): RootShell.Result = RootShell.ctl("doctor", timeoutSec = 45)

    fun mdnsStatus(): RootShell.Result = RootShell.ctl("mdns", "status")
    fun mdnsReload(): RootShell.Result = RootShell.ctl("mdns", "reload", timeoutSec = 30)

    /** Atomically validate, save, and reload hk_mdns.services.txt via stdin. */
    fun mdnsSet(content: String): RootShell.Result =
        RootShell.ctl("mdns", "set", stdin = content, timeoutSec = 30)

    /** Detect services inside the guest, write the managed block and reload. */
    fun mdnsAutodetect(): RootShell.Result =
        RootShell.ctl("mdns", "autodetect", timeoutSec = 140)

    fun portsList(): RootShell.Result = RootShell.ctl("ports", "list")

    fun configGet(): RootShell.Result = RootShell.ctl("config", "get")
    fun configSet(json: String): RootShell.Result = RootShell.ctl("config", "set", stdin = json)

    fun diskInfo(): RootShell.Result = RootShell.ctl("disk", "info", timeoutSec = 60)
    fun diskTrim(): RootShell.Result = RootShell.ctl("disk", "trim", timeoutSec = 180)

    fun diagNetwork(deep: Boolean = false): RootShell.Result =
        if (deep) {
            RootShell.ctl("diag", "network", "--deep", timeoutSec = 180)
        } else {
            RootShell.ctl("diag", "network", timeoutSec = 60)
        }

    fun dnsStatus(): RootShell.Result =
        RootShell.ctl("dns", "status", "--json", timeoutSec = 60)

    fun dnsFallback(enabled: Boolean): RootShell.Result =
        RootShell.ctl("dns", "fallback", if (enabled) "on" else "off", timeoutSec = 160)

    fun swapOn(): RootShell.Result = RootShell.ctl("swap", "on", timeoutSec = 120)
    fun protectOn(): RootShell.Result = RootShell.ctl("protect", "on")

    /** Android 12+ Phantom Process Killer inspection and mitigation. */
    fun phantomStatus(): RootShell.Result = RootShell.ctl("phantom", "status")
    fun phantomDisable(): RootShell.Result = RootShell.ctl("phantom", "disable")

    // ---------------- Contract v3.1: Capabilities & One-Click Install Engine ----------------

    fun capabilitiesRaw(): RootShell.Result = RootShell.ctl("capabilities", "--json", timeoutSec = 15)

    fun capabilities(): CapabilitySet? {
        val r = capabilitiesRaw()
        return if (r.ok) CapabilitySet.parse(r.out) else null
    }

    fun bootstrapTermux(ctx: android.content.Context): RootShell.Result = TermuxBootstrap.deploy(ctx)

    fun installPreflightRaw(): RootShell.Result =
        RootShell.ctl("install", "preflight", "--json", timeoutSec = 25)

    fun installPreflight(): InstallPreflight? {
        val r = installPreflightRaw()
        return if (r.ok) InstallPreflight.parse(r.out) else null
    }

    fun installStart(
        mirror: String? = null,
        imageUrl: String? = null,
        imageFile: String? = null,
        memMb: Int? = null,
        swapMb: Int? = null,
        existingPolicy: String? = null,
        resume: Boolean = false,
        noBoot: Boolean = false
    ): RootShell.Result {
        val args = mutableListOf("install", "start")
        if (!mirror.isNullOrBlank()) {
            args.add("--mirror")
            args.add(mirror.trim())
        }
        if (!imageUrl.isNullOrBlank()) {
            args.add("--image-url")
            args.add(imageUrl.trim())
        } else if (!imageFile.isNullOrBlank()) {
            args.add("--image-file")
            args.add(imageFile.trim())
        }
        if (memMb != null) {
            args.add("--mem-mb")
            args.add(memMb.toString())
        }
        if (swapMb != null) {
            args.add("--swap-mb")
            args.add(swapMb.toString())
        }
        if (!existingPolicy.isNullOrBlank()) {
            args.add("--existing-policy")
            args.add(existingPolicy.trim())
        }
        if (resume) args.add("--resume")
        if (noBoot) args.add("--no-boot")
        return RootShell.ctl(*args.toTypedArray(), timeoutSec = 45)
    }

    fun installStatusRaw(): RootShell.Result =
        RootShell.ctl("install", "status", "--json", timeoutSec = 15)

    fun installStatus(): InstallStatus? {
        val r = installStatusRaw()
        return if (r.ok) InstallStatus.parse(r.out) else null
    }

    fun installLogs(offset: Long, lines: Int = 200): RootShell.Result =
        RootShell.ctl("install", "logs", offset.toString(), lines.toString(), timeoutSec = 25)

    fun installCancel(): RootShell.Result =
        RootShell.ctl("install", "cancel", timeoutSec = 30)
}
