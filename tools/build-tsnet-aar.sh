#!/usr/bin/env bash
set -euo pipefail

repo_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
export PATH="$HOME/.local/go/bin:$HOME/go/bin:$PATH"
export ANDROID_HOME="${ANDROID_HOME:-$HOME/android-sdk}"
export ANDROID_NDK_HOME="${ANDROID_NDK_HOME:-$ANDROID_HOME/ndk/28.2.13676358}"

mkdir -p "$repo_root/app/libs"
# gomobile needs to run inside the module. The application has no root Go module.
cd "$repo_root/tsnet"
gomobile bind -target=android/arm64,android/amd64 -androidapi 30 \
    -o "$repo_root/app/libs/helixtsnet.aar" .
