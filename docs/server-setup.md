# Server setup

Helix signs in like this:

1. **Passkey** against an Authentik flow (native Android Credential Manager, no browser).
2. **Proxy outposts:** with the Authentik session, Helix collects the `authentik_proxy_*` cookies for
   Termix. Helix also tries to sign in to Prometheus, Grafana and House if you configure them.
3. **Termix OIDC:** Helix starts Termix's OIDC login (`/users/auth/oidc/start`), Authentik completes it,
   and Termix returns its session token to `termix-mobile://oidc-callback`.
4. **Termix data unlock** is checked before the terminal and file views open.

This page lists what each service needs. It assumes you already run Authentik and Termix behind a
reverse proxy with HTTPS.

## Authentik

### Passkey flow

Create an authentication flow whose only stage is an **Authenticator Validation** stage that accepts
WebAuthn (passkeys). Helix uses the flow slug `passkey-only-authentication` by default. Enroll a passkey
for your user first (for example from the Authentik web UI on the same phone or headset, saved in your
password manager).

### Passkey origin patch

A native Android passkey sends the origin `android:apk-key-hash:<hash>` instead of an `https://` origin.
Upstream Authentik only accepts the `https://` origin, so the sign-in loops with
"Unexpected client data origin". The files in [`server/authentik-patch`](../server/authentik-patch) build an
Authentik image with a one-line change: the WebAuthn validation also accepts the origins listed in the
`HELIX_WEBAUTHN_EXTRA_ORIGINS` environment variable (comma separated).

```sh
# Pick the Authentik release you run; the tag name is up to you.
docker build --build-arg AUTHENTIK_VERSION=2026.8.5 -t local/authentik-helix server/authentik-patch
```

Use that image for both `server` and `worker`, and set on both:

```yaml
environment:
  HELIX_WEBAUTHN_EXTRA_ORIGINS: "android:apk-key-hash:<hash-of-your-signing-key>"
```

The build fails on purpose if a future Authentik version moves the patched line, so you never run an
unpatched image by accident. When you upgrade Authentik, change `AUTHENTIK_VERSION` and rebuild.

### Digital Asset Links

Android only offers a passkey to an app that the website lists in
`https://<authentik-host>/.well-known/assetlinks.json`:

```json
[{
  "relation": ["delegate_permission/common.get_login_creds"],
  "target": {
    "namespace": "android_app",
    "package_name": "com.onyxlens.helix",
    "sha256_cert_fingerprints": ["AA:BB:...:FF"]
  }
}]
```

Serve that file from the Authentik host. One way is a tiny static container routed by your reverse proxy
for `Host(<authentik-host>) && Path(/.well-known/assetlinks.json)` only.

### Getting the two values for your signing key

```sh
# SHA-256 fingerprint (assetlinks.json), for the debug key or your release keystore:
keytool -list -v -keystore ~/.android/debug.keystore -alias androiddebugkey -storepass android | grep SHA256

# android:apk-key-hash origin: the same SHA-256 digest, base64url-encoded without padding.
python3 -c "import base64,sys; print('android:apk-key-hash:' + base64.urlsafe_b64encode(bytes.fromhex(sys.argv[1].replace(':',''))).decode().rstrip('='))" AA:BB:...:FF
```

Each key you install with (debug, release) needs its own entry in both places.

### Proxy providers and sessions

- Put **Termix** behind an Authentik **proxy provider** (forward auth with an outpost).
  Helix starts the outpost login at `/outpost.goauthentik.io/start`.
- Prometheus, Grafana and House are optional. If used, put Prometheus and House behind proxy providers and
  give Grafana a generic OAuth (OIDC) login through Authentik.
- Set the authorization flows of these providers to **implicit consent**, so Helix never stops on a consent
  page.
- For a sign-in that lasts like other apps, give the passkey flow's User Login stage a long session
  duration (for example `days=365`).

## Termix

Enable OIDC login in Termix with an Authentik **OAuth2/OpenID provider**. Helix opens
`<termix>/users/auth/oidc/start` and expects Termix to finish at `termix-mobile://oidc-callback` with its
session token, the same way the Termix mobile app signs in.

Hosts, Wake-on-LAN devices and Docker access all come from Termix, so add your hosts there.

## Streaming

- **Sunshine or Vibepollo** on the PC you want to stream. Pair from Helix: it shows a PIN to enter in the
  host's web UI (`https://localhost:47990`).
