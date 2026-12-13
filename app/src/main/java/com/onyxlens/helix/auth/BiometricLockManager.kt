package com.onyxlens.helix.auth

import android.content.Context
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class BiometricLockState(
    val isLocked: Boolean = false,
    val lastError: String? = null,
)

/**
 * Coordinates manual app-level biometric / device-credential lock across [MainActivity],
 * [DetachedPanelActivity], and external glasses presentations. Leaving Helix and returning
 * never re-locks automatically; the lock is only entered via [lockNow].
 */
class BiometricLockManager(
    private val deviceSupportsAuth: () -> Boolean = { true },
) {
    private val _state = MutableStateFlow(BiometricLockState())
    val state: StateFlow<BiometricLockState> = _state.asStateFlow()

    private val lock = Any()

    fun lockNow(isAuthenticated: Boolean) {
        synchronized(lock) {
            if (isAuthenticated && deviceSupportsAuth()) {
                _state.update { it.copy(isLocked = true, lastError = null) }
            }
        }
    }

    fun onAuthenticated() {
        synchronized(lock) {
            _state.update {
                it.copy(
                    isLocked = false,
                    lastError = null,
                )
            }
        }
    }

    fun onAuthError(message: String) {
        synchronized(lock) {
            _state.update {
                it.copy(lastError = message.takeIf { msg -> msg.isNotBlank() })
            }
        }
    }

    fun onSignOut() {
        synchronized(lock) {
            _state.update {
                it.copy(
                    isLocked = false,
                    lastError = null,
                )
            }
        }
    }
}

private const val ALLOWED_AUTHENTICATORS = BIOMETRIC_STRONG or DEVICE_CREDENTIAL

fun canDeviceAuthenticate(context: Context): Boolean = runCatching {
    BiometricManager.from(context).canAuthenticate(ALLOWED_AUTHENTICATORS) == BiometricManager.BIOMETRIC_SUCCESS
}.getOrDefault(false)

fun launchBiometricPrompt(
    activity: FragmentActivity,
    onSuccess: () -> Unit,
    onError: (String) -> Unit,
) {
    val executor = ContextCompat.getMainExecutor(activity)
    val prompt = BiometricPrompt(
        activity,
        executor,
        object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                onSuccess()
            }

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                onError(errString.toString())
            }

            override fun onAuthenticationFailed() {
                // System prompt keeps retry open; surface subtle hint without dismissing lock.
                onError("Authentication not recognized. Try again.")
            }
        },
    )
    val info = BiometricPrompt.PromptInfo.Builder()
        .setTitle("Unlock Helix")
        .setSubtitle("Authenticate to access homelab sessions")
        .setAllowedAuthenticators(ALLOWED_AUTHENTICATORS)
        .build()
    runCatching { prompt.authenticate(info) }
        .onFailure { onError(it.message ?: "Unable to open biometric prompt") }
}
