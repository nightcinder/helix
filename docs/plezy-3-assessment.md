# Plezy 3.0 assessment

Status 2026-12-21: written assessment only. No Helix code changed, and Plezy 3.0 was not built or run inside Helix.

## Verdict

**Stay on 2.x and wait for a named milestone: the stable `3.0.0` tag on upstream `main`.** Then run a short spike (listed
under question 4) before any migration PR.

- Helix can use most of 3.0 directly. Its shared core and Compose UI are ordinary Kotlin modules with a public entry
  point, and their Kotlin, AGP and coroutines versions already match Helix.
- It is not a dependency bump. Upstream does not publish those modules, and its Android shell assumes that it owns the
  process and the window. Helix would build the modules from source and write its own host layer.
- Most of the migration is deletion: about 563,000 vendored text lines, the Flutter toolchain and the AAR build. The new
  code is mainly one host layer, modelled on about 1,100 upstream lines.
- Waiting costs little now. Helix is pinned to the newest 2.x commit, so it is missing no 2.x fix.

## What was compared

| Item | Ref | Date |
| --- | --- | --- |
| Helix | `baf30c2` | 2026-12-21 |
| Helix's Plezy pin, `2.26.0+160` (`media-plezy/HELIX-NOTICE.md`) | upstream `b3d4e66` | 2026-11-23 |
| Upstream `main` | `b3d4e66`, the same commit as the pin | 2026-11-23 |
| Newest beta, tag `3.0.0-beta.12` | upstream `73806b8` | 2026-12-18 |
| Upstream `kmp-rewrite` tip | upstream `bf7d914` | 2026-12-21 |
| Player engine, `edde746/mpv-build` tag `kotlin/v0.1.4` | `731c8d2` | 2026-12-18 |

The beta tags sit on the branch `kmp-beta`, which takes snapshots of `kmp-rewrite` (for example `a09f894`).

Path rules in this document:

- `H:` is a path in Helix at `baf30c2`.
- `P:` is a path in `edde746/plezy` at `73806b8` (beta.12), unless another commit is named.
- `M:` is a path in `edde746/mpv-build` at `731c8d2`.
- `CK/` is short for `com/edde746/plezy/` inside the module's Kotlin source folder.
- **[unverified]** marks a claim that was not checked. All of them are listed at the end.

Line counts cover git-tracked text files. Upstream module counts are Kotlin only, without tests, and rounded.

## 1. What 3.0 changes

### Architecture and modules

3.0 is a full rewrite. No Dart or Flutter is left in the tree. The shared behaviour is Kotlin Multiplatform, with one Compose
UI for Android, Android TV and desktop and one SwiftUI UI for Apple platforms (`P:CONTRIBUTING.md`, `P:README.md:6`).

| Module (`P:settings.gradle.kts:66-69`) | Contents | Main lines |
| --- | --- | --- |
| `:shared` | Server APIs, playback logic, downloads, database, presentation state | about 155,000 |
| `:ui-compose` | The Compose UI | about 47,000 |
| `:app-android` (`android/app`) | The Android application shell | about 7,000 |
| `:app-desktop`, `:dev`, `:baselineprofile` | Not needed by Helix | not relevant |

Build requirements compared with Helix:

| | 3.0 beta.12 (`P:gradle/libs.versions.toml`, module build files) | Helix (`H:gradle/libs.versions.toml`, `H:app/build.gradle.kts`) |
| --- | --- | --- |
| Kotlin / AGP | 2.4.21 / 9.5.3 | the same |
| Coroutines / serialization | 1.11.0 / 1.13.0 | the same |
| UI | Compose Multiplatform 1.13.0 | Compose BOM 2026.11.01, mapping **[unverified]** |
| Gradle | 9.9.4 | 9.9.2 |
| JDK | toolchain 27, bytecode 17 (`P:shared/build.gradle.kts:60,83`) | CI uses 21 |
| compileSdk / minSdk | 37.2 / 25 (`P:shared/build.gradle.kts:78,82`) | 37.1 / 30 |

### Player engine

- **2.x** has two players in Helix: ExoPlayer (`H:media-plezy/native/plezy_native/src/main/kotlin/CK/exoplayer/ExoPlayerCore.kt`,
  4,444 lines) and mpv (`CK/mpv/MpvPlayerCore.kt`, 3,481 lines).
