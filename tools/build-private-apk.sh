#!/usr/bin/env bash
set -euo pipefail

usage() {
    cat <<'EOF'
Usage: tools/build-private-apk.sh [options]

Build a memory-bounded, arm64-v8a-only private Helix APK using deployment
values from the local process environment (never 1Password or credential stores).

Options:
  --variant <debug|release>   Build variant (default: debug)
  --output <path>             Copy the built APK to <path>
  --from-build-config <path>  Seed missing HELIX_* values from a prior BuildConfig.java
  --force-plezy               Rebuild the Plezy AAR even when cached inputs match
  -h, --help                  Show this help text
EOF
}

variant="debug"
output_apk=""
from_build_config=""
force_plezy=0

while [[ $# -gt 0 ]]; do
    case "$1" in
        --variant)
            [[ $# -ge 2 ]] || { echo "ERROR: --variant requires an argument" >&2; exit 2; }
            variant="$2"
            shift 2
            ;;
        --output)
            [[ $# -ge 2 ]] || { echo "ERROR: --output requires an argument" >&2; exit 2; }
            output_apk="$2"
            shift 2
            ;;
        --from-build-config)
            [[ $# -ge 2 ]] || { echo "ERROR: --from-build-config requires an argument" >&2; exit 2; }
            from_build_config="$2"
            shift 2
            ;;
        --force-plezy)
            force_plezy=1
            shift
            ;;
        -h|--help)
            usage
            exit 0
            ;;
        *)
            echo "ERROR: Unknown option: $1" >&2
            usage >&2
            exit 2
            ;;
    esac
done

case "$variant" in
    debug|release) ;;
    *)
        echo "ERROR: Unsupported --variant '$variant' (expected debug or release)" >&2
        exit 2
        ;;
esac

repo_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"

umask 077
tmp_dir="$(mktemp -d "${TMPDIR:-/tmp}/helix-private-apk.XXXXXX")"
chmod 700 "$tmp_dir"
plezy_tag="helix-plezy-$$-$(date +%s)"
plezy_registry="$tmp_dir/plezy-gradle-daemon"
plezy_tmp="$tmp_dir/plezy-tmp"

stop_scoped_plezy_daemons() {
    local android_dir="$repo_root/media-plezy/.android"
    if [[ -d "$plezy_registry" && -x "$android_dir/gradlew" ]]; then
        (
            cd "$android_dir"
            GRADLE_OPTS="-Dorg.gradle.daemon.registry.base=$plezy_registry" \
                ./gradlew --stop >/dev/null 2>&1 || true
        )
    fi

    python3 - "$plezy_tag" "$plezy_registry" "$plezy_tmp" <<'PY'
import os
import signal
import sys
import time

tag, registry, tmp_marker = sys.argv[1:4]
uid = os.getuid()
daemon_markers = ("GradleDaemon", "KotlinCompileDaemon", "GradleWrapperMain")


def matching_pids():
    found = []
    for entry in os.listdir("/proc"):
        if not entry.isdigit():
            continue
        pid = int(entry)
        if pid == os.getpid():
            continue
        proc_dir = f"/proc/{pid}"
        try:
            if os.stat(proc_dir).st_uid != uid:
                continue
            with open(f"{proc_dir}/cmdline", "rb") as fh:
                cmdline = fh.read().replace(b"\0", b" ").decode("utf-8", "replace")
            if not any(m in cmdline for m in daemon_markers):
                continue
            matched = (registry and registry in cmdline) or (tmp_marker and tmp_marker in cmdline)
            if not matched:
                with open(f"{proc_dir}/environ", "rb") as fh:
                    environ = fh.read()
                if f"HELIX_PLEZY_BUILD_TAG={tag}".encode("utf-8") in environ:
                    matched = True
            if matched:
                found.append((pid, cmdline[:160]))
        except OSError:
            continue
    return found


deadline = time.monotonic() + 10.0
pids = matching_pids()
while pids and time.monotonic() < deadline:
    time.sleep(0.25)
    pids = matching_pids()

if pids:
    for pid, _ in pids:
        try:
            os.kill(pid, signal.SIGTERM)
        except OSError:
            pass
    sigterm_deadline = time.monotonic() + 5.0
    while pids and time.monotonic() < sigterm_deadline:
        time.sleep(0.25)
        pids = matching_pids()

if pids:
    for pid, _ in pids:
        try:
            os.kill(pid, signal.SIGKILL)
        except OSError:
            pass
    time.sleep(0.5)
    pids = matching_pids()

if pids:
    for pid, cmd in pids:
        sys.stderr.write(f"ERROR: Scoped Plezy daemon still alive (pid={pid}): {cmd}\n")
    sys.exit(1)
PY
}

