# Upstream contracts

This file records what Helix relies on and what to check after an upgrade. It covers Termix, Authentik, Sunshine/Vibepollo, Tailscale, and the Android XR libraries.

Last checked against Termix 26.11.3 (the client headers still say 26.11.2) and Authentik 2026.8.5. Kotlin paths are relative to `app/src/main/java/com/onyxlens/helix/`.

## 1. Termix private API (`/plugin-api/...`, `/plugin-ws/...`)

### What Helix relies on

| Client | Endpoints |
| --- | --- |
| `api/TermixApiClient.kt` | `GET /plugin-api/host-metrics/metrics/summary`, `GET /plugin-api/host-metrics/health/summary`, `GET /plugin-api/host-metrics/host-metrics/managers/live/{hostId}`, `POST /plugin-api/host-metrics/metrics/start/{hostId}`, `POST /plugin-api/host-metrics/metrics/heartbeat/{hostId}`, `GET /plugin-api/wake-on-lan/devices`, `POST /plugin-api/wake-on-lan/devices/{hostId}/wake` (falls back to `POST /plugin-api/wake-on-lan/host/{hostId}/wake`), `GET /plugin-api/snippets`, `POST /plugin-api/snippets/secrets/resolve`, `POST /plugin-api/snippets/execute` |
| `api/DockerApiClient.kt` | `POST /plugin-api/docker/ssh/connect`, `POST /plugin-api/docker/ssh/keepalive`, `GET /plugin-api/docker/containers/{sessionId}`, container actions under `/containers/{sessionId}/{containerId}/{action}`, `GET .../logs?tail=N`, `GET /plugin-api/docker/stacks/{sessionId}`, `GET .../stacks/{sessionId}/{stackName}` (compose file and services), `PUT .../stacks/{sessionId}/{stackName}/compose`, `POST .../stacks/{sessionId}/{stackName}/action` |
| `api/SftpApiClient.kt` | `GET /host/db/host/{hostId}`, `POST /plugin-api/file-manager/connect`, `GET .../listFiles`, `GET .../readFile`, `POST .../writeFile`, `POST .../downloadFileStream`, `POST .../uploadFileStream`, `POST .../transferToHost` |

Host status: Termix keeps the last metrics sample (`lastChecked`) and the last dashboard check result (`checks[].ts`) after a host powers off. Helix ignores a sample older than 5 minutes and a check result older than 15 minutes when it decides whether a host is online (`api/HomelabRepositoryImpl.kt`). A Termix interval longer than that, or a device clock that is ahead by that much, makes Helix fall back to the other status sources. A device clock that is behind keeps old readings counting for that much longer.

`transferToHost` takes `sourceSessionId`, `sourcePaths` (a non-empty array), `destSessionId` and `destPath`; Helix opens the destination file-manager session with `connect` once per host, reuses it for later transfers, and drops it with the workspace.

Session behaviour: Termix keeps Docker and file-manager SSH sessions in memory, so after a Termix restart a cached session id is refused: Docker answers HTTP 400 `SSH session not found or not connected`, the file manager answers `SSH connection not established` or, from some calls, other words. `LOST_SESSION` in `api/TermixErrors.kt` lists the ones Helix knows; compare it after an upgrade. Helix drops the cached session, reconnects and retries once. Calls that need a session for the same host at the same time share one connect. `ssh/connect` answers 403 `DOCKER_DISABLED` when Docker is off in the host's Termix settings; Helix shows "Docker is not enabled for this host in Termix Host Settings".

Replies the Workspace depends on:
- A container or stack action answers only when Docker or compose has finished, so these calls wait up to 15 minutes. `success: false` counts as a failure, also with HTTP 200.
- The container list does not say which stack a container is in. Helix goes by compose's names (`<stack>-<service>-<n>`) when their number matches the stack's `total`, and otherwise asks for the stack's `services` (`api/StackMembers.kt`). A stack with a `total` of 0 is not deployed: Helix does not ask for it and gives it no containers by name. An empty `services` counts as no answer, because Termix also sends it when `docker compose ps` failed.
- A stack with `managed: false` is outside the Termix stacks folder. Termix has no compose file for it, so Helix offers no "Edit compose".
- `readFile` sends a file with control bytes as `encoding: "base64"`, and puts `U+FFFD` in place of bytes that are not UTF-8. Helix opens both as read-only (`core/model/EditableText.kt`), because `writeFile` would store what is on screen.

