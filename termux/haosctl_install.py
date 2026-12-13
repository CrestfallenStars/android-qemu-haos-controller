#!/usr/bin/env python3
"""haosctl_install.py - Resumable, safety-hardened S0-S7 installation engine for HAOS on Termux+QEMU.

Subcommands:
  preflight [--json]
  start [--mirror <url>] [--image-url <url> | --image-file <path>]
        [--mem-mb <N>] [--swap-mb <N>]
        [--existing-policy <takeover|scripts_only|backup_reinstall>]
        [--resume] [--no-boot]
  status [--json]
  logs <offset> <lines>
  cancel
  _worker <job_id>          (internal background entrypoint)
"""
import argparse
import hashlib
import json
import os
import platform
import re
import shutil
import signal
import socket
import struct
import subprocess
import sys
import tempfile
import time
import urllib.error
import urllib.parse
import urllib.request

STAGE_IDS = [
    "S0_PREFLIGHT",
    "S1_BOOTSTRAP",
    "S2_PACKAGES",
    "S3_BUILD_MDNS",
    "S4_ACQUIRE_IMAGE",
    "S5_PREPARE_IMAGE",
    "S6_CONFIGURE",
    "S7_FIRST_BOOT",
]

REQUIRED_PACKAGES = [
    "qemu-system-aarch64-headless",
    "qemu-utils",
    "mtools",
    "tmux",
    "curl",
    "net-tools",
    "python",
    "clang",
    "xz-utils",
    "openssh",
]

CMDLINE_TEXT = (
    "console=ttyAMA0 systemd.log_color=0 systemd.show_status=1 "
    "systemd.log_target=console systemd.journald.forward_to_console=1 nokaslr"
)

DEFAULT_RELEASES_API = "https://api.github.com/repos/home-assistant/operating-system/releases?per_page=15"
DEFAULT_LATEST_URL = "https://github.com/home-assistant/operating-system/releases/latest"
FALLBACK_TERMUX_MIRRORS = (
    "https://packages.termux.dev/apt/termux-main",
    "https://mirrors.tuna.tsinghua.edu.cn/termux/apt/termux-main",
    "https://mirrors.ustc.edu.cn/termux/apt/termux-main",
)
REJECTED_IMAGE_PATTERNS = (
    "x86_64", "amd64", "x64", "haos_ova", "_ova-", ".ova",
    "rpi3", "rpi4", "rpi5", "yellow", "green", "odroid", "tinker", "khadas",
    ".vdi", ".vmdk", ".vhdx", ".raucb",
)

MIN_DISK_HARD_MB = int(os.environ.get("HAOSCTL_INSTALL_MIN_DISK_MB", "10240"))
MIN_DISK_REC_MB = int(os.environ.get("HAOSCTL_INSTALL_REC_DISK_MB", "16384"))
CONVERT_DISK_MIN_MB = int(os.environ.get("HAOSCTL_INSTALL_CONVERT_MIN_MB", "2048"))


def get_env_paths():
    home = os.environ.get("HAOSCTL_HOME") or os.environ.get("HOME") or "/data/data/com.termux/files/home"
    prefix = os.environ.get("HAOSCTL_PREFIX") or os.environ.get("PREFIX") or "/data/data/com.termux/files/usr"
    h = os.environ.get("HAOSCTL_DIR") or os.path.join(home, "haos")
    work = os.path.join(h, "work")
    os.makedirs(work, exist_ok=True)
    return {
        "home": home,
        "prefix": prefix,
        "h": h,
        "work": work,
        "downloads": os.path.join(h, "downloads"),
        "state_file": os.path.join(work, "install_state.json"),
        "log_file": os.path.join(work, "install.log"),
        "pid_file": os.path.join(work, "install.pid"),
        "cancel_file": os.path.join(work, "install.cancel"),
        "haosctl": os.path.join(h, "haosctl"),
        "cfg_py": os.environ.get("HAOSCTL_CFG_PY") or os.path.join(h, "haosctl_cfg.py"),
        "cfg_json": os.environ.get("HAOSCTL_CONFIG") or os.path.join(h, "app.config.json"),
        "img": os.path.join(h, "haos.img"),
        "mdns_c": os.path.join(h, "hk_mdns.c"),
        "mdns_bin": os.path.join(h, "hk_mdns"),
        "mdns_svc": os.path.join(h, "hk_mdns.services.txt"),
        "mdns_sha": os.path.join(work, ".hk_mdns.c.sha256"),
        "efi_code": os.path.join(h, "efi_code.img"),
        "efi_vars": os.path.join(h, "efi_vars.img"),
    }


def detect_mode():
    env_mode = os.environ.get("HAOSCTL_MODE", "").strip()
    if env_mode in ("root", "termux_non_root"):
        return env_mode
    return "root" if os.geteuid() == 0 else "termux_non_root"


def read_mem_total_mb():
    override = os.environ.get("HAOSCTL_FAKE_MEM_TOTAL_MB")
    if override and override.isdigit():
        return int(override)
    try:
        with open("/proc/meminfo", "r", encoding="utf-8", errors="ignore") as f:
            for line in f:
                if line.startswith("MemTotal:"):
                    kb = int(line.split()[1])
                    return kb // 1024
    except OSError:
        pass
    return 0


def read_disk_free_mb(path):
    override = os.environ.get("HAOSCTL_FAKE_DISK_FREE_MB")
    if override and override.isdigit():
        return int(override)
    for target in ("/data", path, "/"):
        if os.path.exists(target):
            try:
                st = os.statvfs(target)
                return (st.f_bavail * st.f_frsize) // (1024 * 1024)
            except OSError:
                continue
    return 0


def read_android_sdk():
    override = os.environ.get("HAOSCTL_FAKE_SDK")
    if override and override.isdigit():
        return int(override)
    try:
        r = subprocess.run(["getprop", "ro.build.version.sdk"], stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, timeout=3)
        s = r.stdout.decode("utf-8", "ignore").strip()
        if s.isdigit():
            return int(s)
    except Exception:
        pass
    return 0


def read_arch():
    return os.environ.get("HAOSCTL_FAKE_ARCH") or platform.machine() or "unknown"


def recommend_memory_and_swap(mem_total_mb, mode):
    """Recommend QEMU memory_mb and swap_mb adaptively by host RAM and privilege mode."""
    is_root = (mode == "root")
    if mem_total_mb <= 0:
        return 2048, (2048 if is_root else 0)
    if mem_total_mb <= 3600:
        return 1536, (2048 if is_root else 0)
    if mem_total_mb <= 5400:
        return 2048, (2048 if is_root else 0)
    if mem_total_mb < 9000:
        return 2560, (2048 if is_root else 0)
    return 3072, (2048 if is_root else 0)


def recommend_tcg_accel(mem_total_mb):
    """Adapt TCG translation-block cache size so 3-4 GB devices do not OOM on a 512 MB TB buffer."""
    tb = 256 if (0 < mem_total_mb <= 4400) else 512
    return f"tcg,thread=single,tb-size={tb}"


def probe_supported_qemu_cpu(qemu_bin=None):
    """Probe `qemu-system-aarch64 -cpu help` and choose the safest supported ARM64 CPU model."""
    exe = qemu_bin or shutil.which("qemu-system-aarch64")
    if not exe:
        return "cortex-a76"
    try:
        r = subprocess.run([exe, "-cpu", "help"], stdout=subprocess.PIPE, stderr=subprocess.STDOUT, timeout=8)
        if r.returncode == 0:
            txt = r.stdout.decode("utf-8", "ignore").lower()
            for model in ("cortex-a76", "cortex-a72", "cortex-a57", "cortex-a53", "max"):
                if re.search(rf"(?:^|\s){re.escape(model)}(?:\s|$)", txt):
                    return model
    except Exception:
        pass
    return "cortex-a76"


def pick_free_loopback_port(preferred=4444, end=4460):
    """Pick an unused 127.0.0.1 TCP port for QEMU HMP monitor to avoid conflicts with other apps."""
    for port in range(preferred, end + 1):
        s = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
        try:
            s.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
            s.bind(("127.0.0.1", port))
            return port
        except OSError:
            continue
        finally:
            try:
                s.close()
            except OSError:
                pass
    return preferred


def find_edk2_firmware(prefix):
    """Locate aarch64 UEFI code/vars firmware across varying Termux / QEMU package layouts."""
    search_dirs = (
        os.path.join(prefix, "share", "qemu"),
        os.path.join(prefix, "share", "AAVMF"),
        os.path.join(prefix, "share", "edk2", "aarch64"),
    )
    code_names = ("edk2-aarch64-code.fd", "QEMU_EFI.fd", "AAVMF_CODE.fd", "QEMU_EFI-pflash.raw")
    vars_names = ("edk2-aarch64-vars.fd", "AAVMF_VARS.fd", "vars-template-pflash.raw")
    found_code = None
    found_vars = None
    for d in search_dirs:
        if not os.path.isdir(d):
            continue
        if not found_code:
            for nm in code_names:
                cand = os.path.join(d, nm)
                if os.path.isfile(cand):
                    found_code = cand
                    break
        if not found_vars:
            for nm in vars_names:
                cand = os.path.join(d, nm)
                if os.path.isfile(cand):
                    found_vars = cand
                    break
    return found_code, found_vars


def detect_efi_partition_offset(raw_img_path):
    """Parse GPT partition table in pure Python to find the EFI System Partition byte offset.

    Falls back to standard HAOS offset 1048576 (LBA 2048 * 512) if GPT is absent or non-standard.
    """
    ESP_GUID = bytes.fromhex("28732ac11ff8d211ba4b00a0c93ec93b")
    try:
        with open(raw_img_path, "rb") as f:
            f.seek(512)
            hdr = f.read(92)
            if len(hdr) < 92 or hdr[:8] != b"EFI PART":
                return 1048576
            part_lba = struct.unpack("<Q", hdr[72:80])[0]
            num_entries = struct.unpack("<I", hdr[80:84])[0]
            entry_size = struct.unpack("<I", hdr[84:88])[0]
            if entry_size < 128 or num_entries <= 0 or num_entries > 128:
                return 1048576
            f.seek(part_lba * 512)
            first_valid = None
            for _ in range(num_entries):
                ent = f.read(entry_size)
                if len(ent) < 128:
                    break
                type_guid = ent[:16]
                if type_guid == b"\x00" * 16:
                    continue
                first_lba = struct.unpack("<Q", ent[32:40])[0]
                if first_lba <= 0:
                    continue
                if first_valid is None:
                    first_valid = first_lba * 512
                if type_guid == ESP_GUID:
                    return first_lba * 512
            if first_valid:
                return first_valid
    except OSError:
        pass
    return 1048576