cleanup() {
    stop_scoped_plezy_daemons || true
    rm -rf "$tmp_dir"
}
trap cleanup EXIT INT TERM

env_nul="$tmp_dir/env.nul"
expected_json="$tmp_dir/expected.json"
flags_nul="$tmp_dir/flags.nul"

python3 - "$repo_root/app/build.gradle.kts" "$variant" "$from_build_config" "$env_nul" "$expected_json" "$flags_nul" <<'PY'
import json
import os
import re
import sys
from urllib.parse import urlsplit

gradle_path, variant, build_config_path, env_nul_path, expected_path, flags_nul_path = sys.argv[1:7]

with open(gradle_path, "r", encoding="utf-8") as fh:
    gradle_text = fh.read()

no_comments = re.sub(r"//.*", "", gradle_text)
match = re.search(r"\bval\s+SITE_VARIABLES\s*=\s*listOf\s*\((.*?)\)", no_comments, re.DOTALL)
if not match:
    sys.stderr.write(f"ERROR: Could not parse SITE_VARIABLES from {gradle_path}\n")
    sys.exit(1)

site_vars = re.findall(r'"([A-Za-z_][A-Za-z0-9_]*)"', match.group(1))
if not site_vars:
    sys.stderr.write(f"ERROR: SITE_VARIABLES in {gradle_path} is empty\n")
    sys.exit(1)

all_vars = list(site_vars)
if "HELIX_SPOTIFY_CLIENT_ID" not in all_vars:
    all_vars.append("HELIX_SPOTIFY_CLIENT_ID")

seeded = {}
if build_config_path:
    if not os.path.isfile(build_config_path):
        sys.stderr.write(f"ERROR: --from-build-config file not found: {build_config_path}\n")
        sys.exit(1)
    with open(build_config_path, "r", encoding="utf-8") as fh:
        config_text = fh.read()
    field_to_var = {var_name: var_name for var_name in all_vars}
    field_to_var["SPOTIFY_CLIENT_ID"] = "HELIX_SPOTIFY_CLIENT_ID"

    for field_name, literal in re.findall(
        r'public\s+static\s+final\s+String\s+([A-Za-z0-9_]+)\s*=\s*("(?:[^"\\]|\\.)*")\s*;',
        config_text,
    ):
        key = field_to_var.get(field_name)
        if not key:
            continue
        value = json.loads(literal).strip()
        if value and "URL" in key:
            parsed = urlsplit(value)
            if parsed.username or parsed.password or parsed.query or parsed.fragment:
                continue
        if value:
            seeded[key] = value

resolved = []
non_blank_site_count = 0

for var_name in all_vars:
    env_raw = os.environ.get(var_name)
    if isinstance(env_raw, str) and env_raw.strip():
        val = env_raw.strip()
        source = "process env"
    elif var_name in seeded:
        val = seeded[var_name]
        source = "BuildConfig seed"
    else:
        val = ""
        source = "unset"

    if var_name == "HELIX_SPOTIFY_CLIENT_ID":
        field_name = "SPOTIFY_CLIENT_ID"
        expected_len = sum(1 for ch in val if ch.isalnum())
        if expected_len == 0:
            val = ""
    else:
        field_name = var_name
        expected_len = len(val)
        if expected_len > 0:
            non_blank_site_count += 1

    resolved.append((var_name, field_name, val, expected_len, source))

