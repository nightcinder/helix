#!/usr/bin/env bash
# Host test of app/src/main/cpp/helix_audio.cpp against fake Android audio and codec headers.
set -euo pipefail

repo_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
tmp_dir="$(mktemp -d "${TMPDIR:-/tmp}/helix-audio-test.XXXXXX")"
cleanup() {
    rm -rf "$tmp_dir"
}
trap cleanup EXIT INT TERM

cp -r "$repo_root/tools/native/audio/fake/." "$tmp_dir/"
cp "$repo_root/tools/native/audio/main.cpp" "$tmp_dir/main.cpp"
# helix_audio.cpp includes its headers with quotes, so it is copied beside the fakes.
cp "$repo_root/app/src/main/cpp/helix_audio.cpp" "$tmp_dir/helix_audio.cpp"

c++ -std=c++17 -Wall -Wextra -fsanitize=address,undefined -I"$tmp_dir" \
    "$tmp_dir/helix_audio.cpp" "$tmp_dir/main.cpp" -o "$tmp_dir/audio-test"
"$tmp_dir/audio-test"
