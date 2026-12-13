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

    private val unconfiguredTransport = object : CommandTransport {
        override val mode: TransportMode = TransportMode.UNAVAILABLE
        override fun isAvailable(): Boolean = false
        override fun ctl(vararg args: String, stdin: String?, timeoutSec: Long): Result =
            Result(
                -1,
                "",
                HaosApp.str(
                    R.string.tr_mode_unset,
                    "Launch mode not selected. Choose Root or Non-Root mode in Setup Wizard first."
                )
            )

        override fun readFile(path: String): Result =
            Result(
                -1,
                "",
                HaosApp.str(
                    R.string.tr_mode_unset,
                    "Launch mode not selected. Choose Root or Non-Root mode in Setup Wizard first."
                )
            )
    }

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var nonRootTransport: TermuxNonRootTransport? = null

    @Volatile
    private var overrideTransport: CommandTransport? = null

    @Volatile
    private var allowAutoDetectWithoutPreference: Boolean = false

    fun init(context: Context) {
        val app = context.applicationContext
        appContext = app
        if (nonRootTransport == null) {
            nonRootTransport = TermuxNonRootTransport(app)
        }
    }

    /** For unit tests or explicit mode selection. Pass null to restore auto-detection. */
    fun setTransportForTest(transport: CommandTransport?) {
        overrideTransport = transport
    }

    /** Allows legacy auto-detection when `skip_preflight` is explicitly passed for diagnostics. */
    fun setAllowAutoDetectWithoutPreference(allow: Boolean) {
        allowAutoDetectWithoutPreference = allow
    }

    fun nonRoot(): TermuxNonRootTransport? = nonRootTransport

    /** User-chosen launch mode persisted in [UiPrefs], or null if not yet selected. */
    fun preferredMode(): TransportMode? {
        val ctx = appContext ?: return null
        return when (UiPrefs.launchMode(ctx)) {
            UiPrefs.LAUNCH_MODE_ROOT -> TransportMode.ROOT
            UiPrefs.LAUNCH_MODE_NON_ROOT -> TransportMode.TERMUX_NON_ROOT
            else -> null
        }
    }

    fun setPreferredMode(mode: TransportMode) {
        val ctx = appContext ?: return
        val value = when (mode) {
            TransportMode.ROOT -> UiPrefs.LAUNCH_MODE_ROOT
            TransportMode.TERMUX_NON_ROOT -> UiPrefs.LAUNCH_MODE_NON_ROOT
            TransportMode.UNAVAILABLE -> UiPrefs.LAUNCH_MODE_UNSET
        }
        UiPrefs.setLaunchMode(ctx, value)
        if (mode == TransportMode.TERMUX_NON_ROOT) {
            rootTransport.clearCache()
        }
    }

    /** Passive check for `su` binary presence (never triggers a Root popup). */
    fun hasSuBinary(): Boolean = rootTransport.hasSuBinary()

    /** Passive check for whether Root was already verified in this process. */
    fun isRootVerified(): Boolean = rootTransport.cachedAvailable() == true

    /** Explicit interactive Root verification with configurable wait timeout for user prompt. */
    fun verifyRoot(timeoutSec: Long = 30, force: Boolean = false): Boolean =
        rootTransport.verify(timeoutSec = timeoutSec, force = force)

    fun activeTransport(): CommandTransport {
        overrideTransport?.let { return it }
        return when (preferredMode()) {
            TransportMode.ROOT -> rootTransport
            TransportMode.TERMUX_NON_ROOT -> nonRootTransport ?: unconfiguredTransport
            TransportMode.UNAVAILABLE, null -> {
                if (appContext != null && !allowAutoDetectWithoutPreference) {
                    unconfiguredTransport
                } else if (rootTransport.isAvailable()) {
                    rootTransport
                } else {
                    val nr = nonRootTransport
                    if (nr != null && nr.isAvailable()) nr else (nr ?: rootTransport)
                }
            }
        }
    }

    fun activeMode(): TransportMode {
        overrideTransport?.let { return it.mode }
        return when (preferredMode()) {
            TransportMode.ROOT ->
                if (rootTransport.isAvailable()) TransportMode.ROOT else TransportMode.UNAVAILABLE
            TransportMode.TERMUX_NON_ROOT -> {
                val nr = nonRootTransport
                if (nr != null && nr.isAvailable()) TransportMode.TERMUX_NON_ROOT else TransportMode.UNAVAILABLE
            }
            TransportMode.UNAVAILABLE, null -> {
                if (appContext != null && !allowAutoDetectWithoutPreference) {
                    TransportMode.UNAVAILABLE
                } else if (rootTransport.isAvailable()) {
                    TransportMode.ROOT
                } else {
                    val nr = nonRootTransport
                    if (nr != null && nr.isAvailable()) TransportMode.TERMUX_NON_ROOT else TransportMode.UNAVAILABLE
                }
            }
        }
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

    /** True only when Root mode is active/allowed and `su` is verified; never spawns `su` in Non-Root mode. */
    fun hasRoot(): Boolean {
        overrideTransport?.let { return it.mode == TransportMode.ROOT && it.isAvailable() }
        return when (preferredMode()) {
            TransportMode.ROOT -> rootTransport.isAvailable()
            TransportMode.TERMUX_NON_ROOT -> false
            TransportMode.UNAVAILABLE, null -> {
                if (appContext != null && !allowAutoDetectWithoutPreference) {
                    false
                } else {
                    rootTransport.isAvailable()
                }
            }
        }
    }
}