The same contracts are summarised in `core/api/TermixContracts.kt` and `core/api/Phase2Contracts.kt`.

WebSocket terminals (`terminal/TermixWebSocketTerminalTransport.kt`): SSH on `/plugin-ws/ssh-terminal/terminal`, Docker console on `/plugin-ws/docker/console`. The `https://` base URL is rewritten to `wss://`. The console takes a shell by name (`bash`, `sh`, `ash`, `zsh`) and refuses a path.

How Helix reads the frames that come back. Read in the source of Plugin-SSH-Terminal 1.4.0 to 1.6.1 and Plugin-Docker 1.4.0 to 1.5.0. The code is `terminal/TerminalFrameNews.kt` (what a frame means) and `terminal/TerminalEnd.kt` (what follows an end).

"Socket" says what Termix does with the socket after the frame. Helix itself closes it after every end.

| Frame | From | Meaning | Socket | Helix |
|---|---|---|---|---|
| `sessionCreated`, `sessionAttached`, `connected` | SSH, console sends only `connected` | The shell runs. | Open | Connected. |
| `data` (SSH), `output` (console) | Both | Output. | Open | Prints it. The first output counts as a shell too, but an `error` after output alone is still a refusal. |
| `session_ended` with `code` | SSH | The shell ended with an exit code. A second `disconnected` follows. | Open | Ended. No retry. |
| `disconnected` with `graceful: true` | SSH | The shell is gone without an exit code: it was killed, or the host closed the connection. Termix cannot tell which, and its own page does not connect again. | Open | "Shell gone". No retry. |
| `disconnected` without `graceful` | SSH | Termix lost the host. From 1.6.0 its liveness check sends it as well. | Open | Lost, so Helix connects again. Before a shell it is a refusal. |
| `disconnected` | Console | The shell ended or its SSH connection broke. The frame is the same. | Open | Ended. No retry. |
| `sessionTakenOver` | SSH | Another client opened the session. | Open, but drops what is typed | "Taken over". No retry: two clients would fight for it. |
| `sessionTerminatedByOwner` with `reason` | SSH | The owner of a shared session ended it. | Open | Ended. No retry. |
| `sessionExpired` | SSH | The session to attach to is gone. | Open | A refusal before a shell. |
| `error` before a shell | Both | The login or the start failed. | Open | Refused. Shows the text, no retry. |
| `error` before a shell, "SSH error:" with "Connection refused", "Network unreachable", "Connection timed out", "Could not resolve hostname", "DNS lookup temporarily failed", "connect EHOSTUNREACH", "connect EHOSTDOWN" or "Connection lost before handshake" | SSH | Termix could not reach the host, so no login was tried. | Open | The first time: refused, no retry. After a lost shell: still lost, so the automatic tries go on. If Termix changes the words, Helix stops after one try. |
| `error` in a running shell | Both | A notice. If the shell ends, a frame of its own says so. | Open | Prints it, stays connected. |
| `error` with code `DATA_LOCKED` or `DATA_EXPIRED` | SSH | The data key is locked. | Closes with 1008 | Locked: see "Data key expiry". |
| `error` "Session expired - please log in again" | Console | The data key is locked. | Open | The same. |
| `password_required`, `passphrase_required`, `totp_required`, `totp_retry`, `auth_method_not_available` | SSH | The login waits for an answer that Helix cannot give. | Open | Says what the host wants. No retry. |
| `..._auth_required`, `..._check_required`, `access_required`, `host_key_verification_required`, `host_key_changed`, and any other `..._required` | SSH | A step that only Termix's own page has. | Open | Says so. No retry. |
| `connection_log` | SSH | A step of the login, sent as it goes on. | Open | Starts the wait for a shell again. |
| `cwd`, `resized`, `participants`, `recording`, `tmux_...`, `sessionList`, `pong` and unknown frames | Both | Nothing about the shell. | Open | Not printed. An unknown frame is no proof of a shell. |
| `exit`, `closed`, `ready`, `attached`, `stdout`, `stderr`, `terminalData` | Neither of the two | `exit` comes from the local terminal of the SSH plugin, which Helix does not use. The others are not in the source. | | Read as their names say. |

