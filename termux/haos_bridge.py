#!/usr/bin/env python3
"""haos_bridge.py - Localhost-only authenticated HTTP bridge for non-root Termux mode.

Security model:
- Binds strictly to 127.0.0.1 (never exposed to LAN).
- Authenticates every request with a 256-bit random Bearer token stored mode 0600
  in $HAOSCTL_DIR/work/.bridge_token using constant-time comparison.
- Executes ONLY $HAOSCTL_DIR/haosctl with a strict subcommand whitelist and
  shell=False (zero shell interpolation / command injection surface).
- Allows read-only file access ONLY to whitelisted files inside $HAOSCTL_DIR.

Usage:
  python3 haos_bridge.py --ensure [--port 18443]
  python3 haos_bridge.py --serve  [--port 18443]
"""
import argparse
import hmac
import http.server
import ipaddress
import json
import os
import secrets
import signal
import socket
import socketserver
import subprocess
import sys
import threading
import time
import urllib.error
import urllib.request

DEFAULT_PORT = 18443
MAX_BODY_BYTES = 2 * 1024 * 1024  # 2 MiB
ALLOWED_SUBCOMMANDS = frozenset({
    "status",
    "logs",
    "monitor",
    "ports",
    "mdns",
    "swap",
    "protect",
    "phantom",
    "sshd",
    "config",
    "disk",
    "diag",
    "dns",
    "start",
    "stop",
    "restart",
    "reset",
    "doctor",
    "capabilities",
    "install",
})
ALLOWED_READ_NAMES = frozenset({
    "hk_mdns.services.txt",
    "app.config.json",
})


def get_paths():
    home = os.environ.get("HAOSCTL_HOME") or os.environ.get("HOME") or "/data/data/com.termux/files/home"
    prefix = os.environ.get("HAOSCTL_PREFIX") or os.environ.get("PREFIX") or "/data/data/com.termux/files/usr"
    haos_dir = os.environ.get("HAOSCTL_DIR") or os.path.join(home, "haos")
    work_dir = os.path.join(haos_dir, "work")
    os.makedirs(work_dir, exist_ok=True)
    return {
        "home": home,
        "prefix": prefix,
        "haos_dir": haos_dir,
        "work_dir": work_dir,
        "haosctl": os.path.join(haos_dir, "haosctl"),
        "token_file": os.path.join(work_dir, ".bridge_token"),
        "pid_file": os.path.join(work_dir, "bridge.pid"),
        "log_file": os.path.join(work_dir, "bridge.log"),
    }


def load_or_create_token(token_file):
    try:
        with open(token_file, "r", encoding="utf-8") as f:
            tok = f.read().strip()
        if len(tok) >= 32 and all(c in "0123456789abcdefABCDEF" for c in tok):
            try:
                os.chmod(token_file, 0o600)
            except OSError:
                pass
            return tok
    except OSError:
        pass

    tok = secrets.token_hex(32)
    tmp = token_file + f".tmp.{os.getpid()}"
    fd = os.open(tmp, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600)
    try:
        with os.fdopen(fd, "w", encoding="utf-8") as f:
            f.write(tok + "\n")
            f.flush()
            os.fsync(f.fileno())
        os.replace(tmp, token_file)
        os.chmod(token_file, 0o600)
    except Exception:
        try:
            os.unlink(tmp)
        except OSError:
            pass
        raise
    return tok


def read_selinux_context():
    try:
        with open("/proc/self/attr/current", "rb") as f:
            return f.read().rstrip(b"\x00\n").decode("utf-8", "replace")
    except OSError:
        return ""


def check_health(port, token, timeout=1.5):
    url = f"http://127.0.0.1:{port}/health"
    req = urllib.request.Request(url, headers={"Authorization": f"Bearer {token}"})
    try:
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            if resp.status == 200:
                return json.loads(resp.read().decode("utf-8", "replace"))
    except Exception:
        return None
    return None


