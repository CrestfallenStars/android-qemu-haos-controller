# Home Assistant OS Android Manager

English | [简体中文](./README.zh-CN.md)

An Android controller app and Termux runtime layer for running full Home Assistant OS (HAOS) on an `arm64-v8a` Android device via QEMU (`aarch64` TCG emulation), with LAN mDNS and HomeKit service discovery.

The Android app is intentionally a thin control frontend. It does not bundle or compile QEMU binaries. All VM lifecycle management, image preparation, configuration validation, port forwarding, and mDNS broadcasting live in the Termux control layer (`haosctl` v3.1), driven by a single `app.config.json` file.

## What You Can Run With This

This project turns an Android 9-14 phone or tablet into a self-contained Home Assistant OS host (Supervisor, Add-ons, HomeKit Bridge, and standard HAOS updates) without needing an external Raspberry Pi or mini PC.

Realistic expectations for QEMU TCG software emulation on ARM Android:

- Booting an existing HAOS image to the web UI typically takes 10-20 minutes.
- Initial first-boot setup (data partition expansion + Supervisor pulling Home Assistant Core) takes 30-90 minutes depending on storage and network speed.
- Once running, HAOS operates normally for home automation, dashboards, MQTT, and HomeKit bridges. A device with at least 4 GB RAM and 10+ GB free storage is recommended.

## Requirements