Both plugins drop input without a word while there is no shell. Helix sends none then.

What ends without a frame:

| End | Helix |
|---|---|
| Close with 1008, or handshake refused with 401 | Locked. |
| Any other close code, 1000 included, or a broken connection | Lost, so Helix connects again: up to 6 times, each with a new ticket, after 1, 2, 4, 8, 16 and 30 seconds. The count starts again after a shell has run for 10 seconds. After the last try only the user or a network change connects. |
| No frame at all while Helix waits for a shell: 130 seconds for SSH, 90 for the console | "No answer". No retry, because the login may have been tried. Termix gives an SSH connection 120 seconds and then the shell 15, and the console gives its SSH connection 65. |

The first end counts, from the moment it arrives. Later frames, closes and network changes of that connection change nothing.

Authentication:
- Every Termix call sends `Authorization: Bearer <jwt>` (`auth/TermixAuthInterceptor.kt`).
- The JWT comes from Termix's own OIDC login, which returns to `termix-mobile://oidc-callback` (`auth/AuthentikPasskeyAuthManager.kt`). Static `tmx_` API keys are refused.
- Mutating calls (`POST`, `PUT`, `PATCH`, `DELETE`) send `X-Electron-App: true`, as the Termix desktop app does.

Data key expiry:
- A `401` whose body contains `DATA_EXPIRED` maps to `TermixApiException.DataExpired`, and the interceptor starts a single-flight re-unlock (`core/model/AuthModels.kt`, `AuthentikPasskeyAuthManager.kt`). A failed re-unlock is not retried for 60 seconds, or until a sign-in unlocks the data again or the network changes. The terminal's own sign-in runs at once when asked.
- A WebSocket close with code `1008` or a `DATA_EXPIRED` reason takes the same recovery path.
- A locked terminal signs in once by itself, at most once a minute. If the key is still locked after that, the tab says so and waits for the user. A sign-in for a terminal counts as failed after 60 seconds. A network change does not end it.

### How it breaks

- A renamed route or a new version prefix returns `404`, which Helix shows as a generic API error.
- Helix shows the `error` text of a failed call, or `message` when there is no `error`. If Termix renames both, the user sees only "Termix answered with HTTP <code>", or "did not complete" with the status for a connect call that Termix refuses with HTTP 200.
- If Termix stops accepting `X-Electron-App`, mutating calls fail with `401` or `403`. Those are not `DATA_EXPIRED`, so no re-unlock runs.
- If the `DATA_EXPIRED` text or close code changes, Helix stops re-unlocking and the user sees errors until they sign in again.
- A change to the OIDC callback or token delivery breaks sign-in before any API call.

### Check after an upgrade

1. Sign in and confirm the OIDC callback completes.
2. Load the host tree, metrics and Wake-on-LAN devices (the `GET` endpoints above).
3. Run one mutating action per client: a snippet, a container restart, a file save.
4. Let the data key expire (or lock it in Termix), then use Helix. It should re-unlock, not show a generic error.
5. Open an SSH terminal and a Docker console.

## 2. Authentik

### What Helix relies on

Flow executor (`auth/AuthentikPasskeyAuthManager.kt`):
- Flows run through `GET`/`POST` `/api/v3/flows/executor/<slug>/`. The sign-in slug comes from config (default `passkey-only-authentication`).
- Any page under `/api/v3/flows/executor/` is treated as a flow page.

Stage components handled (the `component` field of the executor response):

