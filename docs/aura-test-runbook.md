# Helix on-device test runbook (Aura / Android XR)

One APK, one ordered pass. It replaces the per-epic checks (ONY-1761, ONY-1764, ONY-1768).
Package: `com.onyxlens.helix` (the `applicationId` and the Kotlin namespace).

## 1. Get the APK

Build a signed release APK from the commit under test, on a build machine with the release keystore:

1. `./gradlew --no-daemon assembleRelease` with the `HELIX_RELEASE_*` signing variables in the environment (see `docs/configuration.md`), then `python3 tool/check_release_apk.py <apk>`.
2. Record the commit: `git rev-parse HEAD`.
3. Confirm it is signed: `apksigner verify --print-certs app-release.apk` must list a signer.
   `app-release-unsigned.apk` means the signing variables were missing: stop.

Use the same release key every time, so `adb install -r` upgrades in place and passkey SSO keeps working.

## 2. Install

```
adb connect 192.0.2.170:<port>     # port from Aura Developer options > Wireless debugging
adb install -r app-release.apk      # never uninstall: it would drop the passkey and Spotify/Jellyfin/Plex sessions
adb shell am start -n com.onyxlens.helix/com.onyxlens.helix.MainActivity
```

If `install -r` reports `INSTALL_FAILED_UPDATE_INCOMPATIBLE`, the installed copy was signed with a
different key. Stop and report it; do not uninstall without asking.

## 3. Preflight

- [ ] Headset on the LAN or WireGuard; `ping 192.0.2.170` works from the host.
- [ ] The streaming host is up with Vibepollo running and reachable from the headset.
- [ ] Spotify app installed on the Aura, signed in, Premium account.
- [ ] Jellyfin and Plex servers reachable.
- [ ] Signing cert: `apksigner verify --print-certs app-release.apk` shows SHA-256
      `f2d689b59e9284ad32068cff01d72485830aecc5c12a1385385e0305fae32d36`.
      The assetlinks hash was **not** verified from this environment; passkey SSO (step 2) is the check.
- [ ] For step G, use cellular data or a cellular hotspot away from the home LAN. Turn WireGuard off.
- [ ] Hardware keyboard and mouse paired to the Aura (step F).
- [ ] Start capture in a second terminal: `adb logcat -c && adb logcat -v time | tee helix-logcat.txt`

## 4. Test pass (in order)

Record pass/fail per step. Stop a section on the first failure and capture (section 6).

### A. Launch and sign-in
1. App opens with no crash. **Pass:** the sign-in screen shows, or the cockpit when somebody was signed in.
2. Sign in with the passkey (SSO). **Pass:** lands in the cockpit; no browser dead-end.

### B. Tree and Panels switcher (Epic 2)
3. In **Settings > Layout**, pick **Tree**. **Pass:** Tree cockpit renders with live hosts.
4. Switch to **Panels** and back on the same page. **Pass:** each switch keeps the session, no restart, data stays live.

### C. Spotify (1A)
5. In the **Media** panel, tap **Spotify**. **Pass:** the Spotify page opens in the panel.
6. First time only: **Connect Spotify** (OAuth2 PKCE). **Pass:** the browser round trip returns via `com.onyxlens.helix://spotify-callback` and the library shows.
7. Play a song, pause, skip and click on the time bar. **Pass:** playback follows.
8. Hide **Media** and open it again. **Pass:** the Spotify page is back and the music keeps playing.

### D. Media3 video panel (1B and 1C)
9. Media panel: sign in to Jellyfin (Quick Connect) and Plex (PIN). **Pass:** both show signed in.
10. Play a title from each. **Pass:** a floating SpatialPanel video opens, audio and video sync, seek works.
11. Move and resize the panel; close it. **Pass:** no crash, panel is released.

### E. Launch screen
12. On the Stream area, open the menu under the PC's name. **Pass:** apps and displays from the streaming host are listed, and **Refresh the list** ends with **Up to date**.
13. Pick an app and **Start**. **Pass:** the picture replaces the launch screen; video and audio arrive; the screen stays on.
14. With an app open on the PC, choose a different one and press **Start**. **Pass:** **Resume `<title>`**, **Close it and open `<title>`** and **Cancel** are offered.
15. Resume. **Pass:** the same session reattaches. Then close it and open a different app. **Pass:** old one ends, new one starts.
16. Pick a PC that sleeps and press **Wake and start**. **Pass:** Helix says that it waits, the PC wakes, and the stream starts by itself. Repeat with the PC unplugged. **Pass:** after about two minutes Helix says that it did not wake and offers **Try again**. Press **Not now**, then the settings icon. **Pass:** the stream settings open inside the panel, and Back returns to the launch screen.