if non_blank_site_count == 0:
    sys.stderr.write(
        "ERROR: No HELIX_* site deployment variables are set in the local process environment.\n"
        f"Export at least one non-blank variable from {', '.join(site_vars)} "
        "(or pass --from-build-config <BuildConfig.java>).\n"
    )
    sys.exit(1)

with open(env_nul_path, "wb") as fh:
    for var_name, _, val, _, _ in resolved:
        if val:
            fh.write(var_name.encode("utf-8") + b"\0" + val.encode("utf-8") + b"\0")

with open(flags_nul_path, "wb") as fh:
    for var_name, _, val, _, _ in resolved:
        if not val:
            fh.write(f"-P{var_name}=".encode("utf-8") + b"\0")

expected_meta = [
    {
        "var": var_name,
        "field": field_name,
        "expected_len": expected_len,
        "source": source,
    }
    for var_name, field_name, _, expected_len, source in resolved
]
with open(expected_path, "w", encoding="utf-8") as fh:
    json.dump(expected_meta, fh)

summary = ", ".join(f"{var_name}={expected_len}" for var_name, _, _, expected_len, _ in resolved)
print(f"Deployment fields (key and length): {summary}", flush=True)
PY

# Clear any caller HELIX_* deployment variables so only validated values (and release signing keys) enter Gradle.
for var_name in $(env | cut -d= -f1 | grep '^HELIX_' || true); do
    case "$var_name" in
        HELIX_RELEASE_KEYSTORE_PATH|HELIX_RELEASE_STORE_PASSWORD|HELIX_RELEASE_KEY_ALIAS|HELIX_RELEASE_KEY_PASSWORD)
            if [[ "$variant" != "release" ]]; then
                unset "$var_name"
            fi
            ;;
        *)
            unset "$var_name"
            ;;
    esac
done

while IFS= read -r -d '' key && IFS= read -r -d '' val; do
    export "$key=$val"
done < "$env_nul"
rm -f "$env_nul"

blank_flags=()
while IFS= read -r -d '' flag; do
    blank_flags+=("$flag")
done < "$flags_nul"
rm -f "$flags_nul"

export ANDROID_HOME="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/android-sdk}}"
export ANDROID_SDK_ROOT="${ANDROID_SDK_ROOT:-$ANDROID_HOME}"
if [[ ! -d "$ANDROID_HOME" ]]; then
    echo "ERROR: ANDROID_HOME directory not found: $ANDROID_HOME" >&2
    exit 1
fi

if ! command -v go >/dev/null 2>&1 && [[ -x "$HOME/.local/go/bin/go" ]]; then
    export PATH="$PATH:$HOME/.local/go/bin"
fi

# Bound native/Go/Rust build concurrency inside the worker cap.
export CMAKE_BUILD_PARALLEL_LEVEL="${CMAKE_BUILD_PARALLEL_LEVEL:-2}"
export CARGO_BUILD_JOBS="${CARGO_BUILD_JOBS:-2}"
export GOMAXPROCS="${GOMAXPROCS:-2}"
if [[ "${GOFLAGS:-}" != *"-p="* ]]; then
    export GOFLAGS="${GOFLAGS:+${GOFLAGS} }-p=2"
fi

# 1. Ensure private arm64-only tsnet AAR exists (never touching app/libs/helixtsnet.aar).
tsnet_dir="$repo_root/build/private-arm64/tsnet"
tsnet_aar="$tsnet_dir/helixtsnet.aar"
tsnet_action="$(python3 - "$repo_root" "$tsnet_aar" <<'PY'
import glob
import os
import sys
import zipfile

repo_root, aar_path = sys.argv[1:3]
if not os.path.isfile(aar_path):
    print("build")
    sys.exit(0)

