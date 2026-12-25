"""Tests for tools/build-debug-op.sh.

Run: python3 -m unittest -v tools/test_build_debug_op.py
"""
import json
import os
import re
import shutil
import subprocess
import tempfile
import unittest

REPO_ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SCRIPT_PATH = os.path.join(REPO_ROOT, "tools", "build-debug-op.sh")
GRADLE_PATH = os.path.join(REPO_ROOT, "app", "build.gradle.kts")


def parse_site_variables():
    with open(GRADLE_PATH, "r", encoding="utf-8") as fh:
        text = re.sub(r"//.*", "", fh.read())
    match = re.search(r"\bval\s+SITE_VARIABLES\s*=\s*listOf\s*\((.*?)\)", text, re.DOTALL)
    if not match:
        raise AssertionError("SITE_VARIABLES not found in app/build.gradle.kts")
    return re.findall(r'"([A-Za-z_][A-Za-z0-9_]*)"', match.group(1))


def make_clean_env(json_payload, extra_env=None):
    env = {
        k: v
        for k, v in os.environ.items()
        if not k.startswith("HELIX_") and k not in ("OP_JSON_CMD", "OP_SSH_HOST")
    }
    env["OP_JSON_CMD"] = (
        "python3 -c 'import os; print(os.environ[\"TEST_OP_JSON\"])'"
    )
    env["TEST_OP_JSON"] = json.dumps(json_payload)
    if extra_env:
        env.update(extra_env)
    return env


class BuildDebugOpTests(unittest.TestCase):
    def setUp(self):
        self.site_vars = parse_site_variables()
        self.all_vars = self.site_vars + ["HELIX_SPOTIFY_CLIENT_ID"]
        self.sentinel = "dummy-sentinel-value-never-print"

    def _base_items(self):
        return [
            {"name": name, "value": f"{self.sentinel}-{idx}"}
            for idx, name in enumerate(self.all_vars)
        ]

    def test_blank_value_fails_before_gradle(self):
        items = self._base_items()
        items[0]["value"] = "   "
        blanked_name = items[0]["name"]

        proc = subprocess.run(
            ["bash", SCRIPT_PATH],
            cwd=REPO_ROOT,
            env=make_clean_env(items),
            capture_output=True,
            text=True,
        )
        self.assertNotEqual(proc.returncode, 0)
        self.assertIn(blanked_name, proc.stderr)
        self.assertNotIn(self.sentinel, proc.stdout)
        self.assertNotIn(self.sentinel, proc.stderr)

    def test_missing_spotify_client_id_fails_before_gradle(self):
        items = [item for item in self._base_items() if item["name"] != "HELIX_SPOTIFY_CLIENT_ID"]

        proc = subprocess.run(
            ["bash", SCRIPT_PATH],
            cwd=REPO_ROOT,
            env=make_clean_env(items),
            capture_output=True,
            text=True,
        )
        self.assertNotEqual(proc.returncode, 0)
        self.assertIn("HELIX_SPOTIFY_CLIENT_ID", proc.stderr)
        self.assertNotIn(self.sentinel, proc.stdout)
        self.assertNotIn(self.sentinel, proc.stderr)

    def test_caller_env_fills_gap_without_leaking_values(self):
        gap_var = "HELIX_TAILNET_STREAM_HOST"
        self.assertIn(gap_var, self.site_vars)
        items = [item for item in self._base_items() if item["name"] != gap_var]

        with tempfile.TemporaryDirectory() as tmp:
            os.makedirs(os.path.join(tmp, "tools"))
            os.makedirs(os.path.join(tmp, "app"))
            tmp_script = os.path.join(tmp, "tools", "build-debug-op.sh")
            shutil.copy2(SCRIPT_PATH, tmp_script)
            shutil.copy2(GRADLE_PATH, os.path.join(tmp, "app", "build.gradle.kts"))

            # Missing in both 1Password and caller env -> fails at env validation.
            missing_proc = subprocess.run(
                ["bash", tmp_script],
                cwd=tmp,
                env=make_clean_env(items),
                capture_output=True,
                text=True,
            )
            self.assertNotEqual(missing_proc.returncode, 0)
            self.assertIn(gap_var, missing_proc.stderr)
            self.assertNotIn("helixtsnet.aar", missing_proc.stderr)

            # Filled via caller env -> passes env validation and reaches prereq check.
            gap_value = "host.example.ts.net"
            filled_proc = subprocess.run(
                ["bash", tmp_script],
                cwd=tmp,
                env=make_clean_env(items, {gap_var: gap_value}),
                capture_output=True,
                text=True,
            )
            self.assertNotEqual(filled_proc.returncode, 0)
            self.assertNotIn("Missing or blank required Helix build variable", filled_proc.stderr)
            self.assertIn("helixtsnet.aar", filled_proc.stderr)
            self.assertIn("media-plezy/build/host/outputs/repo", filled_proc.stderr)
            self.assertNotIn(gap_value, filled_proc.stdout)
            self.assertNotIn(gap_value, filled_proc.stderr)
            self.assertNotIn(self.sentinel, filled_proc.stdout)
            self.assertNotIn(self.sentinel, filled_proc.stderr)

    def test_optional_tailnet_home_host_allows_blank_and_accepts_caller_env(self):
        self._assert_optional("HELIX_TAILNET_HOME_HOST", "proxy.example.ts.net")

    def test_optional_house_url_allows_blank_and_accepts_caller_env(self):
        self._assert_optional("HELIX_HOUSE_URL", "https://house.example.com")

    def _assert_optional(self, opt_var, value):
        self.assertIn(opt_var, self.site_vars)
        items = [item for item in self._base_items() if item["name"] != opt_var]

        with tempfile.TemporaryDirectory() as tmp:
            os.makedirs(os.path.join(tmp, "tools"))
            os.makedirs(os.path.join(tmp, "app"))
            tmp_script = os.path.join(tmp, "tools", "build-debug-op.sh")
            shutil.copy2(SCRIPT_PATH, tmp_script)
            shutil.copy2(GRADLE_PATH, os.path.join(tmp, "app", "build.gradle.kts"))

            # Missing in both 1Password and caller env -> still passes env validation.
            missing_proc = subprocess.run(
                ["bash", tmp_script],
                cwd=tmp,
                env=make_clean_env(items),
                capture_output=True,
                text=True,
            )
            self.assertNotEqual(missing_proc.returncode, 0)
            self.assertNotIn("Missing or blank required Helix build variable", missing_proc.stderr)
            self.assertIn("helixtsnet.aar", missing_proc.stderr)
            self.assertNotIn(self.sentinel, missing_proc.stdout)
            self.assertNotIn(self.sentinel, missing_proc.stderr)

            # Supplied via caller env -> accepted without printing its value.
            filled_proc = subprocess.run(
                ["bash", tmp_script],
                cwd=tmp,
                env=make_clean_env(items, {opt_var: value}),
                capture_output=True,
                text=True,
            )
            self.assertNotEqual(filled_proc.returncode, 0)
            self.assertNotIn("Missing or blank required Helix build variable", filled_proc.stderr)
            self.assertIn("helixtsnet.aar", filled_proc.stderr)
            self.assertNotIn(value, filled_proc.stdout)
            self.assertNotIn(value, filled_proc.stderr)


if __name__ == "__main__":
    unittest.main()
