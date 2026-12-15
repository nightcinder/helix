"""Tests for tools/build-private-apk.sh.

Run: python3 -m unittest -v tools/test_build_private_apk.py
"""
import os
import re
import shutil
import subprocess
import tempfile
import unittest

REPO_ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SCRIPT_PATH = os.path.join(REPO_ROOT, "tools", "build-private-apk.sh")
GRADLE_PATH = os.path.join(REPO_ROOT, "app", "build.gradle.kts")


def parse_site_variables():
    with open(GRADLE_PATH, "r", encoding="utf-8") as fh:
        text = re.sub(r"//.*", "", fh.read())
    match = re.search(r"\bval\s+SITE_VARIABLES\s*=\s*listOf\s*\((.*?)\)", text, re.DOTALL)
    if not match:
        raise AssertionError("SITE_VARIABLES not found in app/build.gradle.kts")
    return re.findall(r'"([A-Za-z_][A-Za-z0-9_]*)"', match.group(1))


def clean_env(extra=None):
    env = {k: v for k, v in os.environ.items() if not k.startswith("HELIX_")}
    if extra:
        env.update(extra)
    return env


class BuildPrivateApkTests(unittest.TestCase):
    def setUp(self):
        self.site_vars = parse_site_variables()
        self.sentinel = "private-sentinel-never-print"

    def test_help_exits_zero(self):
        proc = subprocess.run(
            ["bash", SCRIPT_PATH, "--help"],
            cwd=REPO_ROOT,
            env=clean_env(),
            capture_output=True,
            text=True,
        )
        self.assertEqual(proc.returncode, 0)
        self.assertIn("build-private-apk.sh", proc.stdout)

    def test_missing_all_site_vars_fails_before_gradle(self):
        proc = subprocess.run(
            ["bash", SCRIPT_PATH],
            cwd=REPO_ROOT,
            env=clean_env({"HELIX_SPOTIFY_CLIENT_ID": "abc123"}),
            capture_output=True,
            text=True,
        )
        self.assertNotEqual(proc.returncode, 0)
        self.assertIn("No HELIX_* site deployment variables", proc.stderr)

    def test_process_env_validation_never_prints_values(self):
        with tempfile.TemporaryDirectory() as tmp:
            os.makedirs(os.path.join(tmp, "tools"))
            os.makedirs(os.path.join(tmp, "app"))
            os.makedirs(os.path.join(tmp, "sdk"))
            tmp_script = os.path.join(tmp, "tools", "build-private-apk.sh")
            shutil.copy2(SCRIPT_PATH, tmp_script)
            shutil.copy2(GRADLE_PATH, os.path.join(tmp, "app", "build.gradle.kts"))
            # Missing build-tsnet-aar.sh makes it stop right after env summary.
            proc = subprocess.run(
                ["bash", tmp_script],
                cwd=tmp,
                env=clean_env({
                    "ANDROID_HOME": os.path.join(tmp, "sdk"),
                    "HELIX_TAILNET_STREAM_HOST": self.sentinel,
                }),
                capture_output=True,
                text=True,
            )
            self.assertNotEqual(proc.returncode, 0)
            self.assertIn(f"HELIX_TAILNET_STREAM_HOST={len(self.sentinel)}", proc.stdout)
            self.assertNotIn(self.sentinel, proc.stdout)
            self.assertNotIn(self.sentinel, proc.stderr)

    def test_from_build_config_skips_credentials_in_urls_and_never_prints_values(self):
        with tempfile.TemporaryDirectory() as tmp:
            os.makedirs(os.path.join(tmp, "tools"))
            os.makedirs(os.path.join(tmp, "app"))
            os.makedirs(os.path.join(tmp, "sdk"))
            tmp_script = os.path.join(tmp, "tools", "build-private-apk.sh")
            shutil.copy2(SCRIPT_PATH, tmp_script)
            shutil.copy2(GRADLE_PATH, os.path.join(tmp, "app", "build.gradle.kts"))

            cfg = os.path.join(tmp, "BuildConfig.java")
            with open(cfg, "w", encoding="utf-8") as fh:
                fh.write(
                    'public final class BuildConfig {\n'
                    f'  public static final String HELIX_TAILNET_STREAM_HOST = "{self.sentinel}";\n'
                    '  public static final String HELIX_TERMIX_URL = "https://user:pass@termix.example.com";\n'
                    '}\n'
                )

            proc = subprocess.run(
                ["bash", tmp_script, "--from-build-config", cfg],
                cwd=tmp,
                env=clean_env({"ANDROID_HOME": os.path.join(tmp, "sdk")}),
                capture_output=True,
                text=True,
            )
            self.assertNotEqual(proc.returncode, 0)
            self.assertIn(f"HELIX_TAILNET_STREAM_HOST={len(self.sentinel)}", proc.stdout)
            self.assertIn("HELIX_TERMIX_URL=0", proc.stdout)
            self.assertNotIn(self.sentinel, proc.stdout)
            self.assertNotIn(self.sentinel, proc.stderr)
            self.assertNotIn("user:pass", proc.stdout)
            self.assertNotIn("user:pass", proc.stderr)


if __name__ == "__main__":
    unittest.main()
