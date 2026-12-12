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


if __name__ == "__main__":
    unittest.main()
