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
- Termix: five hosts (`core`, `nas`, `desktop`, `edge`, `lab`), metrics, health, Wake-on-LAN devices and snippets.
- Docker, files and live metrics: canned Termix replies (`FakeTermixServer`), read by the real API clients. Three stacks and two loose containers on `core`, one stack on `nas`, and a small file tree. Actions and writes change nothing.
- Monitoring: three alerts (Grafana, Uptime Kuma, Prometheus), two newer images (Diun) and host metrics.
- House: a sample house (`SampleHouse`), also without `HELIX_HOUSE_URL`. Six rooms with lamps, curtains, doors, heating and scenes. It lives in memory: a command changes it after a moment, and it starts over with the process. Its pages (cameras, energy, music) are not connected.
- Streams: the launch screen and its states, without a picture (`FakeStreamClient`).
- Terminal: a stub shell that answers `hostname`, `whoami`, `uptime` and `echo`. On `core` and `nas` it opens at once.
- Spotify: a sample account that is signed in, and a Spotify app on the device that plays without sound (`SampleSpotifyServer`, `SampleSpotifyApp`). Both show the same player. The real sign-in on the device is not used and stays as it is. YouTube and Plezy are the real ones, so they need a network.

Some of the fake homelab is awkward on purpose. Use it to see how a screen behaves when things go wrong:

| Where | What happens |
|---|---|
| `core`, stack `legacy` | Termix lists it but does not manage it, so it has no compose file. |
| `core`, stack `media`, Pull | Takes 25 seconds. A client that keeps the default read timeout reports a timeout after 10. |
| `core`, container `media-plex-1`, Stop | Takes 11 seconds, just over the default read timeout. |
| `core`, `monitoring-grafana-1`, Start, or start its stack | Fails: the port is in use. |
| `core`, container `prometheus` | Has its own name, so only the service list of `monitoring` ties it to that stack. |
| `core`, `watcher` and `backup` | Belong to no stack. `backup` is stopped. |
| `/opt/app/build.log` | Has colour codes, so Termix sends it as base64. |
| `/opt/app/bell.txt` | Has one control byte. The file is so short that this is enough for base64 too. |
| `/opt/app/disk.img` | Is too large to open. |
| `/lost+found` | Is refused: permission denied. |
| `lab` | Is up, but Docker and live metrics are turned off in Termix. |
| `desktop`, `edge` | Are off, so connecting to them fails, and streams get no answer. A terminal says so after 3 seconds. |
| `nas`, stream | Asks for a PIN first, and is paired after 6 seconds. |
| `lab`, stream | Has a game open, so starting another app is refused until you close the game. |
| `desktop`, stream | **Wake and start** finds it awake after 15 seconds. It asks for a PIN the first time. |
| `core`, stream, app **Game** | Breaks off after 10 seconds, and the second try brings it back. |
| `lab`, terminal | Refuses the login. |
| Terminal, type `drop` | The connection breaks and comes back after two tries, 6 seconds later. |
| Terminal, type `exit` | The session ends. |
| Terminal, type `lock` | The key locks. "Sign in again" unlocks it after 2 seconds. |
| Terminal, type `code` | The host asks for a login code, which Helix cannot give. |
| House, Whole house, `Side gate` | Was left open, so the rail names it as a problem. Closing it does not ask, opening it does. |
| House, `Studio` | Is held by the wall switch. Resume now ends that. |
| House, `Workshop`, `Fan light` | Can only be on or off. All lights turns it off and on with the others, and says "On" while it is the only one that is on. |
| House, `Pantry` | Has no lamps, only things to read. One of them is a warning. |
| House, `Test corner`, `Late lamp` | Reports after 7 seconds. The app waits 5, so the tile says "Didn't change" first and then changes after all. |
| House, `Test corner`, `Silent lamp` | Takes a command but never reports. The tile goes back and offers Retry. All lights in that room shows it too. |
| House, `Test corner`, `Lost lamp` | Does not answer, so it cannot be set. |
| House, `Test corner`, Connection to the house, `Lost` | The house cannot be reached. The window says so until you press Retry, which takes 2 seconds. |
| Spotify, playlist `Morning coffee` | Holds the same song twice. `Stuck record` takes Play and stays silent. |
| Spotify, playlist `Broken playlist` | Fails the first time. Retry brings its songs. |
| Spotify, playlist `Slow playlist` | Takes 4 seconds, long enough to open something else. |
| Spotify, playlist `Try a state` | Play a song to get what its name says: no notification access, no Spotify app, or an app that is closed. `Put everything back` ends that. `Be refused` gets a refusal. |
| Spotify, search `too fast` | Spotify asks to wait 20 seconds. The line counts down, and until then nothing is sent, whatever you press. |
| Spotify, search `sign out` | The sign-in ends. **Connect Spotify** then opens a page that does not exist, so start the app again. |

The replies copy the source of Plugin-Docker 1.5.0, Plugin-File-Manager 1.5.0, Plugin-Host-Metrics 1.6.1 and plugin-sdk 2.13.1. After a Termix upgrade, compare them again (see `docs/upstream-contracts.md`). A delayed reply also honours the read timeout of the client that asked.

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
