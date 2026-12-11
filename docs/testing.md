# Testing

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
