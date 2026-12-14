<div align="center">

<h1>Home Assistant OS Android Manager</h1>

<p><strong>Run full Home Assistant OS (HAOS) — Supervisor, Add-ons and all — on an older or spare Android device without KVM.</strong><br/>
Termux + QEMU (aarch64) · Root or Non-Root · built-in mDNS LAN broadcast relay · one-tap setup wizard</p>

<p>
  <a href="https://github.com/CrestfallenStars/home-assistant-os-android-manager/releases"><img alt="Latest release" src="https://img.shields.io/github/v/release/CrestfallenStars/home-assistant-os-android-manager?include_prereleases&sort=semver&label=release"></a>
  <a href="https://github.com/CrestfallenStars/home-assistant-os-android-manager/actions/workflows/ci.yml"><img alt="CI" src="https://img.shields.io/github/actions/workflow/status/CrestfallenStars/home-assistant-os-android-manager/ci.yml?branch=main&label=CI"></a>
  <a href="./LICENSE"><img alt="License: Apache-2.0" src="https://img.shields.io/badge/License-Apache--2.0-blue"></a>
  <img alt="Android 9+ arm64-v8a" src="https://img.shields.io/badge/Android-9%2B%20%C2%B7%20arm64--v8a-3DDC84?logo=android&logoColor=white">
  <img alt="Home Assistant OS" src="https://img.shields.io/badge/Home%20Assistant%20OS-Supervisor%20%2B%20Add--ons-18BCF2?logo=homeassistant&logoColor=white">
  <img alt="Termux + QEMU" src="https://img.shields.io/badge/runtime-Termux%20%2B%20QEMU%20TCG-555555">
  <img alt="Root or Non-Root" src="https://img.shields.io/badge/mode-Root%20%7C%20Non--Root-6E56CF">
</p>

<p><b>English</b> · <a href="./README.zh-CN.md">简体中文</a></p>

</div>

---

**Home Assistant OS Android Manager** turns an older or spare Android phone/tablet (even one **without KVM**) into a self-hosted smart home hub running the **official, full Home Assistant OS** — complete with Supervisor, Add-on Store, native backups, and standard HAOS/Core updates. No Raspberry Pi or mini PC needed.

It consists of two lightweight layers:

- **HAOS Controller**: a Kotlin / Material 3 Android app for one-tap setup, VM control, status monitoring, performance charts, and live logs.
- **Termux control layer**: `haosctl` v3.1 and companion scripts managing QEMU lifecycle, image download/preparation, config validation, port forwarding, and the `hk_mdns` LAN responder — all driven by a single `app.config.json`.

The app does not bundle or compile QEMU; QEMU, UEFI firmware, and tools come straight from official Termux packages.

### Highlights

- **Full Home Assistant OS on older non-KVM Android devices**: runs the official HAOS image with Supervisor, Add-on Store, standard HAOS/Core updates, and native backups, automatically tuning RAM and QEMU TCG cache (`memory_mb=1536–2048`, `tb-size=256`) for 4 GB-class hardware.
- **Root or Non-Root dual mode**: Non-Root runs via Termux `RUN_COMMAND` + an authenticated localhost bridge (`127.0.0.1:18443`, with optional Shizuku keep-alive); Root adds a host swapfile and OOM protection.
- **One-tap S0–S7 setup & adoption wizard**: passive mode detection → environment preflight → automatic download of the latest `haos_generic-aarch64` release (or adoption of an existing `haos.img`) → resumable background deploy → live boot milestone tracking.
- **Built-in mDNS LAN broadcast relay**: overcomes QEMU user-mode NAT isolation via `hk_mdns` (RFC 6762/6763) and one-tap **Auto-Detect & Apply**, relaying mDNS advertisements from inside HAOS to your phone's Wi-Fi LAN so HA Companion and any mDNS-based integrations you enable in HA (such as HomeKit Bridge) are discovered automatically.

