# Testing

## Running an emulator

Start emulators with `tool/emulator.ps1` on the Windows machine that hosts them. Do not start a headless emulator by hand. A detached emulator outlives the shell that started it, and nothing stops it: one left running uses several CPU cores for days.

The script gives each emulator a lease and a watchdog. The watchdog stops the emulator when the lease ends (default 2 hours) or at the hard cap (default 8 hours), whichever comes first.

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File tool\emulator.ps1 start -Avd <avd-name>          # boots and waits for boot_completed
powershell -NoProfile -ExecutionPolicy Bypass -File tool\emulator.ps1 extend -Hours 1                 # adds to the lease, never past the cap
powershell -NoProfile -ExecutionPolicy Bypass -File tool\emulator.ps1 stop                            # stop when the test is done
powershell -NoProfile -ExecutionPolicy Bypass -File tool\emulator.ps1 status
powershell -NoProfile -ExecutionPolicy Bypass -File tool\emulator.ps1 reap                            # stop headless emulators that have no live lease
```

- The default port is 5556 (`adb -s emulator-5556`). Use `-Port` for another one.
- Extra emulator flags go in one string with the colon form: `-ExtraArgs:'-feature -WiFiPacketStream'` (the Android XR image needs that flag for network).
- `start` exits non-zero if the emulator dies before it boots (wrong AVD name, port taken).
- Over ssh, the emulator and the watchdog keep running after the session closes. Run `stop` when the test is done; the lease is the backstop, not the plan.
- After changing the script, run its tests on the same machine: `powershell -NoProfile -ExecutionPolicy Bypass -File tool\emulator.tests.ps1`. They start no emulator.

## Emulator test mode (debug builds only)

Test mode starts Helix signed in, with a fake Termix homelab, so an emulator or CI job can run the cockpit with no passkey, no password manager and no network. It exists only in the debug variant (`app/src/debug`). The release source set holds an inert stand-in, so release builds have no fake session and no fake data. Sign-in and the persistent login are unchanged: test mode adds no step to them.

Start it from a fresh process. The app builds its container once per process, so stop the app first:

```sh
adb shell am force-stop com.onyxlens.helix
adb shell am start -n com.onyxlens.helix/.MainActivity --ez helix.test.mode true
```

Without `--ez helix.test.mode true` the app starts normally. Test mode is never the default.

What it fakes, through the same interfaces the app uses:

- Auth: a signed-in session. Signing out and in again needs no passkey.
- Termix: four hosts (`core`, `nas`, `desktop`, `edge`), metrics, health, Wake-on-LAN devices and snippets.
- Docker and SFTP: two stacks with containers on `core`, one on `nas`, and a small file tree.
- Monitoring: three alerts (Grafana, Uptime Kuma, Diun) and host metrics.
- Terminal: a stub shell that answers `hostname`, `whoami`, `uptime` and `echo`.

The fake data is in `app/src/debug/java/com/onyxlens/helix/testmode/`. Test mode makes no call to Termix, Authentik, Prometheus or Grafana.

### Pretend the glasses are attached

An emulator has no URXR glasses. Add a second display, then give it the glasses name:

```sh
adb shell settings put global overlay_display_devices 1920x1080/320
adb shell am force-stop com.onyxlens.helix
adb shell am start -n com.onyxlens.helix/.MainActivity --ez helix.test.mode true --es helix.test.display_name "URXR ONE"
```

With `helix.test.display_name`, the first presentation display that is not the default display reports that name. It keeps its real display id. Only test mode reads this extra. The production list of glasses names (`XR_GLASSES_DISPLAY_NAMES`) and the detector are not changed. With the name `URXR ONE`, the external cockpit opens on the overlay display. Check with `adb shell dumpsys activity activities` (look for a Helix task on the second display) and `adb shell uiautomator dump`.

### Unit tests

The test mode classes are tested in `app/src/testDebug`. They run with `./gradlew --no-daemon testDebugUnitTest`.