Reconnect, with a stream running:
- Turn Wi-Fi off for 5 seconds. **Pass:** Helix says **Reconnecting to `<name>`** and counts its tries, and the picture
  comes back without a press.
- Do it again and press **Stop**. **Pass:** the launch screen comes back and no stream starts later.
- Take the PC off the network. **Pass:** after 5 tries Helix says why it stopped and offers a retry.
- Close the app or end the session on the PC itself. **Pass:** the launch screen comes back, and the app is not opened
  again.
- Press Back until Helix closes, and open it again. **Pass:** the header names the PC and the app that stream.

### F. Input (3B, ONY-1766)
17. In a running stream, type on the hardware keyboard. **Pass:** keys arrive on the host, including modifiers and arrows.
18. Move and click the mouse, scroll. **Pass:** pointer follows, buttons and wheel work.
19. Hand-pinch: pinch to click, pinch-drag. **Pass:** acts as left click/drag; releasing the pinch releases the button.

### G. Off-LAN via embedded Tailscale

Use a local debug build with `HELIX_TAILNET_HOME_HOST` set to the reverse-proxy tailnet peer and
`HELIX_TAILNET_STREAM_HOST` set to the Vibepollo peer (and `HELIX_STREAM_HOST` to its address in Termix). Keep the stream path on **Auto**.

20. On the LAN, verify the network chip shows **LAN**, hosts and monitoring load, and a stream reports
    **Direct UDP** (enter the Vibepollo PIN if prompted).
21. Disconnect the stream and leave the home LAN (cellular data or hotspot, WireGuard off; keep Google VPN
    enabled if used). Confirm the chip switches to **WAN** and Helix starts its embedded Tailscale node
    without starting a stream. On first use, verify **Sign in to Tailscale** shows the URL, tap
    **Open sign-in**, finish in the browser, and return to Helix.
22. While off-LAN with Tailscale running, test home services through tsnet:
    - Sign in with the passkey (or refresh session) and confirm hosts, Docker, and SFTP files load.
    - Open a Termix SSH terminal, run `pwd`, then toggle Wi-Fi / cellular (or VPN on/off) and verify the
      terminal automatically reconnects with a fresh ticket and accepts input again.
    - While it is off, the panel says that the connection is lost, counts the tries and offers **Reconnect**. Write a
      line with **Write**: it stays in the field, and is not sent by itself when the connection returns.
    - Open **Metrics** and **Alerts** and confirm Prometheus metrics and Grafana alerts load off-LAN.
    - Verify media playback (Jellyfin / YouTube / Spotify) still works directly.
23. Start the stream off-LAN and test clipboard sync:
    - **Pass:** the cockpit reports **Tailscale** and video, audio, and pointer input work.
    - Use **Clipboard → Send to PC** with a short test string, then change the clipboard on the PC and use
      **Clipboard → Copy from PC**. Check the text at each destination.
    - In a debug build the video well shows **Drops**, **Output**, **Rendered**, and **Network missing**.
    - Rejoin the LAN and confirm the chip returns to **LAN**, terminals reconnect, and a new stream uses
      **Direct UDP** again.

### H. Native media browse
SpatialFin embedding was removed. The native browse checks are in section 8 of `docs/media-native-design.md`.

### I. Teardown
27. Close the stream and exit the app. **Pass:** relaunch is clean; no ANR dialog.

## 5. Scope

Everything above is included in this build. No items are skipped.

Out of scope by guardrail (ONY-1747): VITURE, Home Assistant.

URXR glasses are in scope. The app finds them on a USB attach, or as a display called `URXR ONE` when
only DisplayPort Alt Mode is up. It then runs the same cockpit, and the phone is a trackpad.

URXR steps are not written yet. One check comes from the code:

1. Attach the glasses by USB, or by DisplayPort Alt Mode with no USB device.
   **Pass:** in the Tree cockpit the backend pill reads `URXR 3DoF XR` (USB) or
   `URXR 3DoF XR via display` (DisplayPort Alt Mode).

## 6. On failure, capture

- `helix-logcat.txt` from the preflight capture, or `adb logcat -d -v time | grep -E "helix|AndroidRuntime|FATAL|Spotify|Media3|Vibepollo|NvHttp|WebSocket"`.
- Screenshot: `adb exec-out screencap -p > fail-<step>.png`.
- Crash: `adb logcat -b crash -d`.
- Report: build SHA, step number, expected vs actual, files above.
