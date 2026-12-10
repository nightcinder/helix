"""Regression tests for tools/check_public.py.

Run: python3 -m unittest -v tools/test_check_public.py
"""
import contextlib
import io
import os
import subprocess
import sys
import unittest
from unittest import mock

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)

import check_public  # noqa: E402
from check_public import scan_text  # noqa: E402


def kinds(text, path=None):
    return [kind for _, kind, _ in scan_text(text, path=path)]


class PublicDataTests(unittest.TestCase):
    def test_private_ipv4_fails(self):
        # Split literals so this test file does not itself trip the repo scan.
        self.assertIn("private IPv4 address", kinds("host 192.168." + "1.20"))
        self.assertIn("private IPv4 address", kinds("host 10.1." + "2.3"))
        self.assertIn("private IPv4 address", kinds("host 172.20." + "0.9"))

    def test_private_ipv4_url_fails(self):
        cases = [
            "http://192.168." + "1.20/path",
            "http://192.168." + "1.0/24",
            "https://user@10.0." + "0.0/8",
            "192.168." + "1.0/path",
            "192.168." + "1.0/24/api",
        ]
        for sample in cases:
            with self.subTest(sample=sample):
                self.assertIn("private IPv4 address", kinds(sample))

    def test_private_ipv4_host_prefix_fails(self):
        cases = [
            "10.1." + "2.3/24",
            "inet 192.168." + "7.42/24",
            "host 192.168." + "7.42/32",
            "host 192.168." + "1.0/32",
        ]
        for sample in cases:
            with self.subTest(sample=sample):
                self.assertIn("private IPv4 address", kinds(sample))

    def test_documentation_and_loopback_pass(self):
        self.assertEqual(kinds("host 192.0.2.10"), [])
        self.assertEqual(kinds("host 198.51.100.20"), [])
        self.assertEqual(kinds("host 127.0.0.1"), [])
        self.assertEqual(kinds("network 10.0.0.0/8"), [])
        self.assertEqual(kinds("network 192.168.1.0/24"), [])
        self.assertEqual(kinds("subnet 172.16.0.0/12."), [])

    def test_personal_paths_fail(self):
        self.assertIn("personal home path", kinds("/home/" + "alice/config.json"))
        self.assertIn("personal Windows home path", kinds(r"C:\Users" + r"\Alice\file.txt"))

    def test_forward_slash_windows_home_fails(self):
        self.assertEqual(
            kinds("C:/Users" + "/Alice/file.txt"),
            ["personal Windows home path"],
        )

    def test_macos_home_fails(self):
        self.assertIn("personal home path", kinds("/Users/" + "alice/config.json"))

    def test_root_home_fails(self):
        cases = (
            "/" + "root/.ssh/id_rsa",
            "cd /" + "root",
            'homePath = "/' + 'root"',
            "cat </" + "root",
            "&lt;/" + "root/secret",
            "&lt;/" + "root",
            "/" + "root&gt;",
            "&lt;" + "/" + "root/.ssh",
            "&lt;/" + "root/x&gt;",
        )
        for sample in cases:
            with self.subTest(sample=sample):
                self.assertIn("personal home path", kinds(sample))

    def test_placeholder_paths_pass(self):
        self.assertEqual(kinds("/home/user/config.json"), [])
        self.assertEqual(kinds("/home/$USER/config.json"), [])
        self.assertEqual(kinds("/Users/user/config.json"), [])
        self.assertEqual(kinds("/Users/$USER/config.json"), [])
        self.assertEqual(kinds("/Users/<user>/config.json"), [])
        self.assertEqual(kinds("$HOME/config.json"), [])
        self.assertEqual(kinds(r"C:\Users\<user>\file.txt"), [])
        self.assertEqual(kinds(r"C:\Users\Public\file.txt"), [])
        self.assertEqual(kinds("C:/Users/<user>/file.txt"), [])
        self.assertEqual(kinds("C:/Users/Public/file.txt"), [])
        self.assertEqual(kinds('ROOT="${BUILD_DIR}/root"'), [])
        self.assertEqual(kinds("root/root"), [])
        self.assertEqual(kinds("/rootfs/etc"), [])
        self.assertEqual(kinds('<root status_code="200"></root>'), [])
        self.assertEqual(kinds("&lt;/" + "root&gt;"), [])
        self.assertEqual(kinds("<ID>x$&lt;/" + "root&gt;</ID>"), [])

    def test_credentials_fail(self):
        self.assertIn("credential-like token", kinds("token ghp_" + "a" * 30))
        self.assertIn("credential-like token", kinds("AKIA" + "A" * 16))
        self.assertIn("credential-like token", kinds("-----BEGIN " + "RSA PRIVATE KEY-----"))

    def test_normal_text_passes(self):
        self.assertEqual(kinds("The bridge listens on port 8788 and returns JSON."), [])

    def test_plex_api_route_passes_while_standalone_home_fails(self):
        self.assertEqual(kinds("/hubs/home/recentlyAdded?type=2&sectionID=1"), [])
        self.assertIn("personal home path", kinds("/home/" + "recently/config.json"))
        self.assertIn("personal home path", kinds("/hubs/home/" + "alice"))
        self.assertIn("personal home path", kinds("/hubs/home/" + "recentlyAddedExtra"))

    def test_upstream_plezy_allowances_are_narrow(self):
        i18n_path = "media-plezy/lib/i18n/en.i18n.json"
        self.assertEqual(kinds("192.168." + "1.100:48632", path=i18n_path), [])
        self.assertIn("private IPv4 address", kinds("192.168." + "1.100", path=i18n_path))
        self.assertIn("private IPv4 address", kinds("192.168." + "1.100:48632", path="app/Main.kt"))
        self.assertEqual(
            kinds('"' + "192.168." + '1.5:5055"', path="media-plezy/lib/screens/settings/seerr_connect_screen.dart"),
            [],
        )
        self.assertEqual(
            kinds("`" + "192.168." + "1.50`", path="media-plezy/lib/services/plex_auth_service.dart"),
            [],
        )
        self.assertIn(
            "private IPv4 address",
            kinds("10.0." + "0.5", path="media-plezy/lib/services/plex_auth_service.dart"),
        )

    def test_upstream_plezy_users_api_allowances_are_narrow(self):
        plezy_path = "media-plezy/lib/services/media_browser_paths.dart"
        for route in (
            "/Users/" + "AuthenticateByName",
            "/Users/" + "AuthenticateWithQuickConnect",
            "/Users/" + "Configuration",
            "/Users/" + "Me",
        ):
            with self.subTest(allowed_route=route):
                self.assertEqual(kinds(f"'{route}'", path=plezy_path), [])
                self.assertIn("personal home path", kinds(f"'{route}'", path="app/Main.kt"))
                self.assertIn("personal home path", kinds(f"'{route}'"))
        self.assertIn(
            "personal home path",
            kinds("'/Users/" + "Me/Documents/secret.txt'", path=plezy_path),
        )
        self.assertIn(
            "personal home path",
            kinds("'/Users/" + "alice/config.json'", path=plezy_path),
        )

    def test_git_files_fails_closed_on_error_and_empty(self):
        failed = subprocess.CompletedProcess(
            ["git", "ls-files", "-z"],
            128,
            stdout=b"",
            stderr=b"fatal: not a git repository\n",
        )
        with mock.patch.object(check_public.subprocess, "run", return_value=failed):
            with self.assertRaises(RuntimeError):
                check_public.git_files()
            err = io.StringIO()
            with contextlib.redirect_stderr(err):
                rc = check_public.main([])
            self.assertNotEqual(rc, 0)
            self.assertIn("git ls-files", err.getvalue())

        empty = subprocess.CompletedProcess(
            ["git", "ls-files", "-z"],
            0,
            stdout=b"",
            stderr=b"",
        )
        with mock.patch.object(check_public.subprocess, "run", return_value=empty):
            with self.assertRaises(RuntimeError):
                check_public.git_files()
            err = io.StringIO()
            with contextlib.redirect_stderr(err):
                rc = check_public.main([])
            self.assertNotEqual(rc, 0)
            self.assertIn("no tracked files", err.getvalue())

        with mock.patch.object(check_public.subprocess, "run", side_effect=FileNotFoundError("git")):
            with self.assertRaises(RuntimeError):
                check_public.git_files()
            err = io.StringIO()
            with contextlib.redirect_stderr(err):
                rc = check_public.main([])
            self.assertNotEqual(rc, 0)
            self.assertIn("git ls-files", err.getvalue())


if __name__ == "__main__":
    unittest.main()
