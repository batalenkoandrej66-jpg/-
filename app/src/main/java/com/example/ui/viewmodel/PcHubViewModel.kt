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
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class PcHubUiState(
    val profiles: List<PcProfileEntity> = emptyList(),
    val presets: List<ControlPresetEntity> = emptyList(),
    val recentSessions: List<SessionLogEntity> = emptyList(),
    val checkingIds: Set<Long> = emptySet(),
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
        checkingIds,
        combine(localDeviceIp, isScanningLan, scanProgress, discoveredHosts) { ip, scanning, prog, hosts ->
            ScanBundle(ip, scanning, prog, hosts)
        }
    ) { profiles, presets, sessions, checking, scan ->
        PcHubUiState(
            profiles = profiles,
            presets = presets,
            recentSessions = sessions,
            checkingIds = checking,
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

    fun pingProfile(profile: PcProfileEntity) {
        if (checkingIds.value.contains(profile.id)) return
        viewModelScope.launch {
            checkingIds.value = checkingIds.value + profile.id
            val latency = networkTools.pingHost(profile.ipAddress, profile.port, timeoutMs = 1100)
            repository.updateLatency(profile.id, latency)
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
        val existing = uiState.value.profiles.any { it.ipAddress == host.ipAddress && it.port == host.port }
        if (existing) {
            _toastMessage.tryEmit("Этот ПК уже есть в списке")
            return
        }
        val profile = PcProfileEntity(
            name = "${host.protocol.displayName} ${host.ipAddress.substringAfterLast('.')}",
            ipAddress = host.ipAddress,
            port = host.port,
            protocol = host.protocol.name,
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