- A PC that sleeps can be started from Helix with **Wake and start**. It needs a Wake-on-LAN device in Termix for
  that PC, and Sunshine or Vibepollo must start with the PC. Helix sends the wake through Termix, asks the PC itself
  every few seconds for about two minutes, and then starts the stream. Away from home, a PC
  that Tailscale does not reach cannot be asked. The wait then ends by saying why, and offers the wake again.
- A stream that breaks off is started again by itself, at most 5 times, and each time Helix looks for the way to the
  PC again. It does not come back after you end it or sign out, after you pick another PC in the window that started
  the stream or in one opened since, or when the PC no longer knows this device. An app that was closed on the PC stays closed, except for the
  virtual displays `Remote Monitor` and `Remote Input`, which are opened again.
- On the LAN or a VPN, Helix streams directly (GameStream on 47984-48010). Pairing and server info use
  plain HTTP on 47989; see `HELIX_STREAM_HOST` in [configuration.md](configuration.md).
- For off-LAN streaming, connect the PC to your tailnet, your private Tailscale network.
  Set `HELIX_TAILNET_STREAM_HOST` to the PC's tailnet hostname at build time, and `HELIX_STREAM_HOST` to the
  address Termix has for the same PC. Only this PC can stream through Tailscale. Helix reaches
  the other hosts only on a direct way, such as the LAN or your own VPN.
  When Helix prompts you to sign in to Tailscale, finish sign-in in your browser, then press **Start again** on the
  stream screen. It does not matter where you opened the sign-in.
  See the [off-LAN test steps](aura-test-runbook.md#g-off-lan-via-embedded-tailscale).

## Off-LAN home access (embedded Tailscale)

To send Termix, Authentik API calls, Prometheus, Grafana and House through Helix's embedded Tailscale node when
off-LAN:

- Put the host running your reverse proxy (for example Traefik) on your tailnet and ensure TCP port 443
  is reachable over the tailnet interface.
- Set `HELIX_TAILNET_HOME_HOST` to that host's tailnet name (for example `proxy.example.ts.net` or its
  MagicDNS short name) at build time.
- Helix keeps the real service hostnames, TLS SNI and certificate checks on the tailnet path, so your
  reverse proxy routes requests using the same host rules and TLS certificates as on the LAN.
- If your reverse proxy restricts Prometheus, Grafana or House by client IP allowlist, include the Tailscale
  CGNAT range (`100.64.0.0/10`) alongside your LAN subnets so requests arriving from the tailnet node are
  accepted.
- Keep Authentik publicly reachable. Android Credential Manager (`/.well-known/assetlinks.json`) and any
  browser-based sign-in flow use the operating system's network stack, not Helix's embedded node, so they
  cannot use tsnet and stay on public HTTPS. The Authentik API calls Helix makes itself use tsnet when the
  node is running and fall back to public HTTPS otherwise.

## Monitoring (optional)

- **Prometheus:** Helix reads node_exporter (Linux), windows_exporter, a vSphere exporter (ESXi), an NVIDIA
  GPU exporter, and Uptime Kuma metrics if Prometheus scrapes them. Helix knows that Uptime Kuma itself is down
  when the name of its scrape job contains `kuma`.
- **Grafana:** active alerts.
- **Diun:** image-update notices are read from the Diun container's logs over Termix; set `HELIX_DIUN_HOST`.

Use `HELIX_HOST_ALIASES` to tell Helix which Prometheus instances and alert labels belong to which Termix
host.

## House (optional)

Set `HELIX_HOUSE_URL` at build time to connect Helix's House window to `c4-bridge` `/house` endpoints:

- Put the House hostname behind an Authentik **proxy provider** with **implicit consent** so outpost cookie
  refreshes at `/outpost.goauthentik.io/start?rd=https://<house-host>/house` complete without a browser prompt.
  Route `/outpost.goauthentik.io/` on the House hostname to the outpost before applying forward auth.
- Restrict the House router to your LAN and Tailscale subnets (`100.64.0.0/10`); House has no public-HTTPS
  fallback when `HELIX_TAILNET_HOME_HOST` is set and the Tailscale node is unavailable (with
  `HELIX_TAILNET_HOME_HOST` blank, House connects directly, for example over your own VPN).
- Inject `c4-bridge`'s scoped `C4_BRIDGE_HELIX_TOKEN` at the reverse proxy (as `Authorization: Bearer <token>`).
  Helix never stores or sends that bridge token directly — authentication from the app is the Authentik
  passkey session cookie only.
