#!/usr/bin/env python3
"""haosctl_cfg.py - config helper for haosctl (no jq dependency on Android/Termux).

Subcommands:
  dump                      shell assignments (shlex-quoted) for haosctl
  get <key>                 print one value as JSON
  validate                  validate the current config, exit 1 on problems
  set                       read JSON from stdin, validate, write atomically
  init                      create a default config if the file is missing
  add-port <proto> <host> <guest>      persist a port forward
  remove-port <proto> <host>           remove a persisted port forward
"""
import ipaddress
import json
import os
import re
import shlex
import sys
import tempfile

H = os.environ.get("HOME", "/data/data/com.termux/files/home") + "/haos"
CFG = os.environ.get("HAOSCTL_CONFIG", H + "/app.config.json")

SCALARS = [
    "version", "mode", "image", "serial_log", "memory_mb", "smp", "cpu",
    "icount", "accel", "monitor", "swap_mb", "swap_file", "autostart",
    "keep_awake", "start_sshd", "reset_a_try_on_start", "disk_min_free_mb",
]
MDNS_KEYS = ["enabled", "binary", "services_file", "log", "lan_ip"]

DEFAULT_CONFIG = {
    "version": 1,
    "mode": "slirp",
    "image": H + "/haos.img",
    "serial_log": H + "/serial.log",
    "memory_mb": 2048,
    "smp": 1,
    "cpu": "cortex-a76",
    "icount": "shift=3",
    "accel": "tcg,thread=single,tb-size=512",
    "monitor": "tcp:127.0.0.1:4444",
    "ports": [
        {"proto": "tcp", "host": 8123, "guest": 8123, "enabled": True},
        {"proto": "tcp", "host": 8124, "guest": 80, "enabled": True},
        {"proto": "tcp", "host": 21064, "guest": 21064, "enabled": True},
        {"proto": "tcp", "host": 21065, "guest": 21065, "enabled": True},
        {"proto": "tcp", "host": 4357, "guest": 4357, "enabled": True},
        {"proto": "tcp", "host": 1883, "guest": 1883, "enabled": False},
    ],
    "mdns": {
        "enabled": True,
        "binary": H + "/hk_mdns",
        "services_file": H + "/hk_mdns.services.txt",
        "log": H + "/hk_mdns.log",
        "lan_ip": "",
    },
    "swap_mb": 2048,
    "swap_file": "/data/local/tmp/swapfile",
    "protect": ["termux", "sshd", "qemu", "mdns"],
    "autostart": True,
    "keep_awake": True,
    "start_sshd": True,
    "reset_a_try_on_start": True,
    "disk_min_free_mb": 1536,
}

FORBIDDEN_SWAP_PREFIXES = ("/dev/", "/system/", "/vendor/", "/proc/", "/sys/", "/boot/")


def die(msg, code=1):
    sys.stderr.write("haosctl_cfg: %s\n" % msg)
    sys.exit(code)


def load():
    if not os.path.exists(CFG):
        die("%s 不存在（先跑 haosctl config init）" % CFG, 6)
    try:
        with open(CFG, "r", encoding="utf-8") as f:
            return json.load(f)
    except Exception as e:  # noqa: BLE001
        die("配置文件解析失败: %s" % e, 1)


def save(cfg):
    d = os.path.dirname(CFG) or "."
    os.makedirs(d, exist_ok=True)
    fd, tmp = tempfile.mkstemp(prefix=".app.config.", dir=d)
    try:
        with os.fdopen(fd, "w", encoding="utf-8") as f:
            json.dump(cfg, f, indent=2, ensure_ascii=False)
            f.write("\n")
            f.flush()
            os.fsync(f.fileno())
        os.chmod(tmp, 0o644)
        os.replace(tmp, CFG)
    except Exception as e:  # noqa: BLE001
        try:
            os.unlink(tmp)
        except OSError:
            pass
        die("写入配置失败: %s" % e, 1)


def is_int(v):
    return isinstance(v, int) and not isinstance(v, bool)


def is_safe_abs_path(v, forbid_comma=False):
    if not isinstance(v, str) or not v.startswith("/") or len(v) > 512:
        return False
    if any(ord(c) < 32 or ord(c) == 127 for c in v):
        return False
    if forbid_comma and "," in v:
        return False
    return True


def parse_monitor_port(mon):
    if not isinstance(mon, str):
        return None
    m = re.fullmatch(r"tcp:127\.0\.0\.1:(\d{1,5})", mon)
    if not m:
        return None
    port = int(m.group(1))
    if not (1 <= port <= 65535):
        return None
    return port