def build_clean_env(paths, lan_ip=None):
    env = os.environ.copy()
    env["HOME"] = paths["home"]
    env["PREFIX"] = paths["prefix"]
    env["HAOSCTL_HOME"] = paths["home"]
    env["HAOSCTL_PREFIX"] = paths["prefix"]
    env["HAOSCTL_DIR"] = paths["haos_dir"]
    env["HAOSCTL_MODE"] = "termux_non_root"
    prefix_bin = os.path.join(paths["prefix"], "bin")
    env["PATH"] = f"{prefix_bin}:/system/bin:/system/xbin:{env.get('PATH', '')}"
    prefix_lib = os.path.join(paths["prefix"], "lib")
    old_ld = env.get("LD_LIBRARY_PATH", "")
    env["LD_LIBRARY_PATH"] = f"{prefix_lib}:{old_ld}" if old_ld else prefix_lib
    tmpdir = env.get("TMPDIR") or os.path.join(paths["prefix"], "tmp")
    try:
        os.makedirs(tmpdir, exist_ok=True)
    except OSError:
        tmpdir = "/tmp"
    env["TMPDIR"] = tmpdir
    if lan_ip:
        try:
            ipaddress.IPv4Address(lan_ip)
            env["HAOSCTL_LAN_IP"] = lan_ip
        except ValueError:
            pass
    return env


def try_wake_lock(paths):
    wl = os.path.join(paths["prefix"], "bin", "termux-wake-lock")
    if os.path.isfile(wl) and os.access(wl, os.X_OK):
        def _run():
            try:
                subprocess.run(
                    [wl],
                    stdout=subprocess.DEVNULL,
                    stderr=subprocess.DEVNULL,
                    stdin=subprocess.DEVNULL,
                    env=build_clean_env(paths),
                    timeout=5,
                )
            except Exception:
                pass
        threading.Thread(target=_run, daemon=True).start()


class ThreadingHTTPServer(socketserver.ThreadingMixIn, http.server.HTTPServer):
    daemon_threads = True
    allow_reuse_address = True