- **3.0 is mpv only.** No build file or version catalog in beta.12 names media3 or ExoPlayer. The words appear only in two test files
  (`P:shared/src/commonTest/kotlin/CK/presentation/settings/VideoPlaybackPageTest.kt` and
  `CK/importer/LegacyInstallImportTest.kt`).
- The engine is now a separate library, `dev.edde746:mpv-engine-android:0.1.4` (`P:gradle/libs.versions.toml:21,89`). It
  decodes with `vo=mediacodec` plus an overlay surface for subtitles, and falls back to `vo=gpu` (`M:docs/kotlin.md:10`).
- Video is drawn in a `FrameLayout` with two `SurfaceView`s
  (`M:kotlin/mpv-engine-android/src/main/kotlin/dev/edde746/mpv/engine/android/MpvVideoView.kt:37-38,130`). When the view
  goes away, the engine moves mpv to a placeholder surface, pauses, and resumes when a real surface returns
  (`MpvPlayerEngine.kt:1256-1261`, same folder). That matters for Helix, which moves media between slots.
- The library is still 0.x, and its internal package may change in any release (`M:docs/kotlin.md:275`).

### Plex API layer

- 2.x talks to Plex in Dart (`H:media-plezy/lib/services/plex_client*`, `plex_auth_service.dart`).
- 3.0 replaces that with Kotlin in `P:shared/src/commonMain/kotlin/CK/`: `plex` (34 files, 8,367 lines) and `jellyfin`
  (35 files, 8,457 lines), behind one `MediaBackend` interface (`CK/backend/MediaBackend.kt:101`).
- HTTP is Ktor on OkHttp, and the database is SQLDelight (`P:gradle/libs.versions.toml`). Tokens go into a store backed by
  the Android Keystore (`P:shared/src/androidMain/kotlin/CK/secrets/AndroidSecretStore.kt`).
- The Plex account endpoints are the same ones that 2.x uses, plus the `plex.tv/link` page (from a search for `plex.tv` in
  `P:shared/src/commonMain` and `H:media-plezy/lib`).