try:
    with zipfile.ZipFile(aar_path, "r") as zf:
        names = zf.namelist()
        if "jni/arm64-v8a/libgojni.so" not in names:
            print("build")
            sys.exit(0)
        if any(n.startswith("jni/") and not n.startswith("jni/arm64-v8a/") for n in names):
            print("build")
            sys.exit(0)
except zipfile.BadZipFile:
    print("build")
    sys.exit(0)

aar_mtime = os.path.getmtime(aar_path)
inputs = [
    os.path.join(repo_root, "tools", "build-tsnet-aar.sh"),
    os.path.join(repo_root, "tsnet", "go.mod"),
    os.path.join(repo_root, "tsnet", "go.sum"),
]
inputs.extend(glob.glob(os.path.join(repo_root, "tsnet", "**", "*.go"), recursive=True))
for path in inputs:
    if os.path.isfile(path) and os.path.getmtime(path) > aar_mtime:
        print("build")
        sys.exit(0)

print("reuse")
PY
)"

if [[ "$tsnet_action" == "build" ]]; then
    echo "Building tsnet AAR (android/arm64) into $tsnet_dir..."
    TSNET_TARGETS="android/arm64" TSNET_OUTPUT_DIR="$tsnet_dir" "$repo_root/tools/build-tsnet-aar.sh"
else
    echo "Reusing current tsnet AAR: $tsnet_aar"
fi

# 2. Reuse a current private arm64-only Plezy AAR or build it into build/private-arm64/plezy (leaving media-plezy/build/host/outputs/repo untouched).
if ! command -v flutter >/dev/null 2>&1; then
    if [[ -x "$HOME/sdk/flutter/bin/flutter" ]]; then
        export PATH="$PATH:$HOME/sdk/flutter/bin"
    fi
fi

plezy_dir="$repo_root/media-plezy"
plezy_out_dir="$repo_root/build/private-arm64/plezy"
plezy_repo="$plezy_out_dir/host/outputs/repo"
plezy_artifact="flutter_${variant}"
plezy_aar="$plezy_repo/com/nightcinder/helix/plezy/${plezy_artifact}/1.0/${plezy_artifact}-1.0.aar"
plezy_pom="$plezy_repo/com/nightcinder/helix/plezy/${plezy_artifact}/1.0/${plezy_artifact}-1.0.pom"
plezy_stamp="$plezy_repo/.helix-plezy-${variant}.stamp.json"

flutter_ver=""
if command -v flutter >/dev/null 2>&1; then
    flutter_ver="$(flutter --version 2>/dev/null | head -n 1 || true)"
fi

plezy_inputs_hash="$(python3 - "$plezy_dir" "$variant" <<'PY'
import hashlib
import os
import sys

plezy_dir, variant = sys.argv[1:3]
excluded_prefixes = (
    "build/",
    "native/",
    ".dart_tool/",
    ".ios/",
    ".android/.gradle/",
    ".android/build/",
    ".android/Flutter/build/",
    ".android/Flutter/.cxx/",
    ".android/Flutter/ephemeral/",
    ".android/app/.cxx/",
    ".android/plugins_build_output/",
)
excluded_files = {
    ".android/local.properties",
    ".android/Flutter/flutter.iml",
    ".flutter-plugins",
    ".flutter-plugins-dependencies",
    "mpv-build.lock.json",
}

h = hashlib.sha256()
h.update(f"variant={variant}\nplatform=android-arm64\n".encode("utf-8"))

