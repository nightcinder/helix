#!/usr/bin/env bash
set -euo pipefail

repo_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
if ! command -v go >/dev/null; then
    export PATH="$PATH:$HOME/.local/go/bin"
fi
export ANDROID_HOME="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/android-sdk}}"
export ANDROID_NDK_HOME="${ANDROID_NDK_HOME:-$ANDROID_HOME/ndk/28.2.13676358}"

cd "$repo_root/tsnet"
# Use the x/mobile version pinned in go.mod for both binding tools.
mobile_version="$(go list -m -f '{{.Version}}' golang.org/x/mobile)"
gobin="$(go env GOBIN)"
if [[ -z "$gobin" ]]; then
    gopath="$(go env GOPATH)"
    gobin="${gopath%%:*}/bin"
fi
export GOBIN="$gobin"
export PATH="$GOBIN:$PATH"
go install "golang.org/x/mobile/cmd/gomobile@$mobile_version" "golang.org/x/mobile/cmd/gobind@$mobile_version"

libs="${TSNET_OUTPUT_DIR:-$repo_root/app/libs}"
if [[ "$libs" != /* ]]; then
    libs="$repo_root/$libs"
fi
mkdir -p "$libs"
output="$(mktemp -d "$libs/.helixtsnet.XXXXXX")"
trap 'rm -rf "$output"' EXIT
targets="${TSNET_TARGETS:-android/arm64,android/amd64}"
gomobile bind -target="$targets" -androidapi 30 \
    -o "$output/helixtsnet.aar" .
mv -f "$output/helixtsnet-sources.jar" "$libs/"
mv -f "$output/helixtsnet.aar" "$libs/"
