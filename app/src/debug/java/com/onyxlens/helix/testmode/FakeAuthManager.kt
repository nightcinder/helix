package com.onyxlens.helix.testmode

import com.onyxlens.helix.core.auth.AuthManager
import com.onyxlens.helix.core.auth.TokenProvider
import com.onyxlens.helix.core.model.AuthComponentState
import com.onyxlens.helix.core.model.AuthPhase
import com.onyxlens.helix.core.model.AuthSessionState
import com.onyxlens.helix.core.model.AuthTokens
import com.onyxlens.helix.core.model.AuthentikConfig
import com.onyxlens.helix.core.model.DataStatus
import com.onyxlens.helix.core.model.HostAuthStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet

/**
 * Starts signed in with a seeded session. Sign-in after a sign-out just signs back in: no passkey prompt, no
 * network. The token is a placeholder, not a credential.
 */
class FakeAuthManager : AuthManager, TokenProvider {

    private val config = AuthentikConfig(
        authentikBaseUrl = "https://auth.example.com",
        termixBaseUrl = "https://termix.example.com",
        moonlightBaseUrl = "https://moonlight.example.com",
        prometheusBaseUrl = "https://prometheus.example.com",
        grafanaBaseUrl = "https://grafana.example.com",
    )

    private val tokens = AuthTokens(termixJwt = "test-mode-token", issuedAtEpochMs = FIXED_NOW, username = USERNAME)

    private val _sessionState = MutableStateFlow(signedIn(config))
    override val sessionState: StateFlow<AuthSessionState> = _sessionState.asStateFlow()

    override suspend fun initialize() = Unit

    override suspend fun signInWithPasskey(config: AuthentikConfig?): Result<AuthSessionState> =
        Result.success(_sessionState.updateAndGet { signedIn(config ?: it.config) })

    override suspend fun refreshOutpostCookies(force: Boolean): Result<AuthSessionState> =
        Result.success(_sessionState.value)

    override suspend fun checkDataStatus(): Result<DataStatus> = Result.success(DataStatus(unlocked = true))

    override suspend fun handleDataExpired(): Result<AuthSessionState> = Result.success(_sessionState.value)

    override suspend fun onOidcCallbackUri(callbackUri: String): Result<AuthSessionState> =
        Result.success(_sessionState.value)

    override suspend fun updateConfig(config: AuthentikConfig) {
        _sessionState.update { it.copy(config = config) }
    }

    override suspend fun signOut() {
        _sessionState.update {
            AuthSessionState(phase = AuthPhase.SIGNED_OUT, config = it.config, lastUpdatedEpochMs = FIXED_NOW)
        }
    }

    override suspend fun getTermixJwt(): String = tokens.termixJwt

    override suspend fun getAuthTokens(): AuthTokens = tokens

    override suspend fun currentTermixBaseUrl(): String = _sessionState.value.config.termixBaseUrl

    override suspend fun refreshSessionIfNeeded(force: Boolean): Result<AuthTokens> = Result.success(tokens)

    override suspend fun onDataExpired(): Result<AuthTokens> = Result.success(tokens)

    private fun signedIn(config: AuthentikConfig): AuthSessionState {
        fun valid(label: String, url: String) =
            HostAuthStatus(label = label, baseUrl = url, state = AuthComponentState.VALID, hasCookie = true, hasJwt = true)
        return AuthSessionState(
            phase = AuthPhase.AUTHENTICATED,
            config = config,
            isAuthenticated = true,
            isDekUnlocked = true,
            username = USERNAME,
            authentikStatus = valid("Authentik SSO", config.authentikBaseUrl),
            termixStatus = valid("Termix Proxy", config.termixBaseUrl),
            moonlightStatus = valid("Moonlight Proxy", config.moonlightBaseUrl),
            dataStatus = DataStatus(unlocked = true),
            lastUpdatedEpochMs = FIXED_NOW,
        )
    }

    companion object {
        const val USERNAME = "test-user"
        const val FIXED_NOW = 1_700_000_000_000L
    }
}