| Component | Behaviour |
| --- | --- |
| `ak-stage-identification` | Passkey sign-in step |
| `ak-stage-authenticator-validate` | Passkey challenge |
| `ak-stage-consent` | Consent; handled only in authorization flows (outposts, Termix OIDC), not in the sign-in flow |
| `ak-stage-access-denied` | Sign-in fails with Authentik's message |
| `xak-flow-redirect` | Follows the redirect; sign-in succeeded when `authentik_session` is set |

Cookies and headers:
- `authentik_session`: the long-lived sign-in.
- `authentik_csrf`: set by the flow page and echoed in `X-authentik-CSRF` on every executor `POST`.
- `authentik_proxy_*`: per-host forward-auth cookies for Termix and optional Prometheus and House, started at `/outpost.goauthentik.io/start` (`rd=/house` for House).

When an outpost cookie expires, `auth/OutpostReauthInterceptor.kt` sees the redirect to Authentik and renews cookies with the existing `authentik_session` (a House bounce renews only the House outpost cookie; a Termix bounce runs `refreshOutpostCookies`), using per-host locks and exponential backoff on failures cleared on network/tailnet changes, manual reconnect, and sign-in/sign-out, then retries the request. That is prompt-free only while the proxy providers use an implicit-consent authorization flow.

The server also needs the WebAuthn origin patch for native Android passkeys; see `docs/server-setup.md`, "Passkey origin patch".

### How it breaks

- A renamed stage component, or a new stage in the flow, stops sign-in with `Unrecognised Authentik flow page` or `Unsupported stage '<name>'`.
- A change to the CSRF cookie or header makes executor `POST`s fail with `403`.
- A change to the `authentik_session` cookie name means sign-in never reports success.
- A change to the outpost start path or cookie prefix breaks Termix sign-in with `OutpostFailure`.
- Upgrading Authentik without the origin patch brings back the "Unexpected client data origin" sign-in loop.

### Check after an upgrade

1. Rebuild the patched image (`server/authentik-patch`) and confirm the build log says `helix patch: applied`.
2. Sign in with the passkey.
3. Confirm Termix and any configured Prometheus and Grafana panels load.
4. Delete the `authentik_proxy_*` cookies (or wait them out) and confirm Helix recovers without a passkey prompt.

## 3. Sunshine / Vibepollo (GameStream)

### What Helix relies on

Files: `stream/nv/NvHttp.kt`, `stream/nv/NvGateway.kt`, `stream/nv/PairingManager.kt`.

Ports: HTTP `47989`, HTTPS `47984`.

| Endpoint | Transport |
| --- | --- |
| `serverinfo` | HTTPS first, falls back to HTTP |
| `applist`, `launch`, `resume`, `cancel` | HTTPS with client certificate |
| `pair` (first stages, `getservercert`) | HTTP, no client certificate; `getservercert` is a long poll that answers after the PIN is typed on the host |
| `pair` (`phrase=pairchallenge`) | HTTPS with client certificate |
| `unpair` | HTTP |
| `actions/clipboard?type=text` (`GET`, `POST`) | HTTPS with client certificate |

Every request carries `uniqueid` and `uuid`. Pairing also sends `devicename` and `updateState=1`. A `serverinfo` without `PairStatus` counts as unpaired, and `appversion` must be present.

TLS rules (the reasons are in the comments in `NvHttp.kt`):
- Mutual TLS: Helix presents its client certificate and trusts only the pinned server certificate. The hostname is not checked; the pin is the identity.
- A fresh `SSLContext` for every connection, so no TLS session is ever resumed. A resumed handshake with client auth makes Vibepollo answer `internal_error` or stall.
- No connection reuse (`ConnectionPool(0, ...)`). Vibepollo stalls new handshakes while an earlier client-auth connection is open.
- HTTP/1.1 only. Offering HTTP/2 caused stream resets.
- The `OkHttpClient` itself is cached per pinned certificate; only the TLS context and the connection are fresh.

### How it breaks

