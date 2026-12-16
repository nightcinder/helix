"""Tests for tools/build-private-apk.sh.

Run: python3 -m unittest -v tools/test_build_private_apk.py
"""
import json
import os
import re
import shutil
import stat
import subprocess
import tempfile
import unittest
import zipfile

REPO_ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SCRIPT_PATH = os.path.join(REPO_ROOT, "tools", "build-private-apk.sh")
TSNET_SCRIPT_PATH = os.path.join(REPO_ROOT, "tools", "build-tsnet-aar.sh")
GRADLE_PATH = os.path.join(REPO_ROOT, "app", "build.gradle.kts")
SETTINGS_PATH = os.path.join(REPO_ROOT, "settings.gradle.kts")
PLEZY_NATIVE_GRADLE_PATH = os.path.join(
    REPO_ROOT, "media-plezy", "native", "plezy_native", "build.gradle.kts"
)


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


def write_executable(path, content):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "w", encoding="utf-8") as fh:
        fh.write(content)
    os.chmod(path, os.stat(path).st_mode | stat.S_IXUSR | stat.S_IXGRP | stat.S_IXOTH)


def write_zip(path, entries):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with zipfile.ZipFile(path, "w") as zf:
        for name, data in entries.items():
            zf.writestr(name, data)


class BuildPrivateApkTests(unittest.TestCase):
    def setUp(self):
        self.site_vars = parse_site_variables()
        self.sentinel = "private-sentinel-never-print"

    def _create_repo_fixture(self, tmp, *, include_flutter=True, apk_abis=("arm64-v8a",), release_signed=False):
        os.makedirs(os.path.join(tmp, "tools"), exist_ok=True)
        os.makedirs(os.path.join(tmp, "app"), exist_ok=True)
        os.makedirs(os.path.join(tmp, "sdk"), exist_ok=True)
        os.makedirs(os.path.join(tmp, "home"), exist_ok=True)
        os.makedirs(os.path.join(tmp, "bin"), exist_ok=True)
        os.makedirs(os.path.join(tmp, "tsnet"), exist_ok=True)
        os.makedirs(os.path.join(tmp, "media-plezy", "lib"), exist_ok=True)
        os.makedirs(os.path.join(tmp, "media-plezy", ".android"), exist_ok=True)

        tmp_script = os.path.join(tmp, "tools", "build-private-apk.sh")
        shutil.copy2(SCRIPT_PATH, tmp_script)
        shutil.copy2(GRADLE_PATH, os.path.join(tmp, "app", "build.gradle.kts"))

        with open(os.path.join(tmp, "tsnet", "go.mod"), "w", encoding="utf-8") as fh:
            fh.write("module example.com/tsnet\n")
        with open(os.path.join(tmp, "media-plezy", "lib", "main.dart"), "w", encoding="utf-8") as fh:
            fh.write("void main() {}\n")

        log_path = os.path.join(tmp, "invocations.jsonl")
        flutter_ver_file = os.path.join(tmp, "flutter_version.txt")
        with open(flutter_ver_file, "w", encoding="utf-8") as fh:
            fh.write("Flutter 3.47.7 • channel stable • https://example.com/flutter.git\n")

        write_executable(
            os.path.join(tmp, "tools", "build-tsnet-aar.sh"),
            f"""#!/usr/bin/env python3
import json, os, zipfile

out_dir = os.environ.get("TSNET_OUTPUT_DIR") or os.path.join({tmp!r}, "app", "libs")
os.makedirs(out_dir, exist_ok=True)
aar_path = os.path.join(out_dir, "helixtsnet.aar")
with zipfile.ZipFile(aar_path, "w") as zf:
    zf.writestr("jni/arm64-v8a/libgojni.so", b"arm64-gojni")
with open({log_path!r}, "a", encoding="utf-8") as fh:
    fh.write(json.dumps({{
        "tool": "build-tsnet-aar",
        "targets": os.environ.get("TSNET_TARGETS", ""),
        "output_dir": os.environ.get("TSNET_OUTPUT_DIR", ""),
    }}) + "\\n")
""",
        )

        if include_flutter:
            write_executable(
                os.path.join(tmp, "bin", "flutter"),
                f"""#!/usr/bin/env python3
import json, os, sys, zipfile

args = sys.argv[1:]
with open({log_path!r}, "a", encoding="utf-8") as fh:
    fh.write(json.dumps({{"tool": "flutter", "args": args}}) + "\\n")

if args[:1] == ["--version"]:
    with open({flutter_ver_file!r}, "r", encoding="utf-8") as fh:
        sys.stdout.write(fh.read())
    sys.exit(0)

if args[:2] == ["pub", "get"]:
    sys.exit(0)

if args[:2] == ["build", "aar"]:
    out_dir = None
    for idx, arg in enumerate(args):
        if arg == "--output" and idx + 1 < len(args):
            out_dir = args[idx + 1]
            break
    if out_dir is None:
        out_dir = os.path.join(os.getcwd(), "build")
    variant = "release" if "--release" in args and "--no-release" not in args else "debug"
    artifact = f"flutter_{{variant}}"
    repo_dir = os.path.join(out_dir, "host", "outputs", "repo", "com", "nightcinder", "helix", "plezy", artifact, "1.0")
    os.makedirs(repo_dir, exist_ok=True)
    with zipfile.ZipFile(os.path.join(repo_dir, f"{{artifact}}-1.0.aar"), "w") as zf:
        zf.writestr("jni/arm64-v8a/libsqlite3.so", b"arm64-sqlite")
    with open(os.path.join(repo_dir, f"{{artifact}}-1.0.pom"), "w", encoding="utf-8") as fh:
        fh.write("<project><artifactId>" + artifact + "</artifactId></project>\\n")
    sys.exit(0)

sys.stderr.write(f"Unexpected flutter args: {{args}}\\n")
sys.exit(1)
""",
            )

        write_executable(
            os.path.join(tmp, "media-plezy", ".android", "gradlew"),
            f"""#!/usr/bin/env python3
import json, sys
with open({log_path!r}, "a", encoding="utf-8") as fh:
    fh.write(json.dumps({{"tool": "plezy-gradlew", "args": sys.argv[1:]}}) + "\\n")
""",
        )

        write_executable(
            os.path.join(tmp, "gradlew"),
            f"""#!/usr/bin/env python3
import json, os, re, sys, zipfile

args = sys.argv[1:]
helix_env = {{k: v for k, v in os.environ.items() if k.startswith("HELIX_")}}
with open({log_path!r}, "a", encoding="utf-8") as fh:
    fh.write(json.dumps({{"tool": "gradlew", "args": args, "helix_env": helix_env}}) + "\\n")

with open({os.path.join(tmp, "app", "build.gradle.kts")!r}, "r", encoding="utf-8") as fh:
    gradle_text = re.sub(r"//.*", "", fh.read())
m = re.search(r"\\bval\\s+SITE_VARIABLES\\s*=\\s*listOf\\s*\\((.*?)\\)", gradle_text, re.DOTALL)
site_vars = re.findall(r'"([A-Za-z_][A-Za-z0-9_]*)"', m.group(1))

props = {{}}
for arg in args:
    if arg.startswith("-P") and "=" in arg:
        k, v = arg[2:].split("=", 1)
        props[k] = v

def site_value(name):
    env_v = os.environ.get(name, "").strip()
    if env_v:
        return env_v
    return props.get(name, "").strip()

variant = "release" if any("assembleRelease" in a for a in args) else "debug"
bc_dir = os.path.join({tmp!r}, "app", "build", "generated", "source", "buildConfig", variant, "com", "onyxlens", "helix")
os.makedirs(bc_dir, exist_ok=True)
spotify = "".join(ch for ch in site_value("HELIX_SPOTIFY_CLIENT_ID") if ch.isalnum())
lines = [
    "package com.onyxlens.helix;",
    "public final class BuildConfig {{",
    f'  public static final String SPOTIFY_CLIENT_ID = "{{spotify}}";',
]
for var_name in site_vars:
    val = site_value(var_name).replace("\\\\", "\\\\\\\\").replace('"', '\\\\"')
    lines.append(f'  public static final String {{var_name}} = "{{val}}";')
lines.append("}}")
with open(os.path.join(bc_dir, "BuildConfig.java"), "w", encoding="utf-8") as fh:
    fh.write("\\n".join(lines) + "\\n")

apk_dir = os.path.join({tmp!r}, "app", "build", "outputs", "apk", variant)
os.makedirs(apk_dir, exist_ok=True)
if variant == "debug":
    apk_name = "app-debug.apk"
elif {release_signed!r}:
    apk_name = "app-release.apk"
else:
    apk_name = "app-release-unsigned.apk"
with zipfile.ZipFile(os.path.join(apk_dir, apk_name), "w") as zf:
    for abi in {list(apk_abis)!r}:
        zf.writestr(f"lib/{{abi}}/libdummy.so", b"so")
""",
        )

        # Build a clean PATH containing tmp/bin plus system tools needed by bash/python/mktemp, excluding any real flutter.
        sys_path = os.pathsep.join(
            p for p in os.environ.get("PATH", "").split(os.pathsep)
            if p and not os.path.isfile(os.path.join(p, "flutter"))
        )
        base_env = clean_env({
            "ANDROID_HOME": os.path.join(tmp, "sdk"),
            "HOME": os.path.join(tmp, "home"),
            "PATH": os.path.join(tmp, "bin") + os.pathsep + sys_path,
        })
        return tmp_script, log_path, flutter_ver_file, base_env

    def _read_invocations(self, log_path):
        if not os.path.isfile(log_path):
            return []
        with open(log_path, "r", encoding="utf-8") as fh:
            return [json.loads(line) for line in fh if line.strip()]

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

    def test_from_build_config_seeds_spotify_client_id(self):
        with tempfile.TemporaryDirectory() as tmp:
            tmp_script, log_path, _, base_env = self._create_repo_fixture(tmp)
            fixture_client_id = "fixturespotifyclientid99"
            cfg = os.path.join(tmp, "BuildConfig.java")
            with open(cfg, "w", encoding="utf-8") as fh:
                fh.write(
                    'public final class BuildConfig {\n'
                    '  public static final String HELIX_TAILNET_STREAM_HOST = "host.example.ts.net";\n'
                    f'  public static final String SPOTIFY_CLIENT_ID = "{fixture_client_id}";\n'
                    '}\n'
                )

            proc = subprocess.run(
                ["bash", tmp_script, "--from-build-config", cfg],
                cwd=tmp,
                env=base_env,
                capture_output=True,
                text=True,
            )
            self.assertEqual(proc.returncode, 0, msg=proc.stderr + proc.stdout)
            self.assertIn(f"HELIX_SPOTIFY_CLIENT_ID={len(fixture_client_id)}", proc.stdout)
            self.assertNotIn(fixture_client_id, proc.stdout)
            self.assertNotIn(fixture_client_id, proc.stderr)
            gradle_calls = [c for c in self._read_invocations(log_path) if c["tool"] == "gradlew"]
            self.assertEqual(len(gradle_calls), 1)
            self.assertEqual(gradle_calls[0]["helix_env"].get("HELIX_SPOTIFY_CLIENT_ID"), fixture_client_id)

    def test_debug_success_isolates_private_artifacts_from_default_paths(self):
        with open(SETTINGS_PATH, "r", encoding="utf-8") as fh:
            self.assertIn("helix.plezyRepo", fh.read())
        with open(GRADLE_PATH, "r", encoding="utf-8") as fh:
            self.assertIn("helix.tsnetAar", fh.read())

        with tempfile.TemporaryDirectory() as tmp:
            tmp_script, log_path, _, base_env = self._create_repo_fixture(tmp)
            shared_tsnet = os.path.join(tmp, "app", "libs", "helixtsnet.aar")
            shared_plezy = os.path.join(
                tmp, "media-plezy", "build", "host", "outputs", "repo",
                "com", "nightcinder", "helix", "plezy", "flutter_debug", "1.0", "flutter_debug-1.0.aar",
            )
            write_zip(shared_tsnet, {
                "jni/arm64-v8a/libgojni.so": b"dual-arm64",
                "jni/x86_64/libgojni.so": b"dual-x86_64",
            })
            write_zip(shared_plezy, {
                "jni/arm64-v8a/libsqlite3.so": b"dual-arm64",
                "jni/x86_64/libsqlite3.so": b"dual-x86_64",
            })
            with open(shared_tsnet, "rb") as fh:
                shared_tsnet_before = fh.read()
            with open(shared_plezy, "rb") as fh:
                shared_plezy_before = fh.read()

            out_apk = os.path.join(tmp, "out", "helix-private.apk")
            env = dict(base_env)
            env["HELIX_TAILNET_STREAM_HOST"] = "host.example.ts.net"
            proc = subprocess.run(
                ["bash", tmp_script, "--output", out_apk],
                cwd=tmp,
                env=env,
                capture_output=True,
                text=True,
            )
            self.assertEqual(proc.returncode, 0, msg=proc.stderr + proc.stdout)
            self.assertTrue(os.path.isfile(out_apk))

            with open(shared_tsnet, "rb") as fh:
                self.assertEqual(fh.read(), shared_tsnet_before)
            with open(shared_plezy, "rb") as fh:
                self.assertEqual(fh.read(), shared_plezy_before)

            calls = self._read_invocations(log_path)
            tsnet_calls = [c for c in calls if c["tool"] == "build-tsnet-aar"]
            flutter_aar_calls = [c for c in calls if c["tool"] == "flutter" and c["args"][:2] == ["build", "aar"]]
            gradle_calls = [c for c in calls if c["tool"] == "gradlew"]
            self.assertEqual(len(tsnet_calls), 1)
            self.assertEqual(tsnet_calls[0]["targets"], "android/arm64")
            self.assertTrue(tsnet_calls[0]["output_dir"].endswith(os.path.join("build", "private-arm64", "tsnet")))

            self.assertEqual(len(flutter_aar_calls), 1)
            self.assertIn("--debug", flutter_aar_calls[0]["args"])
            self.assertIn("--no-release", flutter_aar_calls[0]["args"])
            self.assertIn("--target-platform", flutter_aar_calls[0]["args"])
            self.assertIn("android-arm64", flutter_aar_calls[0]["args"])
            out_idx = flutter_aar_calls[0]["args"].index("--output")
            self.assertTrue(
                flutter_aar_calls[0]["args"][out_idx + 1].endswith(os.path.join("build", "private-arm64", "plezy"))
            )

            self.assertEqual(len(gradle_calls), 1)
            g_args = gradle_calls[0]["args"]
            self.assertIn("--no-daemon", g_args)
            self.assertIn("--max-workers=2", g_args)
            self.assertIn("-Phelix.abiFilters=arm64-v8a", g_args)
            self.assertIn(":app:assembleDebug", g_args)
            expected_tsnet_prop = "-Phelix.tsnetAar=" + os.path.join(tmp, "build", "private-arm64", "tsnet", "helixtsnet.aar")
            expected_plezy_prop = "-Phelix.plezyRepo=" + os.path.join(
                tmp, "build", "private-arm64", "plezy", "host", "outputs", "repo"
            )
            self.assertIn(expected_tsnet_prop, g_args)
            self.assertIn(expected_plezy_prop, g_args)

    def test_release_variant_uses_matching_plezy_dependency_and_builds_release(self):
        with open(PLEZY_NATIVE_GRADLE_PATH, "r", encoding="utf-8") as fh:
            plezy_native_gradle = fh.read()
        self.assertIn('debugCompileOnly("com.nightcinder.helix.plezy:flutter_debug:1.0")', plezy_native_gradle)
        self.assertIn('releaseCompileOnly("com.nightcinder.helix.plezy:flutter_release:1.0")', plezy_native_gradle)
        self.assertNotRegex(
            plezy_native_gradle,
            r'^\s*compileOnly\("com\.nightcinder\.helix\.plezy:flutter_debug:1\.0"\)',
        )

        with tempfile.TemporaryDirectory() as tmp:
            tmp_script, log_path, _, base_env = self._create_repo_fixture(tmp, release_signed=False)
            out_apk = os.path.join(tmp, "out", "helix-release.apk")
            env = dict(base_env)
            env["HELIX_TAILNET_STREAM_HOST"] = "host.example.ts.net"
            proc = subprocess.run(
                ["bash", tmp_script, "--variant", "release", "--output", out_apk],
                cwd=tmp,
                env=env,
                capture_output=True,
                text=True,
            )
            self.assertEqual(proc.returncode, 0, msg=proc.stderr + proc.stdout)
            self.assertTrue(os.path.isfile(out_apk))

            calls = self._read_invocations(log_path)
            flutter_aar_calls = [c for c in calls if c["tool"] == "flutter" and c["args"][:2] == ["build", "aar"]]
            gradle_calls = [c for c in calls if c["tool"] == "gradlew"]
            self.assertEqual(len(flutter_aar_calls), 1)
            self.assertIn("--no-debug", flutter_aar_calls[0]["args"])
            self.assertIn("--no-profile", flutter_aar_calls[0]["args"])
            self.assertIn("--release", flutter_aar_calls[0]["args"])
            self.assertIn(":app:assembleRelease", gradle_calls[0]["args"])

            release_aar = os.path.join(
                tmp, "build", "private-arm64", "plezy", "host", "outputs", "repo",
                "com", "nightcinder", "helix", "plezy", "flutter_release", "1.0", "flutter_release-1.0.aar",
            )
            self.assertTrue(os.path.isfile(release_aar))

    def test_rejects_non_arm64_native_libs_in_apk(self):
        with tempfile.TemporaryDirectory() as tmp:
            tmp_script, _, _, base_env = self._create_repo_fixture(
                tmp, apk_abis=("arm64-v8a", "x86_64")
            )
            out_apk = os.path.join(tmp, "out", "should-not-exist.apk")
            env = dict(base_env)
            env["HELIX_TAILNET_STREAM_HOST"] = "host.example.ts.net"
            proc = subprocess.run(
                ["bash", tmp_script, "--output", out_apk],
                cwd=tmp,
                env=env,
                capture_output=True,
                text=True,
            )
            self.assertNotEqual(proc.returncode, 0)
            self.assertIn("non-arm64-v8a", proc.stderr)
            self.assertFalse(os.path.exists(out_apk))

    def test_plezy_cache_reuse_without_flutter_on_path_and_invalidation(self):
        with tempfile.TemporaryDirectory() as tmp:
            tmp_script, log_path, flutter_ver_file, base_env = self._create_repo_fixture(tmp)
            env = dict(base_env)
            env["HELIX_TAILNET_STREAM_HOST"] = "host.example.ts.net"

            # 1. Cold build creates stamped private Plezy AAR.
            proc1 = subprocess.run(["bash", tmp_script], cwd=tmp, env=env, capture_output=True, text=True)
            self.assertEqual(proc1.returncode, 0, msg=proc1.stderr + proc1.stdout)
            self.assertIn("Plezy AAR cache miss", proc1.stdout)

            # 2. Remove flutter from PATH: stamped AAR must still be reused without aborting.
            shutil.move(os.path.join(tmp, "bin", "flutter"), os.path.join(tmp, "bin", "flutter.bak"))
            os.truncate(log_path, 0)
            proc2 = subprocess.run(["bash", tmp_script], cwd=tmp, env=env, capture_output=True, text=True)
            self.assertEqual(proc2.returncode, 0, msg=proc2.stderr + proc2.stdout)
            self.assertIn("Plezy AAR cache hit", proc2.stdout)
            calls2 = self._read_invocations(log_path)
            self.assertFalse(any(c["tool"] == "flutter" for c in calls2))

            # 3. Changing a Plezy input with flutter absent invalidates cache and fails clearly.
            with open(os.path.join(tmp, "media-plezy", "lib", "main.dart"), "w", encoding="utf-8") as fh:
                fh.write("void main() { print(1); }\n")
            proc3 = subprocess.run(["bash", tmp_script], cwd=tmp, env=env, capture_output=True, text=True)
            self.assertNotEqual(proc3.returncode, 0)
            self.assertIn("flutter is required on PATH", proc3.stderr)

            # 4. Restore flutter (same version, modified main.dart) -> cache miss rebuilds; then bumping flutter version invalidates.
            flutter_bin = os.path.join(tmp, "bin", "flutter")
            shutil.copy2(os.path.join(tmp, "bin", "flutter.bak"), flutter_bin)
            os.truncate(log_path, 0)
            proc4 = subprocess.run(
                ["bash", tmp_script], cwd=tmp, env=env, capture_output=True, text=True
            )
            self.assertEqual(proc4.returncode, 0, msg=proc4.stderr + proc4.stdout)
            self.assertIn("Plezy AAR cache miss", proc4.stdout)

            with open(flutter_ver_file, "w", encoding="utf-8") as fh:
                fh.write("Flutter 3.48.0 • channel stable • https://example.com/flutter.git\n")
            os.truncate(log_path, 0)
            proc5 = subprocess.run(
                ["bash", tmp_script], cwd=tmp, env=env, capture_output=True, text=True
            )
            self.assertEqual(proc5.returncode, 0, msg=proc5.stderr + proc5.stdout)
            self.assertIn("Plezy AAR cache miss", proc5.stdout)

    def test_build_tsnet_aar_respects_output_dir_override(self):
        with tempfile.TemporaryDirectory() as tmp:
            os.makedirs(os.path.join(tmp, "tools"))
            os.makedirs(os.path.join(tmp, "tsnet"))
            os.makedirs(os.path.join(tmp, "bin"))
            os.makedirs(os.path.join(tmp, "sdk"))
            tmp_tsnet = os.path.join(tmp, "tools", "build-tsnet-aar.sh")
            shutil.copy2(TSNET_SCRIPT_PATH, tmp_tsnet)

            write_executable(
                os.path.join(tmp, "bin", "go"),
                f"""#!/usr/bin/env python3
import sys
args = sys.argv[1:]
if args[:2] == ["list", "-m"]:
    print("v0.0.0")
elif args[:2] == ["env", "GOBIN"]:
    print({os.path.join(tmp, "bin")!r})
""",
            )
            write_executable(
                os.path.join(tmp, "bin", "gomobile"),
                """#!/usr/bin/env python3
import os, sys, zipfile
args = sys.argv[1:]
out = args[args.index("-o") + 1]
with zipfile.ZipFile(out, "w") as zf:
    zf.writestr("jni/arm64-v8a/libgojni.so", b"arm64")
src = os.path.join(os.path.dirname(out), "helixtsnet-sources.jar")
with zipfile.ZipFile(src, "w") as zf:
    zf.writestr("META-INF/MANIFEST.MF", b"Manifest-Version: 1.0\\n")
""",
            )
            private_dir = os.path.join(tmp, "build", "private-arm64", "tsnet")
            env = clean_env({
                "ANDROID_HOME": os.path.join(tmp, "sdk"),
                "PATH": os.path.join(tmp, "bin") + os.pathsep + os.environ.get("PATH", ""),
                "TSNET_TARGETS": "android/arm64",
                "TSNET_OUTPUT_DIR": private_dir,
            })
            proc = subprocess.run(["bash", tmp_tsnet], cwd=tmp, env=env, capture_output=True, text=True)
            self.assertEqual(proc.returncode, 0, msg=proc.stderr + proc.stdout)
            self.assertTrue(os.path.isfile(os.path.join(private_dir, "helixtsnet.aar")))
            self.assertFalse(os.path.exists(os.path.join(tmp, "app", "libs", "helixtsnet.aar")))


if __name__ == "__main__":
    unittest.main()
