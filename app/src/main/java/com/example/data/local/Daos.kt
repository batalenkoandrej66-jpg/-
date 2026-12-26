package com.example.data.local

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface PcProfileDao {
    @Query("SELECT * FROM pc_profiles ORDER BY CASE WHEN lastConnectedAt > 0 THEN 0 ELSE 1 END, lastConnectedAt DESC, id DESC")
    fun observeAll(): Flow<List<PcProfileEntity>>

    @Query("SELECT * FROM pc_profiles WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): PcProfileEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(profile: PcProfileEntity): Long

    @Update
    suspend fun update(profile: PcProfileEntity)

    @Query("UPDATE pc_profiles SET lastLatencyMs = :latencyMs WHERE id = :id")
    suspend fun updateLatency(id: Long, latencyMs: Int)

    @Query("UPDATE pc_profiles SET lastConnectedAt = :timestamp, lastLatencyMs = :latencyMs WHERE id = :id")
    suspend fun markConnected(id: Long, timestamp: Long, latencyMs: Int)

    @Query(
        """
        UPDATE pc_profiles
        SET hostId = CASE WHEN :hostId != '' THEN :hostId ELSE hostId END,
            macAddress = CASE WHEN :macAddress != '' THEN :macAddress ELSE macAddress END,
            tailscaleIp = CASE WHEN :tailscaleIp != '' THEN :tailscaleIp ELSE tailscaleIp END
        WHERE id = :id
        """
    )
    suspend fun updateHostIdentity(id: Long, hostId: String, macAddress: String, tailscaleIp: String)

    @Query("UPDATE pc_profiles SET ipAddress = :ipAddress, port = :port, lastLatencyMs = :latencyMs WHERE id = :id")
    suspend fun updateEndpoint(id: Long, ipAddress: String, port: Int, latencyMs: Int)

    @Delete
    suspend fun delete(profile: PcProfileEntity)
}

@Dao
interface ControlPresetDao {
    @Query("SELECT * FROM control_presets ORDER BY id ASC")
    fun observeAll(): Flow<List<ControlPresetEntity>>

    @Query("SELECT COUNT(*) FROM control_presets")
    suspend fun count(): Int

    @Query("SELECT * FROM control_presets WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): ControlPresetEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(preset: ControlPresetEntity): Long

    @Update
    suspend fun update(preset: ControlPresetEntity)

    @Query("DELETE FROM control_presets WHERE id = :id")
    suspend fun deleteById(id: Long)
}

@Dao
interface SessionLogDao {
    @Query("SELECT * FROM session_logs ORDER BY startedAt DESC LIMIT 20")
    fun observeRecent(): Flow<List<SessionLogEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(log: SessionLogEntity): Long

    @Query("DELETE FROM session_logs")
    suspend fun clearAll()
}