- A TLS or session-handling change can bring back the stall: calls hang until the 10-second read timeout.
- A change to the `serverinfo` XML (`appversion`, `PairStatus`) breaks pairing detection.
- A change to the clipboard endpoint or its `type=text` query breaks clipboard sync.
- A change to the pairing challenge breaks pairing after the PIN.

### Check after an upgrade

1. Pair from scratch and confirm the PIN flow completes.
2. Open the app list, launch, resume and quit. None should hang. Confirm the first direct
   connection shows video without switching tabs and that video returns after switching away and back.
3. Make two quick calls in a row (for example two clipboard pushes). The second must not stall.
4. Copy text both ways and confirm it arrives.
5. Restart the host and confirm Helix still sees the pairing.

## 4. Embedded Tailscale (off-LAN home services and streaming)

### What Helix relies on

`tsnet/node.go` starts one process-scoped embedded Tailscale node and exposes `NotifyNetworkChange()` for
OS network transitions. `tailnet/TailnetNode.kt` forwards GameStream traffic from loopback to
`HELIX_TAILNET_STREAM_HOST` and opens an ephemeral loopback TCP forward to `<HELIX_TAILNET_HOME_HOST>:443`
for off-LAN home traffic (Termix REST/files/WSS, Authentik API, Prometheus, Grafana, House).
`tailnet/HomeRoutingNetwork.kt` keeps the real HTTPS/WSS URLs, Host header, TLS SNI and certificate
verification while redirecting only the TCP dial through the loopback relay; `tailnet/HomeRoutePolicy.kt`
holds the single off-LAN public-HTTPS fallback table (Termix and Authentik for now; House has no public fallback).
`stream/StreamRoutes.kt` selects the route for pairing and native streaming. Media stays direct.

The loopback relays serve only this app. `tsnet/owner.go` takes a TCP connection or a UDP sender only when its
socket is one of the app process's own (read from `/proc/self/fd`), and logs a refusal otherwise. A client of a relay
must therefore run in the app process and keep its socket open while it waits for data. Another process, such as
`adb shell`, gets nothing. For UDP, an established flow pins the client socket with a duplicate descriptor
(`F_DUPFD_CLOEXEC`) until the flow ends, so a datagram sent just before the app closes that socket is still relayed.
Replies are dropped once the original descriptor closes. The flow and pin then linger and end after 3 seconds of
reader-running time (`udpLingerTimeout`): `receive` ends the flow 3 seconds after it first sees the original socket
closed, counting only time the reader could run; time it waits on `r.mu` (for example while another client's
`openPacket` dial stalls) is not counted, so wall-clock time lasts longer than 3 seconds. An idle timeout (`r.idle`) can
end the flow sooner. While the pin is held the port stays bound, so neither another process nor the app's own rebind of
that local UDP port can bind it until the linger ends. A socket whose first datagram arrives just before an
immediate close is still refused, because no flow existed to pin. CI runs the Go tests (`go test ./...` in `tsnet/`) for code changes.

### Check after an upgrade

