package com.example.data.db

import com.example.data.model.AuthMode
import com.example.data.model.ConnectionStatus
import com.example.data.model.ProtocolExchangeLog
import kotlinx.coroutines.flow.Flow

class McpRepository(private val dao: McpDao) {
    companion object {
        const val WEBFLOW_SERVER_ID = "webflow-beta-mcp"
        const val WEBFLOW_SERVER_NAME = "Webflow Beta MCP"
        const val WEBFLOW_SERVER_URL = "https://mcp.webflow.com/beta/mcp"
    }

    val servers: Flow<List<McpServerEntity>> = dao.observeServers()
    val logs: Flow<List<RpcLogEntity>> = dao.observeLogs()

    suspend fun seedDefaultServerIfEmpty() {
        if (dao.getServerCount() == 0) {
            dao.upsertServer(
                McpServerEntity(
                    id = WEBFLOW_SERVER_ID,
                    name = WEBFLOW_SERVER_NAME,
                    url = WEBFLOW_SERVER_URL,
                    authMode = AuthMode.OAUTH_PKCE.name,
                    lastStatus = ConnectionStatus.AUTH_REQUIRED.name,
                    lastError = null,
                    createdAt = System.currentTimeMillis(),
                )
            )
        }
    }

    suspend fun getServerById(id: String): McpServerEntity? = dao.getServerById(id)

    suspend fun upsertServer(server: McpServerEntity) = dao.upsertServer(server)

    suspend fun deleteServer(id: String) = dao.deleteServer(id)

    suspend fun updateConnectionState(
        id: String,
        status: ConnectionStatus,
        error: String? = null,
        sessionId: String? = null,
        protocolVersion: String? = null,
        serverInfoName: String? = null,
        serverInfoVersion: String? = null,
        toolCount: Int = 0,
        lastConnectedAt: Long? = null,
    ) {
        dao.updateServerConnectionState(
            id = id,
            status = status.name,
            error = error,
            sessionId = sessionId,
            protocolVersion = protocolVersion,
            serverInfoName = serverInfoName,
            serverInfoVersion = serverInfoVersion,
            toolCount = toolCount,
            lastConnectedAt = lastConnectedAt,
        )
    }

    suspend fun recordLog(
        serverId: String,
        serverName: String,
        exchange: ProtocolExchangeLog,
    ) {
        dao.insertLog(
            RpcLogEntity(
                serverId = serverId,
                serverName = serverName,
                method = exchange.method,
                requestBody = exchange.requestBody,
                responseBody = exchange.responseBody,
                statusCode = exchange.statusCode,
                durationMs = exchange.durationMs,
                isError = exchange.isError,
            )
        )
    }

    suspend fun clearLogs() = dao.clearLogs()
}