def make_handler(paths, token, shutdown_event):
    haos_dir_real = os.path.realpath(paths["haos_dir"])
    bash_bin = os.path.join(paths["prefix"], "bin", "bash")
    if not os.path.isfile(bash_bin):
        bash_bin = "/bin/bash"

    class BridgeHandler(http.server.BaseHTTPRequestHandler):
        protocol_version = "HTTP/1.1"

        def log_message(self, fmt, *args):
            # Keep bridge logs concise and avoid leaking auth headers
            pass

        def _send_json(self, status, obj):
            body = json.dumps(obj, ensure_ascii=False).encode("utf-8")
            self.send_response(status)
            self.send_header("Content-Type", "application/json; charset=utf-8")
            self.send_header("Content-Length", str(len(body)))
            self.send_header("Connection", "close")
            self.end_headers()
            self.wfile.write(body)

        def _check_auth(self):
            auth = self.headers.get("Authorization", "")
            prefix = "Bearer "
            if not auth.startswith(prefix):
                self._send_json(401, {"ok": False, "code": -1, "err": "missing bearer token"})
                return False
            supplied = auth[len(prefix):].strip()
            if not hmac.compare_digest(supplied, token):
                self._send_json(401, {"ok": False, "code": -1, "err": "invalid bearer token"})
                return False
            return True

        def _read_json_body(self):
            try:
                length = int(self.headers.get("Content-Length", "0"))
            except ValueError:
                self._send_json(400, {"ok": False, "code": 2, "err": "invalid Content-Length"})
                return None
            if length < 0 or length > MAX_BODY_BYTES:
                self._send_json(413, {"ok": False, "code": 2, "err": "request body too large"})
                return None
            raw = self.rfile.read(length) if length > 0 else b"{}"
            try:
                data = json.loads(raw.decode("utf-8"))
                if not isinstance(data, dict):
                    raise ValueError("JSON body must be an object")
                return data
            except Exception as e:
                self._send_json(400, {"ok": False, "code": 2, "err": f"bad json: {e}"})
                return None

        def do_GET(self):
            if self.path == "/health":
                if not self._check_auth():
                    return
                self._send_json(200, {
                    "ok": True,
                    "pid": os.getpid(),
                    "uid": os.getuid(),
                    "version": "1",
                    "haosctl_exists": os.path.isfile(paths["haosctl"]),
                    "selinux": read_selinux_context(),
                })
                return
            self._send_json(404, {"ok": False, "code": 2, "err": "not found"})

        def do_POST(self):
            if not self._check_auth():
                return

            if self.path == "/shutdown":
                self._send_json(200, {"ok": True, "stopping": True})
                shutdown_event.set()
                threading.Thread(target=self.server.shutdown, daemon=True).start()
                return

            body = self._read_json_body()
            if body is None:
                return

            if self.path == "/read":
                req_path = body.get("path", "")
                if not isinstance(req_path, str) or not req_path:
                    self._send_json(400, {"ok": False, "code": 2, "err": "missing path"})
                    return
                base = os.path.basename(req_path)
                if base not in ALLOWED_READ_NAMES:
                    self._send_json(403, {"ok": False, "code": 2, "err": f"file not allowed: {base}"})
                    return
                target = os.path.join(paths["haos_dir"], base)
                if not os.path.isfile(target):
                    self._send_json(200, {"ok": False, "code": 6, "out": "", "err": f"file not found: {target}"})
                    return
                real = os.path.realpath(target)
                if os.path.dirname(real) != haos_dir_real:
                    self._send_json(403, {"ok": False, "code": 2, "err": "path escapes haos dir"})
                    return
                try:
                    with open(real, "r", encoding="utf-8", errors="replace") as f:
                        content = f.read(MAX_BODY_BYTES)
                    self._send_json(200, {"ok": True, "code": 0, "out": content, "err": ""})
                except OSError as e:
                    self._send_json(200, {"ok": False, "code": 1, "out": "", "err": str(e)})
                return

            if self.path == "/exec":
                args = body.get("args")
                if not isinstance(args, list) or not args or len(args) > 64:
                    self._send_json(400, {"ok": False, "code": 2, "err": "args must be non-empty list"})
                    return
                clean_args = []
                for a in args:
                    if not isinstance(a, str) or len(a) > 4096 or "\x00" in a:
                        self._send_json(400, {"ok": False, "code": 2, "err": "invalid argument"})
                        return
                    clean_args.append(a)
                if clean_args[0] not in ALLOWED_SUBCOMMANDS:
                    self._send_json(403, {"ok": False, "code": 2, "err": f"disallowed subcommand: {clean_args[0]}"})
                    return
                if not os.path.isfile(paths["haosctl"]):
                    self._send_json(200, {
                        "ok": False,
                        "code": 6,
                        "out": "",
                        "err": f"haosctl not found: {paths['haosctl']}",
                    })
                    return
                stdin_data = body.get("stdin")
                if stdin_data is not None and not isinstance(stdin_data, str):
                    self._send_json(400, {"ok": False, "code": 2, "err": "stdin must be string or null"})
                    return
                timeout = body.get("timeout", 25)
                try:
                    timeout = max(1, min(600, int(timeout)))
                except (TypeError, ValueError):
                    timeout = 25
                lan_ip = body.get("lan_ip")
                if lan_ip is not None and not isinstance(lan_ip, str):
                    lan_ip = None

                cmd = [bash_bin, paths["haosctl"]] + clean_args
                env = build_clean_env(paths, lan_ip=lan_ip)
                try:
                    p = subprocess.run(
                        cmd,
                        input=stdin_data.encode("utf-8") if stdin_data is not None else None,
                        stdout=subprocess.PIPE,
                        stderr=subprocess.PIPE,
                        env=env,
                        timeout=timeout,
                    )
                    out = p.stdout.decode("utf-8", "replace")
                    err = p.stderr.decode("utf-8", "replace")
                    self._send_json(200, {
                        "ok": p.returncode == 0,
                        "code": p.returncode,
                        "out": out,
                        "err": err,
                    })
                except subprocess.TimeoutExpired as e:
                    out = (e.stdout or b"").decode("utf-8", "replace") if isinstance(e.stdout, bytes) else (e.stdout or "")
                    self._send_json(200, {
                        "ok": False,
                        "code": -1,
                        "out": out,
                        "err": f"timeout ({timeout}s)",
                    })
                except Exception as e:
                    self._send_json(200, {"ok": False, "code": -1, "out": "", "err": str(e)})
                return

            self._send_json(404, {"ok": False, "code": 2, "err": "not found"})

    return BridgeHandler