def validate(cfg, check_exists=True):
    errs = []

    def need(key, typ):
        if key not in cfg:
            errs.append("缺少字段 %s" % key)
            return None
        v = cfg[key]
        if typ is int and not is_int(v):
            errs.append("%s 必须是整数" % key)
            return None
        if typ is str and not isinstance(v, str):
            errs.append("%s 必须是字符串" % key)
            return None
        if typ is bool and not isinstance(v, bool):
            errs.append("%s 必须是布尔值" % key)
            return None
        return v

    if cfg.get("mode") != "slirp":
        errs.append("mode 目前只支持 slirp")

    image = need("image", str)
    if image is not None:
        if not is_safe_abs_path(image, forbid_comma=True):
            errs.append("image 必须是合法绝对路径且不能包含逗号或控制字符")
        elif check_exists and not os.path.isfile(image):
            errs.append("镜像文件不存在: %s" % image)

    serial_log = need("serial_log", str)
    if serial_log is not None and not is_safe_abs_path(serial_log):
        errs.append("serial_log 必须是合法绝对路径")

    mem = need("memory_mb", int)
    if mem is not None and not (256 <= mem <= 8192):
        errs.append("memory_mb 超出范围 256-8192")

    smp = need("smp", int)
    if smp is not None and not (1 <= smp <= 8):
        errs.append("smp 超出范围 1-8")

    cpu = need("cpu", str)
    if cpu is not None and not re.fullmatch(r"[A-Za-z0-9_.-]+", cpu):
        errs.append("cpu 含非法字符")

    accel = need("accel", str)
    if accel is not None and not re.fullmatch(r"[A-Za-z0-9_,=.-]+", accel):
        errs.append("accel 含非法字符")

    icount = cfg.get("icount", "")
    if not isinstance(icount, str) or not re.fullmatch(r"[A-Za-z0-9_,=.-]*", icount):
        errs.append("icount 含非法字符")

    mon = need("monitor", str)
    if mon is not None and parse_monitor_port(mon) is None:
        errs.append("monitor 必须是 tcp:127.0.0.1:<1-65535>（不允许暴露到 LAN）")

    ports = cfg.get("ports")
    if not isinstance(ports, list):
        errs.append("ports 必须是数组")
    else:
        seen = set()
        for i, p in enumerate(ports):
            if not isinstance(p, dict):
                errs.append("ports[%d] 不是对象" % i)
                continue
            proto = p.get("proto")
            host = p.get("host")
            guest = p.get("guest")
            if proto not in ("tcp", "udp"):
                errs.append("ports[%d].proto 必须是 tcp/udp" % i)
            if not is_int(host) or not (1 <= host <= 65535):
                errs.append("ports[%d].host 必须是 1-65535" % i)
            if not is_int(guest) or not (1 <= guest <= 65535):
                errs.append("ports[%d].guest 必须是 1-65535" % i)
            key = (proto, host)
            if key in seen:
                errs.append("ports[%d] 宿主端口重复: %s:%s" % (i, proto, host))
            seen.add(key)
            if not isinstance(p.get("enabled", True), bool):
                errs.append("ports[%d].enabled 必须是布尔值" % i)

    mdns = cfg.get("mdns")
    if not isinstance(mdns, dict):
        errs.append("mdns 必须是对象")
    else:
        for k in MDNS_KEYS:
            if k not in mdns:
                errs.append("mdns.%s 缺失" % k)
        if "enabled" in mdns and not isinstance(mdns["enabled"], bool):
            errs.append("mdns.enabled 必须是布尔值")
        for pk in ("binary", "services_file", "log"):
            if pk in mdns and not is_safe_abs_path(mdns[pk]):
                errs.append("mdns.%s 必须是合法绝对路径" % pk)
        if "lan_ip" in mdns:
            lip = mdns["lan_ip"]
            if not isinstance(lip, str):
                errs.append("mdns.lan_ip 必须是字符串")
            elif lip:
                try:
                    ipaddress.IPv4Address(lip)
                except ValueError:
                    errs.append("mdns.lan_ip 不是合法 IPv4: %s" % lip)

    swap = cfg.get("swap_mb", 0)
    if not is_int(swap) or not (0 <= swap <= 8192):
        errs.append("swap_mb 必须是 0-8192 的整数")

    swap_file = cfg.get("swap_file", "/data/local/tmp/swapfile")
    if not is_safe_abs_path(swap_file):
        errs.append("swap_file 必须是合法绝对路径")
    else:
        norm_swap = os.path.normpath(swap_file)
        if any(norm_swap.startswith(pfx.rstrip("/")) and
               (norm_swap == pfx.rstrip("/") or norm_swap.startswith(pfx))
               for pfx in FORBIDDEN_SWAP_PREFIXES):
            errs.append("swap_file 不能指向系统/设备目录: %s" % swap_file)

    dmin = cfg.get("disk_min_free_mb", 1536)
    if not is_int(dmin) or dmin < 0:
        errs.append("disk_min_free_mb 必须是非负整数")

    for k in ("autostart", "keep_awake", "start_sshd", "reset_a_try_on_start"):
        if k in cfg and not isinstance(cfg[k], bool):
            errs.append("%s 必须是布尔值" % k)

    prot = cfg.get("protect", [])
    if not isinstance(prot, list) or any(
        not isinstance(x, str) or not re.fullmatch(r"[A-Za-z0-9_.-]+", x)
        for x in prot
    ):
        errs.append("protect 必须是合法进程名字符串数组")

    return errs