def parse_release_tag_from_url(url):
    """Extract version tag from a GitHub /releases/tag/<ver> redirect URL."""
    m = re.search(r"/releases/tag/([^/?#]+)", url or "")
    return m.group(1).strip() if m else ""


def fix_termux_ownership(paths, extra_dirs=()):
    """When running as root (uid=0), restore Termux UID/GID on files we touched so Termux pkg/apt/sshd never break."""
    if os.geteuid() != 0:
        return
    try:
        st_home = os.stat(paths["home"])
        uid, gid = st_home.st_uid, st_home.st_gid
        if uid == 0:
            return
    except OSError:
        return
    targets = [paths["h"]] + list(extra_dirs)
    for root_dir in targets:
        if not root_dir or not os.path.exists(root_dir):
            continue
        try:
            os.chown(root_dir, uid, gid)
        except OSError:
            pass
        if os.path.isdir(root_dir):
            for dp, dns, fns in os.walk(root_dir):
                for name in dns + fns:
                    fp = os.path.join(dp, name)
                    try:
                        if not os.path.islink(fp):
                            os.chown(fp, uid, gid)
                    except OSError:
                        pass


def sha256_file(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        while True:
            chunk = f.read(65536)
            if not chunk:
                break
            h.update(chunk)
    return h.hexdigest()


def atomic_write_json(path, data):
    d = os.path.dirname(path) or "."
    os.makedirs(d, exist_ok=True)
    fd, tmp = tempfile.mkstemp(prefix=".install_state.", dir=d)
    try:
        with os.fdopen(fd, "w", encoding="utf-8") as f:
            json.dump(data, f, indent=2, ensure_ascii=False)
            f.write("\n")
            f.flush()
            os.fsync(f.fileno())
        os.replace(tmp, path)
    except Exception:
        try:
            os.unlink(tmp)
        except OSError:
            pass
        raise


def load_state(paths):
    if not os.path.isfile(paths["state_file"]):
        return None
    try:
        with open(paths["state_file"], "r", encoding="utf-8") as f:
            return json.load(f)
    except Exception:
        return None


def default_stages():
    return [{"id": sid, "status": "pending", "progress_pct": 0, "message": ""} for sid in STAGE_IDS]


def is_pid_alive(pid):
    if not isinstance(pid, int) or pid <= 1:
        return False
    try:
        os.kill(pid, 0)
        return True
    except OSError:
        return False


def get_running_worker_pid(paths):
    if not os.path.isfile(paths["pid_file"]):
        return 0
    try:
        pid = int(open(paths["pid_file"], "r", encoding="utf-8").read().strip())
        if is_pid_alive(pid):
            return pid
    except Exception:
        pass
    return 0


def validate_image_name(name_or_url):
    """Reject x86_64 / OVA / non-generic-aarch64 images early by name."""
    low = (name_or_url or "").lower()
    base = os.path.basename(urllib.parse.urlparse(low).path) or low
    for pat in REJECTED_IMAGE_PATTERNS:
        if pat in base:
            return False, f"检测到不兼容镜像（匹配 '{pat}'）：仅支持 aarch64 通用镜像（haos_generic-aarch64-*.qcow2.xz / .img.xz / .qcow2 / .img）"
    valid_exts = (".qcow2.xz", ".img.xz", ".raw.xz", ".qcow2", ".img", ".raw")
    if base and not any(base.endswith(ext) for ext in valid_exts):
        return False, f"不支持的镜像格式 '{base}'（需 .qcow2.xz / .img.xz / .qcow2 / .img）"
    return True, ""


def validate_image_magic(file_path):
    """Inspect leading bytes to catch HTML error pages, empty files, or wrong formats."""
    if not os.path.isfile(file_path):
        return False, "镜像文件不存在"
    size = os.path.getsize(file_path)
    if size < 512:
        return False, f"镜像文件过小（{size} 字节），可能下载失败或为空"
    with open(file_path, "rb") as f:
        head = f.read(512)
    head_l = head.lstrip().lower()
    if head_l.startswith((b"<!doctype", b"<html", b"<?xml", b"<head", b"404 ", b"error ")):
        return False, "下载到的文件是 HTML/错误页而非 HAOS 镜像（请检查下载链接或镜像源）"
    low = file_path.lower()
    if low.endswith(".part"):
        low = low[:-5]
    if low.endswith(".xz"):
        if not head.startswith(b"\xfd7zXZ\x00"):
            return False, "文件扩展名为 .xz 但文件头不是合法 XZ 压缩包"
    elif low.endswith(".qcow2"):
        if not head.startswith(b"QFI\xfb"):
            return False, "文件扩展名为 .qcow2 但文件头不是合法 QCOW2 镜像"
    return True, ""


def select_haos_asset_from_releases(releases):
    """Select newest stable generic-aarch64 .qcow2.xz (preferred) or .img.xz across recent releases.

    HAOS occasionally publishes hardware-specific hotfix releases (e.g., 18.5 RPi-only)
    that omit generic-aarch64 assets; scanning recent stable releases avoids breaking install.
    """
    candidates = [r for r in releases if isinstance(r, dict) and not r.get("draft") and not r.get("prerelease")]
    for rel in candidates:
        assets = rel.get("assets") or []
        qcow2_xz = None
        img_xz = None
        for a in assets:
            name = str(a.get("name") or "")
            low = name.lower()
            if "generic-aarch64" not in low:
                continue
            if low.endswith(".qcow2.xz") and qcow2_xz is None:
                qcow2_xz = a
            elif low.endswith(".img.xz") and img_xz is None:
                img_xz = a
        chosen = qcow2_xz or img_xz
        if chosen:
            return {
                "tag": rel.get("tag_name", ""),
                "name": chosen.get("name", ""),
                "size": int(chosen.get("size") or 0),
                "url": chosen.get("browser_download_url", ""),
            }
    return None


def apply_mirror_url(url, mirror):
    if not mirror:
        return url
    mirror = mirror.strip()
    if not mirror:
        return url
    if "{url}" in mirror:
        return mirror.replace("{url}", url)
    if not mirror.endswith("/"):
        mirror += "/"
    if url.startswith("https://github.com/") or url.startswith("http://github.com/"):
        return mirror + url
    return url


def resolve_existing_image(paths):
    """Detect an existing HAOS image from app.config.json, haos.img, or legacy haos_fresh.img."""
    candidates = []
    cfg_path = paths.get("cfg_json")
    if cfg_path and os.path.isfile(cfg_path):
        try:
            with open(cfg_path, "r", encoding="utf-8") as f:
                cfg = json.load(f)
            cfg_img = cfg.get("image")
            if isinstance(cfg_img, str) and cfg_img.startswith("/"):
                candidates.append(cfg_img)
        except Exception:
            pass
    candidates.append(paths["img"])
    candidates.append(os.path.join(paths["h"], "haos_fresh.img"))
    for p in candidates:
        if p and os.path.isfile(p):
            return p
    return None


def run_preflight(paths):
    arch = read_arch()
    sdk = read_android_sdk()
    mode = detect_mode()
    mem_mb = read_mem_total_mb()
    disk_mb = read_disk_free_mb(paths["h"])
    existing_img = resolve_existing_image(paths)
    img_exists = existing_img is not None
    active_img = existing_img or paths["img"]
    if img_exists:
        st_img = os.stat(active_img)
        alloc_mb = (getattr(st_img, "st_blocks", 0) * 512) // (1024 * 1024)
        img_mb = alloc_mb if alloc_mb > 0 else (st_img.st_size // (1024 * 1024))
    else:
        img_mb = 0
    cfg_exists = os.path.isfile(paths["cfg_json"])
    prefix_ok = os.path.isdir(paths["prefix"])

    checks = []
    ready = True

    # 1. CPU arch
    if arch in ("aarch64", "arm64"):
        checks.append({
            "id": "arch",
            "title": "CPU 架构",
            "status": "pass",
            "detail": f"{arch}（支持 QEMU aarch64）",
            "fix_hint": "",
        })
    else:
        ready = False
        checks.append({
            "id": "arch",
            "title": "CPU 架构",
            "status": "fail",
            "detail": f"检测到 {arch}，仅支持 64 位 ARM (aarch64)",
            "fix_hint": "请在 arm64 / aarch64 Android 设备上运行",
        })

    # 2. Android SDK
    if sdk == 0:
        checks.append({
            "id": "sdk",
            "title": "Android 版本",
            "status": "warn",
            "detail": "未检测到 Android SDK 版本（非 Android 主机或受限环境）",
            "fix_hint": "",
        })
    elif sdk >= 28:
        note = f"Android API {sdk}"
        if sdk >= 31 and mode != "root":
            if sdk >= 34:
                hint = "Android 14+ 建议在「开发者选项 → 停用子进程限制」手动开启，避免 QEMU 被系统杀掉"
            else:
                hint = "Android 12–13 非 Root 若后台被杀，建议通过电脑 ADB 执行一次解除幽灵进程限制"
            checks.append({"id": "sdk", "title": "Android 版本", "status": "warn", "detail": note, "fix_hint": hint})
        else:
            checks.append({"id": "sdk", "title": "Android 版本", "status": "pass", "detail": note, "fix_hint": ""})
    else:
        ready = False
        checks.append({
            "id": "sdk",
            "title": "Android 版本",
            "status": "fail",
            "detail": f"API {sdk} < 28",
            "fix_hint": "需要 Android 9 (API 28) 及以上版本",
        })

    # 3. Privilege mode
    if mode == "root":
        checks.append({
            "id": "mode",
            "title": "权限模式",
            "status": "pass",
            "detail": "Root 模式（完整能力：Swap、OOM 保护、一键解除子进程限制）",
            "fix_hint": "",
        })
    else:
        checks.append({
            "id": "mode",
            "title": "权限模式",
            "status": "warn",
            "detail": "非 Root 模式（Termux 桥接；Swap / OOM 保护 / 一键子进程限制自动降级）",
            "fix_hint": "非 Root 模式要求物理内存 ≥ 6 GB，并在 Termux 中保持电池白名单与唤醒锁",
        })

    # 4. Termux environment
    if prefix_ok:
        checks.append({
            "id": "termux",
            "title": "Termux 环境",
            "status": "pass",
            "detail": f"已就绪（{paths['prefix']}；请确保来自 F-Droid 或 GitHub Releases）",
            "fix_hint": "",
        })
    else:
        ready = False
        checks.append({
            "id": "termux",
            "title": "Termux 环境",
            "status": "fail",
            "detail": f"未找到 Termux PREFIX（{paths['prefix']}）",
            "fix_hint": "请从 F-Droid 或 GitHub Releases 安装 Termux 并至少打开一次完成初始化",
        })

    # 5. RAM check
    if mode != "root":
        if mem_mb >= 5600:
            checks.append({"id": "memory", "title": "物理内存", "status": "pass", "detail": f"{mem_mb} MB（满足非 Root ≥ 6 GB 推荐）", "fix_hint": ""})
        elif mem_mb >= 3500:
            checks.append({
                "id": "memory",
                "title": "物理内存",
                "status": "warn",
                "detail": f"{mem_mb} MB（非 Root 无 Swap，内存 < 6 GB 极易 OOM）",
                "fix_hint": "建议在 ≥ 6 GB 内存设备使用非 Root 模式，或授予 Root 以启用 2 GB Swap",
            })
        else:
            ready = False
            checks.append({
                "id": "memory",
                "title": "物理内存",
                "status": "fail",
                "detail": f"{mem_mb} MB（非 Root 模式内存严重不足）",
                "fix_hint": "物理内存过低且无法创建 Swap，无法稳定运行 HAOS",
            })
    else:
        if mem_mb >= 3500:
            checks.append({"id": "memory", "title": "物理内存", "status": "pass", "detail": f"{mem_mb} MB（配合 Swap 可稳定运行）", "fix_hint": ""})
        else:
            checks.append({
                "id": "memory",
                "title": "物理内存",
                "status": "warn",
                "detail": f"{mem_mb} MB（偏小，将自动配置 1536 MB + 2048 MB Swap）",
                "fix_hint": "尽量减少同时运行的 Add-on 数量",
            })

    # 6. Disk free space
    if disk_mb >= MIN_DISK_REC_MB:
        checks.append({
            "id": "disk",
            "title": "存储剩余空间",
            "status": "pass",
            "detail": f"{disk_mb} MB 可用（推荐 ≥ {MIN_DISK_REC_MB} MB）",
            "fix_hint": "",
        })
    elif disk_mb >= MIN_DISK_HARD_MB:
        checks.append({
            "id": "disk",
            "title": "存储剩余空间",
            "status": "warn",
            "detail": f"{disk_mb} MB 可用（高于 {MIN_DISK_HARD_MB} MB 硬门槛，但低于 {MIN_DISK_REC_MB} MB 推荐值）",
            "fix_hint": "HAOS 完整运行后实际占用约 9–12 GB，建议清理空间至 ≥ 16 GB",
        })
    elif img_exists and disk_mb >= 1536:
        checks.append({
            "id": "disk",
            "title": "存储剩余空间",
            "status": "warn",
            "detail": f"剩余 {disk_mb} MB（可接管现有环境继续运行；如需重新下载镜像需 ≥ {MIN_DISK_HARD_MB} MB）",
            "fix_hint": "如需备份重装请先清理空间；直接接管现有镜像无需额外大空间",
        })
    else:
        ready = False
        checks.append({
            "id": "disk",
            "title": "存储剩余空间",
            "status": "fail",
            "detail": f"仅剩 {disk_mb} MB（低于最低要求 {MIN_DISK_HARD_MB} MB）",
            "fix_hint": f"请至少释放至 {MIN_DISK_HARD_MB} MB 以上可用存储空间后再安装",
        })

    # 7. Existing install check
    if img_exists:
        checks.append({
            "id": "existing",
            "title": "已有安装环境",
            "status": "warn",
            "detail": f"检测到已有镜像 {active_img}（约 {img_mb} MB），不会静默覆盖",
            "fix_hint": "请选择：接管现有环境（takeover）、仅更新脚本（scripts_only）或备份旧镜像后重装（backup_reinstall）",
        })
    else:
        checks.append({
            "id": "existing",
            "title": "已有安装环境",
            "status": "pass",
            "detail": "全新安装环境",
            "fix_hint": "",
        })

    rec_mem, rec_swap = recommend_memory_and_swap(mem_mb, mode)
    return {
        "ok": True,
        "ready": ready,
        "existing_install": img_exists,
        "existing_detail": {
            "image_exists": img_exists,
            "image_path": active_img,
            "image_mb": img_mb,
            "config_exists": cfg_exists,
        },
        "mode": mode,
        "recommended": {
            "memory_mb": rec_mem,
            "swap_mb": rec_swap,
        },
        "checks": checks,
    }


class InstallRunner:
    def __init__(self, paths, state):
        self.paths = paths
        self.state = state
        self.log_fp = open(paths["log_file"], "a", encoding="utf-8", buffering=1)

    def close(self):
        try:
            self.log_fp.close()
        except Exception:
            pass

    def log(self, msg):
        ts = time.strftime("%Y-%m-%d %H:%M:%S")
        line = f"[{ts}] {msg}\n"
        self.log_fp.write(line)
        self.log_fp.flush()

    def save(self):
        self.state["updated_at"] = int(time.time())
        atomic_write_json(self.paths["state_file"], self.state)

    def check_cancelled(self):
        if os.path.exists(self.paths["cancel_file"]):
            raise CancelledError("安装已被用户取消")

    def stage_obj(self, sid):
        for st in self.state["stages"]:
            if st["id"] == sid:
                return st
        st = {"id": sid, "status": "pending", "progress_pct": 0, "message": ""}
        self.state["stages"].append(st)
        return st

    def set_stage(self, sid, status, pct=None, message=None):
        st = self.stage_obj(sid)
        st["status"] = status
        if pct is not None:
            st["progress_pct"] = max(0, min(100, int(pct)))
        if message is not None:
            st["message"] = message
        self.state["current_stage"] = sid
        self.save()

    def run_cmd_logged(self, cmd, cwd=None, env=None, timeout=None, check=True):
        self.check_cancelled()
        self.log("$ " + " ".join(cmd))
        merged = os.environ.copy()
        if env:
            merged.update(env)
        p = subprocess.Popen(
            cmd,
            cwd=cwd,
            env=merged,
            stdout=subprocess.PIPE,
            stderr=subprocess.STDOUT,
            stdin=subprocess.DEVNULL,
        )
        t0 = time.time()
        out_lines = []
        assert p.stdout is not None
        for raw in iter(p.stdout.readline, b""):
            line = raw.decode("utf-8", "replace")
            self.log_fp.write(line)
            self.log_fp.flush()
            out_lines.append(line)
            if os.path.exists(self.paths["cancel_file"]):
                p.terminate()
                try:
                    p.wait(timeout=3)
                except subprocess.TimeoutExpired:
                    p.kill()
                raise CancelledError("安装已被用户取消")
            if timeout and (time.time() - t0) > timeout:
                p.terminate()
                try:
                    p.wait(timeout=3)
                except subprocess.TimeoutExpired:
                    p.kill()
                raise InstallError(f"命令执行超时 ({timeout}s): {' '.join(cmd[:3])}")
        rc = p.wait()
        out_str = "".join(out_lines)
        if check and rc != 0:
            tail = out_str.strip().splitlines()[-3:]
            detail = " | ".join(tail) if tail else f"exit={rc}"
            raise InstallError(f"命令失败 (rc={rc}): {cmd[0]} — {detail}")
        return rc, out_str

    def s0_preflight(self):
        self.set_stage("S0_PREFLIGHT", "running", 10, "正在执行环境预检…")
        pf = run_preflight(self.paths)
        self.state["preflight"] = pf
        if not pf["ready"]:
            fails = [c["title"] + ": " + c["detail"] for c in pf["checks"] if c["status"] == "fail"]
            raise InstallError("环境预检未通过：" + "；".join(fails))

        policy = self.state.get("options", {}).get("existing_policy", "")
        if pf["existing_install"]:
            if not policy:
                raise InstallError(
                    "检测到已有 haos.img，拒绝静默覆盖。请显式指定 --existing-policy takeover | scripts_only | backup_reinstall"
                )
            if policy == "backup_reinstall":
                self._backup_existing_env()
        self.set_stage("S0_PREFLIGHT", "done", 100, "环境预检通过")

    def _backup_existing_env(self):
        # Refuse if QEMU is currently running on existing image
        r = subprocess.run(
            ["bash", self.paths["haosctl"], "status", "--json"],
            stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, timeout=15,
        )
        if r.returncode == 0:
            try:
                st = json.loads(r.stdout.decode("utf-8", "ignore"))
                if st.get("qemu", {}).get("running"):
                    raise InstallError("QEMU 正在运行，请先停止 HAOS 再执行备份重装")
            except json.JSONDecodeError:
                pass
        ts = time.strftime("%Y%m%d_%H%M%S")
        backup_targets = []
        existing_img = resolve_existing_image(self.paths)
        if existing_img:
            backup_targets.append(existing_img)
        for key in ("img", "efi_vars", "cfg_json"):
            src = self.paths[key]
            if src not in backup_targets:
                backup_targets.append(src)
        for src in backup_targets:
            if os.path.isfile(src):
                dst = f"{src}.bak.{ts}"
                self.log(f"备份旧文件: {src} -> {dst}")
                os.replace(src, dst)

    def s1_bootstrap(self):
        self.set_stage("S1_BOOTSTRAP", "running", 20, "检查并就绪控制脚本…")
        missing = []
        for req in ("haosctl", "haosctl_cfg.py"):
            fp = os.path.join(self.paths["h"], req)
            if not os.path.isfile(fp):
                missing.append(req)
            else:
                try:
                    os.chmod(fp, 0o755)
                except OSError:
                    pass
        if missing:
            raise InstallError("缺少控制脚本：" + ", ".join(missing) + "（请通过 App 启动安装或手动部署到 $H）")
        self.set_stage("S1_BOOTSTRAP", "done", 100, "控制脚本校验完成")

    def _packages_ready(self):
        needed_bins = ["qemu-system-aarch64", "qemu-img", "mtype", "mcopy", "tmux", "curl", "python3", "clang", "xz", "sshd"]
        for b in needed_bins:
            if not shutil.which(b):
                return False, f"missing {b}"
        # Verify dynamic linking (catches OpenSSL/libcurl mismatch on fresh Termux!)
        for bin_chk in ("qemu-system-aarch64", "qemu-img"):
            try:
                r = subprocess.run([bin_chk, "--version"], stdout=subprocess.DEVNULL, stderr=subprocess.PIPE, timeout=10)
                if r.returncode != 0:
                    return False, f"{bin_chk} link error: {r.stderr.decode('utf-8', 'ignore').strip()[:120]}"
            except Exception as e:
                return False, str(e)
        edk2, _ = find_edk2_firmware(self.paths["prefix"])
        if not edk2:
            return False, f"missing UEFI firmware (edk2-aarch64-code.fd) under {self.paths['prefix']}/share"
        return True, "ok"

    def s2_packages(self):
        if os.environ.get("HAOSCTL_INSTALL_SKIP_PACKAGES") == "1":
            self.set_stage("S2_PACKAGES", "done", 100, "已跳过依赖安装（测试模式）")
            return
        self.set_stage("S2_PACKAGES", "running", 10, "检查 Termux 依赖包…")
        ok, reason = self._packages_ready()
        if ok:
            self.log("所有 Termux 依赖已就绪且通过动态链接校验，跳过 apt 安装")
            self.set_stage("S2_PACKAGES", "done", 100, "依赖包已全部就绪（跳过安装）")
            return
        self.log(f"需要安装/修复依赖：{reason}")
        apt = shutil.which("apt-get") or shutil.which("pkg")
        if not apt:
            raise InstallError("未找到 apt-get / pkg，无法自动安装依赖")

        env = {"DEBIAN_FRONTEND": "noninteractive"}
        dpkg_opts = ["-o", "Dpkg::Options::=--force-confdef", "-o", "Dpkg::Options::=--force-confold"]
        sources_list = os.path.join(self.paths["prefix"], "etc", "apt", "sources.list")

        def switch_apt_mirror(repo_url):
            if not os.path.isfile(sources_list):
                return False
            bak = sources_list + ".haos.bak"
            if not os.path.isfile(bak):
                try:
                    shutil.copyfile(sources_list, bak)
                except OSError:
                    pass
            clean = repo_url.rstrip("/")
            with open(sources_list, "w", encoding="utf-8") as sf:
                sf.write(f"deb {clean} stable main\n")
            self.log(f"已切换 Termux APT 镜像源: {clean}")
            return True

        # Auto-heal previously interrupted dpkg / apt state on untested devices
        if shutil.which("dpkg"):
            self.run_cmd_logged(["dpkg", "--configure", "-a"], env=env, timeout=120, check=False)
        self.run_cmd_logged(["apt-get", "-f", "install", "-y"] + dpkg_opts, env=env, timeout=180, check=False)

        # Optional Termux apt mirror switch when --mirror points to an apt repo
        mirror = (self.state.get("options", {}).get("mirror") or "").strip()
        user_set_apt_mirror = False
        if mirror and ("termux" in mirror.lower() or "/apt/" in mirror.lower()):
            user_set_apt_mirror = switch_apt_mirror(mirror)

        def run_apt_retry(label, cmd, timeout_sec):
            last_err = None
            for attempt in range(1, 4):
                try:
                    self.run_cmd_logged(cmd, env=env, timeout=timeout_sec)
                    return
                except CancelledError:
                    raise
                except Exception as e:
                    last_err = e
                    self.log(f"[WARN] {label} 第 {attempt}/3 次失败: {e}")
                    if attempt < 3:
                        time.sleep(3 * attempt)
            raise InstallError(f"{label} 重试 3 次均失败：{last_err}")

        self.set_stage("S2_PACKAGES", "running", 25, "更新软件源索引 (apt-get update)…")
        try:
            run_apt_retry("apt-get update", ["apt-get", "update", "-y"], 180)
        except InstallError as first_err:
            if user_set_apt_mirror:
                raise
            # Automatic APT mirror failover across global & CN mirrors when default CDN is unreachable
            curl = shutil.which("curl")
            switched = False
            for cand in FALLBACK_TERMUX_MIRRORS:
                self.log(f"默认软件源不可达，探测备用源: {cand}")
                reachable = True
                if curl:
                    r_probe = subprocess.run(
                        [curl, "-fsI", "--connect-timeout", "6", "--max-time", "10", f"{cand}/dists/stable/Release"],
                        stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL,
                    )
                    reachable = (r_probe.returncode == 0)
                if reachable and switch_apt_mirror(cand):
                    try:
                        run_apt_retry("apt-get update (备用源)", ["apt-get", "update", "-y"], 180)
                        switched = True
                        break
                    except InstallError:
                        continue
            if not switched:
                raise first_err

        self.set_stage("S2_PACKAGES", "running", 45, "升级基础库 (openssl / curl)…")
        run_apt_retry("apt-get upgrade", ["apt-get", "upgrade", "-y"] + dpkg_opts, 300)
        self.set_stage("S2_PACKAGES", "running", 65, "安装 QEMU / mtools / tmux / clang 等核心依赖…")
        run_apt_retry("apt-get install", ["apt-get", "install", "-y"] + dpkg_opts + REQUIRED_PACKAGES, 600)

        # Preserve Termux UID/GID on apt state dirs when installed via root so Termux `pkg` stays healthy
        fix_termux_ownership(
            self.paths,
            extra_dirs=(
                os.path.join(self.paths["prefix"], "var", "lib", "apt"),
                os.path.join(self.paths["prefix"], "var", "cache", "apt"),
                os.path.join(self.paths["prefix"], "var", "lib", "dpkg"),
            ),
        )

        ok, reason = self._packages_ready()
        if not ok:
            raise InstallError(f"依赖安装完成但校验未通过：{reason}")
        self.set_stage("S2_PACKAGES", "done", 100, "Termux 依赖安装与校验完成")

    def s3_build_mdns(self):
        self.set_stage("S3_BUILD_MDNS", "running", 20, "检查/编译 hk_mdns 局域网广播组件…")
        if not os.path.isfile(self.paths["mdns_svc"]):
            with open(self.paths["mdns_svc"], "w", encoding="utf-8") as f:
                f.write(
                    "# mDNS services advertised on the LAN\n"
                    "_home-assistant._tcp.local.|Home Assistant._home-assistant._tcp.local.|8123|location_name=Home\n"
                )
        if not os.path.isfile(self.paths["mdns_c"]):
            self.set_stage("S3_BUILD_MDNS", "warn", 100, "未找到 hk_mdns.c，跳过 mDNS 编译（不影响 HAOS 主流程）")
            return

        src_sha = sha256_file(self.paths["mdns_c"])
        cached_sha = ""
        if os.path.isfile(self.paths["mdns_sha"]):
            try:
                cached_sha = open(self.paths["mdns_sha"], "r", encoding="utf-8").read().strip()
            except OSError:
                pass

        if cached_sha == src_sha and os.path.isfile(self.paths["mdns_bin"]) and os.access(self.paths["mdns_bin"], os.X_OK):
            r = subprocess.run([self.paths["mdns_bin"], "-C", "-c", self.paths["mdns_svc"]],
                               stdout=subprocess.PIPE, stderr=subprocess.PIPE, timeout=10)
            if r.returncode == 0:
                self.set_stage("S3_BUILD_MDNS", "done", 100, "hk_mdns 源码未变更且校验通过（跳过编译）")
                return

        compiler = shutil.which("clang") or shutil.which("cc") or shutil.which("gcc")
        if not compiler:
            self.set_stage("S3_BUILD_MDNS", "warn", 100, "缺少 C 编译器，跳过 hk_mdns 编译（不影响主流程）")
            return

        tmp_bin = self.paths["mdns_bin"] + ".tmp"
        try:
            self.run_cmd_logged([compiler, "-O2", "-Wall", "-Wextra", "-Wshadow", "-o", tmp_bin, self.paths["mdns_c"]], timeout=60)
            os.chmod(tmp_bin, 0o755)
            os.replace(tmp_bin, self.paths["mdns_bin"])
            with open(self.paths["mdns_sha"], "w", encoding="utf-8") as f:
                f.write(src_sha + "\n")
            self.run_cmd_logged([self.paths["mdns_bin"], "-C", "-c", self.paths["mdns_svc"]], timeout=10)
            self.set_stage("S3_BUILD_MDNS", "done", 100, "hk_mdns 编译与服务表校验通过")
        except CancelledError:
            if os.path.exists(tmp_bin):
                os.unlink(tmp_bin)
            raise
        except Exception as e:
            if os.path.exists(tmp_bin):
                try:
                    os.unlink(tmp_bin)
                except OSError:
                    pass
            self.log(f"[WARN] hk_mdns 编译/校验失败（不阻断主流程）: {e}")
            self.set_stage("S3_BUILD_MDNS", "warn", 100, f"hk_mdns 编译告警（不影响主流程）：{e}")

    def _resolve_online_image(self):
        opts = self.state.get("options", {})
        custom_url = (opts.get("image_url") or "").strip()
        mirror = (opts.get("mirror") or "").strip()
        if custom_url:
            ok, reason = validate_image_name(custom_url)
            if not ok:
                raise InstallError(reason)
            fname = os.path.basename(urllib.parse.urlparse(custom_url).path) or "haos_custom.qcow2.xz"
            return {"tag": "custom", "name": fname, "size": 0, "url": apply_mirror_url(custom_url, mirror)}

        api_url = os.environ.get("HAOSCTL_RELEASES_API", DEFAULT_RELEASES_API)
        self.log(f"查询 HAOS GitHub Releases: {api_url}")
        req = urllib.request.Request(api_url, headers={"User-Agent": "haosctl-installer/3.1"})
        api_err = None
        try:
            with urllib.request.urlopen(req, timeout=20) as resp:
                releases = json.loads(resp.read().decode("utf-8"))
            asset = select_haos_asset_from_releases(releases)
            if asset and asset.get("url"):
                asset["url"] = apply_mirror_url(asset["url"], mirror)
                return asset
        except Exception as e:
            api_err = e
            self.log(f"[WARN] GitHub Releases API 查询失败，尝试 releases/latest 重定向降级: {e}")

        # Fallback: bypass GitHub API 60/hr rate limit via releases/latest redirect (respects --mirror)
        curl = shutil.which("curl")
        if curl:
            probe_url = apply_mirror_url(DEFAULT_LATEST_URL, mirror)
            try:
                r = subprocess.run(
                    [curl, "-fsIL", "--connect-timeout", "15", "--max-time", "25", "-o", os.devnull, "-w", "%{url_effective}", probe_url],
                    stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, timeout=30,
                )
                eff = r.stdout.decode("utf-8", "ignore").strip()
                tag = parse_release_tag_from_url(eff)
                if tag:
                    for ext in (".qcow2.xz", ".img.xz"):
                        fname = f"haos_generic-aarch64-{tag}{ext}"
                        raw_dl = f"https://github.com/home-assistant/operating-system/releases/download/{tag}/{fname}"
                        cand_url = apply_mirror_url(raw_dl, mirror)
                        chk = subprocess.run(
                            [curl, "-fsIL", "--connect-timeout", "12", "--max-time", "20", cand_url],
                            stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, timeout=25,
                        )
                        if chk.returncode == 0:
                            self.log(f"重定向降级解析成功：{fname} ({tag})")
                            return {"tag": tag, "name": fname, "size": 0, "url": cand_url}
            except Exception as e2:
                self.log(f"[WARN] releases/latest 重定向降级失败: {e2}")

        if api_err:
            raise InstallError(f"无法获取 HAOS 最新版本列表（可配置加速镜像源、手动直链或本地镜像导入）：{api_err}")
        raise InstallError("未在最近 HAOS 正式版中找到 generic-aarch64 镜像，请通过 --image-url 手动指定")

    def _download_with_resume(self, url, dst_path, expected_size=0):
        part_path = dst_path + ".part"
        os.makedirs(os.path.dirname(dst_path), exist_ok=True)
        curl = shutil.which("curl")
        if not curl:
            raise InstallError("缺少 curl，无法下载镜像")

        # Probe Content-Length via HEAD if expected_size unknown
        total = int(expected_size or 0)
        if total <= 0:
            try:
                r = subprocess.run([curl, "-fsIL", "--connect-timeout", "15", url],
                                   stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, timeout=20)
                for ln in r.stdout.decode("utf-8", "ignore").splitlines():
                    if ln.lower().startswith("content-length:"):
                        val = ln.split(":", 1)[1].strip()
                        if val.isdigit():
                            total = int(val)
            except Exception:
                pass

        self.state["bytes_total"] = total
        self.state["bytes_done"] = os.path.getsize(part_path) if os.path.isfile(part_path) else 0
        self.save()

        cmd = [
            curl, "-fL", "-C", "-",
            "--retry", "5", "--retry-delay", "2",
            "--connect-timeout", "20",
            "--speed-limit", "10240", "--speed-time", "30",
            "-o", part_path, url,
        ]
        self.log(f"下载镜像 (支持断点续传): {url} -> {part_path}")
        p = subprocess.Popen(cmd, stdout=subprocess.DEVNULL, stderr=subprocess.PIPE, stdin=subprocess.DEVNULL)
        try:
            while p.poll() is None:
                if os.path.exists(self.paths["cancel_file"]):
                    p.terminate()
                    try:
                        p.wait(timeout=3)
                    except subprocess.TimeoutExpired:
                        p.kill()
                    raise CancelledError("下载已被用户取消（保留 .part 以便断点续传）")
                done = os.path.getsize(part_path) if os.path.isfile(part_path) else 0
                self.state["bytes_done"] = done
                pct = int(done * 100 / total) if total > 0 else 50
                pct = max(1, min(95, pct))
                self.set_stage("S4_ACQUIRE_IMAGE", "running", pct, f"下载中 {done // 1048576} / {total // 1048576 if total > 0 else '?'} MB")
                time.sleep(1.0)
            rc = p.wait()
            stderr = (p.stderr.read() if p.stderr else b"").decode("utf-8", "replace").strip()
            if rc != 0:
                raise InstallError(f"镜像下载中断 (curl rc={rc}): {stderr[-200:]}（可直接断点续跑 --resume）")
        finally:
            if p.stderr:
                p.stderr.close()

        ok, reason = validate_image_magic(part_path)
        if not ok:
            try:
                os.unlink(part_path)
            except OSError:
                pass
            raise InstallError(reason)
        if part_path.lower().endswith(".xz") or dst_path.lower().endswith(".xz"):
            self.set_stage("S4_ACQUIRE_IMAGE", "running", 96, "正在校验 .xz 镜像完整性 (xz -t)…")
            rc, _ = self.run_cmd_logged(["xz", "-t", part_path], timeout=300, check=False)
            if rc != 0:
                raise InstallError("下载的 .xz 镜像完整性校验失败（xz -t 报错），请重试下载")

        os.replace(part_path, dst_path)
        final_sz = os.path.getsize(dst_path)
        self.state["bytes_done"] = final_sz
        self.state["bytes_total"] = max(total, final_sz)
        self.save()

    def s4_acquire_image(self):
        opts = self.state.get("options", {})
        policy = opts.get("existing_policy", "")
        if policy in ("takeover", "scripts_only"):
            self.set_stage("S4_ACQUIRE_IMAGE", "skipped", 100, f"按策略 {policy} 保留已有镜像")
            return

        self.set_stage("S4_ACQUIRE_IMAGE", "running", 5, "准备获取 HAOS aarch64 镜像…")
        local_file = (opts.get("image_file") or "").strip()
        if local_file:
            ok, reason = validate_image_name(local_file)
            if not ok:
                raise InstallError(reason)
            if not os.path.isfile(local_file):
                raise InstallError(f"本地镜像文件不存在：{local_file}")
            ok, reason = validate_image_magic(local_file)
            if not ok:
                raise InstallError(reason)
            if local_file.lower().endswith(".xz"):
                self.set_stage("S4_ACQUIRE_IMAGE", "running", 70, "校验本地 .xz 镜像完整性…")
                self.run_cmd_logged(["xz", "-t", local_file], timeout=300)
            sz = os.path.getsize(local_file)
            self.state["acquired_image"] = os.path.abspath(local_file)
            self.state["bytes_done"] = sz
            self.state["bytes_total"] = sz
            self.set_stage("S4_ACQUIRE_IMAGE", "done", 100, f"已校验本地镜像：{os.path.basename(local_file)}")
            return

        asset = self._resolve_online_image()
        os.makedirs(self.paths["downloads"], exist_ok=True)
        dst = os.path.join(self.paths["downloads"], asset["name"])
        if os.path.isfile(dst):
            ok, _ = validate_image_magic(dst)
            if ok and (not dst.lower().endswith(".xz") or subprocess.run(["xz", "-t", dst], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL).returncode == 0):
                sz = os.path.getsize(dst)
                self.state["acquired_image"] = dst
                self.state["bytes_done"] = sz
                self.state["bytes_total"] = sz
                self.set_stage("S4_ACQUIRE_IMAGE", "done", 100, f"复用已校验本地缓存：{asset['name']}")
                return
            self.log(f"已存在缓存文件校验未通过，重新下载：{dst}")
            try:
                os.unlink(dst)
            except OSError:
                pass

        self._download_with_resume(asset["url"], dst, asset.get("size", 0))
        self.state["acquired_image"] = dst
        self.set_stage("S4_ACQUIRE_IMAGE", "done", 100, f"镜像下载并校验完成：{asset['name']} (HAOS {asset['tag']})")

    def s5_prepare_image(self):
        opts = self.state.get("options", {})
        policy = opts.get("existing_policy", "")
        if policy in ("takeover", "scripts_only"):
            self.set_stage("S5_PREPARE_IMAGE", "skipped", 100, f"按策略 {policy} 保留已有 haos.img")
            return

        if os.path.isfile(self.paths["img"]):
            raise InstallError("目标 haos.img 已存在，安全保护拒绝静默覆盖")

        src = self.state.get("acquired_image", "")
        if not src or not os.path.isfile(src):
            raise InstallError("缺少已获取的源镜像，无法执行 S5 准备阶段")

        free_mb = read_disk_free_mb(self.paths["h"])
        if free_mb < CONVERT_DISK_MIN_MB:
            raise InstallError(f"转换前磁盘空间不足：剩余 {free_mb} MB < {CONVERT_DISK_MIN_MB} MB")

        self.set_stage("S5_PREPARE_IMAGE", "running", 10, "检查源镜像并准备解压/转换…")
        tmp_unpacked = None
        created_unpacked = None
        img_tmp = self.paths["img"] + ".tmp"
        efi_code_tmp = self.paths["efi_code"] + ".tmp"
        efi_vars_tmp = self.paths["efi_vars"] + ".tmp"

        try:
            work_src = src
            if src.lower().endswith(".xz"):
                unpacked = src[:-3]
                if not os.path.isfile(unpacked):
                    self.set_stage("S5_PREPARE_IMAGE", "running", 25, "正在解压 .xz 镜像（保留原始压缩包）…")
                    tmp_unpacked = unpacked + ".tmp"
                    with open(tmp_unpacked, "wb") as out_f:
                        p = subprocess.Popen(["xz", "-dc", src], stdout=out_f, stderr=subprocess.PIPE)
                        while p.poll() is None:
                            if os.path.exists(self.paths["cancel_file"]):
                                p.terminate()
                                raise CancelledError("解压已被用户取消")
                            time.sleep(0.5)
                        rc = p.wait()
                        if rc != 0:
                            err = (p.stderr.read() if p.stderr else b"").decode("utf-8", "replace")
                            raise InstallError(f"xz 解压失败 (rc={rc}): {err}")
                    os.replace(tmp_unpacked, unpacked)
                    tmp_unpacked = None
                    created_unpacked = unpacked
                work_src = unpacked

            self.set_stage("S5_PREPARE_IMAGE", "running", 50, "正在转换稀疏 raw 镜像 (qemu-img convert -O raw -S 4k)…")
            self.run_cmd_logged(["qemu-img", "convert", "-O", "raw", "-S", "4k", work_src, img_tmp], timeout=600)

            # Auto-detect GPT EFI partition byte offset (handles future HAOS partition layout shifts)
            self.set_stage("S5_PREPARE_IMAGE", "running", 70, "校验 aarch64 引导分区与 UEFI 固件…")
            efi_offset = detect_efi_partition_offset(img_tmp)
            self.log(f"检测到 EFI 引导分区偏移：{efi_offset} 字节")
            rc_dir, out_dir = self.run_cmd_logged(["mdir", "-i", f"{img_tmp}@@{efi_offset}", "::/EFI/BOOT"], timeout=20, check=False)
            if rc_dir != 0 and efi_offset != 1048576:
                efi_offset = 1048576
                rc_dir, out_dir = self.run_cmd_logged(["mdir", "-i", f"{img_tmp}@@{efi_offset}", "::/EFI/BOOT"], timeout=20, check=False)
            if rc_dir != 0:
                raise InstallError("镜像缺少标准 HAOS FAT 引导分区（::/EFI/BOOT），请确认镜像正确")
            low_dir = out_dir.lower()
            if "bootx64" in low_dir and "bootaa64" not in low_dir:
                raise InstallError("检测到 x86_64 引导器 (bootx64.efi) 而非 aarch64 (bootaa64.efi)，已拦截错误架构镜像")
            if "bootaa64" not in low_dir:
                raise InstallError("未在引导分区检测到 bootaa64.efi，不是有效的 HAOS aarch64 镜像")

            # Prepare UEFI firmware (auto-locate across Termux QEMU variants & pad pflash to exact 64 MiB)
            edk2_code, edk2_vars = find_edk2_firmware(self.paths["prefix"])
            if not edk2_code:
                raise InstallError(f"缺少 UEFI 固件 (edk2-aarch64-code.fd / QEMU_EFI.fd)：请检查 {self.paths['prefix']}/share/qemu")
            shutil.copyfile(edk2_code, efi_code_tmp)
            if os.path.getsize(efi_code_tmp) < 64 * 1024 * 1024:
                with open(efi_code_tmp, "r+b") as cf_pad:
                    cf_pad.truncate(64 * 1024 * 1024)
            os.replace(efi_code_tmp, self.paths["efi_code"])
            if not (os.path.isfile(self.paths["efi_vars"]) and os.path.getsize(self.paths["efi_vars"]) == 64 * 1024 * 1024):
                if edk2_vars and os.path.isfile(edk2_vars):
                    shutil.copyfile(edk2_vars, efi_vars_tmp)
                    if os.path.getsize(efi_vars_tmp) < 64 * 1024 * 1024:
                        with open(efi_vars_tmp, "r+b") as vf_pad:
                            vf_pad.truncate(64 * 1024 * 1024)
                else:
                    with open(efi_vars_tmp, "wb") as vf:
                        vf.truncate(64 * 1024 * 1024)
                os.replace(efi_vars_tmp, self.paths["efi_vars"])

            # Patch cmdline.txt via mtools (never raw byte search!)
            self.set_stage("S5_PREPARE_IMAGE", "running", 82, "通过 mtools 备份并写入 ttyAMA0 cmdline.txt…")
            cmdline_orig = os.path.join(self.paths["h"], "cmdline.orig.txt")
            cmdline_new = os.path.join(self.paths["h"], "cmdline.txt")
            if not os.path.isfile(cmdline_orig):
                self.run_cmd_logged(["mcopy", "-o", "-i", f"{img_tmp}@@{efi_offset}", "::/cmdline.txt", cmdline_orig], timeout=15, check=False)
            with open(cmdline_new, "w", encoding="utf-8") as cf:
                cf.write(CMDLINE_TEXT + "\n")
            self.run_cmd_logged(["mcopy", "-o", "-i", f"{img_tmp}@@{efi_offset}", cmdline_new, "::/cmdline.txt"], timeout=15)

            # Reset grubenv A_TRY=0 via mtools asserting exact 1024 bytes (warn-only if absent on future images)
            self.set_stage("S5_PREPARE_IMAGE", "running", 92, "通过 mtools 重置 grubenv A_TRY=0（校验 1024 字节）…")
            ge_tmp = os.path.join(self.paths["work"], "grubenv.install.tmp")
            rc_ge, _ = self.run_cmd_logged(["mcopy", "-o", "-i", f"{img_tmp}@@{efi_offset}", "::/EFI/BOOT/grubenv", ge_tmp], timeout=15, check=False)
            if rc_ge == 0 and os.path.isfile(ge_tmp):
                raw_ge = open(ge_tmp, "rb").read()
                if len(raw_ge) != 1024:
                    raise InstallError(f"grubenv 长度异常（{len(raw_ge)} != 1024 字节），拒绝写回")
                patched_ge, n = re.subn(rb"A_TRY=\d", b"A_TRY=0", raw_ge)
                if n == 1:
                    if len(patched_ge) != 1024:
                        raise InstallError("重置 grubenv 后长度偏离 1024 字节")
                    with open(ge_tmp, "wb") as gf:
                        gf.write(patched_ge)
                    self.run_cmd_logged(["mcopy", "-o", "-i", f"{img_tmp}@@{efi_offset}", ge_tmp, "::/EFI/BOOT/grubenv"], timeout=15)
                try:
                    os.unlink(ge_tmp)
                except OSError:
                    pass
            else:
                self.log("[WARN] 未在 EFI 分区找到 grubenv，跳过 A_TRY 重置")

            os.replace(img_tmp, self.paths["img"])
            # Clean up large intermediate unpacked .qcow2 (keep compact .xz archive for resume/reinstall)
            if created_unpacked and os.path.isfile(created_unpacked) and created_unpacked != src:
                try:
                    os.unlink(created_unpacked)
                    self.log(f"已清理中间解压镜像以释放存储空间：{os.path.basename(created_unpacked)}")
                except OSError:
                    pass
            self.set_stage("S5_PREPARE_IMAGE", "done", 100, "haos.img、UEFI 固件、cmdline.txt 与 grubenv 准备完成")
        finally:
            for p in (tmp_unpacked, img_tmp, efi_code_tmp, efi_vars_tmp):
                if p and os.path.exists(p):
                    try:
                        os.unlink(p)
                    except OSError:
                        pass

    def s6_configure(self):
        opts = self.state.get("options", {})
        policy = opts.get("existing_policy", "")
        if policy == "scripts_only":
            self.set_stage("S6_CONFIGURE", "skipped", 100, "仅更新脚本模式，保留现有配置")
            return

        self.set_stage("S6_CONFIGURE", "running", 20, "生成/校验 app.config.json…")
        mode = detect_mode()
        mem_total = read_mem_total_mb()
        rec_mem, rec_swap = recommend_memory_and_swap(mem_total, mode)
        want_mem = opts.get("mem_mb") or rec_mem
        want_swap = opts.get("swap_mb") if opts.get("swap_mb") is not None else rec_swap
        if mode != "root":
            want_swap = 0

        keep_existing = False
        if os.path.isfile(self.paths["cfg_json"]):
            r = subprocess.run(
                [sys.executable, self.paths["cfg_py"], "validate"],
                stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL,
                env={**os.environ, "HAOSCTL_CONFIG": self.paths["cfg_json"]},
            )
            if r.returncode == 0 and opts.get("mem_mb") is None and opts.get("swap_mb") is None:
                keep_existing = True

        if not keep_existing:
            created_fresh_cfg = False
            if not os.path.isfile(self.paths["cfg_json"]):
                self.run_cmd_logged([sys.executable, self.paths["cfg_py"], "init"],
                                    env={"HOME": self.paths["home"], "HAOSCTL_CONFIG": self.paths["cfg_json"]})
                created_fresh_cfg = True
            with open(self.paths["cfg_json"], "r", encoding="utf-8") as f:
                cfg = json.load(f)
            active_img = resolve_existing_image(self.paths) or self.paths["img"]
            cfg["image"] = active_img
            if not cfg.get("serial_log"):
                cfg["serial_log"] = os.path.join(self.paths["h"], "serial.log")
            cfg["memory_mb"] = max(256, min(8192, int(want_mem)))
            cfg["swap_mb"] = max(0, min(8192, int(want_swap)))
            # On fresh config creation, adapt QEMU CPU model, TCG TB-cache size, and loopback monitor port to device
            if created_fresh_cfg:
                cfg["cpu"] = probe_supported_qemu_cpu()
                cfg["accel"] = recommend_tcg_accel(mem_total)
                mon_port = pick_free_loopback_port(4444, 4460)
                cfg["monitor"] = f"tcp:127.0.0.1:{mon_port}"
                self.log(f"设备自适应参数：cpu={cfg['cpu']}, accel={cfg['accel']}, monitor={cfg['monitor']}")
            cfg_bytes = json.dumps(cfg, indent=2, ensure_ascii=False).encode("utf-8")
            p = subprocess.run(
                [sys.executable, self.paths["cfg_py"], "set"],
                input=cfg_bytes,
                stdout=subprocess.PIPE, stderr=subprocess.PIPE,
                env={**os.environ, "HOME": self.paths["home"], "HAOSCTL_CONFIG": self.paths["cfg_json"]},
            )
            if p.returncode != 0:
                raise InstallError("写入 app.config.json 失败: " + p.stderr.decode("utf-8", "replace"))

        # Ensure OpenSSH host keys exist so start_sshd works cleanly on brand-new Termux installs
        ssh_dir = os.path.join(self.paths["prefix"], "etc", "ssh")
        if shutil.which("ssh-keygen") and os.path.isdir(ssh_dir):
            has_host_key = any(fn.startswith("ssh_host_") and fn.endswith("_key") for fn in os.listdir(ssh_dir))
            if not has_host_key:
                self.run_cmd_logged(["ssh-keygen", "-A"], timeout=30, check=False)

        if mode == "root":
            if want_swap > 0:
                self.set_stage("S6_CONFIGURE", "running", 55, "Root 模式：启用 Swap…")
                self.run_cmd_logged(["bash", self.paths["haosctl"], "swap", "on"], timeout=180, check=False)
            if read_android_sdk() >= 31:
                self.set_stage("S6_CONFIGURE", "running", 75, "Root 模式：解除 Android 12+ 幽灵进程限制…")
                self.run_cmd_logged(["bash", self.paths["haosctl"], "phantom", "disable"], timeout=20, check=False)
            fix_termux_ownership(self.paths)

        self.set_stage("S6_CONFIGURE", "running", 90, "运行 haosctl doctor 自检…")
        _, doc_out = self.run_cmd_logged(["bash", self.paths["haosctl"], "doctor"], timeout=45, check=False)
        self.state["doctor_summary"] = doc_out.strip()[-1000:]
        self.set_stage("S6_CONFIGURE", "done", 100, f"配置完成（memory={want_mem}MB, swap={want_swap}MB）")

    def s7_first_boot(self):
        opts = self.state.get("options", {})
        if opts.get("no_boot") or opts.get("existing_policy") == "scripts_only":
            self.set_stage("S7_FIRST_BOOT", "skipped", 100, "按选项跳过自动首次启动")
            return

        self.set_stage("S7_FIRST_BOOT", "running", 5, "正在启动 QEMU / HAOS…")
        rc, out = self.run_cmd_logged(["bash", self.paths["haosctl"], "start"], timeout=90, check=False)
        if rc != 0:
            if rc == 5:
                raise InstallError("启动失败：宿主机端口被占用（rc=5），请检查 8123/8124/21064 端口冲突")
            raise InstallError(f"启动 QEMU 失败 (rc={rc}): {out[-200:]}")

        stage_pct = {
            "stopped": 5,
            "uefi": 15,
            "kernel": 30,
            "first_boot_resize": 45,
            "multi_user": 60,
            "supervisor_pulling": 75,
            "ready": 100,
        }
        stage_msg = {
            "uefi": "UEFI / GRUB 引导中…",
            "kernel": "Linux 内核启动中…",
            "first_boot_resize": "首次启动自动扩容数据分区并重启（正常现象，请勿中断）…",
            "multi_user": "HAOS 系统已就绪，正在启动 Docker / Supervisor…",
            "supervisor_pulling": "Supervisor 正在拉取与解包 HA Core 镜像（TCG 模拟约需 30–90 分钟）…",
            "ready": "Home Assistant Web UI 已就绪 (HTTP 200)！",
        }
        max_wait_sec = int(os.environ.get("HAOSCTL_INSTALL_BOOT_TIMEOUT", str(120 * 60)))
        t0 = time.time()
        while time.time() - t0 < max_wait_sec:
            self.check_cancelled()
            r = subprocess.run(
                ["bash", self.paths["haosctl"], "status", "--json"],
                stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, timeout=25,
            )
            if r.returncode == 0:
                try:
                    st = json.loads(r.stdout.decode("utf-8", "ignore"))
                    qrun = st.get("qemu", {}).get("running", False)
                    ui_http = int(st.get("ha", {}).get("ui_http", 0))
                    ui_port = int(st.get("ha", {}).get("ui_port", 8123))
                    boot = st.get("boot", {})
                    bstage = boot.get("stage", "uefi")
                    atry = boot.get("a_try")
                    if not qrun:
                        raise InstallError("QEMU 在首次启动过程中异常退出，请查看 serial.log 排查")
                    if bstage == "rescue" or (isinstance(atry, int) and atry >= 3):
                        raise InstallError("HAOS 进入 rescue 模式（可能 A_TRY=3）；请停止后重跑 haosctl start 自动重置 A_TRY=0")
                    if 200 <= ui_http < 400 or bstage == "ready":
                        self.set_stage("S7_FIRST_BOOT", "done", 100, f"HA Web UI 就绪（HTTP {ui_http}，端口 {ui_port}）")
                        return
                    self.set_stage("S7_FIRST_BOOT", "running", stage_pct.get(bstage, 25), stage_msg.get(bstage, f"启动中 ({bstage})…"))
                except json.JSONDecodeError:
                    pass
            time.sleep(5)
        raise InstallError("等待 HA Web UI 就绪超时（QEMU 可能仍在拉取容器，请在概览页继续观察）")

    def run_all(self):
        handlers = [
            ("S0_PREFLIGHT", self.s0_preflight),
            ("S1_BOOTSTRAP", self.s1_bootstrap),
            ("S2_PACKAGES", self.s2_packages),
            ("S3_BUILD_MDNS", self.s3_build_mdns),
            ("S4_ACQUIRE_IMAGE", self.s4_acquire_image),
            ("S5_PREPARE_IMAGE", self.s5_prepare_image),
            ("S6_CONFIGURE", self.s6_configure),
            ("S7_FIRST_BOOT", self.s7_first_boot),
        ]
        self.state["state"] = "running"
        self.state["error"] = ""
        self.save()
        try:
            for sid, fn in handlers:
                cur = self.stage_obj(sid)["status"]
                if cur in ("done", "skipped", "warn"):
                    self.log(f"断点续跑：跳过已完成阶段 {sid} ({cur})")
                    continue
                self.log(f"=== 开始阶段 {sid} ===")
                fn()
            self.state["state"] = "done"
            self.state["error"] = ""
            self.save()
            self.log("=== 安装全部完成 ===")
        except CancelledError as e:
            self.log(f"[CANCELLED] {e}")
            cur_sid = self.state.get("current_stage")
            if cur_sid:
                self.set_stage(cur_sid, "cancelled", message=str(e))
            self.state["state"] = "cancelled"
            self.state["error"] = str(e)
            self.save()
        except Exception as e:
            self.log(f"[FAILED] {e}")
            cur_sid = self.state.get("current_stage")
            if cur_sid:
                self.set_stage(cur_sid, "failed", message=str(e))
            self.state["state"] = "failed"
            self.state["error"] = str(e)
            self.save()


class InstallError(Exception):
    pass


class CancelledError(Exception):
    pass


def cmd_preflight(paths):
    res = run_preflight(paths)
    print(json.dumps(res, ensure_ascii=False))
    return 0


def cmd_status(paths):
    st = load_state(paths)
    log_size = os.path.getsize(paths["log_file"]) if os.path.isfile(paths["log_file"]) else 0
    if not st:
        print(json.dumps({
            "ok": True,
            "state": "idle",
            "job_id": "",
            "current_stage": "",
            "stages": default_stages(),
            "bytes_done": 0,
            "bytes_total": 0,
            "error": "",
            "log_size": log_size,
        }, ensure_ascii=False))
        return 0
    # Detect unexpected worker death without TOCTOU race against normal completion
    if st.get("state") == "running":
        pid = get_running_worker_pid(paths)
        if not pid:
            time.sleep(0.05)
            st2 = load_state(paths)
            if st2:
                st = st2
            if st.get("state") == "running" and not get_running_worker_pid(paths):
                # Only treat as crashed after brief startup/teardown grace window
                if int(time.time()) - int(st.get("updated_at", 0)) >= 3:
                    st["state"] = "failed"
                    if not st.get("error"):
                        st["error"] = "安装后台进程已意外退出（可通过 --resume 断点续跑）"
                    atomic_write_json(paths["state_file"], st)
    out = {
        "ok": True,
        "state": st.get("state", "idle"),
        "job_id": st.get("job_id", ""),
        "current_stage": st.get("current_stage", ""),
        "stages": st.get("stages", default_stages()),
        "bytes_done": int(st.get("bytes_done", 0)),
        "bytes_total": int(st.get("bytes_total", 0)),
        "error": st.get("error", ""),
        "log_size": log_size,
    }
    print(json.dumps(out, ensure_ascii=False))
    return 0


def cmd_logs(paths, offset, lines):
    lf = paths["log_file"]
    if not os.path.isfile(lf):
        print(json.dumps({
            "ok": True, "source": "install", "offset": 0, "size": 0,
            "from": 0, "reset": False, "truncated": False, "text": "",
        }, ensure_ascii=False))
        return 0
    cap = 131072
    base_window = 524288
    size = os.path.getsize(lf)
    reset = False
    truncated = False
    start = offset
    if offset < 0 or offset > size:
        reset = True
        start = max(0, size - base_window)
        with open(lf, "rb") as f:
            f.seek(start)
            raw = f.read(size - start)
        if lines > 0:
            ends_nl = raw.endswith(b"\n")
            sliced = b"\n".join(raw.splitlines()[-lines:])
            data = sliced + (b"\n" if (ends_nl and sliced) else b"")
        else:
            data = b""
    else:
        if size - start > cap:
            start = size - cap
            truncated = True
        with open(lf, "rb") as f:
            f.seek(start)
            data = f.read(size - start)
        if truncated:
            nl = data.find(b"\n")
            if nl >= 0:
                data = data[nl + 1:]
                start += nl + 1
    data = data.replace(b"\x00", b"")
    print(json.dumps({
        "ok": True,
        "source": "install",
        "offset": size,
        "size": size,
        "from": start,
        "reset": reset,
        "truncated": truncated,
        "text": data.decode("utf-8", "replace"),
    }, ensure_ascii=False))
    return 0


def cmd_cancel(paths):
    with open(paths["cancel_file"], "w", encoding="utf-8") as f:
        f.write(str(int(time.time())) + "\n")
    pid = get_running_worker_pid(paths)
    killed = False
    if pid:
        try:
            os.killpg(os.getpgid(pid), signal.SIGTERM)
        except OSError:
            try:
                os.kill(pid, signal.SIGTERM)
            except OSError:
                pass
        for _ in range(15):
            if not is_pid_alive(pid):
                killed = True
                break
            time.sleep(0.2)
        if is_pid_alive(pid):
            try:
                os.kill(pid, signal.SIGKILL)
            except OSError:
                pass
            killed = True

    if shutil.which("tmux"):
        subprocess.run(["tmux", "kill-session", "-t", "haos_install"],
                       stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)

    # Clean up .tmp files (NEVER delete existing haos.img or original .xz archives!)
    cleaned = []
    for folder in (paths["h"], paths["work"], paths["downloads"]):
        if not os.path.isdir(folder):
            continue
        for name in os.listdir(folder):
            if name.endswith(".tmp"):
                fp = os.path.join(folder, name)
                try:
                    os.unlink(fp)
                    cleaned.append(name)
                except OSError:
                    pass

    st = load_state(paths)
    if st and st.get("state") == "running":
        st["state"] = "cancelled"
        st["error"] = "安装已被用户取消"
        atomic_write_json(paths["state_file"], st)
    if os.path.isfile(paths["pid_file"]):
        try:
            os.unlink(paths["pid_file"])
        except OSError:
            pass
    print(json.dumps({"ok": True, "cancelled": True, "worker_stopped": killed, "cleaned_tmp": cleaned}, ensure_ascii=False))
    return 0


def cmd_start(paths, args):
    running_pid = get_running_worker_pid(paths)
    prev = load_state(paths)
    if running_pid and prev and prev.get("state") == "running":
        print(json.dumps({
            "ok": True,
            "job_id": prev.get("job_id", ""),
            "started": False,
            "already_running": True,
            "resumed_from": "",
        }, ensure_ascii=False))
        return 0

    # Validate arguments upfront before spawning background worker
    if args.image_url and args.image_file:
        sys.stderr.write("haosctl install: --image-url 与 --image-file 不能同时指定\n")
        return 2
    if args.image_url:
        ok, reason = validate_image_name(args.image_url)
        if not ok:
            sys.stderr.write(f"haosctl install: {reason}\n")
            return 2
    if args.image_file:
        ok, reason = validate_image_name(args.image_file)
        if not ok:
            sys.stderr.write(f"haosctl install: {reason}\n")
            return 2
    if args.mem_mb is not None and not (256 <= args.mem_mb <= 8192):
        sys.stderr.write("haosctl install: --mem-mb 必须在 256-8192 之间\n")
        return 2
    if args.swap_mb is not None and not (0 <= args.swap_mb <= 8192):
        sys.stderr.write("haosctl install: --swap-mb 必须在 0-8192 之间\n")
        return 2

    # Enforce existing image safety guard BEFORE launching background worker (covers legacy haos_fresh.img too)
    if resolve_existing_image(paths) and not args.existing_policy and not args.resume:
        sys.stderr.write(
            "haosctl install: 检测到已有 HAOS 镜像，禁止静默覆盖。"
            "请指定 --existing-policy takeover | scripts_only | backup_reinstall\n"
        )
        return 2

    # Remove stale cancel flag
    if os.path.exists(paths["cancel_file"]):
        try:
            os.unlink(paths["cancel_file"])
        except OSError:
            pass

    resumed_from = ""
    if args.resume and prev:
        job_id = prev.get("job_id") or f"inst_{int(time.time())}"
        stages = prev.get("stages") or default_stages()
        for st in stages:
            if st["status"] not in ("done", "skipped", "warn"):
                if not resumed_from:
                    resumed_from = st["id"]
                st["status"] = "pending"
                st["progress_pct"] = 0
                st["message"] = ""
        opts = prev.get("options") or {}
        if args.mirror is not None:
            opts["mirror"] = args.mirror
        if args.image_url is not None:
            opts["image_url"] = args.image_url
            opts.pop("image_file", None)
        if args.image_file is not None:
            opts["image_file"] = args.image_file
            opts.pop("image_url", None)
        if args.mem_mb is not None:
            opts["mem_mb"] = args.mem_mb
        if args.swap_mb is not None:
            opts["swap_mb"] = args.swap_mb
        if args.existing_policy:
            opts["existing_policy"] = args.existing_policy
        if args.no_boot:
            opts["no_boot"] = True
        state = prev
        state["job_id"] = job_id
        state["stages"] = stages
        state["options"] = opts
        state["state"] = "running"
        state["error"] = ""
    else:
        job_id = f"inst_{int(time.time())}_{os.getpid()}"
        state = {
            "job_id": job_id,
            "state": "running",
            "current_stage": "S0_PREFLIGHT",
            "stages": default_stages(),
            "bytes_done": 0,
            "bytes_total": 0,
            "error": "",
            "started_at": int(time.time()),
            "updated_at": int(time.time()),
            "options": {
                "mirror": args.mirror or "",
                "image_url": args.image_url or "",
                "image_file": args.image_file or "",
                "mem_mb": args.mem_mb,
                "swap_mb": args.swap_mb,
                "existing_policy": args.existing_policy or "",
                "no_boot": bool(args.no_boot),
            },
        }
        # Fresh install truncates previous install.log
        with open(paths["log_file"], "w", encoding="utf-8") as lf:
            lf.write(f"=== haosctl install job {job_id} ===\n")

    atomic_write_json(paths["state_file"], state)

    script = os.path.abspath(__file__)
    worker_cmd = [sys.executable, script, "_worker", job_id]
    if args.foreground:
        return cmd_worker(paths, job_id)

    # Prefer detached tmux session `haos_install` when tmux is available; fallback to setsid Popen.
    # Explicitly pass env vars into tmux so an already-running tmux server never shadows HAOSCTL_DIR / PATH / LD_LIBRARY_PATH.
    launched = False
    if shutil.which("tmux") and os.environ.get("HAOSCTL_INSTALL_NO_TMUX") != "1":
        subprocess.run(["tmux", "kill-session", "-t", "haos_install"],
                       stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        import shlex
        env_keys = (
            "HOME", "PREFIX", "PATH", "LD_LIBRARY_PATH", "TMPDIR",
            "HAOSCTL_HOME", "HAOSCTL_PREFIX", "HAOSCTL_DIR", "HAOSCTL_CONFIG",
            "HAOSCTL_CFG_PY", "HAOSCTL_INSTALL_PY", "HAOSCTL_MODE",
            "HAOSCTL_LAN_IP", "HAOSCTL_RELEASES_API",
            "HAOSCTL_INSTALL_SKIP_PACKAGES", "HAOSCTL_INSTALL_MIN_DISK_MB",
            "HAOSCTL_INSTALL_REC_DISK_MB", "HAOSCTL_INSTALL_CONVERT_MIN_MB",
            "HAOSCTL_INSTALL_BOOT_TIMEOUT",
            "HAOSCTL_FAKE_ARCH", "HAOSCTL_FAKE_SDK", "HAOSCTL_FAKE_MEM_TOTAL_MB", "HAOSCTL_FAKE_DISK_FREE_MB",
        )
        env_prefix = ["env"] + [f"{k}={os.environ[k]}" for k in env_keys if k in os.environ]
        shell_cmd = (
            " ".join(shlex.quote(x) for x in (env_prefix + worker_cmd))
            + " >> " + shlex.quote(paths["log_file"]) + " 2>&1"
        )
        r = subprocess.run(["tmux", "new-session", "-d", "-s", "haos_install", shell_cmd],
                           stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        if r.returncode == 0:
            # Wait briefly for worker to write pid_file so immediate status polls never see a race
            for _ in range(20):
                if get_running_worker_pid(paths):
                    launched = True
                    break
                cur = load_state(paths)
                if cur and cur.get("state") in ("done", "failed", "cancelled"):
                    launched = True
                    break
                time.sleep(0.1)

    if not launched:
        lf = open(paths["log_file"], "a", encoding="utf-8")
        try:
            subprocess.Popen(
                worker_cmd,
                stdin=subprocess.DEVNULL,
                stdout=lf,
                stderr=lf,
                start_new_session=True,
                close_fds=True,
                env=os.environ.copy(),
            )
        finally:
            lf.close()
        for _ in range(20):
            if get_running_worker_pid(paths):
                break
            cur = load_state(paths)
            if cur and cur.get("state") in ("done", "failed", "cancelled"):
                break
            time.sleep(0.1)

    print(json.dumps({
        "ok": True,
        "job_id": job_id,
        "started": True,
        "resumed_from": resumed_from,
    }, ensure_ascii=False))
    return 0


def cmd_worker(paths, job_id):
    with open(paths["pid_file"], "w", encoding="utf-8") as f:
        f.write(str(os.getpid()) + "\n")
    st = load_state(paths)
    if not st or st.get("job_id") != job_id:
        return 1
    runner = InstallRunner(paths, st)
    try:
        runner.run_all()
    finally:
        runner.close()
        try:
            if os.path.isfile(paths["pid_file"]):
                if open(paths["pid_file"], "r", encoding="utf-8").read().strip() == str(os.getpid()):
                    os.unlink(paths["pid_file"])
        except OSError:
            pass
    return 0 if runner.state.get("state") == "done" else 1


def main():
    paths = get_env_paths()
    p = argparse.ArgumentParser(prog="haosctl install")
    sub = p.add_subparsers(dest="sub", required=True)

    p_pre = sub.add_parser("preflight")
    p_pre.add_argument("--json", action="store_true", default=True)

    p_st = sub.add_parser("status")
    p_st.add_argument("--json", action="store_true", default=True)

    p_log = sub.add_parser("logs")
    p_log.add_argument("offset", type=int)
    p_log.add_argument("lines", type=int, nargs="?", default=200)

    sub.add_parser("cancel")

    p_start = sub.add_parser("start")
    p_start.add_argument("--mirror", default=None)
    p_start.add_argument("--image-url", default=None)
    p_start.add_argument("--image-file", default=None)
    p_start.add_argument("--mem-mb", type=int, default=None)
    p_start.add_argument("--swap-mb", type=int, default=None)
    p_start.add_argument("--existing-policy", choices=["takeover", "scripts_only", "backup_reinstall"], default=None)
    p_start.add_argument("--resume", action="store_true")
    p_start.add_argument("--no-boot", action="store_true")
    p_start.add_argument("--foreground", action="store_true")

    p_wrk = sub.add_parser("_worker")
    p_wrk.add_argument("job_id")

    args = p.parse_args()
    if args.sub == "preflight":
        return cmd_preflight(paths)
    if args.sub == "status":
        return cmd_status(paths)
    if args.sub == "logs":
        if args.lines < 0:
            sys.stderr.write("haosctl install: lines 必须是非负整数\n")
            return 2
        return cmd_logs(paths, args.offset, args.lines)
    if args.sub == "cancel":
        return cmd_cancel(paths)
    if args.sub == "start":
        return cmd_start(paths, args)
    if args.sub == "_worker":
        return cmd_worker(paths, args.job_id)
    return 2


if __name__ == "__main__":
    sys.exit(main())
