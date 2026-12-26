package com.example.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.local.ControlPresetEntity
import com.example.data.local.PcProfileEntity
import com.example.data.local.PulseDeckRepository
import com.example.data.local.SessionLogEntity
import com.example.data.remote.DiscoveredHost
import com.example.data.remote.NetworkTools
import kotlinx.coroutines.delay
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class PcHubUiState(
    val profiles: List<PcProfileEntity> = emptyList(),
    val presets: List<ControlPresetEntity> = emptyList(),
    val recentSessions: List<SessionLogEntity> = emptyList(),
    val checkingIds: Set<Long> = emptySet(),
    val wakingIds: Set<Long> = emptySet(),
    val localDeviceIp: String? = null,
    val isScanningLan: Boolean = false,
    val scanProgress: Float = 0f,
    val discoveredHosts: List<DiscoveredHost> = emptyList()
)

class PcHubViewModel(
    private val repository: PulseDeckRepository,
    private val networkTools: NetworkTools
) : ViewModel() {

    private val checkingIds = MutableStateFlow<Set<Long>>(emptySet())
    private val wakingIds = MutableStateFlow<Set<Long>>(emptySet())
    private val localDeviceIp = MutableStateFlow<String?>(null)
    private val isScanningLan = MutableStateFlow(false)
    private val scanProgress = MutableStateFlow(0f)
    private val discoveredHosts = MutableStateFlow<List<DiscoveredHost>>(emptyList())

    private val _toastMessage = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val toastMessage: SharedFlow<String> = _toastMessage.asSharedFlow()

    private var scanJob: Job? = null

    val uiState: StateFlow<PcHubUiState> = combine(
        repository.pcProfiles,
        repository.controlPresets,
        repository.recentSessions,
        combine(checkingIds, wakingIds) { checking, waking -> checking to waking },
        combine(localDeviceIp, isScanningLan, scanProgress, discoveredHosts) { ip, scanning, prog, hosts ->
            ScanBundle(ip, scanning, prog, hosts)
        }
    ) { profiles, presets, sessions, statusPair, scan ->
        PcHubUiState(
            profiles = profiles,
            presets = presets,
            recentSessions = sessions,
            checkingIds = statusPair.first,
            wakingIds = statusPair.second,
            localDeviceIp = scan.ip,
            isScanningLan = scan.scanning,
            scanProgress = scan.progress,
            discoveredHosts = scan.hosts
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = PcHubUiState()
    )

    init {
        viewModelScope.launch {
            repository.ensureDefaultPresets()
            localDeviceIp.value = networkTools.getLocalIpv4Address()
        }
    }

    fun refreshLocalIp() {
        localDeviceIp.value = networkTools.getLocalIpv4Address()
    }

    fun saveProfile(profile: PcProfileEntity) {
        viewModelScope.launch {
            val savedId = repository.savePc(profile)
            _toastMessage.tryEmit(if (profile.id == 0L) "ПК «${profile.name}» добавлен" else "Профиль обновлён")
            pingProfile(profile.copy(id = savedId))
        }
    }

    fun deleteProfile(profile: PcProfileEntity) {
        viewModelScope.launch {
            repository.deletePc(profile)
            _toastMessage.tryEmit("ПК «${profile.name}» удалён")
        }
    }

    private fun normalizeProfileIfNeeded(profile: PcProfileEntity): PcProfileEntity {
        val rawLower = profile.ipAddress.trim().lowercase()
        val explicitWss = rawLower.startsWith("wss://") || rawLower.startsWith("https://")
        val parsed = com.example.data.remote.NetworkValidators.parseEndpoint(
            profile.ipAddress,
            profile.port,
            profile.useTls
        )
        val isPlainIp = com.example.data.remote.NetworkValidators.isIpv4(parsed.host)
        val fixedTls = if (isPlainIp && !explicitWss) false else (parsed.useTls && profile.protocol == com.example.data.local.RemoteProtocol.PULSEDECK_WS.name)
        val fixedPort = if (!fixedTls && isPlainIp && profile.port == 443) {
            com.example.data.local.RemoteProtocol.PULSEDECK_WS.defaultPort
        } else {
            parsed.port ?: profile.port
        }
        return if (parsed.host != profile.ipAddress || fixedTls != profile.useTls || fixedPort != profile.port) {
            profile.copy(ipAddress = parsed.host, port = fixedPort, useTls = fixedTls)
        } else {
            profile
        }
    }

    fun pingProfile(profile: PcProfileEntity) {
        if (checkingIds.value.contains(profile.id)) return
        viewModelScope.launch {
            checkingIds.value = checkingIds.value + profile.id
            val effective = normalizeProfileIfNeeded(profile)
            if (effective != profile) {
                repository.savePc(effective)
            }
            val latency = networkTools.pingHost(effective.ipAddress, effective.port, timeoutMs = 1100)
            repository.updateLatency(effective.id, latency)
            checkingIds.value = checkingIds.value - profile.id
        }
    }

    fun pingAllProfiles() {
        val current = uiState.value.profiles
        current.forEach { pingProfile(it) }
    }

    fun sendWakeOnLan(profile: PcProfileEntity) {
        if (profile.macAddress.isBlank()) {
            _toastMessage.tryEmit("Укажите MAC-адрес в настройках ПК для Wake-on-LAN")
            return
        }
        viewModelScope.launch {
            networkTools.sendWakeOnLan(profile.macAddress)
                .onSuccess {
                    _toastMessage.tryEmit("WoL-пакет отправлен на ${profile.name}")
                }
                .onFailure { e ->
                    _toastMessage.tryEmit(e.localizedMessage ?: "Ошибка отправки Wake-on-LAN")
                }
        }
    }

    /**
     * Resolves a saved PC even if its IP changed after reboot (via Tailscale IP or UDP 8766 hostId/MAC lookup).
     */
    fun connectWithAutoResolve(
        rawProfile: PcProfileEntity,
        onReadyToConnect: (PcProfileEntity) -> Unit
    ) {
        val profile = normalizeProfileIfNeeded(rawProfile)
        if (profile != rawProfile) {
            viewModelScope.launch { repository.savePc(profile) }
        }
        if (profile.useTls) {
            onReadyToConnect(profile)
            return
        }
        viewModelScope.launch {
            checkingIds.value = checkingIds.value + profile.id
            try {
                // 1. Try saved IP directly
                val directRtt = networkTools.pingHost(profile.ipAddress, profile.port, timeoutMs = 650)
                if (directRtt > 0) {
                    repository.updateLatency(profile.id, directRtt)
                    onReadyToConnect(profile.copy(lastLatencyMs = directRtt))
                    return@launch
                }

                // 2. Try UDP 8766 discovery by permanent hostId or MAC (handles DHCP IP change after reboot)
                val discovered = networkTools.findHostByIdentity(profile.hostId, profile.macAddress, timeoutMs = 1100L)
                if (discovered != null) {
                    repository.updateEndpoint(profile.id, discovered.ipAddress, discovered.port, discovered.latencyMs)
                    repository.updateHostIdentity(profile.id, discovered.hostId, discovered.macAddress, discovered.tailscaleIp)
                    _toastMessage.tryEmit("ПК найден по новому адресу: ${discovered.ipAddress}")
                    onReadyToConnect(
                        profile.copy(
                            ipAddress = discovered.ipAddress,
                            port = discovered.port,
                            hostId = discovered.hostId.ifBlank { profile.hostId },
                            macAddress = discovered.macAddress.ifBlank { profile.macAddress },
                            tailscaleIp = discovered.tailscaleIp.ifBlank { profile.tailscaleIp },
                            lastLatencyMs = discovered.latencyMs
                        )
                    )
                    return@launch
                }

                // 3. Fallback to saved Tailscale IP (works over 4G/5G and across networks)
                if (profile.tailscaleIp.isNotBlank() && profile.tailscaleIp != profile.ipAddress) {
                    val tsRtt = networkTools.pingHost(profile.tailscaleIp, profile.port, timeoutMs = 900)
                    if (tsRtt > 0) {
                        _toastMessage.tryEmit("Подключение через Tailscale: ${profile.tailscaleIp}")
                        onReadyToConnect(
                            profile.copy(
                                ipAddress = profile.tailscaleIp,
                                lastLatencyMs = tsRtt
                            )
                        )
                        return@launch
                    }
                }

                // 4. Open session normally so user sees clear offline guidance (or can wake PC)
                repository.updateLatency(profile.id, -1)
                onReadyToConnect(profile)
            } finally {
                checkingIds.value = checkingIds.value - profile.id
            }
        }
    }

    /**
     * Sends Wake-on-LAN and polls until the PC boots and PulseDeckHost comes online (up to 45 s).
     */
    fun wakeAndConnect(
        profile: PcProfileEntity,
        onReadyToConnect: (PcProfileEntity) -> Unit
    ) {
        if (profile.macAddress.isBlank()) {
            _toastMessage.tryEmit("Укажите MAC-адрес в настройках ПК для пробуждения (WoL)")
            return
        }
        if (wakingIds.value.contains(profile.id)) return
        viewModelScope.launch {
            wakingIds.value = wakingIds.value + profile.id
            try {
                val wolResult = networkTools.sendWakeOnLan(profile.macAddress)
                if (wolResult.isFailure) {
                    _toastMessage.tryEmit(wolResult.exceptionOrNull()?.localizedMessage ?: "Ошибка отправки WoL")
                    return@launch
                }
                _toastMessage.tryEmit("Будим ${profile.name}… ждём запуска Windows")
                val deadline = System.currentTimeMillis() + 45_000L
                var attempt = 0
                while (System.currentTimeMillis() < deadline) {
                    attempt++
                    if (attempt == 5) {
                        // Send a follow-up magic packet in case router dropped the first one
                        networkTools.sendWakeOnLan(profile.macAddress)
                    }
                    val directRtt = networkTools.pingHost(profile.ipAddress, profile.port, timeoutMs = 600)
                    if (directRtt > 0) {
                        repository.updateLatency(profile.id, directRtt)
                        _toastMessage.tryEmit("${profile.name} в сети — подключаемся!")
                        onReadyToConnect(profile.copy(lastLatencyMs = directRtt))
                        return@launch
                    }
                    if (profile.tailscaleIp.isNotBlank() && profile.tailscaleIp != profile.ipAddress) {
                        val tsRtt = networkTools.pingHost(profile.tailscaleIp, profile.port, timeoutMs = 600)
                        if (tsRtt > 0) {
                            _toastMessage.tryEmit("${profile.name} доступен через Tailscale!")
                            onReadyToConnect(profile.copy(ipAddress = profile.tailscaleIp, lastLatencyMs = tsRtt))
                            return@launch
                        }
                    }
                    val found = networkTools.findHostByIdentity(profile.hostId, profile.macAddress, timeoutMs = 700L)
                    if (found != null) {
                        repository.updateEndpoint(profile.id, found.ipAddress, found.port, found.latencyMs)
                        repository.updateHostIdentity(profile.id, found.hostId, found.macAddress, found.tailscaleIp)
                        _toastMessage.tryEmit("${profile.name} запустился (${found.ipAddress})!")
                        onReadyToConnect(
                            profile.copy(
                                ipAddress = found.ipAddress,
                                port = found.port,
                                hostId = found.hostId.ifBlank { profile.hostId },
                                macAddress = found.macAddress.ifBlank { profile.macAddress },
                                tailscaleIp = found.tailscaleIp.ifBlank { profile.tailscaleIp },
                                lastLatencyMs = found.latencyMs
                            )
                        )
                        return@launch
                    }
                    delay(1400L)
                }
                _toastMessage.tryEmit("ПК не ответил за 45 сек. Проверьте WoL в BIOS и автозапуск хоста.")
            } finally {
                wakingIds.value = wakingIds.value - profile.id
            }
        }
    }

    fun startLanScan() {
        if (isScanningLan.value) return
        val ip = networkTools.getLocalIpv4Address()
        localDeviceIp.value = ip
        if (ip == null) {
            _toastMessage.tryEmit("Подключитесь к Wi-Fi или локальной сети для сканирования")
            return
        }
        discoveredHosts.value = emptyList()
        scanProgress.value = 0f
        isScanningLan.value = true

        scanJob = viewModelScope.launch {
            try {
                val results = networkTools.scanLocalNetwork(
                    onProgress = { p -> scanProgress.value = p },
                    onHostFound = { host ->
                        val cur = discoveredHosts.value
                        if (cur.none { it.ipAddress == host.ipAddress && it.port == host.port }) {
                            discoveredHosts.value = (cur + host).sortedBy { it.latencyMs }
                        }
                    }
                )
                discoveredHosts.value = results
                if (results.isEmpty()) {
                    _toastMessage.tryEmit("Открытые порты 8765 / 5900 в подсети не найдены")
                }
            } finally {
                isScanningLan.value = false
                scanProgress.value = 1f
            }
        }
    }

    fun stopLanScan() {
        scanJob?.cancel()
        scanJob = null
        isScanningLan.value = false
    }

    fun addDiscoveredHost(host: DiscoveredHost) {
        val existingByIdentity = uiState.value.profiles.firstOrNull { p ->
            (host.hostId.isNotEmpty() && p.hostId.equals(host.hostId, ignoreCase = true)) ||
                (host.macAddress.isNotEmpty() && p.macAddress.equals(host.macAddress, ignoreCase = true)) ||
                (p.ipAddress == host.ipAddress && p.port == host.port)
        }
        if (existingByIdentity != null) {
            viewModelScope.launch {
                repository.updateEndpoint(existingByIdentity.id, host.ipAddress, host.port, host.latencyMs)
                repository.updateHostIdentity(existingByIdentity.id, host.hostId, host.macAddress, host.tailscaleIp)
                _toastMessage.tryEmit("Адрес ПК «${existingByIdentity.name}» обновлён")
            }
            return
        }
        val profile = PcProfileEntity(
            name = host.name.ifBlank { "${host.protocol.displayName} ${host.ipAddress.substringAfterLast('.')}" },
            ipAddress = host.ipAddress,
            port = host.port,
            protocol = host.protocol.name,
            macAddress = host.macAddress,
            hostId = host.hostId,
            tailscaleIp = host.tailscaleIp,
            lastLatencyMs = host.latencyMs
        )
        saveProfile(profile)
    }

    fun clearSessionHistory() {
        viewModelScope.launch {
            repository.clearSessionHistory()
            _toastMessage.tryEmit("История сессий очищена")
        }
    }

    private data class ScanBundle(
        val ip: String?,
        val scanning: Boolean,
        val progress: Float,
        val hosts: List<DiscoveredHost>
    )

    class Factory(
        private val repository: PulseDeckRepository,
        private val networkTools: NetworkTools
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return PcHubViewModel(repository, networkTools) as T
        }
    }
}
