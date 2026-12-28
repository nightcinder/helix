# Configuration

Helix has no built-in servers. Every value below is optional and blank by default.

You can set them in two ways:

- On the sign-in screen, set the Authentik, Termix, Prometheus, and Grafana URLs under **Servers** and press **Save**.
  Once signed in, they are under Settings, **Servers**.
  Set the Tailscale streaming and home proxy hosts at build time.
- **At build time:** set environment variables (or Gradle properties, `-PNAME=value` or
  `~/.gradle/gradle.properties`) when you build. They become the app's defaults. No deployment value lives in
  the repo, and CI reads none from GitHub variables, so set them in your own shell for the build. For a local
  private `arm64-v8a`-only APK sourced strictly from your process environment under bounded memory, run
  `tools/build-private-apk.sh` (see [README.md](../README.md#build)).

A release build is run by hand on a build machine, not by CI: the release pipeline is parked. CI builds the
debug variant only, to check the code. It sets no build-time value and keeps no APK.

So the Spotify client ID, `HELIX_SPOTIFY_CLIENT_ID`, comes from the build that you run by hand:

- `tools/build-private-apk.sh` takes it from the environment of your shell, or from an earlier
  `BuildConfig.java` that you pass with `--from-build-config`. It does not take it from a Gradle property.
  If your shell and that file do not have it, but do have at least one other deployment value, the script
  still builds the APK. It gives no warning, only a length of 0 for this value in its output.
- `tools/build-debug-op.sh` takes it from the 1Password `Helix` environment, or from your shell when it is not
  there. If neither has it, the script stops before the build.

| Variable | Example | Used for |
| --- | --- | --- |
| `HELIX_AUTHENTIK_URL` | `https://auth.example.com` | Passkey sign-in and `assetlinks.json` host. |
| `HELIX_TERMIX_URL` | `https://termix.example.com` | Termix API and terminals. Home hosts are also resolved to tell LAN from WAN (see below). |
| `HELIX_PROMETHEUS_URL` | `https://prometheus.example.com` | Host metrics and Uptime Kuma alerts. |
| `HELIX_GRAFANA_URL` | `https://grafana.example.com` | Grafana alerts. |
| `HELIX_JELLYFIN_URL` | `https://jellyfin.example.com` | Default Jellyfin server. |
| `HELIX_STREAM_HOST` | `192.0.2.20` | Default Sunshine/Vibepollo host IP. Off-LAN streaming needs it too: it must be the address Termix has for the PC behind `HELIX_TAILNET_STREAM_HOST`. See "Cleartext" below. |
| `HELIX_TAILNET_STREAM_HOST` | `host.example.ts.net` | Tailnet hostname of the Sunshine/Vibepollo host for off-LAN streaming. Helix can stream only from this one PC through Tailscale; other PCs need a direct way, such as your own VPN. A blank value disables the Tailscale streaming route. |
| `HELIX_TAILNET_HOME_HOST` | `proxy.example.ts.net` | Tailnet hostname of the reverse proxy serving Termix, Authentik, Prometheus, Grafana and House on TCP :443 off-LAN. A blank value keeps direct DNS/HTTPS routing everywhere (for example over your own VPN). |
| `HELIX_STREAM_HOST_NAME` | `desktop` | Termix host name to highlight as the recommended stream target. |
| `HELIX_WOL_HOST` | `workstation` | Termix host name for the quick Wake-on-LAN action. |
| `HELIX_WOL_MAC` | `aa:bb:cc:dd:ee:ff` | MAC address for that host, if Termix has none. |
| `HELIX_DIUN_HOST` | `server` | Termix host that runs the Diun container (its logs feed the alert inbox). Blank turns Diun alerts off. |
| `HELIX_HOST_ALIASES` | see below | Matches Prometheus instances and alert labels to Termix hosts. |
| `HELIX_HOUSE_URL` | `https://house.example.com` | Turns on House and connects it over HTTPS/WSS to your `c4-bridge` `/house` endpoints (rooms, device controls, and self-contained driver pages in a WebView that blocks HTTP and WebSocket requests). Off-LAN traffic routes through `HELIX_TAILNET_HOME_HOST` (no public fallback). A blank value leaves House out of the app. |
| `HELIX_SPOTIFY_CLIENT_ID` | | Your Spotify app's client ID (PKCE, no secret). Blank shows "Spotify not configured". |

## Host aliases

Prometheus instance labels, Uptime Kuma monitors and Grafana alert labels rarely use the same names as your
Termix hosts. `HELIX_HOST_ALIASES` maps them:

```text
server=docker-host,nvidia-gpu-exporter,192.0.2.10;desktop=192.0.2.20;nas=esxi,vcenter
```

- Entries are separated by `;`. Each entry is `termix-host=alias,alias,...`.
- An alias can be a full name or IP, a short name (`docker-host` also matches `docker-host.lan:9100`), or a
  word inside a longer name (`nas` matches `nas-backup`). An alias with a `-` also matches as a prefix or a
  `-suffix`.
- An Uptime Kuma monitor that matches no alias is shown under its own hostname. Without one it is shown as
  "host unknown". Helix never assigns it to another host.
- When the SSH login to the Diun host fails, Helix does not repeat it by itself, because the host could ban the address.
  Press "Try again" under the alerts, or Refresh, for one more login.
  A host that Termix reports as unreachable or as refusing the connection, as when it restarts, is tried again by
  itself. A connect that gets no answer in time is not, because the login may have gone through.
- Diun image updates carry no host: the Diun log does not say which host uses the image. They are listed under the
  alerts and are not part of the alert count.

## LAN or WAN

Helix resolves the configured home host names (Termix, Prometheus, Grafana, Authentik, House) through the active
network's DNS. If any host answers with a private RFC 1918 address (10.0.0.0/8, 172.16.0.0/12 or
192.168.0.0/16), Helix treats the network as LAN; otherwise (public IPs or NXDOMAIN when a public record is
absent) as WAN. This works with split-horizon DNS or a VPN that pushes your home DNS, and keeps working if
the public Termix DNS record is removed.

- **LAN:** all home services connect directly.
- **Off-LAN with `HELIX_TAILNET_HOME_HOST` set:** Helix starts its embedded Tailscale node automatically
  and routes Termix (REST, files, terminal WebSockets), Authentik API calls, Prometheus, Grafana and House
  through tsnet to `<HELIX_TAILNET_HOME_HOST>:443`, keeping the original HTTPS/WSS URLs, Host headers, TLS SNI
  and certificate verification. Media hosts (Jellyfin, YouTube, Spotify, SponsorBlock) always connect directly.
  Before the first home request uses tsnet, Helix checks that the home host accepts a TCP connection on :443
  through the node. The check takes at most 5 s, and simultaneous callers share one check.
  If the check does not answer (timed out, name not found, connection refused or another error), or the
  Tailscale node is unavailable (not signed in or error), Termix and Authentik fall back to public HTTPS while
  Prometheus, Grafana and House report an unavailable state with a clear message and no address (House never
  falls back to public HTTPS, and Prometheus, Grafana and House have no public route). After a failed check no
  new check runs for 30 s, except at once after a network change or when the node becomes Running again.
  After 30 s a check runs again without the user doing anything; new connections go back to tsnet when it
  succeeds, and connections that are already open stay where they are. After a good check, a later failed
  relay dial counts as a failed check. A request is never sent twice by this fallback: the route is chosen
  before the request is sent. On a failed check the Tailscale line in Settings says that Helix is signed in
  but the home server does not answer, and logcat names the reason class (refused peer, name not found,
  timed out, connection refused, other) without an address or host name. A peer that is not this app is
  refused, logged at most once a minute, and does not mark the home host as failed.
- **Off-LAN with `HELIX_TAILNET_HOME_HOST` blank:** keeps direct DNS/HTTPS routing everywhere (including
  House, for example over your own VPN).
- **Network changes:** switching Wi-Fi, cellular or VPN re-runs LAN detection, evicts pooled sockets,
  notifies tsnet, and reconnects active terminal sessions with fresh tickets.

Streaming with the connection **Automatic** checks whether the selected stream host is reachable directly. If the check fails and
the device is away from home, Helix uses the embedded Tailscale route. At home (the network chip shows **LAN**) it
does not: a PC that does not answer there is off, and Helix says so. The connection **Tailscale** (Settings, Stream)
still uses the route everywhere. That route reaches only the PC set in `HELIX_STREAM_HOST` and
`HELIX_TAILNET_STREAM_HOST`. For any other host Helix shows a message and does not connect. See [server setup](server-setup.md#streaming).

## Cleartext

GameStream pairing and server info use plain HTTP on port 47989. Android blocks plain HTTP unless the app
allows it:

- With `HELIX_STREAM_HOST` set, the build allows plain HTTP to that address and to `127.0.0.1` (the embedded
  Tailscale relays for pairing and the in-app loopback proxy that serves a Selkies desktop page).
- Without it, the stream host is chosen at runtime and can be any address, so the build allows plain HTTP
  app-wide. All of Helix's own server traffic still uses `https://` and `wss://`, and off-LAN home traffic
  over `HELIX_TAILNET_HOME_HOST` rejects cleartext (`http://` / `ws://`).

The Termix address must be `https://`, on the LAN too. The Servers page does not save an `http://` one, and Helix
sends no request to an `http://` address that was saved or built in earlier: it says to use `https://`. Helix adds
the `Authorization` header only to requests with the same scheme, host and port as that address. Sign-in cookies
follow cookie rules, which ignore the port.

## Release signing

A release build is signed only when all four variables are set in the environment. Without them Gradle
produces `app-release-unsigned.apk`, which will not install over a signed build.

- `HELIX_RELEASE_KEYSTORE_PATH`: path to the keystore file.
- `HELIX_RELEASE_STORE_PASSWORD`: keystore password.
- `HELIX_RELEASE_KEY_ALIAS`: key alias.
- `HELIX_RELEASE_KEY_PASSWORD`: key password.

Keep these out of the repo and out of logs. Use the same key for every build you install on a device, so
`adb install -r` upgrades in place and passkey sign-in keeps matching the signing certificate.

On a phone with a work profile, install with `adb install -r --user 0 app-release.apk`. Without `--user 0`,
Android installs the app in the personal profile and the work profile.
