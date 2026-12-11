# CLAUDE.md

Helix is a homelab cockpit for Android XR headsets and spatial glasses (Aura, URXR; on URXR the phone is only a trackpad). It is also a plain Android app, not XR-only. Kotlin, Jetpack Compose, Gradle, with a native Moonlight core built through CMake. Read `README.md`, `docs/configuration.md`, `docs/upstream-contracts.md` and `docs/server-setup.md` before touching auth, streaming or server contracts.

## Layout
- `app/` is the application. Code is under `app/src/main/java/com/onyxlens/helix/` (`auth`, `api`, `core/model`, `monitoring`, `media`, `spotify`, `stream` and `stream/nv`, `ui/*`). Native code is in `app/src/main/cpp`. Unit tests are in `app/src/test/java/com/onyxlens/helix/`. The debug-only test mode is in `app/src/debug` (its tests in `app/src/testDebug`, an inert stand-in in `app/src/release`).
- `xr_extensions_stubs/` holds XR API stubs. `server/authentik-patch/` is the Authentik patch the passkey sign-in needs. `tool/` holds `check_release_apk.py`, `mobsf_scan.py`.
- Two layouts exist and both stay: Panels (default, the main cockpit) and Tree.
- `nightcinder/helix` is the only repo and it is public: development, CI, issues and pull requests all live here. Everything committed or written in a PR, issue, comment or workflow log is public, so keep hostnames, IP addresses, credentials and personal details out of all of it.

## Commands (run from the repo root)
- Done gate, identical to the CI job "Build, Unit Tests & Lint": `./gradlew --no-daemon testDebugUnitTest lintDebug assembleDebug`
- Before every push, run detekt: `./gradlew --no-daemon detekt` (all Kotlin modules; fails only on findings not in `config/detekt/baseline-<module>.xml`). Do not add new findings to a baseline to make it pass; regenerate one only with `./gradlew --no-daemon detektBaseline` for a deliberate rule or version change.
- One test class: `./gradlew --no-daemon testDebugUnitTest --tests 'com.onyxlens.helix.<package>.<Class>'`
- Emulator test mode (debug only, signed in with fake data): `adb shell am start -n com.onyxlens.helix/.MainActivity --ez helix.test.mode true`; see `docs/testing.md`
- Release build (R8; not run in CI while the release pipeline is parked, so run it locally): `./gradlew --no-daemon assembleRelease`, then `python3 tool/check_release_apk.py <apk>`
- Requirements: JDK 17 or newer (CI uses 21), Android SDK, NDK `28.2.13676358`, CMake `3.22.1`. `ANDROID_HOME` and `ANDROID_SDK_ROOT` must point at the SDK.
- Builds are heavy (cold gate on the build host with JDK 17: about 7 minutes). On the build host, cap them: `systemd-run --user --scope -p MemoryMax=10G -p CPUQuota=1200% ./gradlew --no-daemon ...`

## Definition of done
1. The done gate passes. Paste its final result line (BUILD SUCCESSFUL or the failing task) in the PR or issue. Never write "should pass".
2. New behavior has a unit test. Tests must not need a device, a network or real hostnames.
3. Nothing is described as verified on a device or glasses unless the maintainer reported it. Mark such results "user-reported".
4. Docs change in the same PR when behavior, configuration or a server contract changes.
5. The automated PR review runs only when CI is green and the PR is marked ready. A draft PR always shows that review check as failed. That is expected, not a real failure.

## Product decisions already made (do not reopen)
- Sign-in is a plain native Authentik passkey, one step. No second secret, header or token on top of it. Once signed in the login persists, with no periodic re-sign-in.
- Streaming is native in-app Moonlight only. No WebView or moonlight-web stopgap for the main path.
- Clipboard auto-sync is on by default, including clips that apps flag as sensitive.
- No app lock, no session recording, no agent console.
- Media panels and Spotify are core features. Plex and Jellyfin playback comes from the embedded Plezy client (media-plezy). Media lives inside the Helix APK, not as a second app.
- YouTube playback must not show ads for a Premium user, and must not use a scraping route (NewPipeExtractor style).
- Host status is shared between Tree and Panels (PR #21). Do not fork it per layout.
- The package name is moving to `com.onyxlens.helix` (branch `helix-package-onyxlens`). No release is published yet, so renaming is safe. Do not rename on any other branch.
- URXR hand tracking is done by the glasses, not by a companion app. Input goes where the cursor is, with no mode switch on the trackpad.

## Security
Helix is a public app that other people may install, so it gets the same security checks as any shipped app. Checks that cost nothing to run stay on.
- Pull requests run CodeQL, semgrep, osv-scanner (the dependencies that ship in the APK), betterleaks and gitleaks (secrets), zizmor (workflow files), detekt, Android lint and `public-check`. Keep them green. Do not disable one, loosen its rules, or add a finding to a baseline or ignore file to get past it; fix the finding, or say in the PR why it is a false positive.
- A new dependency, permission, exported component, WebView, or change to cleartext or network security config needs a line in the PR description saying why it is needed and what it exposes.
- MobSF scans a published release APK (`.github/workflows/mobsf.yml`) and diffs its native libraries against the previous release. It never runs on pull requests: it is slow and only meaningful on a built release.
- The public release build has every `HELIX_*` deployment value blank. A build made with deployment values set carries real hostnames and addresses: never attach it to a release, a pull request, an issue or a workflow run, and never scan it with a public workflow, because the reports are public.
- Vulnerabilities are reported privately (`SECURITY.md`), not in public issues. Do not describe an unfixed vulnerability in a PR title, commit message or comment.

## Conventions
- Small PRs, one concern each, squash merges. Merges, release tags and branch deletes need the maintainer's explicit yes.
- Never commit hostnames, IP addresses or credentials. Use `example.com` and `192.0.2.0/24` in code, tests and docs.
- Never commit secrets, keystores or `local.properties`. Release signing reads `HELIX_RELEASE_*` from the environment. Deployment defaults come from `HELIX_*` variables (`docs/configuration.md`).
- Do not run MobSF on pull requests; see Security. Follow `wmr-companion` for CI conventions.
- Keep Kotlin idiomatic (`kotlin.code.style=official`). Keep the `release` R8 keep rules working: `tool/check_release_apk.py` is the check.
- Commit messages end with the Co-Authored-By and Claude-Session lines given by the session.
- Local `.gitleaksignore` entries are false positives only. Do not add a real finding to it.

## Code intelligence
- Kotlin bulk rewrites: `ast-grep run --lang kotlin -p '<pattern>' app/src/main` (checked working 2026-11-27), then `./gradlew --no-daemon lintDebug`. Review the diff first.
- Symbol navigation: the JetBrains kotlin-lsp (alpha, about 1.5 GB JVM, experimental AGP support) is the only maintained Kotlin language server; Serena is not the Kotlin default. Start one server per session and stop it when done; never run it beside another language server or a Gradle build (a leftover code-intel run overloaded the build host on 2026-11-27).
- Native C++ (`app/src/main/cpp`): clangd over `app/.cxx/Debug/<hash>/<abi>/compile_commands.json` (abis: arm64-v8a, x86_64) after `./gradlew :app:externalNativeBuildDebug`.
- The Plezy Flutter module (`media-plezy`) is upstream code: do not refactor it. Its pinned upstream commit is recorded in `media-plezy/HELIX-NOTICE.md`.
