# Frontend Maintenance Guide

English | [简体中文](../zh/FRONTEND_MAINTENANCE.md)

This guide covers the Android Material 3 frontend (`app/app/src/main/`), including its 4-weight typography system, zero-recreation theme transitions, bilingual localization, Adaptive Icon, log viewer buffer, telemetry charts, and setup wizard.

## 1. Architecture Overview

- **Single-Activity Main Shell (`MainActivity`)**: Hosts four tabs (`DashboardFragment`, `ServicesFragment`, `LogsFragment`, `SettingsFragment`), a compact status header backed by `StatusStore`, and synchronized fullscreen chrome animations (`FullscreenHost`).
- **Secondary Activities**: `SetupWizardActivity` (5-step setup & repair flow), `AppearanceActivity` (language, theme, font, scale, Overview layout & chart settings), `PortsActivity` (hostfwd rule editor), and `AdvancedActivity` (doctor, network/DNS diagnostics, battery/Shizuku keep-alive, phantom process killer, disk `fstrim`, QEMU monitor, raw mDNS table).
- **Shared Stores**: `StatusStore` (10s polling), `SetupStateStore` (installation readiness powering the cold-start setup banner and Settings status badge), `CapabilityStore` (Root vs Non-Root capability flags), and `PerfHistoryStore` (ring buffer feeding `PerfChartView`).

## 2. Typography & 4-Weight Hierarchy (Strict Redlines)

The app uses a bundled variable font (`res/font/noto_sans_sc.ttf`, SIL OFL 1.1) split into four explicit weight families (`app_font.xml` 400, `app_font_500.xml` 500, `app_font_600.xml` 600, `app_font_700.xml` 700), with optional fallback to the system font (`sans-serif` + `textFontWeight`).

Strict rules enforced across all XML layouts and Kotlin code:

- Never use `android:textStyle="bold"`, `Typeface.BOLD`, or `android:fontFamily="sans-serif-medium"`.
- Use `?attr/appFont500`, `?attr/appFont600`, or `?attr/appFont700` paired with matching `android:textFontWeight`.
- Keep `includeFontPadding="false"` synced through `TypographyApplier` so bundled `Noto Sans SC` vertical metrics match system typography without shifting card layouts.

## 3. Zero-Recreation In-Place Theme & Font Transitions

`BaseActivity` + `ThemeApplier` handle Light/Dark/System theme switches (`android:configChanges="uiMode"`) and font/scale changes in place via a 200ms `ArgbEvaluator` animation without destroying Activities or capturing screenshot curtains (no `CurtainActivity`).

When adding a dialog inside any Activity or Fragment, always use `alertDialogBuilder()` (backed by `BaseActivity.themedDialogContext()` wrapping the Activity directly with `ContextThemeWrapper`) so `WindowManager` retains the Activity window token across Android 9-14 and prevents `BadTokenException`.

## 4. Localization (English & Simplified Chinese)

- Default fallback resources: `res/values/strings.xml` (English).
- Simplified Chinese resources: `res/values-zh/strings.xml`.
- In-app override: `UiPrefs.language()` (`system` / `en` / `zh`), applied in `BaseActivity.attachBaseContext()` via `HaosApp.wrapContext()` and reflected in notifications and non-Activity helpers via `HaosApp.str(resId, fallback, *args)` (which cleanly falls back to English strings during pure JVM unit tests).
- Never branch business logic on localized UI labels; use enum states (`StatusPhase.Kind`, `SetupStateStore.Health`, `TransportMode`).

## 5. Adaptive Launcher Icon

- `res/mipmap-anydpi-v26/ic_launcher.xml` and `ic_launcher_round.xml` define a 108dp `<adaptive-icon>` with:
  - `res/drawable/ic_launcher_background.xml` (ocean-cyan linear gradient + subtle radial depth highlight)
  - `res/drawable/ic_launcher_foreground.xml` (smart-home silhouette with inner console `>_` prompt strictly inside the 66dp safe zone)
  - `res/drawable/ic_launcher_monochrome.xml` (single-color layer for Android 13+ Material You themed icons)

## 6. Overview, Logs & Performance Monitor Invariants

- **Cold-start Setup Banner**: Rendered pinned above the reorderable `llDashboardCards` container in `DashboardFragment`. Dismissible for the current process session (`SetupStateStore.bannerDismissedThisSession`); automatically reappears on the next cold start while HAOS remains unconfigured.
- **Performance Monitor (`PerfChartView`)**: Dark-canvas (`#0F172A`) telemetry plots with real relative-time X-axis labels (`Now`, `-30s`, `-1m`, ...), configurable grid spacing (`10s` / `30s` / `1m` / `2m`), auto-zoomed Y-axis, and hollow data vertices. Eight toggleable monitor items are configured in `AppearanceActivity`, whose sub-panel collapses automatically when the Performance Monitor card is hidden.
- **Logs Anti-Jump Buffer (`LogViewBuffer`)**: 5-layer anti-jump design (zero-delta short-circuit, `Editable.append`, head-trim pixel compensation, focus isolation, touch guard). Screen-only Clear keeps the current byte offset and never modifies host log files.

## 7. Building & Testing

```bash
cd app

# Android JVM unit tests
./gradlew testDebugUnitTest

# Debug and Release APKs (R8 minification + syncTermuxAssets)
./gradlew assembleDebug assembleRelease
```

For signing Release APKs via GitHub Actions or local environment variables, provide `RELEASE_KEYSTORE_PATH` (or `RELEASE_KEYSTORE_BASE64` in GitHub Secrets), `RELEASE_KEYSTORE_PASSWORD`, `RELEASE_KEY_ALIAS`, and `RELEASE_KEY_PASSWORD`.

For the full Chinese frontend guide, see [docs/zh/FRONTEND_MAINTENANCE.md](../zh/FRONTEND_MAINTENANCE.md).