paths = []
for root, dirs, files in os.walk(plezy_dir):
    rel_root = os.path.relpath(root, plezy_dir).replace(os.sep, "/")
    if rel_root == ".":
        rel_root = ""
    kept_dirs = []
    for d in sorted(dirs):
        rel_dir = f"{rel_root}/{d}/" if rel_root else f"{d}/"
        if d in ("build", ".cxx", ".dart_tool") or any(rel_dir.startswith(p) for p in excluded_prefixes):
            continue
        kept_dirs.append(d)
    dirs[:] = kept_dirs

    for fname in sorted(files):
        rel_file = f"{rel_root}/{fname}" if rel_root else fname
        if rel_file in excluded_files or rel_file.endswith(".md"):
            continue
        if any(rel_file.startswith(p) for p in excluded_prefixes):
            continue
        paths.append((rel_file, os.path.join(root, fname)))

for rel_file, abs_path in sorted(paths):
    h.update(rel_file.encode("utf-8") + b"\0")
    with open(abs_path, "rb") as fh:
        while True:
            chunk = fh.read(65536)
            if not chunk:
                break
            h.update(chunk)
    h.update(b"\0")

print(h.hexdigest())
PY
)"

plezy_status="miss"
if [[ "$force_plezy" -eq 0 && -s "$plezy_aar" && -s "$plezy_pom" ]]; then
    if [[ -f "$plezy_stamp" ]]; then
        plezy_status="$(python3 - "$plezy_stamp" "$plezy_inputs_hash" "$flutter_ver" <<'PY'
import json
import sys

stamp_path, expected_inputs, flutter_ver = sys.argv[1:4]
try:
    with open(stamp_path, "r", encoding="utf-8") as fh:
        stamp = json.load(fh)
except (OSError, json.JSONDecodeError):
    print("miss")
    sys.exit(0)

if not isinstance(stamp, dict) or stamp.get("inputs_sha256") != expected_inputs:
    print("miss")
    sys.exit(0)

if flutter_ver and stamp.get("flutter_version") != flutter_ver:
    print("miss")
    sys.exit(0)

print("hit")
PY
)"
    else
        # Fallback for an AAR built externally (e.g. manual `flutter build aar`): reuse if newer than inputs.
        plezy_status="$(python3 - "$plezy_dir" "$plezy_aar" <<'PY'
import os
import sys

plezy_dir, aar_path = sys.argv[1:3]
aar_mtime = os.path.getmtime(aar_path)
excluded_prefixes = (
    "build/",
    "native/",
    ".dart_tool/",
    ".ios/",
    ".android/.gradle/",
    ".android/build/",
    ".android/Flutter/build/",
    ".android/Flutter/.cxx/",
    ".android/Flutter/ephemeral/",
    ".android/app/.cxx/",
    ".android/plugins_build_output/",
)
excluded_files = {
    ".android/local.properties",
    ".android/Flutter/flutter.iml",
    ".flutter-plugins",
    ".flutter-plugins-dependencies",
    "mpv-build.lock.json",
}

for root, dirs, files in os.walk(plezy_dir):
    rel_root = os.path.relpath(root, plezy_dir).replace(os.sep, "/")
    if rel_root == ".":
        rel_root = ""
    dirs[:] = [
        d for d in dirs
        if d not in ("build", ".cxx", ".dart_tool")
        and not any((f"{rel_root}/{d}/" if rel_root else f"{d}/").startswith(p) for p in excluded_prefixes)
    ]
    for fname in files:
        rel_file = f"{rel_root}/{fname}" if rel_root else fname
        if rel_file in excluded_files or rel_file.endswith(".md"):
            continue
        if any(rel_file.startswith(p) for p in excluded_prefixes):
            continue
        if os.path.getmtime(os.path.join(root, fname)) > aar_mtime:
            print("miss")
            sys.exit(0)
print("hit")
PY
)"
    fi
fi

if [[ "$plezy_status" == "hit" ]]; then
    echo "Plezy AAR cache hit: reusing $plezy_aar"
