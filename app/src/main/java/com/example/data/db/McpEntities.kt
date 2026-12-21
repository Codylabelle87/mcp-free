package com.example.data.db

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "mcp_servers")
data class McpServerEntity(
    @PrimaryKey val id: String,
    val name: String,
    val url: String,
    val authMode: String,
    val sessionId: String? = null,
    val lastStatus: String = "DISCONNECTED",
    val lastError: String? = null,
    val protocolVersion: String? = null,
    val serverInfoName: String? = null,
    val serverInfoVersion: String? = null,
    val toolCount: Int = 0,
    val lastConnectedAt: Long? = null,
    val createdAt: Long = System.currentTimeMillis(),
)

@Entity(tableName = "rpc_logs")
data class RpcLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val serverId: String,
    val serverName: String,
    val method: String,
    val requestBody: String,
    val responseBody: String,
    val statusCode: Int,
    val durationMs: Long,
    val isError: Boolean,
    val timestamp: Long = System.currentTimeMillis(),
)
