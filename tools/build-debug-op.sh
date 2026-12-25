#!/usr/bin/env bash
set -euo pipefail

repo_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"

umask 077
tmp_dir="$(mktemp -d "${TMPDIR:-/tmp}/helix-op-build.XXXXXX")"
chmod 700 "$tmp_dir"
cleanup() {
    rm -rf "$tmp_dir"
}
trap cleanup EXIT INT TERM

json_file="$tmp_dir/helix-env.json"
env_nul="$tmp_dir/env.nul"
flags_nul="$tmp_dir/flags.nul"
expected_json="$tmp_dir/expected.json"

fetch_op_json() {
    if [[ -n "${OP_JSON_CMD:-}" ]]; then
        bash -c "$OP_JSON_CMD" > "$json_file"
        return
    fi

    if command -v op >/dev/null 2>&1; then
        op environment secret list Helix --reveal --format=json > "$json_file"
        return
    fi

    local op_ssh_host="${OP_SSH_HOST:-ixhel}"
    local -a ssh_args=(-o BatchMode=yes)
    if [[ -f "$HOME/.ssh/config" && "$(stat -c %u /etc/ssh/ssh_config 2>/dev/null || echo 0)" != "0" ]]; then
        ssh_args+=(-F "$HOME/.ssh/config")
    fi

    ssh "${ssh_args[@]}" "$op_ssh_host" 'powershell -NoProfile -NonInteractive -Command -' > "$json_file" <<'PS'
$ErrorActionPreference = 'Stop'
$env:OP_SERVICE_ACCOUNT_TOKEN = [Environment]::GetEnvironmentVariable("OP_SERVICE_ACCOUNT_TOKEN", "User")
if ([string]::IsNullOrWhiteSpace($env:OP_SERVICE_ACCOUNT_TOKEN)) { [Console]::Error.WriteLine("Missing User env var OP_SERVICE_ACCOUNT_TOKEN on remote host."); exit 1 }
$opExe = Join-Path $env:LOCALAPPDATA "Microsoft\WinGet\Links\op.exe"
if (-not (Test-Path -LiteralPath $opExe)) { $cmd = Get-Command op -ErrorAction SilentlyContinue; if ($null -eq $cmd) { [Console]::Error.WriteLine("Missing op.exe at $opExe and op is not on PATH."); exit 1 }; $opExe = $cmd.Source }
& $opExe environment secret list Helix --reveal --format=json
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
PS
}

fetch_op_json

python3 - "$repo_root/app/build.gradle.kts" "$json_file" "$env_nul" "$flags_nul" "$expected_json" <<'PY'
import json
import os
import re
import sys

gradle_path, json_path, env_nul_path, flags_nul_path, expected_path = sys.argv[1:6]

OPTIONAL_SITE_VARS = {"HELIX_TAILNET_HOME_HOST", "HELIX_HOUSE_URL"}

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

required_vars = list(site_vars)
if "HELIX_SPOTIFY_CLIENT_ID" not in required_vars:
    required_vars.append("HELIX_SPOTIFY_CLIENT_ID")

try:
    with open(json_path, "r", encoding="utf-8") as fh:
        raw_items = json.load(fh)
except json.JSONDecodeError as exc:
    sys.stderr.write(
        f"ERROR: Invalid JSON from 1Password fetch (line {exc.lineno}, col {exc.colno}).\n"
    )
    sys.exit(1)

if not isinstance(raw_items, list):
    sys.stderr.write("ERROR: Expected JSON array from 1Password environment secret list.\n")
    sys.exit(1)

op_values = {}
for item in raw_items:
    if not isinstance(item, dict):
        continue
    name = item.get("name")
    val = item.get("value")
    if isinstance(name, str) and isinstance(val, str):
        op_values[name] = val

resolved = []
missing = []

for var_name in required_vars:
    op_val = op_values.get(var_name)
    if isinstance(op_val, str) and op_val.strip():
        val = op_val.strip()
        source = "1Password"
    else:
        env_val = os.environ.get(var_name)
        if isinstance(env_val, str) and env_val.strip():
            val = env_val.strip()
            source = "caller env"
        elif var_name in OPTIONAL_SITE_VARS:
            val = ""
            source = "unset (optional)"
        else:
            missing.append(var_name)
            continue

    if var_name == "HELIX_SPOTIFY_CLIENT_ID":
        field_name = "SPOTIFY_CLIENT_ID"
        expected_len = sum(1 for ch in val if ch.isalnum())
        if expected_len == 0:
            missing.append(var_name)
            continue
    else:
        field_name = var_name
        expected_len = len(val)

    resolved.append((var_name, field_name, val, expected_len, source))

