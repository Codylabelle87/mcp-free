package com.example.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface McpDao {
    @Query("SELECT * FROM mcp_servers ORDER BY createdAt ASC")
    fun observeServers(): Flow<List<McpServerEntity>>

    @Query("SELECT COUNT(*) FROM mcp_servers")
    suspend fun getServerCount(): Int

    @Query("SELECT * FROM mcp_servers WHERE id = :id LIMIT 1")
    suspend fun getServerById(id: String): McpServerEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertServer(server: McpServerEntity)

    @Query("DELETE FROM mcp_servers WHERE id = :id")
    suspend fun deleteServer(id: String)

    @Query(
        """
        UPDATE mcp_servers
        SET lastStatus = :status,
            lastError = :error,
            sessionId = :sessionId,
            protocolVersion = COALESCE(:protocolVersion, protocolVersion),
            serverInfoName = COALESCE(:serverInfoName, serverInfoName),
            serverInfoVersion = COALESCE(:serverInfoVersion, serverInfoVersion),
            toolCount = :toolCount,
            lastConnectedAt = COALESCE(:lastConnectedAt, lastConnectedAt)
        WHERE id = :id
        """
    )
    suspend fun updateServerConnectionState(
        id: String,
        status: String,
        error: String?,
        sessionId: String?,
        protocolVersion: String?,
        serverInfoName: String?,
        serverInfoVersion: String?,
        toolCount: Int,
        lastConnectedAt: Long?,
    )

    @Query("SELECT * FROM rpc_logs ORDER BY timestamp DESC LIMIT 200")
    fun observeLogs(): Flow<List<RpcLogEntity>>

    @Insert
    suspend fun insertLog(log: RpcLogEntity)

    @Query("DELETE FROM rpc_logs")
    suspend fun clearLogs()
}
