# Changelog

## v1.0.0 (Release)

### Security & Stability Fixes (P0 / P1)
- **Full QEMU Restart**: `haosctl restart` now performs a full `stop` + `start` cycle so changes to RAM, vCPU, CPU model, icount, accel, and port forwards take effect. `haosctl reset` remains available for fast HMP `system_reset`.
- **Concurrency Safety**: Added exclusive `flock` locks (with atomic `mkdir` fallback) for QEMU lifecycle operations and guest serial console access (`disk trim`, `mdns autodetect`, `diag --deep`). Unified `HaosService` boot autostart and deep diagnostics onto the serialized `Actions` queue.
- **Hardened SSH & Config Validation**: `sshd` enforces key-only authentication (`PermitRootLogin=prohibit-password`, `PasswordAuthentication=no`, `KbdInteractiveAuthentication=no`). `haosctl_cfg.py` strictly validates all paths, IPv4 addresses, monitor port bounds, and forbids comma injection in `image` or system directories in `swap_file`.
- **Atomic mDNS Table Updates**: Added `haosctl mdns set` to validate via `hk_mdns -C` before atomically replacing `hk_mdns.services.txt`.
- **Hardened `hk_mdns.c` (v3)**: Added per-packet question cap & deduplication against UDP amplification, RFC 6762 QU bit & legacy unicast handling, Ethernet/Wi-Fi MTU packet splitting, RFC 6763 empty TXT `0x00` compliance, `SO_REUSEPORT`, strict DNS label validation, clean overlong-line handling, and TTL=0 Goodbye packets on shutdown.
- **Correct Status & Timeout Handling**: Fixed RFC 8259 invalid `"ui_http":000` JSON output, fixed `HaosCtl.stop()` 25s premature timeout (raised to 100s with `destroyForcibly`), fixed silent stale-data masking when polling fails, fixed `guest_uptime_sec` unknown sentinel (`-1`) so UI-unresponsive alerts work after long uptimes, fixed `ServicesFragment` HomeKit TSV off-by-one indices, and switched `reset_a_try` to path-based `mtools` updates.
- **Config-Driven Runtime**: Wired `app.config.json` values (`monitor`, `image`, `serial_log`, `swap_file`, `mdns.*`, `protect`, `keep_awake`, `disk_min_free_mb`) across `haosctl` and `HaosService`.

### Modern UI/UX Redesign
- Migrated to **Material 3** (`targetSdk 34`) with refined Slate + Ocean Blue light/dark themes, structured KPI metric tiles, host RAM/Swap progress indicators, and Material switches.
- Implemented **snapshot crossfade transitions** across Activity recreation for theme and font-scale switching (zero blank/black frames).
- Compacted the top header (~60dp) with live status dot & explicit error surfacing, and redesigned the 64dp bottom navigation bar with Material 3 pill indicators and crisp paired outline/filled vector icons.
- Added smooth animated fullscreen transitions with minimalist corner-bracket icon toggle, hierarchical indented log settings accordion, off-main-thread log syntax highlighting, and `FileProvider`-based log sharing.
- Removed the 17 MB bundled font binary in favor of native system typography (significantly reducing release APK size).

### Release Engineering
- Desensitized all example configs, scripts, and documentation (removed personal paths, LAN IPs, and one-off probe scripts).
- Added Gradle Wrapper, R8 release minification/shrinking, MIT `LICENSE`, JVM & backend automated test suites, and GitHub Actions CI.