def serve(port):
    paths = get_paths()
    token = load_or_create_token(paths["token_file"])
    shutdown_event = threading.Event()
    handler = make_handler(paths, token, shutdown_event)

    try:
        server = ThreadingHTTPServer(("127.0.0.1", port), handler)
    except OSError as e:
        sys.stderr.write(f"haos_bridge: bind 127.0.0.1:{port} failed: {e}\n")
        return 1

    with open(paths["pid_file"], "w", encoding="utf-8") as f:
        f.write(str(os.getpid()) + "\n")

    def _on_sig(signum, frame):
        shutdown_event.set()
        threading.Thread(target=server.shutdown, daemon=True).start()

    signal.signal(signal.SIGTERM, _on_sig)
    signal.signal(signal.SIGINT, _on_sig)
    try_wake_lock(paths)

    try:
        server.serve_forever(poll_interval=0.5)
    finally:
        server.server_close()
        try:
            if os.path.isfile(paths["pid_file"]):
                with open(paths["pid_file"], "r", encoding="utf-8") as f:
                    if f.read().strip() == str(os.getpid()):
                        os.unlink(paths["pid_file"])
        except OSError:
            pass
    return 0


def ensure(port):
    paths = get_paths()
    token = load_or_create_token(paths["token_file"])
    info = check_health(port, token, timeout=1.0)
    if info and info.get("ok"):
        print(json.dumps({
            "ok": True,
            "port": port,
            "token": token,
            "pid": info.get("pid", 0),
            "started": False,
            "selinux": info.get("selinux", ""),
            "haosctl_exists": info.get("haosctl_exists", False),
        }, ensure_ascii=False))
        return 0

    # Stop stale pid if present
    try:
        if os.path.isfile(paths["pid_file"]):
            old_pid = int(open(paths["pid_file"], "r", encoding="utf-8").read().strip())
            if old_pid > 1 and old_pid != os.getpid():
                os.kill(old_pid, signal.SIGTERM)
                time.sleep(0.3)
    except Exception:
        pass

    script = os.path.abspath(__file__)
    log_f = open(paths["log_file"], "a", encoding="utf-8")
    try:
        subprocess.Popen(
            [sys.executable, script, "--serve", "--port", str(port)],
            stdin=subprocess.DEVNULL,
            stdout=log_f,
            stderr=log_f,
            start_new_session=True,
            close_fds=True,
            env=build_clean_env(paths),
        )
    finally:
        log_f.close()

    deadline = time.time() + 6.0
    while time.time() < deadline:
        info = check_health(port, token, timeout=0.8)
        if info and info.get("ok"):
            print(json.dumps({
                "ok": True,
                "port": port,
                "token": token,
                "pid": info.get("pid", 0),
                "started": True,
                "selinux": info.get("selinux", ""),
                "haosctl_exists": info.get("haosctl_exists", False),
            }, ensure_ascii=False))
            return 0
        time.sleep(0.2)

    sys.stderr.write("haos_bridge: failed to start daemon within 6s\n")
    print(json.dumps({"ok": False, "port": port, "err": "daemon failed to start"}, ensure_ascii=False))
    return 1


def main():
    p = argparse.ArgumentParser(description="haosctl non-root localhost bridge")
    p.add_argument("--port", type=int, default=int(os.environ.get("HAOS_BRIDGE_PORT", DEFAULT_PORT)))
    g = p.add_mutually_exclusive_group(required=True)
    g.add_argument("--ensure", action="store_true")
    g.add_argument("--serve", action="store_true")
    args = p.parse_args()
    if not (1024 <= args.port <= 65535):
        sys.stderr.write("haos_bridge: port must be 1024-65535\n")
        return 2
    if args.ensure:
        return ensure(args.port)
    return serve(args.port)


if __name__ == "__main__":
    sys.exit(main())
