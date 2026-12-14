# TERMUX_CONTRACT

English | [简体中文](../zh/TERMUX_CONTRACT.md)

Interface contract between the Android controller app and the Termux runtime layer (`haosctl` v3.1.0).
Default working directory: `/data/data/com.termux/files/home/haos` (hereafter `$H`, overridable via `HAOSCTL_DIR`).
Supported execution modes: **Root mode** (`su -c`) and **Non-Root mode** (Termux `RUN_COMMAND` handshake + localhost `127.0.0.1:18443` authenticated HTTP bridge `haos_bridge.py`).

## 1. Runtime Directory Layout

```text
$H/
├── haosctl                     # Single CLI entrypoint (Bash, v3.1.0)
├── haosctl_cfg.py              # Config validator and atomic JSON reader/writer
├── haosctl_install.py          # Resumable S0-S7 installer state machine
├── haos_bridge.py              # Loopback HTTP bridge for Non-Root mode (127.0.0.1)
├── app.config.json             # Single source of truth for HAOS runtime settings
├── hk_mdns                     # Compiled C mDNS responder
├── hk_mdns.c                   # Source code for hk_mdns
├── hk_mdns.services.txt        # mDNS service table
├── hk_mdns.log
├── haos.img                    # QEMU raw sparse disk image (configured via image field)
├── efi_code.img / efi_vars.img # UEFI firmware and NVRAM store
├── serial.log                  # Guest serial console log (configured via serial_log)
├── downloads/                  # Installer download cache (.xz archives and .part files)
└── work/                       # Serial FIFOs, flock files, install state/log, bridge token
    ├── .bridge_token           # Mode 0600, 256-bit random hex Bearer token
    ├── install_state.json      # Persistent stage and progress snapshot
    └── install.log             # Installer output log
```

## 2. Dual-Mode Transport & Capability Matrix

- **Root mode (`mode = "root"`)**: The app executes `$H/haosctl` directly via `RootTransport` (`su -c`). All capabilities are available (`swap`, `oom_protect`, `phantom_disable`, `mdns`, `autostart`). Termux is still required as the runtime environment.
- **Non-Root mode (`mode = "termux_non_root"`)**:
  - One-time setup: the user enables `allow-external-apps = true` in `~/.termux/termux.properties` and grants `com.termux.permission.RUN_COMMAND` to the controller app.
  - Handshake: the app invokes `haos_bridge.py --ensure` via `com.termux.RUN_COMMAND` with a private `PendingIntent`, receiving `127.0.0.1:<port>` and the 256-bit Bearer token.
  - Regular traffic: polling, stdin writes (`config set` / `mdns set`), and incremental log reads go over `http://127.0.0.1:18443/exec` and `/read`, enforcing subcommand allowlisting, `shell=False`, read-only path allowlisting, and constant-time token comparison.
  - Capability degradation: `swap=false`, `oom_protect=false`, `phantom_disable=false`; `mdns=true` (UDP 5353 + Android `MulticastLock`). On Android 10+, port probes fall back to Python `bind`/`connect_ex` and LAN IP detection falls back to `SIOCGIFADDR` / `ConnectivityManager` (filtering VPN `198.18.0.0/15`).
  - Optional Android 11+ Shizuku helper (`PrivilegedShellUserService`): strictly allowlisted AIDL actions for permission grants, dual App + Termux battery whitelist/active bucket, and Android 12+ phantom process limit removal.

## 3. Commands and Exit Codes

- Exit code `0` indicates success; stdout carries structured output (JSON or line protocol) and errors go to stderr.
- Exit codes: `0` ok / `1` general error / `2` invalid argument / `3` service not running / `4` root required / `5` port conflict / `6` missing file / `7` insufficient disk space / `8` monitor unreachable / `9` explicit `--confirm <token>` required.