else
    if ! command -v flutter >/dev/null 2>&1; then
        echo "ERROR: flutter is required on PATH to build missing Plezy AAR ($plezy_aar)" >&2
        exit 1
    fi

    echo "Plezy AAR cache miss: building ${plezy_artifact} (android-arm64) into $plezy_out_dir..."
    mkdir -p "$plezy_registry" "$plezy_tmp" "$plezy_out_dir"

    plezy_gradle_opts="'-Dorg.gradle.jvmargs=-Xmx2048m -XX:MaxMetaspaceSize=512m -Dfile.encoding=UTF-8' -Dorg.gradle.daemon.registry.base=$plezy_registry -Dkotlin.compiler.execution.strategy=in-process -Djava.io.tmpdir=$plezy_tmp"

    if [[ "$variant" == "debug" ]]; then
        plezy_mode_flags=(--debug --no-profile --no-release)
    else
        plezy_mode_flags=(--no-debug --no-profile --release)
    fi

    (
        cd "$plezy_dir"
        flutter pub get
        if git rev-parse --is-inside-work-tree >/dev/null 2>&1; then
            git checkout -- .android/
        fi
        GRADLE_OPTS="$plezy_gradle_opts" \
            HELIX_PLEZY_BUILD_TAG="$plezy_tag" \
            flutter build aar \
            "${plezy_mode_flags[@]}" \
            --output "$plezy_out_dir" \
            --target-platform android-arm64 \
            --no-android-gradle-daemon \
            -Porg.gradle.workers.max=2 \
            -Pkotlin.compiler.execution.strategy=in-process
        if git rev-parse --is-inside-work-tree >/dev/null 2>&1; then
            git checkout -- .android/
        fi
    )

    stop_scoped_plezy_daemons
    echo "Confirmed Plezy Gradle/Kotlin processes exited (0 remaining for tag $plezy_tag)."

    if [[ ! -s "$plezy_aar" || ! -s "$plezy_pom" ]]; then
        echo "ERROR: Expected Plezy AAR/POM not produced at $plezy_aar" >&2
        exit 1
    fi
    python3 - "$plezy_stamp" "$plezy_inputs_hash" "$flutter_ver" <<'PY'
import json
import sys

stamp_path, inputs_sha256, flutter_version = sys.argv[1:4]
with open(stamp_path, "w", encoding="utf-8") as fh:
    json.dump({"inputs_sha256": inputs_sha256, "flutter_version": flutter_version}, fh)
    fh.write("\n")
PY
fi

# 3. Build the arm64-only private Helix APK with bounded Gradle/CMake concurrency and no daemon.
variant_cap="$(tr '[:lower:]' '[:upper:]' <<< "${variant:0:1}")${variant:1}"
cd "$repo_root"
./gradlew \
    --no-daemon \
    --max-workers=2 \
    --console=plain \
    "-Dorg.gradle.jvmargs=-Xmx3072m -XX:MaxMetaspaceSize=512m -Dfile.encoding=UTF-8" \
    -Pkotlin.compiler.execution.strategy=in-process \
    -Phelix.abiFilters=arm64-v8a \
    -Phelix.cmakeCompileJobs=2 \
    -Phelix.cmakeLinkJobs=1 \
    -Phelix.tsnetAar="$tsnet_aar" \
    -Phelix.plezyRepo="$plezy_repo" \
    "${blank_flags[@]}" \
    ":app:assemble${variant_cap}"

build_config="$repo_root/app/build/generated/source/buildConfig/$variant/com/onyxlens/helix/BuildConfig.java"
if [[ "$variant" == "debug" ]]; then
    apk_path="$repo_root/app/build/outputs/apk/debug/app-debug.apk"
elif [[ -f "$repo_root/app/build/outputs/apk/release/app-release.apk" ]]; then
    apk_path="$repo_root/app/build/outputs/apk/release/app-release.apk"
else
    apk_path="$repo_root/app/build/outputs/apk/release/app-release-unsigned.apk"
fi

python3 - "$build_config" "$expected_json" "$apk_path" <<'PY'
import hashlib
import json
import os
import re
import sys
import zipfile

build_config_path, expected_path, apk_path = sys.argv[1:4]

