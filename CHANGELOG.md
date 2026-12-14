# Changelog

English | [简体中文](./CHANGELOG.zh-CN.md)

## v1.0.1

Stable `1.0.1` release adding on-demand CoreDNS DoT fallback management, eliminating mDNS duplicate-instance log warnings, and completing Apache-2.0 licensing and bilingual documentation updates.

### Highlights

- **HAOS CoreDNS DoT Fallback Toggle**: Added `haosctl dns status [--json]` and `haosctl dns fallback <on|off>` (invoking `docker exec hassio_cli ha ... </dev/null` directly under the `serial` lock), allowlisted `dns` in `haos_bridge.py`, and added bilingual read/toggle controls with a confirmation dialog under Advanced -> Network & DNS Diagnostics (`AdvancedActivity`). Keeps HAOS default `fallback=true` unchanged for global users while allowing restricted networks to disable Cloudflare DoT (`:853`) fallback on demand.
- **mDNS Self-Reflection Fix (`hk_mdns.c`)**: Suppressed `_home-assistant._tcp` multicast and unicast replies to the host's own LAN IP to prevent Home Assistant Zeroconf duplicate-instance warnings in logs while preserving normal LAN discovery.
- **Licensing, Repository Identity & Docs**: Added Apache-2.0 `LICENSE` and `NOTICE`, updated repository links to `home-assistant-os-android-manager`, overhauled bilingual READMEs (`README.md` / `README_zh.md`), and fixed outdated Termux:Boot hints.

---

## v1.0.0-beta

Current public beta release integrating the `v1.0.0-alpha` control-layer rewrite with UI refinements, bilingual localization, adaptive telemetry monitoring, cross-device installer hardening, and automated CI/Release packaging.

### Highlights

- **Bilingual Android UI (English & Simplified Chinese)**: Extracted all XML layout and Kotlin strings into `values/strings.xml` (English default) and `values-zh/strings.xml` (Simplified Chinese), with an in-app language selector in Settings -> Appearance (`System / English / 简体中文`).
- **Android Adaptive Icon**: Added a 108dp vector adaptive icon (`ic_launcher` / `ic_launcher_round`) with a monochrome layer for Android 13+ Material You themed icons.
- **Launch Mode Pre-Step & Strict Transport Isolation**: Added Step 1 (`1 Mode`) in Setup Wizard with passive detection, pros/cons guidance, mandatory Termux prerequisite verification for both Root and Non-Root modes, and strict isolation preventing cross-probing between Root and Termux.
- **Two-Stage Non-Root Authorization**: Guides users to enable `allow-external-apps = true` inside Termux and confirm before triggering the `RUN_COMMAND` permission dialog and channel verification.
- **Optional Android 11+ Shizuku Helper**: Integrated Shizuku `UserService` (gated off on Android 9-10) for one-click `RUN_COMMAND`/notification permission grants, dual App + Termux battery whitelist with active standby bucket, and Android 12+ phantom process limit removal.
- **Customizable Overview & Performance Monitor**: Added drag-to-reorder and per-card visibility controls in Appearance (with collapsible monitor settings), a dark-canvas vertex telemetry chart renderer with configurable X-axis grid spacing (`10s` / `30s` / `1m` / `2m`), and 8 customizable HAOS monitor items (usage bars, QEMU CPU, QEMU RSS/Swap, Host RAM/Swap, QEMU swap pressure, HA service/port health, serial log rate, and storage/image size).
- **Cold-Start Setup Banner & Standalone Settings Card**: Added a dismissible pale-red setup banner at the top of Overview on cold start when HAOS is unconfigured, and separated Setup & Repair into its own Settings card with a live readiness status pill.
- **Cross-Device Installer Hardening**: Added Termux UID ownership repair under Root, GPT EFI partition offset parsing, multi-path EDK2 firmware lookup with 64 MiB flash padding, adaptive QEMU CPU/TCG/monitor port fallback, APT/dpkg auto-heal with mirror failover, GitHub redirect fallback for latest HAOS release lookup, intermediate `.qcow2` cleanup, and automatic `ssh-keygen -A`.
- **Stability & UI Fixes**: Fixed `AlertDialog` `BadTokenException` on Android 10 caused by detached `createConfigurationContext`, fixed bundled `Noto Sans SC` vertical padding shifts, removed rectangular ripple overlay on bottom navigation pills, added floating jump-to-latest button on Logs, interactive mDNS help dialog on Services, and updated `haos_fresh.img` / disk threshold preflight logic.
- **Documentation, Archive & Release Automation**: Rewrote English and Chinese READMEs and maintenance guides, archived unused pre-1.0 scripts and docs under `legacy/`, and added GitHub Actions CI and Release workflows.

---

## v1.0.0-alpha

Initial rewrite milestone establishing the v3.1 Termux control layer and Material 3 frontend architecture:

- Dual-mode `CommandTransport` (`RootTransport` + `TermuxNonRootTransport` via `haos_bridge.py` on `127.0.0.1:18443` with 256-bit Bearer token auth) and `CapabilityStore` fallback model.
- Resumable S0-S7 installer state machine (`haosctl_install.py`) with APK-bundled SHA-256 Termux asset deployment (`TermuxBootstrap`) and existing `haos.img` protection.
- P0-P3 backend hardening: `haosctl restart` full QEMU rebuild vs `reset` HMP reset, `flock` concurrency locking with FD leak prevention, key-only `sshd`, `mtools` path-based `grubenv` updates, and `hk_mdns` v3 RFC 6762/6763 compliance.
- `targetSdk 34` upgrade, in-place 200ms theme/typography transitions (`BaseActivity` + `ThemeApplier`) without Activity recreation, and 5-layer anti-jump `LogViewBuffer`.
- 25 backend regression tests (`tests/test_backend.py`) and JVM unit tests (`CoreLogicTest.kt`).

---

## v0.6.1

- Redrew bottom navigation icons and refined compact log controls with fullscreen mode and grouped dashboard layout.
- Added Appearance settings, network/DNS diagnostics, and categorized Settings sections (`v0.5.0` - `v0.6.1`).

---

## v0.4.3

- Initial public release of Android QEMU HAOS Controller (Root-only Termux control script and Android controller app).
