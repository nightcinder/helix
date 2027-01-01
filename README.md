# Helix

[![CI](https://github.com/nightcinder/helix/actions/workflows/ci.yml/badge.svg)](https://github.com/nightcinder/helix/actions/workflows/ci.yml)
[![security](https://github.com/nightcinder/helix/actions/workflows/security.yml/badge.svg)](https://github.com/nightcinder/helix/actions/workflows/security.yml)

Helix is a homelab cockpit for Android XR headsets, spatial glasses and Android phones. On URXR glasses the phone works as a trackpad. It shows the homelab in a set of floating panels:

- Terminal and files: SSH terminals, SFTP and Docker through [Termix](https://github.com/Termix-SSH/Termix).
- Desktop streaming: native GameStream/Moonlight streaming from Sunshine or Vibepollo. For access away from home, Helix can use its embedded Tailscale node.
- Monitoring: host metrics from Prometheus, alerts from Grafana, Uptime Kuma (through Prometheus) and Diun.
- Media: Spotify Connect control, plus an embedded Plezy media client for Plex and Jellyfin.
- Wake-on-LAN for hosts that Termix knows about.

Two layouts are available: Panels (the default) and Tree.

Status: early and personal. Helix is built for one homelab and shared as-is. Expect rough edges.

## Screenshot the glasses display

While the URXR glasses display is active, tap **Screenshot** on the phone trackpad.
Helix saves one PNG to `Pictures/Helix/`. Helix supports Android 11 and later, so saving needs no storage permission.

Protected video can appear black. If a video layer is black or cannot be copied, Helix saves the rest of the screenshot and names the blank layer.

For a capture from Android Debug Bridge (ADB), find the glasses display ID:

```sh
adb shell dumpsys SurfaceFlinger --display-id
```

Replace `<displayId>` with the glasses ID to save a PNG on the phone:

```sh
adb shell screencap -d <displayId> /sdcard/glasses.png
adb pull /sdcard/glasses.png
```

## Requirements

Helix signs in with an Authentik passkey. It then uses the OIDC login of Termix through Authentik. Helix does not work without Authentik today.

| Service | Needed for | Notes |
| --- | --- | --- |
| [Authentik](https://goauthentik.io) | Sign-in | A passkey-only authentication flow, a proxy outpost in front of Termix, and a small patch that accepts the passkey origin of the Android app. See [docs/server-setup.md](docs/server-setup.md). |
| [Termix](https://github.com/Termix-SSH/Termix) | Hosts, terminals, files, Docker, Wake-on-LAN | OIDC login through Authentik. |
| [Sunshine](https://github.com/LizardByte/Sunshine) or Vibepollo | Streaming | Pair from Helix with a PIN. |
| Tailscale | Off-LAN home services and streaming (optional) | Put the reverse proxy and streaming PC on your tailnet and set `HELIX_TAILNET_HOME_HOST`, `HELIX_STREAM_HOST` and `HELIX_TAILNET_STREAM_HOST` at build time. See [server setup](docs/server-setup.md#off-lan-home-access-embedded-tailscale). |
| Prometheus, Grafana | Metrics and alerts (optional) | Behind Authentik as well. |
| Plex or Jellyfin, Spotify | Media (optional) | Plex and Jellyfin use the embedded Plezy client. Spotify needs your own client ID. |

## Build

You need JDK 17 or newer, the Android SDK, NDK `28.2.13676358`, CMake `3.22.1`, Flutter 3.47.7 and the Go version in `tsnet/go.mod`. Flutter 3.47.7 is the version that CI uses.

Helix embeds Plezy, a Flutter media client. Gradle loads the Plezy AAR files from `media-plezy/build/host/outputs/repo`, and only `flutter build aar` creates them. Build them before the APK.

1. Build the Plezy AAR files:

```sh
cd media-plezy
flutter pub get
git checkout -- .android/build.gradle .android/gradle .android/gradlew
flutter build aar --no-profile
cd ..
```

Flutter rewrites the tracked `.android` build files when it finds them stale. The checkout restores the Helix changes before the build.

2. Run `tools/build-tsnet-aar.sh` from the repository root. The script installs the pinned Go binding tools and builds the tsnet AAR for both debug and release.

3. Build the debug APK:

```sh
./gradlew assembleDebug
```

The APK is at `app/build/outputs/apk/debug/app-debug.apk`.

To run the unit tests and lint:

```sh
./gradlew --no-daemon testDebugUnitTest lintDebug
```

Server URLs are blank by default. On the sign-in screen, set the Authentik, Termix, Prometheus, and Grafana URLs under **Servers** and press **Save**. Use `HELIX_*` environment variables or Gradle properties to set build-time defaults. See [configuration](docs/configuration.md) for the full list.

```sh
HELIX_AUTHENTIK_URL=https://auth.example.com \
HELIX_TERMIX_URL=https://termix.example.com \
HELIX_STREAM_HOST=192.0.2.20 \
HELIX_TAILNET_STREAM_HOST=host.example.ts.net \
./gradlew assembleDebug
```

To build a repeatable debug APK backed by the 1Password `Helix` environment, run `tools/build-debug-op.sh`. It fetches the `Helix` environment (using local `op`, `ssh ixhel` when `op` is absent, or `OP_JSON_CMD`), requires every variable in `SITE_VARIABLES` plus `HELIX_SPOTIFY_CLIENT_ID` to be non-blank except the optional `HELIX_TAILNET_HOME_HOST` (allowing caller environment variables to fill gaps), verifies the tsnet and Plezy AAR prerequisites, runs `:app:assembleDebug`, and prints a lengths-only `BuildConfig` check plus APK checksum.

To build a local private `arm64-v8a`-only APK from `HELIX_*` variables already exported in the local process environment (without 1Password or credential stores) under bounded memory and concurrency limits, run:

```sh
HELIX_STREAM_HOST=192.0.2.20 HELIX_TAILNET_STREAM_HOST=host.example.ts.net tools/build-private-apk.sh
```

`tools/build-private-apk.sh` reuses current `tsnet` and Plezy AARs in private `build/private-arm64/` paths (building `arm64`-only on a cache miss and confirming scoped Plezy Gradle/Kotlin daemons exit before app Gradle starts, without touching `app/libs/helixtsnet.aar` or `media-plezy/build/host/outputs/repo`), selects `arm64-v8a` across `:app`, `:plezy_native`, and `:plezy_libass` via `-Phelix.abiFilters=arm64-v8a`, bounds Gradle (`--no-daemon --max-workers=2`) and native/Go concurrency (`-Phelix.cmakeCompileJobs=2 -Phelix.cmakeLinkJobs=1`), verifies `BuildConfig` field lengths and `arm64-v8a`-only native libraries, and accepts `--variant debug|release`, `--output <path>`, `--from-build-config <BuildConfig.java>`, and `--force-plezy`. Default `./gradlew` and CI builds remain dual-ABI (`arm64-v8a` and `x86_64`) when `helix.abiFilters` is unset.

## Install

No release APK is published. Build the APK from source, then install it:

```sh
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell am start -n com.onyxlens.helix/com.onyxlens.helix.MainActivity
```

Use the same signing key for every build you install. `adb install -r` then upgrades in place, and passkey sign-in keeps working. On a phone with a work profile, install with `--user 0`. See [docs/configuration.md](docs/configuration.md).

## Signing and passkeys

Android passkeys are bound to the signing certificate of the app. The SHA-256 fingerprint of the key must be in Authentik's `assetlinks.json`. Authentik must also allow the `android:apk-key-hash:` origin of that key. [docs/server-setup.md](docs/server-setup.md) shows how to get both values.

Release signing reads `HELIX_RELEASE_KEYSTORE_PATH`, `HELIX_RELEASE_STORE_PASSWORD`, `HELIX_RELEASE_KEY_ALIAS` and `HELIX_RELEASE_KEY_PASSWORD`. Without all four variables the release build is unsigned.

## Contributing

Issues and pull requests are welcome. Pull requests run the `CI`, `security` and `codeql` workflows:

- `CI` runs the unit tests, lint and a debug build.
- `security` runs betterleaks, public-check, zizmor, semgrep and osv-scanner in one job. osv-scanner checks the Gradle release runtime dependencies, `tsnet/go.mod` and the committed `pubspec.lock` files.
- `codeql` analyses Kotlin, Python and the workflows. It also runs each week. A docs-only pull request skips the Kotlin analysis.

A fourth workflow, `flutter-lint`, lints the Flutter module and reports findings on changed lines. Its lint job runs only when a pull request changes `media-plezy/`, `.github/workflows/flutter-lint.yml` or `.github/scripts/`.

Pushes to `main` also run `dependencies`, which sends the Gradle release runtime dependencies to GitHub's dependency graph for Dependabot alerts.

Do not include real hostnames, IP addresses or credentials in code or tests. Use `example.com` and the `192.0.2.0/24` documentation range.

## License

Helix is licensed under the GNU General Public License v3.0. See [LICENSE](LICENSE). Helix includes [moonlight-common-c](https://github.com/moonlight-stream/moonlight-common-c) and code ported from [moonlight-android](https://github.com/moonlight-stream/moonlight-android), both GPL-3.0. Third-party notices are in [NOTICE](NOTICE).
