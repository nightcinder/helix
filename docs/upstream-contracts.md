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

Session behaviour: Termix keeps Docker and file-manager SSH sessions in memory, so after a Termix restart a cached session id is refused: Docker answers HTTP 400 `SSH session not found or not connected`, the file manager answers `SSH connection not established` or, from some calls, other words. `LOST_SESSION` in `api/TermixErrors.kt` lists the ones Helix knows; compare it after an upgrade. Helix drops the cached session, reconnects and retries once. Calls that need a session for the same host at the same time share one connect. `ssh/connect` answers 403 `DOCKER_DISABLED` when Docker is off in the host's Termix settings; Helix shows "Docker is not enabled for this host in Termix Host Settings".

Replies the Workspace depends on:
- A container or stack action answers only when Docker or compose has finished, so these calls wait up to 15 minutes. `success: false` counts as a failure, also with HTTP 200.
- The container list does not say which stack a container is in. Helix goes by compose's names (`<stack>-<service>-<n>`) when their number matches the stack's `total`, and otherwise asks for the stack's `services` (`api/StackMembers.kt`). A stack with a `total` of 0 is not deployed: Helix does not ask for it and gives it no containers by name. An empty `services` counts as no answer, because Termix also sends it when `docker compose ps` failed.
- A stack with `managed: false` is outside the Termix stacks folder. Termix has no compose file for it, so Helix offers no "Edit compose".
- `readFile` sends a file with control bytes as `encoding: "base64"`, and puts `U+FFFD` in place of bytes that are not UTF-8. Helix opens both as read-only (`core/model/EditableText.kt`), because `writeFile` would store what is on screen.

The same contracts are summarised in `core/api/TermixContracts.kt` and `core/api/Phase2Contracts.kt`.

WebSocket terminals (`terminal/TermixWebSocketTerminalTransport.kt`): SSH on `/plugin-ws/ssh-terminal/terminal`, Docker console on `/plugin-ws/docker/console`. The `https://` base URL is rewritten to `wss://`. The console takes a shell by name (`bash`, `sh`, `ash`, `zsh`) and refuses a path.

How Helix reads the frames that come back:
- An open socket is not a shell. A tab is connected when `connected`, `ready`, `sessionCreated` or `attached` arrives, or the first output. After 90 seconds without either, Helix closes the socket. The Docker console gives up on its own SSH connection after 65.
- `error` before the shell runs is a refusal, and Helix shows its text. The Docker console leaves the socket open after it. Helix never connects such a tab again by itself, not after a close and not after a network change, because that would repeat a refused login.
- `password_required`, `passphrase_required`, `totp_required`, `totp_retry` and `auth_method_not_available` need an answer Helix cannot give. It closes the socket and says what the host wants.
- `disconnected`, `exit` and `closed` mean that the shell ended.
- `error` with "Session expired - please log in again" is how the Docker console says that the data key is locked.
- Any other close or a broken connection is followed by up to 6 new connections, each with a new ticket. The count starts again after a shell has run for 10 seconds.

The console frames were read in the source of Plugin-Docker 1.5.0. The SSH terminal frames come from use, not from its source.

Authentication:
- Every Termix call sends `Authorization: Bearer <jwt>` (`auth/TermixAuthInterceptor.kt`).
- The JWT comes from Termix's own OIDC login, which returns to `termix-mobile://oidc-callback` (`auth/AuthentikPasskeyAuthManager.kt`). Static `tmx_` API keys are refused.
- Mutating calls (`POST`, `PUT`, `PATCH`, `DELETE`) send `X-Electron-App: true`, as the Termix desktop app does.

Data key expiry:
- A `401` whose body contains `DATA_EXPIRED` maps to `TermixApiException.DataExpired`, and the interceptor starts a single-flight re-unlock (`core/model/AuthModels.kt`, `AuthentikPasskeyAuthManager.kt`).
- A WebSocket close with code `1008` or a `DATA_EXPIRED` reason takes the same recovery path.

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
- `authentik_proxy_*`: per-host forward-auth cookies for Termix and optional Prometheus, started at `/outpost.goauthentik.io/start`.

When an outpost cookie expires, `auth/OutpostReauthInterceptor.kt` sees the redirect to Authentik and renews the outpost cookies with the existing `authentik_session`, then retries the request. That is prompt-free only while the proxy providers use an implicit-consent authorization flow.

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
for off-LAN home traffic (Termix REST/files/WSS, Authentik API, Prometheus, Grafana).
`tailnet/HomeRoutingNetwork.kt` keeps the real HTTPS/WSS URLs, Host header, TLS SNI and certificate
verification while redirecting only the TCP dial through the loopback relay; `tailnet/HomeRoutePolicy.kt`
holds the single off-LAN public-HTTPS fallback table (Termix and Authentik for now).
`stream/StreamRoutes.kt` selects the route for pairing and native streaming. Media stays direct.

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
