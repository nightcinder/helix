# Measuring Smoothness and Generating Baseline Profiles

Judge Helix startup speed, scroll smoothness, and frame pacing only on **release** or **profileable `benchmark`** builds. **Never judge `debug` builds**: debug builds disable R8 optimization, include Compose runtime inspection overhead, and turn on extra native stream diagnostics.

## Profileable `benchmark` build type

`:app` defines a `benchmark` build type (`initWith(release)`):

- R8 minification and resource shrinking enabled (same codegen as `release`)
- `isDebuggable = false`
- Signed with the debug keystore so it installs easily over local test builds
- `<profileable android:shell="true" />` merged only from `app/src/benchmark/AndroidManifest.xml` (so `release` stays untouched)

Public `benchmark` builds keep every `HELIX_*` deployment variable blank. Never upload or attach an APK built with private `HELIX_*` values to any public issue, PR, or release.

### Build and install

```sh
./gradlew --no-daemon :app:assembleBenchmark
adb install -r app/build/outputs/apk/benchmark/app-benchmark.apk
```

Output APK: `app/build/outputs/apk/benchmark/app-benchmark.apk`.

If a release-signed `com.onyxlens.helix` is already installed on the device, installing a debug-signed `benchmark` APK will fail with `INSTALL_FAILED_UPDATE_INCOMPATIBLE` unless installed on a fresh/test device or after backing up and removing the conflicting package.

## Frame timing with `dumpsys gfxinfo`

1. Launch the `benchmark` build and navigate to the screen under test.
2. Reset frame counters:

   ```sh
   adb shell dumpsys gfxinfo com.onyxlens.helix reset
   ```

3. Scroll, switch tabs, or stream for 10–30 seconds.
4. Capture framestats:

   ```sh
   adb shell dumpsys gfxinfo com.onyxlens.helix framestats
   ```

Look at `Janky frames`, `50th/90th/95th/99th percentile`, and `Number High input latency` / `Slow UI thread` / `Slow draw commands`.

## System traces with Perfetto

Because the `benchmark` manifest sets `<profileable android:shell="true" />`, Perfetto can capture app-level Compose tracing, `Choreographer` frames, `SurfaceFlinger`, and CPU scheduling without `debuggable=true`:

```sh
adb shell perfetto \
  -c - --txt \
  -o /data/misc/perfetto-traces/helix-trace.perfetto-trace <<'EOF'
buffers: { size_kb: 65536 fill_policy: RING_BUFFER }
data_sources: {
  config {
    name: "linux.ftrace"
    ftrace_config {
      atrace_categories: "gfx"
      atrace_categories: "view"
      atrace_categories: "wm"
      atrace_categories: "am"
      atrace_categories: "sched"
      atrace_apps: "com.onyxlens.helix"
    }
  }
}
duration_ms: 15000
EOF
adb pull /data/misc/perfetto-traces/helix-trace.perfetto-trace
```

Open `helix-trace.perfetto-trace` in `https://ui.perfetto.dev` and inspect `Choreographer#doFrame` and `Compose:recompose` slices.

## Macrobenchmark frame timing (`:baselineprofile`)

The `:baselineprofile` module includes `StartupAndScrollBenchmark`, which measures `StartupTimingMetric` and `FrameTimingMetric` over cold start and first scroll of the main list on a connected Android device:

```sh
./gradlew --no-daemon :baselineprofile:connectedBenchmarkAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=com.onyxlens.helix.baselineprofile.StartupAndScrollBenchmark
```

(Or run `connectedNonMinifiedReleaseAndroidTest` when comparing against the baseline-profile target variant.)

## Generating the Baseline Profile

`:baselineprofile` defines `BaselineProfileGenerator`, which runs a cold start to the home screen and scrolls the main list, and `:app` wires `androidx.profileinstaller` plus the `androidx.baselineprofile` Gradle plugin.

With a rooted emulator or a connected Android device (Android 13+ / API 33+ or rooted API 30+ for `profman` dump):

```sh
./gradlew --no-daemon :app:generateBaselineProfile
```

The generated `baseline-prof.txt` (and `startup-prof.txt`) is written under `app/src/release/generated/baselineProfiles/` (or `app/src/main/baselineProfiles/` depending on plugin configuration). Commit the generated profile files after verifying on device.

## Compose compiler reports and metrics

Compose compiler reports and metrics are off by default. To generate them for `:app`:

```sh
./gradlew --no-daemon :app:compileDebugKotlin -Phelix.composeCompilerReports=true
```

Reports and module metrics JSON are written to `app/build/compose_compiler/`.