- Android 9.0 (API 28) or newer on `arm64-v8a`
- Termux installed from [F-Droid](https://f-droid.org/packages/com.termux/) or [GitHub Releases](https://github.com/termux/termux-app/releases) (do not use the unmaintained Google Play build; Termux is required for both Root and Non-Root modes)
- Optional: Magisk / KernelSU / APatch (for Root mode), or Shizuku on Android 11+ (for optional keep-alive automation in Non-Root mode)

## Launch Modes

The setup wizard probes available channels passively and lets you pick a mode before requesting any permissions:

| Capability | Root Mode (`su` -> Termux) | Non-Root Mode (Termux Bridge) | Non-Root + Shizuku (Android 11+) |
|---|---|---|---|
| QEMU / HAOS start, stop, restart, logs | Yes | Yes | Yes |
| One-click S0-S7 installer & image setup | Yes | Yes | Yes |
| LAN mDNS / HomeKit responder (`hk_mdns`) | Yes | Yes | Yes |
| Host swapfile (`swapon`) & OOM protection | Yes | No | No |
| Android 12+ phantom process limit disable | One-click | Manual (Developer Options / ADB) | One-click |
| Dual battery whitelist (App + Termux) | Manual / Root | Manual | One-click |

In Non-Root mode, the app communicates with Termux over `RUN_COMMAND` to launch a localhost-only bridge (`127.0.0.1:18443`) authenticated with a `0600` 256-bit random Bearer token, strict subcommand allowlisting, and `shell=False`.

## Installation

### Option 1: Built-in Setup Wizard (Recommended)

1. Install Termux from F-Droid or GitHub Releases, then open Termux once so its initial bootstrap finishes.
2. Download and install the latest APK from [GitHub Releases](https://github.com/CrestfallenStars/home-assistant-os-android-manager/releases).
3. Open HAOS Controller. The setup wizard guides you through:
   - Choosing Root or Non-Root mode (in Non-Root mode, copy and run the `allow-external-apps = true` snippet in Termux before granting `RUN_COMMAND`).
   - Running the environment preflight check and deploying bundled Termux scripts (verified by SHA-256).
   - Downloading the latest official `haos_generic-aarch64` release (with optional mirror/proxy prefix) or importing a local image file. Existing `haos.img` files are never overwritten silently; you can adopt an existing install, update scripts only, or back up and reinstall.
   - Watching first-boot serial milestones (`boot.stage`) until Home Assistant returns HTTP 200.

### Option 2: Manual Termux Setup

```bash
mkdir -p ~/haos
cp termux/haosctl termux/haosctl_cfg.py termux/haosctl_install.py termux/haos_bridge.py termux/hk_mdns.c ~/haos/
cp config.example.json ~/haos/app.config.json
cp hk_mdns.services.example.txt ~/haos/hk_mdns.services.txt
chmod +x ~/haos/haosctl ~/haos/haosctl_cfg.py ~/haos/haosctl_install.py ~/haos/haos_bridge.py

# Compile the LAN mDNS responder
clang -O2 -Wall -Wextra -Wshadow -o ~/haos/hk_mdns ~/haos/hk_mdns.c

# Run environment diagnostics
~/haos/haosctl doctor
```

For historical step-by-step manual QEMU setup notes, see [legacy/docs/TUTORIAL.md](./legacy/docs/TUTORIAL.md).

## Interface Overview

- **Overview**: Start/stop/restart/reset controls, live HA HTTP status, QEMU RSS/swap and host resources, customizable card order and visibility, and an optional Performance Monitor with dark-canvas trend charts (CPU, QEMU memory, host RAM/swap, swap pressure, service/port health, serial log rate, and storage).
- **Services**: Auto-detect mDNS services advertised inside HAOS, add missing QEMU port forwards automatically, and inspect active LAN broadcasts.
- **Logs**: Incremental byte-offset reader for serial and mDNS logs with background syntax highlighting, fullscreen toggle, jump-to-latest button, screen-only clear (host log files are untouched), and FileProvider sharing.
- **Settings**: QEMU runtime parameters (`memory_mb`, `smp`, `cpu`, `swap_mb`, `icount`, `accel`), boot/wakelock/sshd switches, port forwarding editor, standalone Setup & Repair card with live status badge, Appearance (English/Chinese language switch, in-place Light/Dark/System theme transition, bundled Noto Sans SC or system font, scale slider, Overview card reordering), and Advanced diagnostics (doctor, quick/deep DNS diagnostics, battery whitelist, Android 12+ phantom process killer, virtual disk `fstrim`, QEMU HMP monitor, raw mDNS table).

## Repository Structure

```text
.
├── .github/workflows/           # CI tests and automated GitHub Release builds
├── app/                         # Android app (Kotlin, Material 3, minSdk 28 / targetSdk 34)
│   ├── gradlew / gradle/        # Gradle Wrapper
│   └── app/src/test/            # JVM unit tests (CoreLogicTest.kt)
├── termux/                      # Termux control layer synced into APK assets/termux/
│   ├── haosctl                  # Main Bash CLI entrypoint (v3.1.0)
│   ├── haosctl_cfg.py           # Atomic config validator and reader/writer
│   ├── haosctl_install.py       # Resumable S0-S7 installer state machine
│   ├── haos_bridge.py           # Localhost Bearer-token bridge for Non-Root mode
│   ├── hk_mdns.c                # RFC 6762/6763 LAN mDNS responder (C, v3)
│   └── hk_mdns.services.txt     # Default mDNS service table template
├── tests/
│   └── test_backend.py          # Backend regression test suite (25 tests)
├── docs/
│   ├── en/                      # English contract and maintenance guides
│   └── zh/                      # Simplified Chinese contract and maintenance guides
├── legacy/                      # Archived pre-1.0 scripts and historical docs
├── config.example.json          # Example app.config.json
├── hk_mdns.services.example.txt # Example mDNS service table
├── CHANGELOG.md                 # English release changelog
└── CHANGELOG.zh-CN.md           # Simplified Chinese release changelog
```

## Building and Testing

Building the APK automatically runs `syncTermuxAssets`, copying `termux/*` and generating a SHA-256 `manifest.json` inside `assets/termux/`.

```bash
# 1. Backend regression tests (requires clang and python3)
python3 -m unittest -v tests/test_backend.py

# 2. Android JVM unit tests (requires JDK 17 and Android SDK 34)
cd app && ./gradlew testDebugUnitTest

# 3. Build Debug APK (applicationId: com.haos.ctl.debug)
./gradlew assembleDebug

# 4. Build Release APK (R8 minified, applicationId: com.haos.ctl)
#    Optional signing env vars:
#    RELEASE_KEYSTORE_PATH / RELEASE_KEYSTORE_PASSWORD / RELEASE_KEY_ALIAS / RELEASE_KEY_PASSWORD
./gradlew assembleRelease
```

## Operational Safety Rules

- Never run two QEMU instances against the same disk image (`haosctl` enforces `flock` lifecycle/serial locks and closes lock file descriptors before spawning daemons).
- Never patch raw `grubenv` blocks by byte offset (`haosctl` edits `::/EFI/BOOT/grubenv` via `mtools`).
- Never bind QEMU Monitor or `haos_bridge.py` to non-loopback interfaces; both are restricted to `127.0.0.1`.
- Destructive CLI operations (`stop`, `restart`, `reset`, `ports remove`, `mdns stop`, `swap off`, `protect off`, `sshd stop`, dangerous HMP commands) require explicit `--confirm <token>`.
- Termux `sshd` is launched with key-only authentication (`PasswordAuthentication=no`, `KbdInteractiveAuthentication=no`).

## Documentation

- CLI / JSON Contract: [docs/en/TERMUX_CONTRACT.md](./docs/en/TERMUX_CONTRACT.md) | [中文](./docs/zh/TERMUX_CONTRACT.md)
- Backend Maintenance: [docs/en/BACKEND_MAINTENANCE.md](./docs/en/BACKEND_MAINTENANCE.md) | [中文](./docs/zh/BACKEND_MAINTENANCE.md)
- Frontend Maintenance: [docs/en/FRONTEND_MAINTENANCE.md](./docs/en/FRONTEND_MAINTENANCE.md) | [中文](./docs/zh/FRONTEND_MAINTENANCE.md)
- Changelog: [CHANGELOG.md](./CHANGELOG.md) | [中文](./CHANGELOG.zh-CN.md)
- Archived Pre-1.0 Files: [legacy/README.md](./legacy/README.md)
- Bundled Font License: Noto Sans SC under SIL Open Font License 1.1 ([OFL.txt](./app/app/src/main/assets/fonts/OFL.txt))

## Acknowledgments

- [KSHRN](https://github.com/KSHRN) for major contributions to the v3.1 Termux control layer, Non-Root bridge, S0-S7 installer engine, and Material 3 frontend architecture.
- Google Antigravity for development, debugging, localization, and release engineering assistance.
