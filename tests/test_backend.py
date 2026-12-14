#!/usr/bin/env python3
"""Automated regression tests for hk_mdns.c, haosctl_cfg.py, and haosctl."""
import json
import os
import shutil
import socket
import struct
import subprocess
import tempfile
import time
import unittest

REPO = os.path.abspath(os.path.join(os.path.dirname(__file__), ".."))
HAOSCTL = os.path.join(REPO, "termux", "haosctl")
CFG_PY = os.path.join(REPO, "termux", "haosctl_cfg.py")
INSTALL_PY = os.path.join(REPO, "termux", "haosctl_install.py")
BRIDGE_PY = os.path.join(REPO, "termux", "haos_bridge.py")
HK_MDNS_C = os.path.join(REPO, "termux", "hk_mdns.c")


def run(cmd, env=None, input_bytes=None, timeout=15):
    merged = os.environ.copy()
    if env:
        merged.update(env)
    return subprocess.run(
        cmd,
        input=input_bytes,
        stdout=subprocess.PIPE,
        stderr=subprocess.PIPE,
        env=merged,
        timeout=timeout,
    )


class TestHkMdns(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.tmp = tempfile.mkdtemp(prefix="test_hk_mdns_")
        cls.bin = os.path.join(cls.tmp, "hk_mdns")
        r = run([
            "cc", "-O2", "-Wall", "-Wextra", "-Wshadow", "-Wconversion", "-Werror",
            "-o", cls.bin, HK_MDNS_C,
        ])
        if r.returncode != 0:
            raise RuntimeError(f"hk_mdns compile failed:\n{r.stderr.decode()}")

    @classmethod
    def tearDownClass(cls):
        shutil.rmtree(cls.tmp, ignore_errors=True)

    def test_check_mode_prints_homekit_and_generic(self):
        tbl = os.path.join(self.tmp, "svc.txt")
        with open(tbl, "w", encoding="utf-8") as f:
            f.write("# comment\n")
            f.write("_hap._tcp.local.|Bridge._hap._tcp.local.|21064|HA|00:11:22:33:44:55|5|1|0|2|0|ABCD\n")
            f.write("_http._tcp.local.|Web._http._tcp.local.|8123|path=%2F&empty\n")
            f.write("_test._tcp.local.|EmptyTxt._test._tcp.local.|9000|\n")
        r = run([self.bin, "-C", "-c", tbl])
        self.assertEqual(r.returncode, 0, r.stderr.decode())
        out = r.stdout.decode()
        self.assertIn("services=3 errors=0", out)
        self.assertIn("c#=5 s#=1", out)
        self.assertIn("txt=path=%2F&empty", out)

    def test_overlong_line_does_not_corrupt_next_line_number(self):
        tbl = os.path.join(self.tmp, "long.txt")
        with open(tbl, "w", encoding="utf-8") as f:
            f.write("_http._tcp.local.|Good1._http._tcp.local.|8080|a=1\n")
            f.write("_http._tcp.local.|" + ("x" * 1200) + "._http._tcp.local.|8081|a=2\n")
            f.write("_http._tcp.local.|BadPort._http._tcp.local.|99999|a=3\n")
        r = run([self.bin, "-C", "-c", tbl])
        self.assertNotEqual(r.returncode, 0)
        err = r.stderr.decode()
        self.assertIn(":2: line too long", err)
        self.assertIn(":3: bad port", err)

    def test_missing_ip_rejected_at_runtime(self):
        tbl = os.path.join(self.tmp, "svc2.txt")
        with open(tbl, "w", encoding="utf-8") as f:
            f.write("_http._tcp.local.|Web._http._tcp.local.|8123|\n")
        r = run([self.bin, "-c", tbl, "-p", "15354"])
        self.assertEqual(r.returncode, 2)
        self.assertIn("missing required -i", r.stderr.decode())

    def test_udp_legacy_unicast_empty_txt_and_dedup(self):
        tbl = os.path.join(self.tmp, "live.txt")
        with open(tbl, "w", encoding="utf-8") as f:
            f.write("_test._tcp.local.|Empty._test._tcp.local.|9000|\n")
        port = 15359
        proc = subprocess.Popen(
            [self.bin, "-c", tbl, "-i", "127.0.0.1", "-p", str(port), "-s", "test-host.local."],
            stdout=subprocess.PIPE,
            stderr=subprocess.PIPE,
        )
        try:
            time.sleep(0.3)
            if proc.poll() is not None:
                # Some sandboxed kernels disallow IP_ADD_MEMBERSHIP on 127.0.0.1
                self.skipTest(f"hk_mdns exited on loopback: {proc.stderr.read().decode()}")
            # Build DNS query with 5 duplicate questions (testing amplification dedup + txid echo)
            qname = b"\x05empty\x05_test\x04_tcp\x05local\x00"
            q1 = qname + struct.pack("!HH", 16, 1)  # TXT IN
            q_ptr = b"\xc0\x0c" + struct.pack("!HH", 16, 1)  # compressed pointer back to offset 12
            pkt = struct.pack("!HHHHHH", 0x1234, 0x0000, 5, 0, 0, 0) + q1 + q_ptr * 4
            s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
            s.settimeout(1.5)
            try:
                s.sendto(pkt, ("127.0.0.1", port))
                resp, _ = s.recvfrom(4096)
                # Must echo legacy unicast txid 0x1234
                self.assertEqual(resp[0:2], b"\x12\x34")
                # Must NOT send 4 extra duplicate responses
                s.settimeout(0.3)
                with self.assertRaises(socket.timeout):
                    s.recvfrom(4096)
                # Verify RFC 6763 Section 6.1: TXT RDLENGTH == 1 and RDATA == 0x00
                # Find TXT type (0x0010) + cache-flush IN (0x8001)
                idx = resp.find(b"\x00\x10\x80\x01")
                self.assertGreater(idx, 0)
                rdlen = struct.unpack("!H", resp[idx + 8:idx + 10])[0]
                self.assertEqual(rdlen, 1)
                self.assertEqual(resp[idx + 10], 0)
            finally:
                s.close()
        finally:
            proc.terminate()
            proc.wait(timeout=5)


class TestHaosctlCfg(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.mkdtemp(prefix="test_cfg_")
        self.cfg_path = os.path.join(self.tmp, "app.config.json")
        self.img_path = os.path.join(self.tmp, "haos.img")
        with open(self.img_path, "wb") as f:
            f.write(b"\x00" * 1024)
        self.env = {"HOME": self.tmp, "HAOSCTL_CONFIG": self.cfg_path}

    def tearDown(self):
        shutil.rmtree(self.tmp, ignore_errors=True)

    def test_init_succeeds_without_existing_image(self):
        r = run(["python3", CFG_PY, "init"], env=self.env)
        self.assertEqual(r.returncode, 0, r.stderr.decode())
        self.assertEqual(r.stdout.decode().strip(), "created")
        data = json.load(open(self.cfg_path, encoding="utf-8"))
        self.assertEqual(data["mdns"]["lan_ip"], "")

    def test_validation_rejects_bad_fields(self):
        run(["python3", CFG_PY, "init"], env=self.env)
        base = json.load(open(self.cfg_path, encoding="utf-8"))
        base["image"] = self.img_path

        # Valid baseline passes
        r = run(["python3", CFG_PY, "set"], env=self.env, input_bytes=json.dumps(base).encode())
        self.assertEqual(r.returncode, 0, r.stderr.decode())

        bad_cases = [
            {"monitor": "tcp:127.0.0.1:0"},
            {"monitor": "tcp:127.0.0.1:99999"},
            {"monitor": "tcp:0.0.0.0:4444"},
            {"image": self.img_path + ",format=qcow2"},
            {"serial_log": "relative/path.log"},
            {"swap_file": "/dev/block/sda1"},
            {"swap_file": "/system/bin/sh"},
            {"mdns": {**base["mdns"], "lan_ip": "999.999.999.999"}},
            {"protect": ["valid", "bad;rm -rf /"]},
        ]
        for patch in bad_cases:
            bad = dict(base)
            bad.update(patch)
            r = run(["python3", CFG_PY, "set"], env=self.env, input_bytes=json.dumps(bad).encode())
            self.assertNotEqual(r.returncode, 0, f"should reject {patch}")

    def test_dump_exports_monitor_port(self):
        run(["python3", CFG_PY, "init"], env=self.env)
        cfg = json.load(open(self.cfg_path, encoding="utf-8"))
        cfg["image"] = self.img_path
        cfg["monitor"] = "tcp:127.0.0.1:4455"
        r = run(["python3", CFG_PY, "set"], env=self.env, input_bytes=json.dumps(cfg).encode())
        self.assertEqual(r.returncode, 0, r.stderr.decode())
        d = run(["python3", CFG_PY, "dump"], env=self.env)
        self.assertEqual(d.returncode, 0)
        self.assertIn("CFG_MONITOR_PORT=4455", d.stdout.decode())


class TestHaosctlBash(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.mkdtemp(prefix="test_haosctl_")
        self.haos_dir = os.path.join(self.tmp, "haos")
        os.makedirs(self.haos_dir)
        self.img = os.path.join(self.haos_dir, "haos.img")
        with open(self.img, "wb") as f:
            f.write(b"\x00" * 4096)
        self.slog = os.path.join(self.haos_dir, "serial.log")
        with open(self.slog, "w", encoding="utf-8") as f:
            f.write("line1\nline2\nline3\n")
        self.mdns_bin = os.path.join(self.haos_dir, "hk_mdns")
        run(["cc", "-O2", "-o", self.mdns_bin, HK_MDNS_C])
        self.mdns_svc = os.path.join(self.haos_dir, "hk_mdns.services.txt")
        with open(self.mdns_svc, "w", encoding="utf-8") as f:
            f.write("_http._tcp.local.|Demo._http._tcp.local.|8123|k=v\n")
        self.env = {
            "HAOSCTL_HOME": self.tmp,
            "HAOSCTL_DIR": self.haos_dir,
            "HAOSCTL_CFG_PY": CFG_PY,
            "HAOSCTL_CONFIG": os.path.join(self.haos_dir, "app.config.json"),
            "HAOSCTL_SKIP_ROOT_CHECK": "1",
            "TMPDIR": self.tmp,
        }
        r = run(["bash", HAOSCTL, "config", "init"], env=self.env)
        assert r.returncode == 0, r.stderr.decode()

    def tearDown(self):
        shutil.rmtree(self.tmp, ignore_errors=True)

    def test_bash_syntax(self):
        r = run(["bash", "-n", HAOSCTL])
        self.assertEqual(r.returncode, 0, r.stderr.decode())

    def test_status_json_strict_rfc8259(self):
        r = run(["bash", HAOSCTL, "status", "--json"], env=self.env)
        self.assertEqual(r.returncode, 0, r.stderr.decode())
        parsed = json.loads(r.stdout.decode())
        self.assertTrue(parsed["ok"])
        self.assertEqual(parsed["ha"]["ui_http"], 0)
        self.assertEqual(parsed["ha"]["ui_port"], 8123)
        self.assertFalse(parsed["qemu"]["running"])

    def test_bare_confirm_flag_does_not_hang(self):
        r = run(["bash", HAOSCTL, "stop", "--confirm"], env=self.env, timeout=5)
        self.assertEqual(r.returncode, 2)

    def test_logs_tail_validates_offset_and_preserves_newline(self):
        for bad in ("-", "1-2", "--1", "abc"):
            r = run(["bash", HAOSCTL, "logs", "tail", "serial", bad, "10"], env=self.env)
            self.assertEqual(r.returncode, 2, f"should reject offset={bad}")

        r1 = run(["bash", HAOSCTL, "logs", "tail", "serial", "-1", "2"], env=self.env)
        self.assertEqual(r1.returncode, 0, r1.stderr.decode())
        d1 = json.loads(r1.stdout.decode())
        self.assertTrue(d1["text"].endswith("\n"))
        self.assertEqual(d1["text"], "line2\nline3\n")

        with open(self.slog, "a", encoding="utf-8") as f:
            f.write("line4\n")
        r2 = run(["bash", HAOSCTL, "logs", "tail", "serial", str(d1["offset"]), "2"], env=self.env)
        d2 = json.loads(r2.stdout.decode())
        self.assertEqual(d1["text"] + d2["text"], "line2\nline3\nline4\n")

    def test_ports_remove_fails_when_monitor_unreachable(self):
        r = run(
            ["bash", HAOSCTL, "ports", "remove", "tcp", "8123", "--confirm", "remove-port"],
            env=self.env,
        )
        self.assertEqual(r.returncode, 8)

    def test_mdns_set_rejects_invalid_without_corrupting_live_file(self):
        before = open(self.mdns_svc, encoding="utf-8").read()
        r = run(
            ["bash", HAOSCTL, "mdns", "set"],
            env=self.env,
            input_bytes=b"bad|line|99999|oops\n",
        )
        self.assertEqual(r.returncode, 2)
        after = open(self.mdns_svc, encoding="utf-8").read()
        self.assertEqual(before, after)

    def test_phantom_status_outputs_valid_json(self):
        r = run(["bash", HAOSCTL, "phantom", "status"], env=self.env)
        self.assertEqual(r.returncode, 0, r.stderr.decode())
        data = json.loads(r.stdout.decode())
        self.assertTrue(data["ok"])
        self.assertIn("disabled", data)

    def test_logs_tail_zero_delta_preserves_host_file(self):
        """Contract v3.1 §4.4: local clear keeps offset == size; refresh returns empty text and reset=False."""
        size_before = os.path.getsize(self.slog)
        r = run(["bash", HAOSCTL, "logs", "tail", "serial", str(size_before), "200"], env=self.env)
        self.assertEqual(r.returncode, 0, r.stderr.decode())
        d = json.loads(r.stdout.decode())
        self.assertTrue(d["ok"])
        self.assertEqual(d["text"], "")
        self.assertFalse(d["reset"])
        self.assertEqual(d["offset"], size_before)
        self.assertEqual(os.path.getsize(self.slog), size_before)

    def test_capabilities_json_v31_contract(self):
        env_nr = dict(self.env, HAOSCTL_MODE="termux_non_root")
        r = run(["bash", HAOSCTL, "capabilities", "--json"], env=env_nr)
        self.assertEqual(r.returncode, 0, r.stderr.decode())
        d = json.loads(r.stdout.decode())
        self.assertTrue(d["ok"])
        self.assertEqual(d["haosctl_version"], "3.1.0")
        self.assertEqual(d["mode"], "termux_non_root")
        self.assertFalse(d["capabilities"]["swap"])
        self.assertFalse(d["capabilities"]["oom_protect"])
        self.assertFalse(d["capabilities"]["phantom_disable"])
        self.assertTrue(d["capabilities"]["mdns"])
        self.assertIn("arch", d["device"])
        self.assertIn("mem_total_mb", d["device"])
        self.assertIn("disk_free_mb", d["device"])

        env_root = dict(self.env, HAOSCTL_MODE="root")
        r2 = run(["bash", HAOSCTL, "capabilities", "--json"], env=env_root)
        self.assertEqual(r2.returncode, 0, r2.stderr.decode())
        d2 = json.loads(r2.stdout.decode())
        self.assertEqual(d2["mode"], "root")
        self.assertTrue(d2["capabilities"]["swap"])
        self.assertTrue(d2["capabilities"]["oom_protect"])
        self.assertTrue(d2["capabilities"]["phantom_disable"])

    def test_status_json_includes_boot_stage(self):
        r = run(["bash", HAOSCTL, "status", "--json"], env=self.env)
        self.assertEqual(r.returncode, 0, r.stderr.decode())
        d = json.loads(r.stdout.decode())
        self.assertEqual(d["boot"]["stage"], "stopped")

    def test_dns_validation_and_stopped_guards(self):
        r_bad = run(["bash", HAOSCTL, "dns", "fallback", "maybe"], env=self.env)
        self.assertEqual(r_bad.returncode, 2)
        r_stopped = run(["bash", HAOSCTL, "dns", "status", "--json"], env=self.env)
        self.assertNotEqual(r_stopped.returncode, 0)

    def test_guest_uptime_anchor_ignores_midline_epoch_brackets(self):
        # Verify start-of-line regex in haosctl ignores NetworkManager [1797073007.6410] epoch timestamps
        sample = (
            "[  424.986375] NetworkManager[387]: <info>  [1797073007.6410] manager: new Veth\n"
            "plain line with [9999999999.1234] inside\n"
        )
        r = run(
            ["bash", "-c", "printf '%s' \"$1\" | tr -d '\\000\\r' | grep -oE '^\\[ *[0-9]+\\.[0-9]+\\]' | tail -1 | tr -d ' []'", "_", sample]
        )
        self.assertEqual(r.returncode, 0)
        self.assertEqual(r.stdout.decode().strip().split(".")[0], "424")

    def test_daemon_spawns_close_flock_fds(self):
        # Prevent background daemons (tmux/hk_mdns/sshd) from inheriting flock FD 200/201
        src = open(HAOSCTL, encoding="utf-8").read()
        for needle in (
            'setsid nohup "$MDNS_BIN"',
            'setsid nohup "$PREFIX/bin/sshd"',
            'tmux new-session -d -s haos',
            'tmux new-session -d -s mon',
        ):
            idx = src.find(needle)
            self.assertGreater(idx, 0, f"missing {needle}")
            snippet = src[idx:idx + 400]
            self.assertIn("200>&-", snippet, f"{needle} must close flock FD 200")


class TestHaosBridge(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.mkdtemp(prefix="test_bridge_")
        self.haos_dir = os.path.join(self.tmp, "haos")
        os.makedirs(os.path.join(self.haos_dir, "work"), exist_ok=True)
        shutil.copyfile(HAOSCTL, os.path.join(self.haos_dir, "haosctl"))
        os.chmod(os.path.join(self.haos_dir, "haosctl"), 0o755)
        shutil.copyfile(CFG_PY, os.path.join(self.haos_dir, "haosctl_cfg.py"))
        with open(os.path.join(self.haos_dir, "hk_mdns.services.txt"), "w", encoding="utf-8") as f:
            f.write("_http._tcp.local.|Demo._http._tcp.local.|8123|a=1\n")
        # Pick an ephemeral free localhost port
        s = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
        s.bind(("127.0.0.1", 0))
        self.port = s.getsockname()[1]
        s.close()
        self.env = {
            **os.environ,
            "HOME": self.tmp,
            "HAOSCTL_HOME": self.tmp,
            "HAOSCTL_DIR": self.haos_dir,
            "HAOSCTL_PREFIX": "/usr",
        }
        self.proc = subprocess.Popen(
            ["python3", BRIDGE_PY, "--serve", "--port", str(self.port)],
            env=self.env,
            stdout=subprocess.PIPE,
            stderr=subprocess.PIPE,
        )
        tok_path = os.path.join(self.haos_dir, "work", ".bridge_token")
        for _ in range(30):
            if os.path.isfile(tok_path):
                with open(tok_path, encoding="utf-8") as tf:
                    self.token = tf.read().strip()
                if self.token:
                    break
            time.sleep(0.1)
        time.sleep(0.2)

    def tearDown(self):
        if self.proc.poll() is None:
            self.proc.terminate()
            try:
                self.proc.wait(timeout=5)
            except subprocess.TimeoutExpired:
                self.proc.kill()
        if self.proc.stdout:
            self.proc.stdout.close()
        if self.proc.stderr:
            self.proc.stderr.close()
        shutil.rmtree(self.tmp, ignore_errors=True)

    def _req(self, method, path, body=None, token=None):
        import urllib.error
        import urllib.request
        headers = {"Content-Type": "application/json"}
        if token is not None:
            headers["Authorization"] = f"Bearer {token}"
        data = json.dumps(body).encode("utf-8") if body is not None else None
        req = urllib.request.Request(f"http://127.0.0.1:{self.port}{path}", data=data, headers=headers, method=method)
        try:
            with urllib.request.urlopen(req, timeout=5) as r:
                return r.status, json.loads(r.read().decode("utf-8"))
        except urllib.error.HTTPError as e:
            return e.code, json.loads(e.read().decode("utf-8"))

    def test_auth_and_whitelist_enforcement(self):
        code, _ = self._req("GET", "/health", token=None)
        self.assertEqual(code, 401)
        code, _ = self._req("GET", "/health", token="wrong-token")
        self.assertEqual(code, 401)

        code, body = self._req("GET", "/health", token=self.token)
        self.assertEqual(code, 200)
        self.assertTrue(body["ok"])

        # Disallowed subcommand must be rejected with 403
        code, _ = self._req("POST", "/exec", {"args": ["bash", "-c", "id"]}, token=self.token)
        self.assertEqual(code, 403)

        # Path traversal on /read must be rejected with 403
        code, _ = self._req("POST", "/read", {"path": "/etc/passwd"}, token=self.token)
        self.assertEqual(code, 403)

        # Allowed /read succeeds
        code, body = self._req("POST", "/read", {"path": os.path.join(self.haos_dir, "hk_mdns.services.txt")}, token=self.token)
        self.assertEqual(code, 200)
        self.assertTrue(body["ok"])
        self.assertIn("Demo._http._tcp.local.", body["out"])

        # Allowed /exec runs haosctl capabilities --json
        code, body = self._req("POST", "/exec", {"args": ["capabilities", "--json"]}, token=self.token)
        self.assertEqual(code, 200)
        self.assertEqual(body["code"], 0)
        parsed = json.loads(body["out"])
        self.assertEqual(parsed["mode"], "termux_non_root")

        # "dns" must be allowlisted in bridge (reaches haosctl rather than returning 403)
        code, body = self._req("POST", "/exec", {"args": ["dns", "fallback", "invalid"]}, token=self.token)
        self.assertEqual(code, 200)
        self.assertEqual(body["code"], 2)


class TestHaosctlInstall(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.mkdtemp(prefix="test_install_")
        self.haos_dir = os.path.join(self.tmp, "haos")
        os.makedirs(os.path.join(self.haos_dir, "work"), exist_ok=True)
        for src_p, dst_n, mode in [
            (HAOSCTL, "haosctl", 0o755),
            (CFG_PY, "haosctl_cfg.py", 0o755),
            (INSTALL_PY, "haosctl_install.py", 0o755),
            (HK_MDNS_C, "hk_mdns.c", 0o644),
        ]:
            dst = os.path.join(self.haos_dir, dst_n)
            shutil.copyfile(src_p, dst)
            os.chmod(dst, mode)
        self.env = {
            "HOME": self.tmp,
            "HAOSCTL_HOME": self.tmp,
            "HAOSCTL_PREFIX": "/usr",
            "HAOSCTL_DIR": self.haos_dir,
            "HAOSCTL_CFG_PY": os.path.join(self.haos_dir, "haosctl_cfg.py"),
            "HAOSCTL_INSTALL_PY": os.path.join(self.haos_dir, "haosctl_install.py"),
            "HAOSCTL_CONFIG": os.path.join(self.haos_dir, "app.config.json"),
            "HAOSCTL_FAKE_ARCH": "aarch64",
            "HAOSCTL_FAKE_SDK": "31",
            "HAOSCTL_FAKE_MEM_TOTAL_MB": "7289",
            "HAOSCTL_FAKE_DISK_FREE_MB": "20480",
            "HAOSCTL_INSTALL_SKIP_PACKAGES": "1",
            "HAOSCTL_INSTALL_NO_TMUX": "1",
            "TMPDIR": self.tmp,
        }

    def tearDown(self):
        shutil.rmtree(self.tmp, ignore_errors=True)

    def test_release_asset_selection_skips_rpi_only_release(self):
        import importlib.util
        spec = importlib.util.spec_from_file_location("haosctl_install", INSTALL_PY)
        mod = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(mod)
        releases = [
            {
                "tag_name": "18.5",
                "draft": False,
                "prerelease": False,
                "assets": [
                    {"name": "haos_rpi5-64-18.5.img.xz", "size": 300, "browser_download_url": "https://x/rpi5"},
                ],
            },
            {
                "tag_name": "18.5.rc1",
                "draft": False,
                "prerelease": True,
                "assets": [
                    {"name": "haos_generic-aarch64-18.5.rc1.qcow2.xz", "size": 340, "browser_download_url": "https://x/rc1"},
                ],
            },
            {
                "tag_name": "18.4",
                "draft": False,
                "prerelease": False,
                "assets": [
                    {"name": "haos_ova-18.4.qcow2.xz", "size": 485, "browser_download_url": "https://x/ova"},
                    {"name": "haos_generic-aarch64-18.4.qcow2.xz", "size": 327, "browser_download_url": "https://x/18.4.qcow2.xz"},
                ],
            },
        ]
        chosen = mod.select_haos_asset_from_releases(releases)
        self.assertIsNotNone(chosen)
        self.assertEqual(chosen["tag"], "18.4")
        self.assertEqual(chosen["name"], "haos_generic-aarch64-18.4.qcow2.xz")

        # Verify RAM recommendation tiers
        self.assertEqual(mod.recommend_memory_and_swap(3500, "root"), (1536, 2048))
        self.assertEqual(mod.recommend_memory_and_swap(4096, "root"), (2048, 2048))
        self.assertEqual(mod.recommend_memory_and_swap(7289, "termux_non_root"), (2560, 0))

    def test_preflight_blocks_low_disk_and_detects_existing_image(self):
        low_env = dict(self.env, HAOSCTL_FAKE_DISK_FREE_MB="4096")
        r = run(["bash", HAOSCTL, "install", "preflight", "--json"], env=low_env)
        self.assertEqual(r.returncode, 0, r.stderr.decode())
        d = json.loads(r.stdout.decode())
        self.assertFalse(d["ready"])
        disk_chk = [c for c in d["checks"] if c["id"] == "disk"][0]
        self.assertEqual(disk_chk["status"], "fail")

        # Create dummy haos.img and verify existing_install=True
        img = os.path.join(self.haos_dir, "haos.img")
        with open(img, "wb") as f:
            f.write(b"\x00" * 4096)
        r2 = run(["bash", HAOSCTL, "install", "preflight", "--json"], env=self.env)
        self.assertEqual(r2.returncode, 0, r2.stderr.decode())
        d2 = json.loads(r2.stdout.decode())
        self.assertTrue(d2["ready"])
        self.assertTrue(d2["existing_install"])

    def test_rejects_x86_64_ova_and_html_error_page(self):
        # 1. x86_64 / OVA URL rejected immediately at CLI validation
        r = run(
            ["bash", HAOSCTL, "install", "start", "--image-url", "https://example.com/haos_ova-18.4.qcow2.xz"],
            env=self.env,
        )
        self.assertEqual(r.returncode, 2)
        self.assertIn("不兼容镜像", r.stderr.decode())

        # 2. Local HTML file disguised as .qcow2.xz rejected in S4
        fake_html = os.path.join(self.tmp, "haos_generic-aarch64-18.4.qcow2.xz")
        with open(fake_html, "wb") as f:
            f.write(b"<!DOCTYPE html><html><body>404 Not Found</body></html>" + b" " * 600)
        r2 = run(
            ["python3", INSTALL_PY, "start", "--image-file", fake_html, "--no-boot", "--foreground"],
            env=self.env,
        )
        self.assertNotEqual(r2.returncode, 0)
        st = json.loads(run(["bash", HAOSCTL, "install", "status", "--json"], env=self.env).stdout.decode())
        self.assertEqual(st["state"], "failed")
        self.assertIn("HTML", st["error"])

    def test_existing_image_protected_and_takeover_succeeds(self):
        img = os.path.join(self.haos_dir, "haos.img")
        sentinel = b"EXISTING_HAOS_IMAGE_SENTINEL" * 200
        with open(img, "wb") as f:
            f.write(sentinel)

        # Without explicit --existing-policy, start MUST refuse (rc=2) and keep haos.img untouched
        r_refuse = run(["bash", HAOSCTL, "install", "start", "--no-boot"], env=self.env)
        self.assertEqual(r_refuse.returncode, 2)
        with open(img, "rb") as f:
            self.assertEqual(f.read(), sentinel)

        # With --existing-policy takeover, completes S0-S6 without touching haos.img
        r_take = run(
            ["python3", INSTALL_PY, "start", "--existing-policy", "takeover", "--no-boot", "--foreground"],
            env=self.env,
        )
        self.assertEqual(r_take.returncode, 0, r_take.stderr.decode())
        st = json.loads(run(["bash", HAOSCTL, "install", "status", "--json"], env=self.env).stdout.decode())
        self.assertEqual(st["state"], "done")
        with open(img, "rb") as f:
            self.assertEqual(f.read(), sentinel)

        # Verify install logs protocol + zero-delta
        r_l1 = run(["bash", HAOSCTL, "install", "logs", "-1", "50"], env=self.env)
        self.assertEqual(r_l1.returncode, 0)
        d1 = json.loads(r_l1.stdout.decode())
        self.assertTrue(d1["ok"])
        self.assertGreater(d1["size"], 0)
        r_l2 = run(["bash", HAOSCTL, "install", "logs", str(d1["offset"]), "50"], env=self.env)
        d2 = json.loads(r_l2.stdout.decode())
        self.assertEqual(d2["text"], "")
        self.assertFalse(d2["reset"])

    def test_download_resume_from_partial_file_and_cancel_cleans_tmp(self):
        import hashlib
        import http.server
        import lzma
        import threading

        # Deterministic incompressible payload so the .xz archive exceeds validate_image_magic's 512-byte floor
        raw_blob = b"".join(hashlib.sha256(f"haos-chunk-{i}".encode()).digest() for i in range(64))
        payload = lzma.compress(raw_blob)
        self.assertGreater(len(payload), 512)
        half = len(payload) // 2

        class RangeHandler(http.server.BaseHTTPRequestHandler):
            def log_message(self, fmt, *a):
                pass
            def do_HEAD(self):
                self.send_response(200)
                self.send_header("Content-Length", str(len(payload)))
                self.send_header("Accept-Ranges", "bytes")
                self.end_headers()
            def do_GET(self):
                rng = self.headers.get("Range", "")
                if rng.startswith("bytes="):
                    start = int(rng.split("=", 1)[1].split("-", 1)[0])
                    chunk = payload[start:]
                    self.send_response(206)
                    self.send_header("Content-Range", f"bytes {start}-{len(payload)-1}/{len(payload)}")
                    self.send_header("Content-Length", str(len(chunk)))
                    self.end_headers()
                    self.wfile.write(chunk)
                else:
                    self.send_response(200)
                    self.send_header("Content-Length", str(len(payload)))
                    self.end_headers()
                    self.wfile.write(payload)

        srv = http.server.HTTPServer(("127.0.0.1", 0), RangeHandler)
        port = srv.server_address[1]
        t = threading.Thread(target=srv.serve_forever, daemon=True)
        t.start()
        try:
            dl_dir = os.path.join(self.haos_dir, "downloads")
            os.makedirs(dl_dir, exist_ok=True)
            fname = "haos_generic-aarch64-18.4.img.xz"
            part = os.path.join(dl_dir, fname + ".part")
            with open(part, "wb") as pf:
                pf.write(payload[:half])

            # Run foreground; S4 should resume the remaining half and pass xz -t,
            # then fail cleanly in S5 (because dummy payload has no FAT partition), leaving archive intact!
            if shutil.which("curl") and shutil.which("xz"):
                run(
                    [
                        "python3", INSTALL_PY, "start",
                        "--image-url", f"http://127.0.0.1:{port}/{fname}",
                        "--no-boot", "--foreground",
                    ],
                    env=self.env,
                    timeout=30,
                )
                dst = os.path.join(dl_dir, fname)
                self.assertTrue(os.path.isfile(dst), "resumed download should complete to final file")
                with open(dst, "rb") as f:
                    self.assertEqual(f.read(), payload)
                st = json.loads(run(["bash", HAOSCTL, "install", "status", "--json"], env=self.env).stdout.decode())
                s4 = [s for s in st["stages"] if s["id"] == "S4_ACQUIRE_IMAGE"][0]
                self.assertEqual(s4["status"], "done")
                self.assertEqual(st["bytes_done"], len(payload))
        finally:
            srv.shutdown()
            srv.server_close()

        # Verify cancel removes .tmp files while preserving existing downloads & haos.img
        tmp_junk = os.path.join(self.haos_dir, "haos.img.tmp")
        with open(tmp_junk, "wb") as f:
            f.write(b"temp")
        r_c = run(["bash", HAOSCTL, "install", "cancel"], env=self.env)
        self.assertEqual(r_c.returncode, 0, r_c.stderr.decode())
        self.assertFalse(os.path.exists(tmp_junk))


if __name__ == "__main__":
    unittest.main()