| Command | Privilege | Description |
|---|---|---|
| `capabilities [--json]` | Non-Root | Returns `{ok, haosctl_version, mode, capabilities: {swap, oom_protect, phantom_disable, mdns, autostart}, device: {arch, sdk, mem_total_mb, disk_free_mb}}`. |
| `status [--json]` | Non-Root | Strict RFC 8259 JSON; `boot.stage` reports `stopped` / `uefi` / `kernel` / `first_boot_resize` / `multi_user` / `supervisor_pulling` / `ready` / `rescue`; `guest_uptime_sec` returns `-1` when unknown. |
| `install preflight [--json]` | Non-Root | Read-only S0 environment check returning `{ok, ready, existing_install, existing_detail, mode, recommended, checks}`; includes pure-Bash fallback when `python3` is not yet installed. |
| `install start [...]` | Non-Root | Starts the resumable S0-S7 installer in an isolated background session (`tmux` `haos_install` / `setsid`). Supports `--mirror`, `--image-url`, `--image-file`, `--mem-mb`, `--swap-mb`, `--existing-policy <takeover\|scripts_only\|backup_reinstall>`, `--resume`, `--no-boot`. Refuses silent overwrite when `haos.img` exists. |
| `install status [--json]` | Non-Root | Returns `{ok, state, job_id, current_stage, stages, bytes_done, bytes_total, error, log_size}`. |
| `install logs <offset> <lines>` | Non-Root | Incremental byte-offset reader for `$H/work/install.log` using the same JSON protocol as `logs tail`. |
| `install cancel` | Non-Root | Safely stops the active install job and removes `.tmp` files while keeping downloaded archives and existing `haos.img`. |
| `start [--dry-run] [--no-mdns] [--no-sshd]` | Non-Root | Acquires `lifecycle` lock, validates image/firmware/ports/disk free space, resets `A_TRY` via `mtools`, and starts QEMU in tmux. Non-Root skips `swapon`/`oom_score_adj` and acquires `termux-wake-lock`. |
| `stop [--force] --confirm stop-qemu` | Non-Root | Graceful `system_powerdown` (up to 60s) -> `quit` (10s) -> `SIGTERM/SIGKILL`. |
| `restart [--force] --confirm stop-qemu` | Non-Root | Full `stop` + `start` rebuilding the QEMU process so config changes take effect. |
| `reset --confirm stop-qemu` | Non-Root | Sends HMP `system_reset` without recreating the QEMU process. |
| `logs <serial\|qemu\|mdns> [N]` | Non-Root | Prints the last `N` lines of plain log text. |
| `logs tail <serial\|mdns> <offset> <lines>` | Non-Root | Byte-offset incremental JSON log tail. When `offset == size`, returns `text=""` and `reset=false` so client-side clear never touches host logs. |
| `monitor "<HMP>" [--confirm <token>]` | Non-Root | Forwards allowlisted QEMU HMP commands; dangerous commands require confirmation. |
| `ports list\|add\|remove` | Non-Root | Verifies `mon_ok` before live add/remove; optional `--persist` updates `app.config.json`. |
| `mdns start\|stop\|reload\|status\|set\|autodetect` | Non-Root | `set` reads stdin -> validates via `hk_mdns -C` -> atomic `mv` -> reload; `autodetect` holds the `serial` lock and rolls back failed port additions. |
| `swap status` / `swap on\|off` | `status` Non-Root; `on/off` Root | Manages `swap_file` according to `swap_mb` and `swap_file`. |
| `protect status` / `protect on\|off` | `status` Non-Root; `on/off` Root | Adjusts `oom_score_adj` for processes listed in `protect`. |
| `phantom status` / `phantom disable` | `status` Non-Root; `disable` Root | Inspects and disables Android 12+ (API 31+) phantom process limits. |
| `sshd start\|stop\|status` | Non-Root | Manages Termux `sshd` on port 8022 with key-only authentication. |
| `config get\|set\|init\|validate` | Non-Root | Atomic configuration read/write and full schema validation. |
| `disk info\|trim` | Non-Root | Reports virtual/actual sparse disk usage and runs online guest `fstrim` (holds `serial` lock). |
| `diag network [--deep]` | Non-Root | Quick host-side or deep guest-serial DNS/network diagnostics (`--deep` holds `serial` lock). |
| `dns status [--json]` / `dns fallback <on\|off>` | Non-Root | Reads or toggles HAOS CoreDNS DoT fallback (`ha dns options --fallback=... && ha dns restart`, holds `serial` lock). |
| `doctor` | Non-Root | Line-by-line environment self-check; skips root-only `swapfile` checks in Non-Root mode. |

## 4. `app.config.json` Schema

See [config.example.json](../../config.example.json) at repository root:

- `version` (int): `1`
- `mode` (string): `"slirp"`
- `image` / `serial_log` / `swap_file` (string): validated absolute paths (`image` forbids commas; `swap_file` forbids system/device directories)
- `memory_mb` (256-8192), `smp` (1-8), `cpu`, `icount`, `accel`
- `monitor` (string): restricted to `tcp:127.0.0.1:<1-65535>`
- `ports[]`: `{proto, host, guest, enabled}` with unique `(proto, host)`
- `mdns`: `{enabled, binary, services_file, log, lan_ip}` (empty `lan_ip` auto-detects active LAN interface)
- `swap_mb` (0-8192), `disk_min_free_mb` (>= 0)
- `protect` (string[]): e.g. `["termux", "sshd", "qemu", "mdns"]`
- `autostart` / `keep_awake` / `start_sshd` / `reset_a_try_on_start` (bool)
