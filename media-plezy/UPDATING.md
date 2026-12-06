# Updating the embedded Plezy

Upstream: https://github.com/edde746/plezy (GPL-3.0). The pinned upstream commit is in `HELIX-NOTICE.md`.
A weekly scheduled check compares upstream `main` HEAD with that pin and adds a line to the Notion
"Claude watch list" when upstream is ahead. It never updates anything by itself.

> **Warning — do NOT blindly bump past `2.x`:** Upstream `edde746/plezy` `3.0.0-beta.*` is a native rewrite (no longer Flutter). Helix stays on the `2.x` Flutter line.
> The weekly check compares upstream `main` HEAD with the pin. If `main` is on 3.x, ignore those entries: do not add them to the watch list and do not update to them.
> Only upstream commits whose `pubspec.yaml` `version:` still starts with `2.` count as updates.

## Update steps

1. Get the new upstream commit, the newest one whose `pubspec.yaml` `version:` still starts with `2.` (never a `3.x` commit): make a full clone of edde746/plezy in a scratch folder (not shallow), so both the old and new shas exist.
2. Compare what changed: `git diff <old-sha> <new-sha> --stat`. Read the changes under `android/` and `pubspec.*` first.
3. Replace these with upstream copies in `media-plezy/` (delete each directory first, then copy, so files upstream removed or renamed do not stay behind): `lib/`, `assets/`, `packages/`, `shared/`, `pubspec.yaml`,
   `pubspec.lock`, `build.yaml`, `analysis_options.yaml`, `mpv-build.lock.json`, `LICENSE`, `TRADEMARKS.md`.
   Do not touch Helix-only files: `HELIX-NOTICE.md`, `UPDATING.md`, `.android/` additions, `build.gradle` Helix block.
4. Native side: replace `media-plezy/native/plezy_native` with upstream `android/app/src/main` and `native/libass` with `android/libass`
   (delete, then copy). Then restore the Helix changes listed in `HELIX-NOTICE.md` (reduced manifest, no launcher activity,
   `shared/PlezyEmbedding.kt`, `PlayerSurfaceHost.attachToContent`), for example `git checkout -- <file>` for the manifest and `PlezyEmbedding.kt`, and check the result with `git diff`.
5. Build: `cd media-plezy && flutter pub get && flutter build aar --no-profile --no-release`
   (build host: Flutter is on the PATH, `/snap/bin/flutter`).
6. Gate, from the repo root (build host, JDK 17, about 7 minutes, `ANDROID_HOME=$HOME/android-sdk`): `systemd-run --user --scope -p MemoryMax=10G -p CPUQuota=1200% bash ./gradlew --no-daemon testDebugUnitTest lintDebug assembleDebug`.
7. Test on the emulator: sign in, open a library, play a video, switch the slot between compact and centre.
8. Update the pinned commit and version line in `HELIX-NOTICE.md`, then open a PR.

If upstream changed the Flutter SDK version, update the Flutter install on the build host and the CI workflow first.
