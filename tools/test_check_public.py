"""Regression tests for tools/check_public.py.

Run: python3 -m unittest -v tools/test_check_public.py
"""
import contextlib
import io
import os
import subprocess
import sys
import tempfile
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

    def test_escaped_and_encoded_home_paths_fail(self):
        # Split literals so this test file does not itself trip the repo scan.
        users, home, bs = "Us" + "ers", "ho" + "me", "\\"
        cases = (
            f"C:{bs * 4}{users}{bs * 4}alice",
            f"C:{bs}/{users}{bs}/alice",
            f"{bs}/{home}{bs}/alice",
            f"C%3A%5C{users}%5Calice",
            f"C%253A%255C{users}%255Calice",
            f"%2F{home}%2Falice",
            f"C:{bs}u005c{users}{bs}u005calice",
            f"{bs}u002f{home}{bs}x2falice",
            f"/c/{users.lower()}/alice",
            f"/mnt/c/{users}/alice",
            f"{bs * 2}server{bs}C${bs}{users}{bs}alice",
            f"{bs * 2}wsl${bs}Ubuntu{bs}{home}{bs}alice",
            f"{bs * 2}wsl.localhost{bs}Ubuntu{bs}{home}{bs}alice",
            f"{bs * 2}wsl.localhost{bs}Ubuntu{bs}" + "root",
            f"-I/{home}/alice/include",
            "-L/" + "root/lib",
            f"-IC:{bs}{users}{bs}alice",
            f"-v/{home}/alice:/data",
            "-v/" + "root:/data",
            f"docker run -v //c/{users}/alice:/data image",
            f"/{home}/\u00e9mile",
            f"C:{bs}{users}{bs}J\u00f3zef",
            f"/{home}/%C3%A9mile",
            f"/cygdrive/c/{users.lower()}/alice",
            f"/host_mnt/c/{users.lower()}/alice",
            f"/run/desktop/mnt/host/c/{users.lower()}/alice",
            f"{bs}u{{2f}}{home}{bs}u{{002f}}alice",
            f"{bs}057{home}{bs}057alice",
            f"C:{bs}134{users}{bs}134alice",
            f"cwd:{bs}n/" + "root/x",
            f"cwd:{bs * 2}t{bs}/" + "root",
        )
        for sample in cases:
            with self.subTest(sample=sample):
                self.assertEqual(len(kinds(sample)), 1, kinds(sample))

    def test_escaped_placeholders_and_routes_pass(self):
        users, bs = "Us" + "ers", "\\"
        for sample in (
            f"C:{bs * 4}{users}{bs * 4}Public",
            f"C%3A%5C{users}%5C%USERNAME%",
            f"/mnt/c/{users.lower()}/example",
            "https://example.com/a/" + "users/42",
            "<" + bs + "/" + "root>",
        ):
            with self.subTest(sample=sample):
                self.assertEqual(kinds(sample), [])

    def test_encoded_addresses_and_tokens_fail_once(self):
        address = "192.168." + "1.20"
        token = "ghp_" + "a" * 30
        for sample in (f"redirect=%2F%2F{address}", f"\\x2F\\x2F{address}", f"t%3D{token}", address, token):
            with self.subTest(sample=sample):
                self.assertEqual(len(kinds(sample)), 1, kinds(sample))

    def test_network_ranges_inside_escaped_strings_pass(self):
        bs = "\\"
        for sample in (
            f'"10.0.0.0/8{bs}n"',
            f'{bs}"10.0.0.0/8{bs}"',
            f'{{{bs}"net{bs}":{bs}"192.168.1.0/24{bs}"}}',
            f"10.0.0.0/8{bs}t172.16.0.0/12",
        ):
            with self.subTest(sample=sample):
                self.assertEqual(kinds(sample), [])
        self.assertEqual(kinds('"192.168.' + f'1.20{bs}n"'), ["private IPv4 address"])

    def test_wide_and_nul_data_is_scanned(self):
        path = "C:\\" + "Us" + "ers\\J\u00f3zef\\key"
        address = "192.168." + "1.20"
        token = "ghp_" + "a" * 30
        for encoding in ("utf-16", "utf-16-le", "utf-16-be", "utf-32", "utf-32-le", "utf-32-be"):
            for prefix in (b"", b"x", b"ab", b"abc\n\x00\x01"):
                for text in (path, address, token):
                    with self.subTest(encoding=encoding, prefix=prefix, text=text):
                        self.assertTrue(check_public.scan_data(prefix + text.encode(encoding)))
        self.assertTrue(check_public.scan_data(b"\x00\x00binary " + path.encode("utf-8")))
        self.assertEqual(check_public.scan_data("plain text".encode("utf-16")), [])
        appended = check_public.scan_data(b"a\nb\n" + address.encode("utf-16-le"))
        self.assertEqual([kind for _, kind, _ in appended], ["private IPv4 address (UTF-16/32, line may be off)"])

    def test_symlink_target_is_scanned(self):
        with tempfile.TemporaryDirectory() as folder:
            link = os.path.join(folder, "link")
            try:
                os.symlink("/ho" + "me/alice/missing", link)
            except OSError:
                self.skipTest("this system does not allow symlinks")
            self.assertEqual([f[2] for f in check_public.scan_paths([link])], ["personal home path"])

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
