package com.onyxlens.helix.ui.settings

import com.onyxlens.helix.api.absoluteTermixBaseUrlOrNull
import com.onyxlens.helix.core.model.AuthentikConfig
import com.onyxlens.helix.spotify.SpotifyAuthState
import com.onyxlens.helix.tailnet.TailnetStatus

/** The pages of Settings, in the order of the list. */
enum class SettingsSection(val label: String, val about: String? = null) {
    STREAM("Stream"),
    MEDIA("Media", "Spotify, YouTube, Plezy"),
    SERVERS("Servers", "Where Helix gets its data"),
    LAYOUT("Layout", "How the cockpit is arranged"),
    ACCOUNT("Account"),
    ABOUT("About", "Helix"),
}

/** Everything that is typed and then saved. What is not saved yet lives in [SettingsState]. */
enum class SettingsField(val label: String, val required: Boolean = false) {
    TERMIX("Termix", required = true),
    AUTHENTIK("Authentik", required = true),
    PROMETHEUS("Prometheus, optional"),
    GRAFANA("Grafana, optional"),
    SPOTIFY_ID("Spotify client ID"),
}

/** A failed save or refresh stands in the Settings page only where no outer banner is on screen. */
internal fun settingsShowsProblemInline(bannerOnScreen: Boolean): Boolean = !bannerOnScreen

internal fun serverAddresses(config: AuthentikConfig): Map<SettingsField, String> = mapOf(
    SettingsField.TERMIX to config.termixBaseUrl,
    SettingsField.AUTHENTIK to config.authentikBaseUrl,
    SettingsField.PROMETHEUS to config.prometheusBaseUrl,
    SettingsField.GRAFANA to config.grafanaBaseUrl,
)

internal fun AuthentikConfig.withAddresses(typed: Map<SettingsField, String>): AuthentikConfig = copy(
    termixBaseUrl = typed[SettingsField.TERMIX]?.trim() ?: termixBaseUrl,
    authentikBaseUrl = typed[SettingsField.AUTHENTIK]?.trim() ?: authentikBaseUrl,
    prometheusBaseUrl = typed[SettingsField.PROMETHEUS]?.trim() ?: prometheusBaseUrl,
    grafanaBaseUrl = typed[SettingsField.GRAFANA]?.trim() ?: grafanaBaseUrl,
)

/** Why [text] cannot be the address of [field], or null when it can. An optional one may be empty. */
internal fun addressProblem(field: SettingsField, text: String): String? {
    val address = text.trim()
    return when {
        address.isEmpty() -> if (field.required) "Helix needs this address." else null
        // In a path the library would quietly turn it into %20, and the server would not find the page.
        address.any { it.isWhitespace() } -> "An address has no spaces."
        "://" !in address -> "Start with https://"
        absoluteTermixBaseUrlOrNull(address) == null -> "Helix cannot open this address."
        // Helix sends no sign-in over cleartext, see TermixAuthInterceptor.
        field == SettingsField.TERMIX && !address.startsWith("https://", ignoreCase = true) -> "Start with https://"
        else -> null
    }
}

internal fun serversSummary(config: AuthentikConfig): String {
    val set = serverAddresses(config).values.count { it.isNotBlank() }
    return if (set == 0) "None set" else "$set set"
}

/** [auth] is null in a window without Spotify. */
internal fun spotifySummary(auth: SpotifyAuthState?): String = when (auth) {
    null -> "In the main window"
    SpotifyAuthState.SignedIn -> "Spotify connected"
    SpotifyAuthState.NotConfigured -> "Spotify not set up"
    SpotifyAuthState.Authorizing -> "Spotify is waiting"
    SpotifyAuthState.SignedOut, is SpotifyAuthState.Failed -> "Spotify not connected"
}

internal enum class SpotifyAction(val label: String) {
    SIGN_OUT("Sign out"),
    CONNECT("Connect"),
    SET_UP("Set up"),
}

internal data class SpotifyAccount(val status: String, val action: SpotifyAction, val failed: Boolean = false)

internal fun spotifyAccount(auth: SpotifyAuthState): SpotifyAccount = when (auth) {
    SpotifyAuthState.NotConfigured -> SpotifyAccount("Needs a client ID, under About", SpotifyAction.SET_UP)
    SpotifyAuthState.SignedIn -> SpotifyAccount("Connected", SpotifyAction.SIGN_OUT)
    // The browser can be closed without an answer, so there is always a way to start again.
    SpotifyAuthState.Authorizing -> SpotifyAccount("Finish signing in, in the browser", SpotifyAction.CONNECT)
    SpotifyAuthState.SignedOut -> SpotifyAccount("Not connected", SpotifyAction.CONNECT)
    is SpotifyAuthState.Failed -> SpotifyAccount(auth.message, SpotifyAction.CONNECT, failed = true)
}

/** The state names are those of Tailscale itself. */
internal fun tailscaleWord(status: TailnetStatus): String = when {
    status.error != null -> "Not available"
    status.loginUrl.isNotBlank() || status.state == "NeedsLogin" -> "Needs a sign-in"
    status.state == "Running" && status.homeFailure != null -> "Signed in, but the home server does not answer"
    status.state == "Running" -> "Connected"
    status.state == "Starting" -> "Starting"
    status.state == "Stopped" -> "Off"
    else -> "Not connected"
}