- 3.0 imports 2.x data. On Android it reads `app_flutter`, the Flutter DataStore file and the Flutter shared preferences
  from the app's own data directory
  (`P:shared/src/androidMain/kotlin/CK/importer/EarlierReleaseLocations.android.kt:14-20`). The embedded module writes to
  the same places in Helix, so the Plex sign-in could carry over **[unverified]**. Upstream calls the upgrade "one way"
  ([upstream issue 3165](https://github.com/edde746/plezy/issues/3165)).

### Licence and trademark

- **Licence: no change.** `P:LICENSE` is byte-identical to `H:media-plezy/LICENSE` (GPL-3.0), and Helix is GPL-3.0
  (`H:LICENSE`). The engine library is GPL-3.0 too (`M:docs/kotlin.md:17`).
- **Trademark: no change in terms.** `P:TRADEMARKS.md` differs from `H:media-plezy/TRADEMARKS.md` only in the line that
  names the icon files.
- The terms matter if Helix is distributed with a modified Plezy. A distributed fork needs its own name, icons and URL
  scheme, and must not use services that the Plezy project runs or registered. Personal use needs no permission.
- Two things to settle in a migration:
  - 3.0 defaults its tracker registrations and relay to the project's own (`P:shared/build.gradle.kts:219-227`). Build
    settings can blank or replace those. The log and poster upload addresses are constants in the shared module
    (`P:shared/src/commonMain/kotlin/CK/crash/LogUpload.kt:20`, `CK/presentation/player/DiscordPosters.kt:95`), so a
    distributed Helix would have to patch them or keep those features unreachable. Do not copy the registration
    defaults into this repository, because the secret scanners would flag them.
  - Helix shows the word "Plezy" as a source label (`H:app/src/main/res/values/strings.xml:5,24`). This question exists
    today and is not new in 3.0. It is a maintainer decision, not legal advice.

## 2. Can Helix consume 3.0 modules directly?

**Yes for `:shared` and `:ui-compose`, if Helix builds them from source. No for `:app-android`.**

### What works in Helix's favour

- There is one public composable for the whole app: `PlezyRoot(root, platform, modifier, …)`
  (`P:ui-compose/src/commonMain/kotlin/CK/ui/app/PlezyRoot.kt:43`).
- The host supplies a public interface, `PlezyPlatform` (`CK/ui/app/PlezyPlatform.kt:22`, extending
  `P:shared/src/commonMain/kotlin/CK/app/AppPlatform.kt:33`). It includes the video surface (`PlezyPlatform.kt:25`). Update
  checks are off unless the host supplies them (`PlezyPlatform.kt:119`).
- App state lives in `RootSession` (`CK/app/RootSession.kt:86`), outside the UI, so it can survive a slot change.
- The layout follows the space it is given, "not the device" (`CK/ui/adaptive/Adaptive.kt:84-91`). That suits a compact slot
  and a centre slot.
- The files behind this surface (`PlezyRoot.kt`, `PlezyPlatform.kt`, `AppPlatform.kt`, `AppBootstrap.kt`, `RootSession.kt`)
  did not change from beta.8 (`13f06fe`) to beta.12 (`73806b8`).

### What stands in the way

1. **No published modules.** No build file in the repository applies `maven-publish`. Only the `dev.edde746:*` helper
   libraries are published.
2. **They do not drop in as subprojects.** The module build files read extras that upstream's settings file sets
   (`P:settings.gradle.kts:57-61`), use upstream's `gradle/build-logic`, and use upstream's `libs` catalog, which collides
   with `H:gradle/libs.versions.toml`. A Gradle composite build (`includeBuild`) keeps upstream's settings intact and is
   the first thing to try **[unverified]**. The fallback is prebuilt AARs in a local Maven folder, as Helix does today, with
   a small publishing patch.
3. **The Android shell is app-only.**
   - `AndroidPlatform` and `ProductApp` are `internal` classes in an application module
     (`P:android/app/src/main/kotlin/CK/AndroidPlatform.kt:104`, `ProductApp.kt:33`).
   - Six files cast the application object to `PlezyApplication`: `PlezyActivity.kt:66`,
     `media/PlaybackService.kt:22`, `media/PlaybackNotification.kt:131`, `downloads/android/DownloadWorker.kt:41`,
     `downloads/android/DownloadNotifications.kt:148` and `watchnext/WatchNextRemovedReceiver.kt:20`. In Helix that object
     is `HelixApp` (`H:app/src/main/java/com/onyxlens/helix/HelixApp.kt:20`), so the casts would crash.
   - It ends the process or the task (`PlezyActivity.kt:192`, `AndroidPlatform.kt:545`), sets the screen orientation
     (`PlayerOrientation.kt:117`), changes the display mode (`output/AndroidPlaybackOutput.kt:225`) and paints the
     window background black during video (`AndroidPlatform.kt:351-360`). None of that is acceptable in a cockpit panel.
4. **No Android XR support.** A search of beta.12 for `androidx.xr`, `SpatialPanel` and "Android XR" found nothing. Helix
   would own all testing in panels and on the URXR display.

### Alternative considered

Helix could use only the published `mpv-engine-android` library under its own Plex UI. That means writing and maintaining a
media client, and it goes against the decision to embed Plezy. Not recommended.

## 3. What Helix would rewrite

Size is the amount of new or changed code: S is under 100 lines, M is 100 to 500, L is over 500. Deletions are marked
separately. Risk is the chance of breaking playback, sign-in or the build.

### App code

| File | Now | Change | Size | Risk |
| --- | --- | --- | --- | --- |
| `H:app/src/main/java/com/onyxlens/helix/ui/cockpit/PlezyMediaHost.kt` | 250 lines, Flutter engine and view | Full rewrite around `PlezyRoot` | M | High |
| New Helix `PlezyPlatform` and startup code | none | Write. Upstream equivalents: `AndroidPlatform.kt` 656, `PlezyApplication.kt` 286, `PlezyMpvEngine.kt` 101, `ProductApp.kt` 70 lines | L | High |
| New playback service, audio focus and media controls | Media controls come from a Flutter plugin (`H:media-plezy/pubspec.yaml:40`) | Adapt from `P:android/app/src/main/kotlin/CK/media/` (877 lines) if playback must continue in the background. Leave out otherwise | M to L | Medium |
| `H:…/ui/cockpit/PlezyOwnership.kt` and its test | 35 and 40 lines | Keep the one-owner idea for the video view hand-off | S | High |
| `H:app/src/main/java/com/onyxlens/helix/MainActivity.kt:38,200,314-335` | Forwards activity callbacks to Flutter | Replace with what the new platform needs (sign-in return, file picker) | S | Medium |
| `H:…/ui/spatial/UrxrExternalCockpit.kt:917` | Supplies owners for the glasses window | Probably no edit, but retest Back. A missing back owner has crashed this window before (`:905-912`), and 3.0 handles Back through the same navigation-event system (`P:ui-compose/src/commonMain/kotlin/CK/ui/components/Overlays.kt:869`) | S | High |
| `H:…/ui/spatial/AndroidXrCockpitScreen.kt:219,416,429` | Hosts the media slot in spatial panels | Probably no edit. Retest video in each panel | S | High |
| `H:…/ui/spatial/UrxrScreenshot.kt:158` | Finds the Plezy layer by a view tag | Tag the new root view | S | Low |
| `H:…/ui/cockpit/EmbeddedMediaHost.kt`, `MediaChooserHost.kt` | 123 and 166 lines | Interface stays. Update comments and wiring | S | Low |
| `H:app/src/main/AndroidManifest.xml` | No Plezy entries. Permissions and two providers merge in from `H:media-plezy/native/plezy_native/src/main/AndroidManifest.xml` | Declare what the new code needs here. Each permission or component needs a line in the PR | S | Medium |

One behaviour to check early is plain HTTP. When `HELIX_STREAM_HOST` is set, Helix blocks cleartext for every host
except that one and `127.0.0.1` (`H:app/build.gradle.kts`, `GenerateNetworkSecurityConfig`); `127.0.0.1` stays allowed
for the in-app loopback desktop proxy, as described in `docs/configuration.md`. Upstream allows cleartext
(`P:android/app/src/main/res/xml/network_security_config.xml`). 3.0 uses OkHttp, which follows that policy, so a media
server on plain HTTP on another host would be blocked in such a build. Allowing it needs a security note in the PR.

### Embedded module

| Path | Now | Change | Risk |
| --- | --- | --- | --- |
| `H:media-plezy/lib`, `packages`, `assets`, `shared`, `.android`, pubspec and codegen files | 424,417 Dart lines in `lib` alone, 158,426 of them generated (`*.g.dart` and `*.freezed.dart`) | Delete | Low |
| `H:media-plezy/native/plezy_native`, `native/libass`, `native/gradle/native-artifacts.gradle.kts` | 32,518 lines, including the Helix-written `PlezyEmbedding.kt` (175 lines) | Delete | Low |
| `H:media-plezy/` (new content) | none | Upstream source at a pinned commit, or a script that fetches and builds it | Medium |
| `H:media-plezy/HELIX-NOTICE.md`, `UPDATING.md` | Describe the Flutter copy and forbid 3.x | Rewrite | Low |

### Build, CI and tooling

| File | Change | Size | Risk |
| --- | --- | --- | --- |
| `H:settings.gradle.kts:14-20,39-42` | Drop the Flutter and mpv repositories and the two native modules. Add the `dev.edde746` repository and the new build | S | High |
| `H:app/build.gradle.kts:142,218,291-294,318,381` | Swap dependencies, drop the mpv native extraction, recheck `libc++_shared.so` packaging | S | Medium |
| `H:build.gradle.kts:15,52` | Update the detekt module list | S | Low |
| `H:app/proguard-rules.pro:46-52` | Drop the Flutter rules. Recheck a release build with `tool/check_release_apk.py` | S | Medium |
| `H:.github/actions/plezy-aar/action.yml`, `.github/workflows/plezy-aar.yml` | Delete, or turn into a Kotlin module build | S | Medium |
| `H:.github/workflows/ci.yml`, `codeql.yml` | Remove the AAR job and its restore steps. Add JDK 27 | M | Medium |
| `H:.github/workflows/flutter-lint.yml`, `.github/scripts/flutter_lint_report.py` and its test | Delete (732 lines) | none | Low |
| `H:tools/build-private-apk.sh`, `build-debug-op.sh` and their tests | Remove the Flutter steps (80 Plezy or Flutter lines in the first script) | M | Medium |
| `H:tools/check_public.py:39-60,90-106` and its test, `.gitleaks.toml`, `.betterleaks.toml`, `.gitleaksignore` | Remove allowances for deleted paths. Do not add broad new ones for the Kotlin source | S | Medium |
| `H:config/detekt/baseline-plezy_native.xml` | Delete | none | Low |
| `H:README.md`, `CLAUDE.md`, `NOTICE` | Update the build steps and the module description | S | Low |

### Largest risks

1. **Video in panels.** The two `SurfaceView`s must show correctly in a `SpatialPanel` and in the URXR window, and move
   between slots during playback. Upstream has no XR code, so do not expect it to have tested either.
2. **One player only.** If mpv fails on a headset, there is no ExoPlayer to fall back to.
3. **Dependency hosting.** Beta.12 resolves `dev.edde746` from a GitHub Pages address (`P:settings.gradle.kts:6,25`). On
   2026-12-20, `edde746/maven` commit `e24c41c` removed those files and moved publishing to a new address, which
   `kmp-rewrite` already uses (`settings.gradle.kts:6,25` at `bf7d914`). Beta.12 as tagged may no longer build
   **[unverified]**.
4. **One-way data import.** After 3.0 imports the 2.x data, going back may mean signing in again **[unverified]**.

## 4. Recommendation

**Wait. The milestone is the stable `3.0.0` tag on upstream `main`.** Upstream's release workflow accepts a release tag
only from `main` and only when the version has no beta suffix (`P:.github/workflows/build.yml:100-108,151`), so the tag is a
clear signal.

### Why not now

- **It is still moving.** There were 12 betas in 23 days (beta.1 `19e6fc6` on 2026-11-26, beta.12 `73806b8` on 2026-12-18).
  Three days later, `kmp-rewrite` was another 162 files ahead.
- **The dependency address changed two days after beta.12**, as described above.
- **The gains do not expire.** Dropping Flutter, one player instead of two, and native Compose in the panels will still be
  there at 3.0.0.

### Why not stay on 2.x for good

- `main` has had no commit since 2026-11-23.
- No further 2.x fixes are promised. The maintainer offered 2.x "bug fixes for a while" only if 3.0 shipped as a separate
  app ([upstream issue 3165](https://github.com/edde746/plezy/issues/3165), read 2026-12-21).
- 3.0 is set to replace 2.x as an update to the existing app. The vote in that issue favours this, 140 to 15. The maintainer
  is reported to have decided it on 2026-12-06: "3.0 ships as an update to the existing app, as the poll says, not as a
  new app." The quote comes from the automated review of this document's pull request. That part of the thread could not be
  opened for this report **[unverified]**.

No date for 3.0.0 was found.

### Move earlier if

- a Plex or Jellyfin change breaks 2.26.0 and upstream fixes it only in 3.0, or
- 2.x gets a security problem that upstream will not fix there.

### Spike to run at the milestone

Use a throwaway branch. Stop at the first failure that has no clear fix.

1. Build `:shared` and `:ui-compose` in Helix CI with JDK 27, first as a composite build.
2. Show `PlezyRoot` in one phone slot with a minimal `PlezyPlatform`. Sign in to Plex and play a video.
3. Do the same in a `SpatialPanel` and in the URXR window. Check video, subtitles, Back and text input.
4. Move the slot from compact to centre during playback.
5. Install over a Helix build with a 2.x sign-in and check the import.
6. Build a release APK. Compare its size and run `tool/check_release_apk.py`.

If steps 1 to 4 pass, plan the migration as separate PRs: the build, then the host layer, then the deletions.

## Not verified

- Any build of 3.0, alone or inside Helix. This environment has no Android SDK, Flutter or JDK 27.
- Whether a composite build works with Helix, and whether the modules force a higher compileSdk on the app.
- Any runtime behaviour in a `SpatialPanel`, on the URXR display or on Aura. This includes hand-off during playback.
- The 2.x data import inside Helix, and whether 2.x still works after it.
- Whether the old or the new `dev.edde746` Maven address serves beta.12's dependencies. Both were unreachable from here. The
  finding comes from the git history of `edde746/maven`.
- Which AndroidX Compose version Helix's BOM selects, compared with Compose Multiplatform 1.13.0.
- `libc++_shared.so` packaging with the new engine, APK size and build time.
- The maintainer's reported decision of 2026-12-06 in upstream issue 3165. Comments from that date could not be opened, so
  the thread may also say more about 2.x or a release date.
