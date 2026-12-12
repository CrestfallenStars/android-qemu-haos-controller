package com.haos.ctl

import android.os.Build

/**
 * Caches backend capabilities from `haosctl capabilities --json` with a safe
 * transport-mode fallback so UI screens can dynamically hide/disable root-only controls.
 */
object CapabilityStore {

    @Volatile
    private var cached: CapabilitySet? = null

    fun latest(): CapabilitySet? = cached

    fun invalidate() {
        cached = null
    }

    fun fallbackForMode(mode: TransportMode): CapabilitySet {
        val isRoot = mode == TransportMode.ROOT
        val available = mode != TransportMode.UNAVAILABLE
        return CapabilitySet(
            ok = available,
            haosctlVersion = "",
            mode = mode,
            swap = isRoot,
            oomProtect = isRoot,
            phantomDisable = isRoot,
            mdns = available,
            autostart = available,
            arch = Build.SUPPORTED_ABIS?.firstOrNull() ?: "aarch64",
            sdk = Build.VERSION.SDK_INT,
            memTotalMb = 0,
            diskFreeMb = 0
        )
    }

    /** Refreshes capability set asynchronously on a read thread and delivers result on main thread. */
    fun refresh(onDone: ((CapabilitySet) -> Unit)? = null) {
        Actions.compute({
            val live = runCatching { HaosCtl.capabilities() }.getOrNull()
            val resolved = live ?: fallbackForMode(RootShell.activeMode())
            if (live != null) {
                cached = live
            } else if (cached == null) {
                cached = resolved
            }
            resolved
        }) { cap ->
            onDone?.invoke(cap)
        }
    }
}
