# Plezy inside Helix

This folder embeds [Plezy](https://github.com/edde746/plezy), a Plex/Jellyfin client by edde746, licensed GPL-3.0
(see `LICENSE`; `TRADEMARKS.md` applies to the Plezy name and icon).

- Upstream commit: `b3d4e66da12e340c8653c777f85aef5bb777ad97` (matches `pubspec.yaml` version `2.26.0+160`, post-tag `2.26.0` `671a0d7` on upstream `edde746/plezy`).
- `lib/`, `assets/`, `packages/`, `shared/` and the pubspec/codegen files are unmodified copies of upstream.
- `native/plezy_native` is upstream `android/app/src/main` converted to an Android library. Changes: manifest reduced
  (no launcher activity), `shared/PlezyEmbedding.kt` added, `PlayerSurfaceHost.attachToContent` attaches the video
  surfaces inside the host-provided root, and both player cores take them out of the parent they are in then
  (`PlezyEmbedding.removeVideo`). `native/libass` is upstream `android/libass` (Gradle file adapted).
- `.android/` is the generated Flutter module host; `build.gradle` has Helix additions at the bottom.
  The host manifest also sets `android:allowBackup="false"` (CodeQL "Application backup allowed"); keep it when `.android/` is regenerated.
- Distributing a Helix build that contains this folder means distributing it under GPL-3.0 terms.

## Build

    cd media-plezy
    flutter pub get
    flutter build aar --debug --no-profile --no-release     # for Helix debug builds
    flutter build aar --no-debug --no-profile --release     # for Helix release builds

The Helix app resolves the AARs from `media-plezy/build/host/outputs/repo` (see `settings.gradle.kts`).