if missing:
    sys.stderr.write(
        "ERROR: Missing or blank required Helix build variable(s): "
        + ", ".join(missing)
        + "\n"
    )
    sys.stderr.write(
        "Add them to the 1Password 'Helix' environment or export non-blank values in your shell before building.\n"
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
        "optional": var_name in OPTIONAL_SITE_VARS,
    }
    for var_name, field_name, _, expected_len, source in resolved
]
with open(expected_path, "w", encoding="utf-8") as fh:
    json.dump(expected_meta, fh)
PY

while IFS= read -r -d '' key && IFS= read -r -d '' val; do
    export "$key=$val"
done < "$env_nul"

blank_flags=()
while IFS= read -r -d '' flag; do
    blank_flags+=("$flag")
done < "$flags_nul"
rm -f "$env_nul" "$flags_nul" "$json_file"

prereq_failed=0
tsnet_aar="$repo_root/app/libs/helixtsnet.aar"
if [[ ! -f "$tsnet_aar" ]]; then
    echo "ERROR: Missing $tsnet_aar" >&2
    echo "  Fix: tools/build-tsnet-aar.sh" >&2
    prereq_failed=1
fi

plezy_repo="$repo_root/media-plezy/build/host/outputs/repo"
if [[ ! -d "$plezy_repo/com/nightcinder/helix/plezy/flutter_debug" ]] || [[ -z "$(find "$plezy_repo/com/nightcinder/helix/plezy/flutter_debug" -name '*.aar' -print -quit 2>/dev/null)" ]]; then
    echo "ERROR: Missing Plezy Flutter module AARs under $plezy_repo" >&2
    echo "  Fix: (cd media-plezy && flutter pub get && git checkout -- .android/build.gradle .android/gradle .android/gradlew && flutter build aar --no-profile)" >&2
    prereq_failed=1
fi

if [[ "$prereq_failed" -ne 0 ]]; then
    exit 1
fi

export ANDROID_HOME="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/android-sdk}}"
export ANDROID_SDK_ROOT="${ANDROID_SDK_ROOT:-$ANDROID_HOME}"
if [[ ! -d "$ANDROID_HOME" ]]; then
    echo "ERROR: ANDROID_HOME directory not found: $ANDROID_HOME" >&2
    exit 1
fi

cd "$repo_root"
./gradlew --no-daemon --max-workers=4 "${blank_flags[@]}" :app:assembleDebug

build_config="$repo_root/app/build/generated/source/buildConfig/debug/com/onyxlens/helix/BuildConfig.java"
apk_path="$repo_root/app/build/outputs/apk/debug/app-debug.apk"

python3 - "$build_config" "$expected_json" "$apk_path" <<'PY'
import hashlib
import json
import os
import re
import sys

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
    escapes = {
        "b": "\b",
        "t": "\t",
        "n": "\n",
        "f": "\f",
        "r": "\r",
        '"': '"',
        "'": "'",
        "\\": "\\",
    }
    while i < n:
        ch = raw[i]
        if ch == "\\" and i + 1 < n:
            nxt = raw[i + 1]
            if nxt in escapes:
                out.append(escapes[nxt])
                i += 2
                continue
            if nxt == "u" and i + 5 < n:
                hex_part = raw[i + 2:i + 6]
                try:
                    out.append(chr(int(hex_part, 16)))
                    i += 6
                    continue
                except ValueError:
                    pass
        out.append(ch)
        i += 1
    return "".join(out)


fields = {}
pattern = re.compile(
    r'^\s*public\s+static\s+final\s+String\s+([A-Za-z0-9_]+)\s*=\s*"((?:[^"\\]|\\.)*)"\s*;\s*$'
)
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
    optional = entry.get("optional", False)
    label = field_name if field_name == var_name else f"{field_name} (from {var_name})"

    if field_name not in fields:
        actual_len = 0
        state = "missing"
        match = "NO"
        all_ok = False
    else:
        actual_len = fields[field_name]
        state = "set" if actual_len > 0 else "blank"
        if actual_len == expected_len and (actual_len > 0 or optional):
            match = "yes"
        else:
            match = "NO"
            all_ok = False

    print(f"| {label} | {source} | {state} | {actual_len} | {expected_len} | {match} |")

if not os.path.isfile(apk_path):
    sys.stderr.write(f"ERROR: Debug APK not found at {apk_path}\n")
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

if not all_ok:
    sys.stderr.write("ERROR: One or more BuildConfig fields are missing, blank, or mismatched.\n")
    sys.exit(1)
PY
