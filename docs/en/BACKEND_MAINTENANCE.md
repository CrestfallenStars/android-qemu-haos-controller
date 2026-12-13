# Backend Maintenance Guide

English | [简体中文](../zh/BACKEND_MAINTENANCE.md)

This guide documents the Termux control layer (`termux/*`), dual-mode transport security boundaries, S0-S7 installer engine, and backend test suite.

## 1. Architecture & Component Map

The Android app never embeds QEMU binaries. Every runtime action flows through `CommandTransport`:

- **Root mode**: `RootTransport` (`su -c`) -> `$H/haosctl`
- **Non-Root mode**: `TermuxNonRootTransport` -> Termux `RUN_COMMAND` handshake -> `haos_bridge.py` (`127.0.0.1:18443`) -> `$H/haosctl`
- **Optional Android 11+ Shizuku helper**: `ShizukuHelper` -> `PrivilegedShellUserService` (strictly allowlisted AIDL actions for permissions, battery whitelist, and phantom process killer)

| File | Role |
|---|---|
| `termux/haosctl` | Main Bash CLI entrypoint (v3.1.0): lifecycle, locking, status JSON, incremental logs, ports, mDNS, swap, OOM protect, doctor, diagnostics. |
| `termux/haosctl_cfg.py` | Schema validator and atomic reader/writer for `app.config.json` (zero `jq` dependency). |
| `termux/haosctl_install.py` | Resumable S0-S7 installation state machine, cross-device adaptive defaults, GPT EFI parser, firmware padding, APT/dpkg recovery, and download verification. |
| `termux/haos_bridge.py` | Loopback-only HTTP bridge (`127.0.0.1`) for Non-Root mode with 256-bit Bearer token auth, subcommand allowlist, and `shell=False`. |
| `termux/hk_mdns.c` | RFC 6762/6763 LAN mDNS/HomeKit responder (C, v3) with rate limiting, QU bit handling, MTU splitting, empty TXT `0x00`, and Goodbye TTL=0 packets. |
| `termux/hk_mdns.services.txt` | Default mDNS service table template (bundled with `preserve_existing: true`). |
| `tests/test_backend.py` | 25 automated regression tests covering `hk_mdns`, `haosctl_cfg`, `haosctl`, `haos_bridge`, `haosctl_install`, and `flock` FD leak prevention. |

## 2. Security & Concurrency Invariants

Do not violate any of the following invariants when modifying backend code:

1. **Loopback-only control planes**: Both QEMU HMP monitor (`tcp:127.0.0.1:<port>`) and `haos_bridge.py` (`127.0.0.1:<port>`) must never listen on `0.0.0.0` or LAN interfaces.
2. **Strict subcommand & path allowlisting**: `haos_bridge.py` must execute `haosctl` with `shell=False` and validate every subcommand and readable path against explicit allowlists.
3. **Mutex locks & FD isolation**: `haosctl` uses `flock` (with atomic `mkdir` fallback) for `lifecycle` (FD 200) and `serial` (FD 201) locks. Any long-lived background process (`tmux`, `hk_mdns`, `sshd`) MUST close FDs 200 and 201 (`200>&- 201>&-`) before launch to prevent permanent lock leaks.
4. **No raw image block patching**: Always edit `grubenv` (`A_TRY` reset) via `mtools` (`mcopy`) against the parsed GPT EFI partition offset rather than byte-searching the raw disk image.
5. **Key-only SSH**: `sshd` must enforce `PermitRootLogin=prohibit-password`, `PasswordAuthentication=no`, and `KbdInteractiveAuthentication=no`.
6. **Confirmation gates**: Destructive commands require `--confirm <token>` (exit code `9` if missing).
7. **Strict transport isolation**: Never probe `su` when the user chose Non-Root mode, and never send Termux `RUN_COMMAND` when the user chose Root mode.

## 3. APK Asset Synchronization (`syncTermuxAssets`)

During every Android build, `app/app/build.gradle.kts` copies the 6 files from `termux/` into `assets/termux/` and writes `manifest.json` with SHA-256 digests, file modes, and `preserve_existing` flags. `TermuxBootstrap.kt` deploys them atomically into `$H/` during S1, repairing Termux UID ownership automatically when running under Root.

## 4. Cross-Device Installer Hardening (`haosctl_install.py`)

To improve installation reliability across diverse `arm64-v8a` Android devices:

- **Termux ownership repair**: Under Root mode, files deployed or created under `/data/data/com.termux/files/home/haos` are chowned to the Termux app UID/GID so Termux processes can always access them.
- **GPT EFI offset parsing**: `haosctl_install.py` parses the GPT header and partition table to locate the actual EFI System Partition offset before running `mtools`, instead of assuming a hardcoded sector offset.
- **EDK2 firmware discovery & padding**: Searches multiple Termux package paths for `QEMU_EFI.fd` / `edk2-aarch64-code.fd` and pads `efi_code.img` / `efi_vars.img` cleanly to 64 MiB as required by QEMU `virt` pflash.
- **Adaptive QEMU defaults**: Probes host RAM, CPU capabilities (`cortex-a76` -> `max` fallback), TCG `tb-size`, and free loopback monitor ports (`4444`+) so startup succeeds across devices with different memory sizes and port occupancy.
- **APT / dpkg resilience**: Repairs interrupted `dpkg --configure -a` states, handles package mirror failover, and verifies `qemu-system-aarch64` dynamic library linkage (`openssl`/`libcurl`).
- **Release lookup & disk hygiene**: Falls back to GitHub `releases/latest` HTTP redirect resolution if API rate limits trigger, removes intermediate `.qcow2` files after raw sparse conversion, and initializes SSH host keys (`ssh-keygen -A`).

## 5. Testing & Verification

```bash
# Syntax checks
bash -n termux/haosctl
python3 -m py_compile termux/haosctl_cfg.py termux/haosctl_install.py termux/haos_bridge.py tests/test_backend.py

# Full backend regression suite (25 tests; requires clang)
python3 -m unittest -v tests/test_backend.py
```

For full Chinese runbooks and historical debugging notes, see [docs/zh/BACKEND_MAINTENANCE.md](../zh/BACKEND_MAINTENANCE.md).
