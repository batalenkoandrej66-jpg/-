package com.example.data.local

import kotlinx.coroutines.flow.Flow

class PulseDeckRepository(
    private val pcDao: PcProfileDao,
    private val presetDao: ControlPresetDao,
    private val sessionLogDao: SessionLogDao
) {
    val pcProfiles: Flow<List<PcProfileEntity>> = pcDao.observeAll()
    val controlPresets: Flow<List<ControlPresetEntity>> = presetDao.observeAll()
    val recentSessions: Flow<List<SessionLogEntity>> = sessionLogDao.observeRecent()

    suspend fun getPcById(id: Long): PcProfileEntity? = pcDao.getById(id)

    suspend fun savePc(profile: PcProfileEntity): Long {
        return if (profile.id == 0L) {
            pcDao.insert(profile)
        } else {
            pcDao.update(profile)
            profile.id
        }
    }

    suspend fun deletePc(profile: PcProfileEntity) = pcDao.delete(profile)

    suspend fun updateLatency(id: Long, latencyMs: Int) = pcDao.updateLatency(id, latencyMs)

    suspend fun markConnected(id: Long, latencyMs: Int) {
        pcDao.markConnected(id, System.currentTimeMillis(), latencyMs)
    }

    suspend fun updateHostIdentity(id: Long, hostId: String, macAddress: String, tailscaleIp: String) {
        pcDao.updateHostIdentity(id, hostId, macAddress, tailscaleIp)
    }

    suspend fun updateEndpoint(id: Long, ipAddress: String, port: Int, latencyMs: Int) {
        pcDao.updateEndpoint(id, ipAddress, port, latencyMs)
    }

    suspend fun ensureDefaultPresets() {
        if (presetDao.count() == 0) {
            presetDao.insert(
                ControlPresetEntity(
                    name = "Экшен / Геймпад",
                    overlayOpacity = 0.72f,
                    controlScale = 1.0f,
                    mouseSensitivity = 1.25f,
                    invertYAxis = false,
                    deadzone = 0.12f,
                    hapticsEnabled = true,
                    showShoulderTriggers = true,
                    showDpad = true,
                    defaultMouseMode = MouseMode.ABSOLUTE.name
                )
            )
            presetDao.insert(
                ControlPresetEntity(
                    name = "Шутер / Тачпад + FPS",
                    overlayOpacity = 0.62f,
                    controlScale = 0.92f,
                    mouseSensitivity = 1.85f,
                    invertYAxis = false,
                    deadzone = 0.08f,
                    hapticsEnabled = true,
                    showShoulderTriggers = true,
                    showDpad = false,
                    defaultMouseMode = MouseMode.RELATIVE.name
                )
            )
        }
    }

    suspend fun getPresetById(id: Long): ControlPresetEntity? = presetDao.getById(id)

    suspend fun savePreset(preset: ControlPresetEntity): Long {
        return if (preset.id == 0L) {
            presetDao.insert(preset)
        } else {
            presetDao.update(preset)
            preset.id
        }
    }

    suspend fun deletePresetById(id: Long) = presetDao.deleteById(id)

    suspend fun recordSession(log: SessionLogEntity) {
        sessionLogDao.insert(log)
    }

    suspend fun clearSessionHistory() = sessionLogDao.clearAll()
}
