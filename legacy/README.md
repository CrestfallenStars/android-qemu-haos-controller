# Legacy Archive

This directory preserves historical scripts, probes, and design notes from earlier development phases (`v0.4.3` - `v0.6.1`). None of the files here are called by the current Android app, Termux runtime, or test suite, but they are kept in the repository for reference and traceability.

## Contents

- `scripts/`: Standalone QEMU launch template (`start_haos_generic.sh`) and pre-1.0 diagnostic/probe scripts (`_probe_*.sh`, `_mdns_*.ps1`, `_test_*.sh`, etc.) superseded by `termux/haosctl`, `termux/haosctl_install.py`, and `tests/test_backend.py`.
- `reference/`: Early `v0.4.3` - `v0.6.1` reference prototypes (`hk_mdns.c`, helper scripts, and early config samples).
- `docs/`: Pre-1.0 historical documentation from `v0.6.1`, including `TUTORIAL.md`, `APP_SPEC.md`, `CURRENT_STATE.md`, `ENVIRONMENT_FACTS.md`, `HANDOFF.md`, `PROGRESS.md`, and the original `README.md`.