if not os.path.isfile(build_config_path):
    sys.stderr.write(f"ERROR: Generated BuildConfig.java not found at {build_config_path}\n")
    sys.exit(1)

with open(expected_path, "r", encoding="utf-8") as fh:
    expected = json.load(fh)


def unescape_java_string(raw):
    out = []
    i = 0
    n = len(raw)
    escapes = {"b": "\b", "t": "\t", "n": "\n", "f": "\f", "r": "\r", '"': '"', "'": "'", "\\": "\\"}
    while i < n:
        ch = raw[i]
        if ch == "\\" and i + 1 < n:
            nxt = raw[i + 1]
            if nxt in escapes:
                out.append(escapes[nxt])
                i += 2
                continue
            if nxt == "u" and i + 5 < n:
                try:
                    out.append(chr(int(raw[i + 2:i + 6], 16)))
                    i += 6
                    continue
                except ValueError:
                    pass
        out.append(ch)
        i += 1
    return "".join(out)


fields = {}
pattern = re.compile(r'^\s*public\s+static\s+final\s+String\s+([A-Za-z0-9_]+)\s*=\s*"((?:[^"\\]|\\.)*)"\s*;\s*$')
with open(build_config_path, "r", encoding="utf-8") as fh:
    for line in fh:
        m = pattern.match(line)
        if m:
            fields[m.group(1)] = len(unescape_java_string(m.group(2)))

print("")
print("| Field | Source | State | BuildConfig len | Expected len | Match |")
print("| --- | --- | --- | --- | --- | --- |")

all_ok = True
for entry in expected:
    var_name = entry["var"]
    field_name = entry["field"]
    expected_len = entry["expected_len"]
    source = entry["source"]
    label = field_name if field_name == var_name else f"{field_name} (from {var_name})"

    if field_name not in fields:
        actual_len = 0
        state = "missing"
        match = "NO"
        all_ok = False
    else:
        actual_len = fields[field_name]
        state = "set" if actual_len > 0 else "blank"
        if actual_len == expected_len:
            match = "yes"
        else:
            match = "NO"
            all_ok = False

    print(f"| {label} | {source} | {state} | {actual_len} | {expected_len} | {match} |")

if not os.path.isfile(apk_path):
    sys.stderr.write(f"ERROR: Built APK not found at {apk_path}\n")
    sys.exit(1)

with zipfile.ZipFile(apk_path, "r") as zf:
    lib_entries = [name for name in zf.namelist() if name.startswith("lib/")]

non_arm64 = [name for name in lib_entries if not name.startswith("lib/arm64-v8a/")]
if not lib_entries:
    sys.stderr.write(f"ERROR: Built APK contains no native lib/ entries: {apk_path}\n")
    sys.exit(1)
if non_arm64:
    sys.stderr.write(f"ERROR: Built APK contains non-arm64-v8a native libraries: {non_arm64[:10]}\n")
    sys.exit(1)

size_bytes = os.path.getsize(apk_path)
sha256 = hashlib.sha256()
with open(apk_path, "rb") as fh:
    for chunk in iter(lambda: fh.read(1024 * 1024), b""):
        sha256.update(chunk)

print("")
print(f"APK: {apk_path}")
print(f"Size: {size_bytes} bytes")
print(f"SHA-256: {sha256.hexdigest()}")
print(f"Native ABIs: arm64-v8a only ({len(lib_entries)} .so entries)")

if not all_ok:
    sys.stderr.write("ERROR: One or more BuildConfig fields are missing or mismatched.\n")
    sys.exit(1)
PY

if [[ -n "$output_apk" ]]; then
    mkdir -p "$(dirname "$output_apk")"
    tmp_out="$(mktemp "$(dirname "$output_apk")/.helix-private-apk.XXXXXX")"
    cp "$apk_path" "$tmp_out"
    mv -f "$tmp_out" "$output_apk"
    echo "Copied APK to: $output_apk"
fi
