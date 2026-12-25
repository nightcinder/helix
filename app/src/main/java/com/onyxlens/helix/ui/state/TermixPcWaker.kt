package com.onyxlens.helix.ui.state

import com.onyxlens.helix.core.api.HomelabRepository
import com.onyxlens.helix.core.auth.AuthManager
import com.onyxlens.helix.core.model.HostStatus
import com.onyxlens.helix.core.model.TermixApiException
import com.onyxlens.helix.core.model.TermixHost
import com.onyxlens.helix.core.model.WolWakeResult
import com.onyxlens.helix.core.monitoring.MonitoringRepository
import com.onyxlens.helix.core.stream.PcWaker
import com.onyxlens.helix.core.stream.WakeFailure
import com.onyxlens.helix.core.stream.WakeRefusal
import com.onyxlens.helix.ui.resolveHostStatus
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private const val HTTP_NOT_FOUND = 404

/** Wakes PCs through the Wake-on-LAN plugin of Termix. */
internal class TermixPcWaker(
    authManager: AuthManager,
    private val repository: HomelabRepository,
    private val monitoringRepository: MonitoringRepository?,
) : PcWaker {

    override val signedIn: Flow<Boolean> = authManager.sessionState.map { it.isAuthenticated }

    override suspend fun wake(host: TermixHost): WakeRefusal? = repository.wakeDevice(
        macAddress = host.macAddress ?: host.effectiveHomelabProfile?.wolMacAddress,
        hostName = host.displayName,
        hostId = host.id,
    ).fold(onSuccess = { refusalIn(it) }, onFailure = { refusalFor(it) })

    private fun refusalIn(result: WolWakeResult): WakeRefusal? =
        if (result.success) null else WakeRefusal(WakeFailure.REFUSED, result.message?.takeIf { it.isNotBlank() })

    private fun refusalFor(error: Throwable): WakeRefusal = when (error) {
        is TermixApiException.Unauthorized, is TermixApiException.DataExpired ->
            WakeRefusal(WakeFailure.REFUSED, "Sign in to Termix again, then try again.")
        is TermixApiException.HttpError ->
            if (error.httpStatus == HTTP_NOT_FOUND) {
                WakeRefusal(WakeFailure.NO_DEVICE)
            } else {
                WakeRefusal(WakeFailure.REFUSED, error.message)
            }
        is TermixApiException.ParseError ->
            WakeRefusal(WakeFailure.REFUSED, "Helix could not read its answer, so the wake may have gone out.")
        else -> WakeRefusal(WakeFailure.NOT_SENT, userFacingErrorMessage(error))
    }

    override suspend fun isUp(host: TermixHost): Boolean? {
        if (repository.refreshDashboard().isFailure) return null
        // Termix itself does not know every PC. For those the monitoring has to look again, or its old answer stays.
        monitoringRepository?.refresh(repository.hosts.value, repository.wolDevices.value)
        val now = repository.hosts.value.firstOrNull { it.id == host.id }
        val upByKey = monitoringRepository?.snapshot?.value?.hostUpByKey.orEmpty()
        // A PC that Termix no longer lists may be on all the same.
        return now?.let { resolveHostStatus(it, repository.healthSummary.value, upByKey) in UP }
    }

    private companion object {
        val UP = setOf(HostStatus.ONLINE, HostStatus.DEGRADED)
    }
}
