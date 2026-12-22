#!/usr/bin/env python3
"""Tests for tool/mobsf_scan.py: the MobSF API key must never reach curl's argv.

    python3 -m unittest -v tool/test_mobsf_scan.py
"""

from __future__ import annotations

import http.server
import shutil
import subprocess
import sys
import tempfile
import threading
import unittest
from pathlib import Path
from unittest import mock

sys.path.insert(0, str(Path(__file__).resolve().parent))

import mobsf_scan  # noqa: E402

# Assembled at run time so no key-shaped literal sits in the repository.
FAKE_KEY = "fake-" + "mobsf-" + "key-" + "0123456789"
FAKE_HEADER = f"Authorization: {FAKE_KEY}\n".encode("utf-8")

CANNED = {
    "/api/v1/upload": b'{"status": "success", "hash": "abc123"}',
    "/api/v1/scan": b'{"appsec": {"security_score": 50}}',
    "/api/v1/report_json": b'{"ok": true}',
    "/api/v1/download_pdf": b"%PDF-1.4",
}


class FakeCurlTest(unittest.TestCase):
    """Every MobSF call, with curl replaced by a recorder (no network)."""

    def setUp(self) -> None:
        self.tmp = tempfile.TemporaryDirectory()
        self.apk = Path(self.tmp.name) / "app.apk"
        self.apk.write_bytes(b"not a real apk")
        self.client = mobsf_scan.MobSF("http://mobsf.invalid:8000", FAKE_KEY)
        self.calls: list[tuple[list[str], bytes | None]] = []

    def tearDown(self) -> None:
        self.tmp.cleanup()

    def fake_run(self, argv, **kwargs):
        self.calls.append((list(argv), kwargs.get("input")))
        path = "/" + argv[-1].split("/", 3)[3]
        return subprocess.CompletedProcess(argv, 0, stdout=CANNED[path], stderr=b"")

    def test_key_never_in_argv_for_any_call(self) -> None:
        with mock.patch.object(mobsf_scan.subprocess, "run", side_effect=self.fake_run):
            checksum = self.client.upload(self.apk)
            self.client.scan(checksum)
            self.client.report_json(checksum)
            self.client.pdf(checksum)

        self.assertEqual(len(self.calls), 4)
        for argv, stdin in self.calls:
            for arg in argv:
                self.assertNotIn(FAKE_KEY, arg, f"key leaked into argv: {argv[-1]}")
            self.assertIn("--header", argv)
            self.assertEqual(argv[argv.index("--header") + 1], "@-", argv[-1])
            self.assertEqual(stdin, FAKE_HEADER, argv[-1])


class RealCurlTest(unittest.TestCase):
    """Real curl against a loopback server that checks the Authorization header."""

    @classmethod
    def setUpClass(cls) -> None:
        if shutil.which("curl") is None:
            raise unittest.SkipTest("curl is not installed")

        class Handler(http.server.BaseHTTPRequestHandler):
            def log_message(self, *_args) -> None:
                pass

            def do_POST(self) -> None:  # noqa: N802 - stdlib naming
                length = int(self.headers.get("Content-Length", 0))
                self.rfile.read(length)
                if self.headers.get("Authorization") != FAKE_KEY:
                    self.send_response(401)
                    self.end_headers()
                    self.wfile.write(b'{"error": "bad key"}')
                    return
                body = CANNED.get(self.path, b"{}")
                self.send_response(200)
                self.send_header("Content-Length", str(len(body)))
                self.end_headers()
                self.wfile.write(body)

        cls.server = http.server.ThreadingHTTPServer(("127.0.0.1", 0), Handler)
        cls.thread = threading.Thread(target=cls.server.serve_forever, daemon=True)
        cls.thread.start()
        cls.url = f"http://127.0.0.1:{cls.server.server_address[1]}"

    @classmethod
    def tearDownClass(cls) -> None:
        if hasattr(cls, "server"):
            cls.server.shutdown()
            cls.server.server_close()

    def setUp(self) -> None:
        self.tmp = tempfile.TemporaryDirectory()
        self.apk = Path(self.tmp.name) / "app.apk"
        self.apk.write_bytes(b"not a real apk")

    def tearDown(self) -> None:
        self.tmp.cleanup()

    def test_real_curl_sends_key_and_argv_is_clean(self) -> None:
        client = mobsf_scan.MobSF(self.url, FAKE_KEY)
        real_run = subprocess.run
        with mock.patch.object(
            mobsf_scan.subprocess, "run", wraps=real_run
        ) as spy:
            checksum = client.upload(self.apk)
            self.assertEqual(checksum, "abc123")
            self.assertEqual(client.scan(checksum)["appsec"]["security_score"], 50)
            self.assertEqual(client.report_json(checksum), CANNED["/api/v1/report_json"])
            self.assertEqual(client.pdf(checksum), CANNED["/api/v1/download_pdf"])

        self.assertEqual(spy.call_count, 4)
        for call in spy.call_args_list:
            argv = call.args[0]
            for arg in argv:
                self.assertNotIn(FAKE_KEY, arg, f"key leaked into argv: {argv[-1]}")


if __name__ == "__main__":
    unittest.main()