def cmd_dump():
    cfg = load()
    out = []
    for k in SCALARS:
        v = cfg.get(k)
        if isinstance(v, bool):
            v = "1" if v else "0"
        elif v is None:
            v = ""
        out.append("CFG_%s=%s" % (k.upper(), shlex.quote(str(v))))
    mon_port = parse_monitor_port(cfg.get("monitor", "")) or 4444
    out.append("CFG_MONITOR_PORT=%s" % shlex.quote(str(mon_port)))

    mdns = cfg.get("mdns", {}) or {}
    for k in MDNS_KEYS:
        v = mdns.get(k)
        if isinstance(v, bool):
            v = "1" if v else "0"
        elif v is None:
            v = ""
        out.append("CFG_MDNS_%s=%s" % (k.upper(), shlex.quote(str(v))))
    prot = cfg.get("protect", []) or []
    out.append("CFG_PROTECT=%s" % shlex.quote(" ".join(str(x) for x in prot)))
    for p in cfg.get("ports", []) or []:
        if not p.get("enabled", True):
            continue
        out.append("CFG_PORT=%s" % shlex.quote(
            "%s %s %s" % (p.get("proto"), p.get("host"), p.get("guest"))))
    sys.stdout.write("\n".join(out) + "\n")


def cmd_get(key):
    cfg = load()
    cur = cfg
    for part in key.split("."):
        if isinstance(cur, dict) and part in cur:
            cur = cur[part]
        else:
            die("没有这个键: %s" % key, 2)
    sys.stdout.write(json.dumps(cur, ensure_ascii=False) + "\n")


def cmd_validate():
    errs = validate(load(), check_exists=True)
    if errs:
        for e in errs:
            sys.stderr.write("  - %s\n" % e)
        sys.exit(1)
    sys.stdout.write("ok\n")


def cmd_set():
    raw = sys.stdin.read()
    try:
        cfg = json.loads(raw)
    except Exception as e:  # noqa: BLE001
        die("stdin 不是合法 JSON: %s" % e, 2)
    if not isinstance(cfg, dict):
        die("顶层必须是对象", 2)
    errs = validate(cfg, check_exists=True)
    if errs:
        for e in errs:
            sys.stderr.write("  - %s\n" % e)
        die("配置未通过校验，未写入", 2)
    save(cfg)
    sys.stdout.write("ok\n")


def cmd_init():
    if os.path.exists(CFG):
        sys.stdout.write("exists\n")
        return
    cfg = json.loads(json.dumps(DEFAULT_CONFIG))
    # Backwards compatibility: if legacy haos_fresh.img exists and haos.img does not, select it
    if not os.path.isfile(cfg["image"]) and os.path.isfile(H + "/haos_fresh.img"):
        cfg["image"] = H + "/haos_fresh.img"
        cfg["serial_log"] = H + "/serial_fresh.log"
    errs = validate(cfg, check_exists=False)
    if errs:
        for e in errs:
            sys.stderr.write("  - %s\n" % e)
        die("内置默认配置未通过校验", 1)
    save(cfg)
    sys.stdout.write("created\n")


def cmd_add_port(proto, host, guest):
    cfg = load()
    try:
        host = int(host)
        guest = int(guest)
    except ValueError:
        die("端口必须是整数", 2)
    for p in cfg.get("ports", []):
        if p.get("proto") == proto and p.get("host") == host:
            p["guest"] = guest
            p["enabled"] = True
            break
    else:
        cfg.setdefault("ports", []).append(
            {"proto": proto, "host": host, "guest": guest, "enabled": True})
    errs = validate(cfg, check_exists=True)
    if errs:
        for e in errs:
            sys.stderr.write("  - %s\n" % e)
        die("配置未通过校验，未写入", 2)
    save(cfg)
    sys.stdout.write("ok\n")


def cmd_remove_port(proto, host):
    cfg = load()
    try:
        host = int(host)
    except ValueError:
        die("端口必须是整数", 2)
    ports = cfg.get("ports", [])
    keep = [p for p in ports if not (p.get("proto") == proto and p.get("host") == host)]
    if len(keep) == len(ports):
        die("配置里没有 %s:%s" % (proto, host), 2)
    cfg["ports"] = keep
    save(cfg)
    sys.stdout.write("ok\n")


def main():
    if len(sys.argv) < 2:
        die("usage: haosctl_cfg.py <dump|get|validate|set|init|add-port|remove-port>", 2)
    cmd = sys.argv[1]
    if cmd == "dump":
        cmd_dump()
    elif cmd == "get":
        if len(sys.argv) != 3:
            die("usage: get <key>", 2)
        cmd_get(sys.argv[2])
    elif cmd == "validate":
        cmd_validate()
    elif cmd == "set":
        cmd_set()
    elif cmd == "init":
        cmd_init()
    elif cmd == "add-port":
        if len(sys.argv) != 5:
            die("usage: add-port <proto> <host> <guest>", 2)
        cmd_add_port(sys.argv[2], sys.argv[3], sys.argv[4])
    elif cmd == "remove-port":
        if len(sys.argv) != 4:
            die("usage: remove-port <proto> <host>", 2)
        cmd_remove_port(sys.argv[2], sys.argv[3])
    else:
        die("unknown subcommand: %s" % cmd, 2)


if __name__ == "__main__":
    main()