Follow the [off-LAN test steps](aura-test-runbook.md#g-off-lan-via-embedded-tailscale).

## 5. Android XR libraries

### What Helix relies on

From `gradle/libs.versions.toml`:
- `androidx.xr.compose:compose` `1.0.0-rc01` (release candidate)
- `androidx.xr.scenecore:scenecore` `1.1.0-alpha02` (alpha; APIs can change without notice)

| Where | What |
| --- | --- |
| `MainActivity.kt` | `requestFullSpace`, `requestHomeSpace`, `SpaceRequestResult` |
| `ui/spatial/AndroidXrCockpitScreen.kt` | `Subspace`, `SpatialPanel`, `SpatialActivityPanel`, `SpatialExternalSurface`, `StereoMode`, `Orbiter`, `OrbiterDefaults`, `OrbiterPosition`, layout modifiers (`movable`, `resizable`, `offset`, `rotate`, `width`, `height`) |
| `ui/tree/HelixTreeApp.kt` | `Subspace`, `SpatialPanel`, `Orbiter`, layout modifiers |
| `ui/panels/PanelsHost.kt`, `ui/dashboard/DashboardScreen.kt`, `AndroidXrCockpitScreen.kt`, `HelixTreeApp.kt` | `LocalSpatialCapabilities` (Full Space vs Home Space) |

### How it breaks

- A renamed or removed alpha symbol stops the build.
- Changed `Orbiter` defaults move the panels.
- Changed `requestFullSpace` behaviour breaks the Full/Home Space switch.

### Check after an upgrade

1. Build; fix compile errors in the files above.
2. On the headset (or the Android XR emulator), open both cockpits in Full Space and Home Space.
3. Detach a panel window and play the floating media panel in Full Space.

## 6. YouTube WebView & SponsorBlock

### What Helix relies on

- Authenticated `youtube.com` embedded in Android `WebView` (`YouTubeWebViewHost`) with persistent `CookieManager` cookies and Chrome-like User-Agent (`stripWebViewUaToken` removes `; wv)` and `Version/...` tokens so Google sign-in does not return `disallowed_useragent`).
- SponsorBlock k-anonymity API: `GET https://sponsor.ajay.app/api/skipSegments/<sha256_4hex_prefix>?categories=["sponsor","selfpromo","interaction","intro","outro"]` via a plain `OkHttpClient` (no homelab cookies or auth interceptors).
- YouTube SPA route events (`yt-navigate-finish`, `popstate`, DOM mutations) and HTML5 `<video>` `timeupdate` / `play` / `pause` / `ended` events.

### How it breaks

- Google updates `accounts.google.com` WebView detection (e.g., `X-Requested-With` header or UA checks), requiring sign-in UA/policy updates.
- YouTube changes SPA navigation events or `<video>` element lifecycle, breaking `buildSponsorBlockBootstrapJs()` playback/skip hooks.
- SponsorBlock API outage or `404` (treated gracefully as no segments for that video).

## 7. House bridge (`c4-bridge` `/house`)

Files: `house/BridgeHouseSource.kt`, `house/HouseViewModel.kt`, `ui/house/HousePages.kt`, `ui/house/HousePageWebView.kt`.

| Endpoint | Purpose |
| --- | --- |
| `WSS /house/ws` | Streams `{"type":"snapshot","updatedAtMs":...,"rooms":[...]}`, `{"type":"unreachable"}`, and `{"type":"page_var","pageId":...,"var":...,"value":...}` |
| `POST /house/tiles/{id}` | Sends `{"type":"level","percent":N}`, `{"type":"number","number":N}`, `{"type":"shut","shut":bool}`, `{"type":"choice","optionId":...}`, or `{"type":"automatic"}`; must return JSON `{"ok":true}` |
| `GET /house/pages/{id}` | Returns `{"id":...,"html":...,"variables":{...}}` for self-contained driver pages |
| `POST /house/pages/{id}/command` | Sends `{"command":...}`; must return JSON `{"ok":true}` |

All HTTP calls require same-origin responses, `2xx`, `Content-Type: application/json`, and (for writes) `{"ok":true}`.

Snapshot room and tile shape parsed by `BridgeHouseSource`:
- Room: `id`, `name`, `wholeHouse` (bool), optional `note`, optional `control` (`{"type":"automatic"}` or `{"type":"held","by":...,"until":...}`), and `tiles` (unknown tile types are ignored).
- Tiles:
  - `level`: `id`, `name`, `percent` (0–100), `kind` (`warm_lamp`/`neutral_lamp`/`curtain`), `dimmable`, `answers`, optional `note`
  - `stepper`: `id`, `name`, `number`, `min`, `max`, `step`, `unit`, optional `note`
  - `door`: `id`, `name`, `kind` (`door`/`lock`), `shut`, `warning`, optional `note`
  - `scene`: `id`, `name`, `options` (`[{"id":...,"name":...}]`), optional `activeId`
  - `page`: `id`, `name`, `cameras` (string list), `hasWebPage` (bool), optional `note`
  - `status`: `id`, `name`, `warning`

Driver page WebView contract (`ui/house/HousePageWebView.kt`):
- Prepends `<!DOCTYPE html>`, a strict CSP meta tag (`default-src 'none'; base-uri 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; img-src data:; font-src data:; form-action 'none'`), and a `window.C4` shim (`sendCommand`, `subscribeToVariable`, no-op `subscribeToDataToUi`).
- Communicates over a `MessagePort` transferred to `https://helix-house.invalid/` (no `addJavascriptInterface`). Variable updates invoke `window.onVariable(name, value)`.
- `shouldInterceptRequest` blocks everything except inline `data:` URIs. WebRTC is not blocked at the WebView/CSP engine level; this relies on driver HTML coming from authenticated, user-owned `c4-bridge`.

## 8. Termix Selkies desktop plugin (`/plugin-api/selkies/*`, `/plugin-ws/selkies/*`)

Files: `api/SelkiesApiClient.kt`, `selkies/OkHttpSelkiesUpstream.kt`, `selkies/SelkiesLocalProxy.kt`,
`selkies/SelkiesProxyRoutes.kt`, `selkies/WebSocketBridge.kt`, `ui/desktop/DesktopWebView.kt`,
`ui/state/DesktopViewModel.kt`.

### What Helix relies on

- Termix host replies carry `pluginSettings.selkies.enableSelkies: true` only for hosts where the
  Selkies plugin is active and its host switch is on. Helix shows the desktop entry only from that flag,
  never from a host name or id.
- `POST /plugin-api/selkies/launch/{hostId}` with `X-Electron-App: true` and a JSON body returns
  `{"token":"...","directUrl":...,"managed":...}`. Helix uses only `token`; `directUrl` is never opened.
- `POST /plugin-api/selkies/sessions/{token}/close` ends the caller's session and returns
  `{"closed":bool}`. Unknown or expired tokens may answer `closed:false`.
- The plugin page is served below `/plugin-api/selkies/s/{token}/` and its WebSockets are
  `/plugin-ws/selkies/stream?t=<token>&p=websockets|webrtc/signaling`; a token is scoped to its session.
- Plugin errors are `{"error":"...","code":"..."}` with `code` values such as `not-enabled`,
  `unauthorized`, `token-required`, `websocket-mode-inactive`, `not-selkies`, `disabled`,
  `too-many-sessions` or `unreachable`.
- Helix calls launch/close through its shared OkHttp client, so the existing Termix cookies, outpost
  re-auth, Bearer JWT and tsnet off-LAN route apply. The WebView never sees those cookies or tokens:
  it loads only `http://127.0.0.1:<port>/plugin-api/selkies/s/<token>/` served by the in-app loopback
  proxy, which forwards HTTP and WebSocket frames through the same OkHttp client. The proxy refuses
  paths outside that session tree and requires the session token on WebSocket paths.
- The desktop WebView is locked down: JavaScript is on for Selkies, file/content access, DOM storage,
  mixed content, popups, downloads and the JavaScript bridge are off, HTTP(S) resources and navigations
  outside the loopback session path are refused, and navigation away from the session page is blocked.
  WebSocket connections are not governed by resource interception; the plugin's shim rewrites the
  Selkies socket from `api/...` to the loopback path `/plugin-ws/selkies/stream?t=<token>&p=...`, and the
  proxy accepts only that path for this token.

### How it breaks

- A changed launch/close route or reply field stops session setup.
- A changed plugin socket path, query parameter or session-scoped page path breaks the proxy and
  WebSocket bridge.
- A changed host `pluginSettings` shape hides the desktop entry.
- An expired Termix sign-in or forward-auth redirect is reported as signed out so the existing
  sign-in-again path runs; a route failure without an up tsnet tunnel shows the unreachable state.

### Check after an upgrade

1. Open a host where Termix reports Selkies enabled; the desktop entry appears, launches once, and
   reattaches on layout switch in Panels and Tree.
2. Confirm typing, pointer clicks and scrolling reach the desktop and Close ends the session.
3. Turn off the plugin host switch; the entry disappears and no error is shown.
4. Test signed out, host unreachable, page/socket failure and renderer death; each shows a retry or
   reload message, never a blank view.
