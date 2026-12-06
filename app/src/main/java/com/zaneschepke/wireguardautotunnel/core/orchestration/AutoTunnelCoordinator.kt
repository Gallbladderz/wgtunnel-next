package com.zaneschepke.wireguardautotunnel.core.orchestration

import com.zaneschepke.wireguardautotunnel.domain.repository.AutoTunnelSettingsRepository
import com.zaneschepke.wireguardautotunnel.service.ServiceManager
import com.zaneschepke.wireguardautotunnel.service.autotunnel.AutoTunnelStateHolder
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class AutoTunnelCoordinator(
    private val repository: AutoTunnelSettingsRepository,
    private val serviceManager: ServiceManager,
    private val autoTunnelStateHolder: AutoTunnelStateHolder,
) {
    private val settingsMutex = Mutex()

    internal suspend fun <T> exclusivelyForRestore(block: suspend () -> T): T =
        settingsMutex.withLock { block() }

    internal fun isRunning(): Boolean = autoTunnelStateHolder.active.value

    suspend fun shouldRestoreOnBoot(): Boolean {
        val settings = repository.getAutoTunnelSettings()
        return settings.startOnBoot && settings.isAutoTunnelEnabled
    }

    suspend fun isEnabled(): Boolean {
        return repository.getAutoTunnelSettings().isAutoTunnelEnabled
    }

    fun start() {
        serviceManager.startAutoTunnelService()
    }

    suspend fun enable() = settingsMutex.withLock {
        repository.updateAutoTunnelEnabled(true)
        serviceManager.startAutoTunnelService()
    }

    suspend fun toggle() {
        val running = autoTunnelStateHolder.active.value
        if (running) {
            disable()
        } else enable()
    }

    suspend fun disable() = settingsMutex.withLock {
        repository.updateAutoTunnelEnabled(false)
        serviceManager.stopAutoTunnelService()
    }
}