> [!NOTE]
> **What to Expect & Tested Devices**
> - **Positioning**: Designed to simplify deploying full HAOS on **older Android devices without KVM**. Because QEMU TCG uses software emulation, initial setup (30–90 min including partition resize and Supervisor image pull) and cold boots (10–20 min) take patience — **once running, day-to-day automations, dashboards, add-ons, and integrations are typically steady and reliable.**
> - **Tested hardware**: Primarily developed and long-run verified on a **4 GB RAM Snapdragon 710 (SDM710)** phone, with additional basic testing on a **Samsung Galaxy S10 (Exynos)**. Due to limited hardware on hand, broader device coverage is not yet tested — community feedback and device reports are welcome!

## Contents

- [How it works](#how-it-works)
- [Choose a mode: Non-Root vs Root](#choose-a-mode-non-root-vs-root)
- [Requirements](#requirements)
- [Quick start (setup wizard)](#quick-start-setup-wizard)
- [Manual / CLI install](#manual--cli-install)
- [Features](#features)
- [Scope & practical alternatives](#scope--practical-alternatives)
- [FAQ & troubleshooting](#faq--troubleshooting)
- [Security & privacy](#security--privacy)
- [Build & test](#build--test)
- [Documentation](#documentation)
- [License](#license)

## How it works

```mermaid
flowchart LR
    subgraph Phone["Android device (arm64)"]
        App["HAOS Controller app (UI + foreground service)"]
        subgraph Termux["Termux"]
            Bridge["haos_bridge.py on 127.0.0.1:18443"]
            Ctl["haosctl"]
            QEMU["QEMU aarch64 TCG running Home Assistant OS"]
            MDNS["hk_mdns responder"]
        end
    end
    LAN["LAN clients: browser, HA Companion, Apple Home"]

    App -- "Root mode: su -c" --> Ctl
    App -- "Non-Root mode: RUN_COMMAND + Bearer token" --> Bridge
    Bridge --> Ctl
    Ctl --> QEMU
    Ctl --> MDNS
    LAN -- "forwarded ports 8123, 21064 ..." --> QEMU
    MDNS -. "multicast 224.0.0.251:5353" .-> LAN
```

HAOS runs inside QEMU with user-mode (slirp) networking. LAN clients connect via ports forwarded on the phone's Wi-Fi IP, while `hk_mdns` relays mDNS service broadcasts from inside HAOS (such as HA Web and any mDNS integrations you enable in HA, e.g., HomeKit Bridge) onto your LAN.

## Choose a mode: Non-Root vs Root

The wizard probes available channels **passively** (no `su` popup, no permission dialog) and lets you pick a mode before requesting authorization.

| | **Non-Root** (Termux bridge) | **Non-Root + Shizuku** (Android 11+) | **Root** (Magisk / KernelSU / APatch) |
|---|---|---|---|
| Unlocked bootloader / root | Not needed | Not needed | Required |
| One-time setup | `allow-external-apps = true` in Termux + grant `RUN_COMMAND` | Same, plus running Shizuku | Grant `su` to the app |
| Start / stop / restart, logs, installer, mDNS | ✓ | ✓ | ✓ |
| Host swapfile + OOM protection (`oom_score_adj`) | — | — | ✓ (2 GB swap by default) |
| Android 12+ phantom-process limit | Manual (Developer Options / ADB) | One tap | One tap |
| Battery whitelist for app + Termux | Manual | One tap (both) | Manual |
| RAM guidance | 6 GB+ roomy; 4 GB devices warn (not blocked) for lightweight setups | Same as Non-Root | 4 GB runs steadily with auto 2 GB swap |
| Best for | Stock phones with zero rooting | Stock Android 11+ phones needing effortless keep-alive | Rooted devices and 4 GB-class older phones |

In Non-Root mode, Termux `RUN_COMMAND` is only used to cold-start `haos_bridge.py`. Subsequent requests go over `127.0.0.1:18443` with a `0600` 256-bit Bearer token, strict subcommand allowlisting, and `shell=False`.

## Requirements

| Item | Requirement |
|---|---|
| Android | Android 9 (API 28) or newer, **arm64-v8a** (app targets API 34) |
| Termux | From [F-Droid](https://f-droid.org/packages/com.termux/) or [GitHub Releases](https://github.com/termux/termux-app/releases) (**not** the outdated Google Play build). Open it once to finish initial bootstrap. Required in **both** modes. |
| RAM | Installer auto-tunes devices with `≤ 4400 MB` RAM (`memory_mb=1536–2048`, `tb-size=256`). **Root**: 4 GB runs steadily with auto 2 GB swap. **Non-Root**: 6 GB+ gives more headroom; 4 GB phones (kernel typically reports ~3.6–3.8 GB, above the 3500 MB block threshold) only trigger a warning and can try lightweight configs. |
| Free storage | **Fresh install**: ≥ 16 GB recommended, 10 GB minimum (typical running HAOS uses ~9–12 GB). **Adopting an existing image**: minimum ~1.5 GB free. |
| Network & power | Wi-Fi on the same LAN as your clients; keep the device plugged in for 24/7 operation. |

> [!IMPORTANT]
> **Android 12+ background keep-alive checklist** (prevents the system from stopping Termux/QEMU in the background):
> 1. Exempt **both HAOS Controller and Termux** from battery optimization (request app exemption under *Settings → Advanced Settings → Battery Optimization Whitelist*; exempt Termux in system app settings, or use Shizuku to configure both in one tap).
> 2. Disable the **phantom process killer**: on Android 14+, enable *Developer options → Disable child process restrictions*; on Android 12–13, run the one-time ADB command in the [FAQ](#faq--troubleshooting) (or one tap via Root / Shizuku).
> 3. Allow auto-start for HAOS Controller and Termux on ROMs with an auto-start manager (MIUI/HyperOS, EMUI, ColorOS, etc.), and avoid tapping **Exit** on Termux's notification.

## Quick start (setup wizard)

1. **Install Termux** (F-Droid or GitHub Releases) and open it once.
2. **Install HAOS Controller**: download `haos-controller-<version>.apk` from [Releases](https://github.com/CrestfallenStars/home-assistant-os-android-manager/releases) (`-debug.apk` uses package `com.haos.ctl.debug` and can coexist with Release).
3. **Open the app** — the 5-step wizard starts automatically:

   | Step | What happens |
   |---|---|
   | **1 · Mode** | Choose Non-Root or Root. For Non-Root, run the one-line command below in Termux, then grant the `RUN_COMMAND` permission. On Android 11+, optionally connect Shizuku for one-tap keep-alive setup. |
   | **2 · Check** | Read-only preflight of architecture, Android version, RAM, storage, and existing installs. If a `haos.img` already exists, choose **Adopt existing**, **Update scripts only**, or **Backup & clean reinstall** — never overwritten silently. |
   | **3 · Image** | Automatically downloads the latest official `haos_generic-aarch64` release (with optional GitHub download-proxy prefix or custom URL), or imports a local `.qcow2.xz` / `.img.xz` / `.raw.xz` / `.qcow2` / `.img` / `.raw` file. Memory and swap are pre-tuned to your device. |
   | **4 · Deploy** | Deploys bundled Termux scripts (SHA-256 verified) and runs the resumable installer in a background Termux session. Interrupted installs can resume from the partial download. |
   | **5 · Boot** | Tracks live serial boot milestones (UEFI → kernel → first-boot resize → Supervisor → ready) until Home Assistant responds HTTP 200. |

   One-time Termux command for Non-Root mode (also copyable inside the wizard):

   ```bash
   mkdir -p ~/.termux && (grep -q '^allow-external-apps *= *true' ~/.termux/termux.properties 2>/dev/null || echo 'allow-external-apps = true' >> ~/.termux/termux.properties) && termux-reload-settings
   ```

4. **Open Home Assistant** at `http://<phone-LAN-IP>:8123` from any device on your LAN (or tap *Open HA Web* in the app) and complete HA onboarding.

> [!TIP]
> - **Download proxy**: the *mirror / download prefix* field is for a GitHub download proxy (e.g. `https://gh-proxy.com/`), not a Termux APT mirror. If the default APT source is unreachable, the installer automatically falls back to TUNA and USTC mirrors.
> - **Local image import**: run `termux-setup-storage` once in Termux so it can read shared storage, then select the file via *Internal storage* in the picker or enter its path (e.g. `/sdcard/Download/haos_generic-aarch64-<ver>.qcow2.xz`).
> - **Autostart on boot**: handled directly by HAOS Controller (`BootReceiver` → foreground service → `haosctl start`) when *Start HAOS on device boot* is enabled — **Termux:Boot is not required**. Open the app at least once after installation so Android delivers boot broadcasts.

## Manual / CLI install

<details>
<summary><b>Install and manage entirely from the Termux command line (no app required)</b></summary>

The CLI uses the same resumable S0–S7 installer engine as the app wizard (running in a background `tmux` session named `haos_install`).

```bash
# 1. Base packages (QEMU, mtools, tmux, clang, etc. are installed automatically by S2)
pkg update && pkg upgrade -y
pkg install -y git python

# 2. Copy control scripts into ~/haos
git clone https://github.com/CrestfallenStars/home-assistant-os-android-manager.git
cd home-assistant-os-android-manager
mkdir -p ~/haos
cp termux/haosctl termux/haosctl_cfg.py termux/haosctl_install.py termux/haos_bridge.py termux/hk_mdns.c ~/haos/
chmod 755 ~/haos/haosctl ~/haos/haosctl_cfg.py ~/haos/haosctl_install.py ~/haos/haos_bridge.py

# 3. Preflight check, then start background installation
~/haos/haosctl install preflight
~/haos/haosctl install start
~/haos/haosctl install status                  # stage & download progress (JSON)
tail -n 200 ~/haos/work/install.log            # view recent installer logs (or tail -f)
```

Common `install start` options:

| Option | Meaning |
|---|---|
| `--mirror <prefix>` | GitHub download proxy prefix for image acquisition |
| `--image-url <url>` / `--image-file <path>` | Use a custom URL or local image instead of latest release |
| `--mem-mb <N>` / `--swap-mb <N>` | Override auto-recommended guest RAM / swap |
| `--existing-policy takeover\|scripts_only\|backup_reinstall` | Required when a `haos.img` already exists |
| `--resume` | Resume an interrupted installation |
| `--no-boot` | Complete preparation without starting HAOS |

Day-to-day commands:

```bash
~/haos/haosctl status                         # readable status (add --json for JSON)
~/haos/haosctl start
~/haos/haosctl stop --confirm stop-qemu       # graceful ACPI power-down first
~/haos/haosctl restart --confirm stop-qemu    # rebuild QEMU with latest app.config.json
~/haos/haosctl logs serial 200
~/haos/haosctl doctor                         # dependency, firmware, config & disk self-check
```

`app.config.json` is auto-generated on first install and tuned to your device (CPU model, TCG TB-cache size, free monitor port). See [`config.example.json`](./config.example.json) and the [CLI / JSON contract](./docs/en/TERMUX_CONTRACT.md).

</details>

## Features

| Tab | What you get |
|---|---|
| **Overview** | Start / stop, restart (rebuilds QEMU with updated config), reset, live HA HTTP status, QEMU RAM/swap and host resources, plus customizable dark-canvas Performance Monitor trend charts and card reordering. |
| **Services** | **Auto-Detect & Apply** scans mDNS services advertised inside HAOS (such as HomeKit Bridge), adds missing port forwards, and reloads LAN broadcasts. |
| **Logs** | Incremental byte-offset reader for serial and mDNS logs with background syntax highlighting, fullscreen toggle, jump-to-latest button, view-only clear (host logs untouched), and FileProvider sharing. |
| **Settings** | QEMU parameters (`memory_mb`, `smp`, `cpu`, `swap_mb`, `icount`, `accel`); startup/keep-alive toggles; port-forwarding editor; **Setup & Repair**; **Appearance** (language, theme, font, scale, Overview layout); **Advanced Settings** (doctor, quick/deep network & DNS diagnostics, battery whitelist, Android 12+ phantom-process control, virtual disk **Reclaim Unused Space**, QEMU HMP monitor, raw mDNS table). |

Default port forwards: `8123` (HA Web UI), `8124 → 80`, `21064–21065` (reserved for HA's optional HomeKit Bridge integration), `4357` (Supervisor observer), plus `1883` (MQTT, disabled by default).

## Scope & practical alternatives

| Area | How it works & recommended approach |
|---|---|
| **Software emulation performance** | Initial setup and cold boots are slower under QEMU TCG, but once up, daily automations, dashboards, add-ons, and integrations run steadily. Heavy local AI or video NVR workloads are better suited to dedicated hardware. |
| **Networking & LAN discovery** | HAOS runs behind QEMU user-mode NAT (IPv4). **Outbound mDNS LAN broadcast relay from HAOS is already solved by built-in `hk_mdns`** (covering HA Web and mDNS-based integrations you enable inside HA, such as HomeKit Bridge). Other LAN integrations (ESPHome, Hue, Mi Home, MQTT, etc.) connect reliably by IP or MQTT broker. |
| **USB / Bluetooth peripherals** | Phone USB and Bluetooth are not passed through to the VM. Use mature HA network alternatives instead: PoE/Wi-Fi Zigbee coordinators, ESPHome Bluetooth proxies, or a remote Zigbee2MQTT instance. |
| **Backups & stable IP** | Set a **DHCP reservation** for the phone on your router so its LAN IP stays fixed, and configure HAOS's native SMB/NFS or cloud backup integration for regular off-device backups. |

## FAQ & troubleshooting

<details>
<summary><b>Why does the first boot take so long?</b></summary>

Under QEMU TCG software emulation, the first boot expands the HAOS data partition, reboots once, and pulls/unpacks Home Assistant Core via Supervisor — **30–90 minutes** is completely normal (subsequent normal boots take **10–20 minutes**). You can follow live milestones on the wizard's *Boot* step or watch raw output in the **Logs** tab. If the serial log drops into a rescue/emergency shell, verify *Reset A_TRY counter before start* is enabled in Settings and tap **Restart**.

</details>

<details>
<summary><b>HAOS stops in the background on Android 12+</b></summary>

Complete the battery-whitelist and phantom-process checklist under [Requirements](#requirements). On Android 12–13 without Root or Shizuku, disable the phantom process killer once via ADB from a computer:

```bash
adb shell "/system/bin/device_config set_sync_disabled_for_tests persistent"
adb shell "/system/bin/device_config put activity_manager max_phantom_processes 2147483647"
adb shell settings put global settings_enable_monitor_phantom_procs false
```

You can verify the active status anytime under *Settings → Advanced Settings → Android 12+ Phantom Process Killer*.

</details>

<details>
<summary><b>How do I access Add-on ports or resolve a port conflict?</b></summary>

- **Add-ons & mDNS services (e.g., HomeKit Bridge)**: for services advertising mDNS inside HAOS, run *Services → Auto-Detect & Apply* to add missing port forwards and relay their mDNS broadcasts to the LAN automatically. For other add-ons (such as MQTT `1883` or Zigbee2MQTT), add or enable a mapping under *Settings → Port Forwarding* and restart HAOS.
- **Port conflict on start (exit code 5)**: if another app on the phone occupies a host port (e.g. `21064` or `4357`), change that rule's **host** port in *Settings → Port Forwarding* (keep the guest port unchanged) and start again. Avoid remapping host port `8123` so the built-in HA Web health check continues to match automatically.

</details>

<details>
<summary><b>Clients can't connect or discover HA after the phone's Wi-Fi IP changed</b></summary>

- Ensure phone and clients are on the same Wi-Fi/VLAN without AP/client isolation.
- Because `hk_mdns` binds to the phone's IP at startup, reload it after an IP change via *Settings → Advanced Settings → Reload mDNS Only* (or `haosctl mdns reload`). Setting a router DHCP reservation avoids IP drift altogether.
- Need to reclaim disk space later? Run *Settings → Advanced Settings → Virtual Disk → Reclaim Unused Space* while HAOS is running.

</details>

## Security & privacy

- **Local-only control**: all communication between HAOS Controller and Termux stays on-device; the app collects **zero telemetry**.
- **Hardened Non-Root bridge**: `haos_bridge.py` binds exclusively to `127.0.0.1:18443`, enforces a `0600` 256-bit Bearer token with constant-time comparison, restricts execution to an explicit `haosctl` subcommand allowlist, and runs with `shell=False`.
- **Confirmation gates & atomic writes**: destructive operations require explicit `--confirm <token>` tokens, and configuration/mDNS updates are validated before atomic replacement.

For full transport architecture, operational safety rules, and low-level security details (such as `monitor`, `sshd`, and `flock` isolation), see [docs/en/BACKEND_MAINTENANCE.md](./docs/en/BACKEND_MAINTENANCE.md) and [docs/en/TERMUX_CONTRACT.md](./docs/en/TERMUX_CONTRACT.md).

## Build & test

Building the APK automatically runs `syncTermuxAssets`, copying `termux/*` into `assets/termux/` along with a SHA-256 `manifest.json`.

```bash
# Backend regression tests (requires clang + python3)
python3 -m unittest -v tests/test_backend.py

# Android JVM unit tests & APKs (requires JDK 17 + Android SDK 34)
cd app
./gradlew testDebugUnitTest
./gradlew assembleDebug      # com.haos.ctl.debug
./gradlew assembleRelease    # com.haos.ctl, R8 minified
# Optional signing env: RELEASE_KEYSTORE_PATH / RELEASE_KEYSTORE_PASSWORD / RELEASE_KEY_ALIAS / RELEASE_KEY_PASSWORD
```

<details>
<summary><b>Repository layout</b></summary>

```text
.
├── .github/workflows/           # CI tests and tag-triggered GitHub Release builds
├── app/                         # Android app (Kotlin, Material 3, minSdk 28 / targetSdk 34)
├── termux/                      # Termux control layer, bundled into the APK
│   ├── haosctl                  # Main Bash CLI entrypoint (v3.1.0)
│   ├── haosctl_cfg.py           # Config validator and atomic reader/writer
│   ├── haosctl_install.py       # Resumable S0–S7 installer engine
│   ├── haos_bridge.py           # Localhost Bearer-token bridge for Non-Root mode
│   ├── hk_mdns.c                # RFC 6762/6763 mDNS LAN broadcast relay (C)
│   └── hk_mdns.services.txt     # Default mDNS service table
├── tests/test_backend.py        # Backend regression suite (25 tests)
├── docs/en · docs/zh            # Contract and maintenance guides
├── config.example.json          # Example app.config.json
├── hk_mdns.services.example.txt # Example mDNS service table
├── legacy/                      # Archived pre-1.0 scripts and notes (not used at runtime)
├── LICENSE · NOTICE             # Apache-2.0 license and third-party attributions
└── CHANGELOG.md · CHANGELOG.zh-CN.md
```

</details>

## Documentation

| Topic | English | 中文 |
|---|---|---|
| CLI / JSON contract | [TERMUX_CONTRACT](./docs/en/TERMUX_CONTRACT.md) | [TERMUX_CONTRACT](./docs/zh/TERMUX_CONTRACT.md) |
| Backend maintenance | [BACKEND_MAINTENANCE](./docs/en/BACKEND_MAINTENANCE.md) | [BACKEND_MAINTENANCE](./docs/zh/BACKEND_MAINTENANCE.md) |
| Frontend maintenance | [FRONTEND_MAINTENANCE](./docs/en/FRONTEND_MAINTENANCE.md) | [FRONTEND_MAINTENANCE](./docs/zh/FRONTEND_MAINTENANCE.md) |
| Changelog | [CHANGELOG.md](./CHANGELOG.md) | [CHANGELOG.zh-CN.md](./CHANGELOG.zh-CN.md) |
| Archive (historical, not a tutorial) | [legacy/README.md](./legacy/README.md) | — |

## Acknowledgments

- [KSHRN](https://github.com/KSHRN) for major contributions to the v3.1 Termux control layer, Non-Root bridge, S0–S7 installer engine, and Material 3 frontend architecture.
- Google Antigravity for development, debugging, localization, and release engineering assistance.

## License

- Project source code is licensed under the **[Apache License 2.0](./LICENSE)**; copyright and third-party notices are listed in **[NOTICE](./NOTICE)**.
- The bundled Chinese font (`Noto Sans SC`) is separately licensed under the **[SIL Open Font License 1.1](./app/app/src/main/assets/fonts/OFL.txt)**.

<div align="center"><sub>Independent community project, not affiliated with or endorsed by the Home Assistant project. "Home Assistant" is a trademark of its respective owner.</sub></div>
