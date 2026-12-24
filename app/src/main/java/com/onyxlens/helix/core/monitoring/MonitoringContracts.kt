package com.onyxlens.helix.core.monitoring

import com.onyxlens.helix.core.model.MonitoringSnapshot
import com.onyxlens.helix.core.model.TermixHost
import com.onyxlens.helix.core.model.WolDevice
import kotlinx.coroutines.flow.StateFlow

interface MonitoringRepository {
    val snapshot: StateFlow<MonitoringSnapshot>
    val isLoading: StateFlow<Boolean>

    suspend fun refresh(
        hosts: List<TermixHost>,
        wolDevices: List<WolDevice> = emptyList(),
    ): Result<MonitoringSnapshot>

    /**
     * The user asks for a check: a host login that went wrong may be tried once more. Checks that run by themselves do
     * not repeat one, because a host can ban the address after a few.
     */
    fun retryLogins() = Unit

    fun clearData()
}
