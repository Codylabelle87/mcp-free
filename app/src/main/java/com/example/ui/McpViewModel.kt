package com.example.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.ai.AgentRole
import com.example.ai.AgentUiState
import com.example.ai.McpAgentController
import com.example.data.db.McpDatabase
import com.example.data.db.McpRepository
import com.example.data.db.McpServerEntity
import com.example.data.db.RpcLogEntity
import com.example.data.firebase.McpCloudRepository
import com.example.data.mcp.McpAuthException
import com.example.data.mcp.McpClient
import com.example.data.model.AuthMode
import com.example.data.model.ConnectionStatus
import com.example.data.model.McpTool
import com.example.data.model.PendingOAuthSession
import com.example.data.model.ServerProbeResult
import com.example.data.model.ToolCallResult
import com.example.data.oauth.OAuthManager
import com.example.data.oauth.PkceHelper
import com.example.data.storage.SecureTokenStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.util.UUID

enum class AppTab {
    SERVERS,
    AGENT,
    TOOLS,
    LOGS,
}

sealed interface ProbeUiState {
    data object Idle : ProbeUiState
    data object Probing : ProbeUiState
    data class Done(val result: ServerProbeResult) : ProbeUiState
}

data class TokenInspection(
    val serverId: String,
    val serverName: String,
    val serverUrl: String,
    val authMode: AuthMode,
    val hasAccessToken: Boolean,
    val maskedAccessToken: String,
    val hasRefreshToken: Boolean,
    val expiresAtEpochMs: Long?,
    val scope: String?,
    val clientId: String?,
    val redirectUri: String = OAuthManager.DEFAULT_REDIRECT_URI,
    val curlSnippet: String,
)

data class McpUiState(
    val servers: List<McpServerEntity> = emptyList(),
    val logs: List<RpcLogEntity> = emptyList(),
    val toolsByServer: Map<String, List<McpTool>> = emptyMap(),
    val selectedServerId: String? = null,
    val activeTab: AppTab = AppTab.SERVERS,
    val pendingOAuth: PendingOAuthSession? = null,
    val busyServerIds: Set<String> = emptySet(),
    val activeTool: McpTool? = null,
    val isExecutingTool: Boolean = false,
    val toolCallResult: ToolCallResult? = null,
    val toolCallError: String? = null,
    val probeState: ProbeUiState = ProbeUiState.Idle,
    val tokenInspection: TokenInspection? = null,
    val snackbarMessage: String? = null,
    val openAuthUrlEvent: String? = null,
)

class McpViewModel(
    application: Application,
    private val userId: String,
) : AndroidViewModel(application) {

    companion object {
        fun factory(application: Application, userId: String): ViewModelProvider.Factory =
            viewModelFactory {
                initializer {
                    McpViewModel(application, userId)
                }
            }
    }

    private val database = McpDatabase.getInstance(application)
    private val repository = McpRepository(database.mcpDao())
    private val cloudRepository = McpCloudRepository(application, userId)
    private val tokenStore = SecureTokenStore(application)
    private val oauthManager = OAuthManager()
    private val mcpClient = McpClient()
    private var initialCloudSyncDone = false
    private var initialAgentHydrated = false

    private val _uiState = MutableStateFlow(McpUiState())
    val uiState: StateFlow<McpUiState> = _uiState.asStateFlow()

    private val agentController = McpAgentController(
        application = application,
        scope = viewModelScope,
        connectedServersProvider = {
            _uiState.value.servers
                .filter { it.lastStatus == ConnectionStatus.CONNECTED.name }
                .map { "${it.name} (${it.url}, ${it.toolCount} tools)" }
        },
        mcpToolsProvider = {
            val serversById = _uiState.value.servers.associateBy { it.id }
            buildList {
                _uiState.value.toolsByServer.forEach { (serverId, tools) ->
                    val serverName = serversById[serverId]?.name ?: return@forEach
                    tools.forEach { tool -> add(serverName to tool) }
                }
            }
        },
        executeMcpTool = ::executeMcpToolForAgent,
        onPersistMessage = { id, role, text, model ->
            viewModelScope.launch {
                cloudRepository.saveAgentMessage(id, role, text, model)
            }
        },
        onClearMessages = {
            viewModelScope.launch {
                cloudRepository.clearAgentMessages()
            }
        },
    )
    val agentState: StateFlow<AgentUiState> = agentController.state

    init {
        val pending = tokenStore.getPendingOAuthSession()
        if (pending != null) {
            _uiState.update { it.copy(pendingOAuth = pending) }
        }

        viewModelScope.launch {
            repository.seedDefaultServerIfEmpty()
        }

        viewModelScope.launch {
            repository.servers.collect { servers ->
                _uiState.update { current ->
                    val nextSelected = current.selectedServerId
                        ?.takeIf { id -> servers.any { it.id == id } }
                        ?: servers.firstOrNull { it.lastStatus == ConnectionStatus.CONNECTED.name }?.id
                        ?: servers.firstOrNull()?.id
                    current.copy(servers = servers, selectedServerId = nextSelected)
                }
            }
        }

        viewModelScope.launch {
            repository.logs.collect { logs ->
                _uiState.update { it.copy(logs = logs) }
            }
        }

        viewModelScope.launch {
            cloudRepository.observeServers().collect { cloudServers ->
                if (!initialCloudSyncDone) {
                    initialCloudSyncDone = true
                    if (cloudServers.isEmpty()) {
                        val localServers = repository.servers.first()
                        localServers.forEach { cloudRepository.upsertServerProfile(it) }
                    }
                }
                cloudServers.forEach { remote ->
                    val local = repository.getServerById(remote.id)
                    if (local == null) {
                        repository.upsertServer(
                            McpServerEntity(
                                id = remote.id,
                                name = remote.name,
                                url = remote.url,
                                authMode = remote.resolvedAuthMode().name,
                                lastStatus = remote.resolvedStatus().name,
                                protocolVersion = remote.protocolVersion,
                                serverInfoName = remote.serverInfoName,
                                serverInfoVersion = remote.serverInfoVersion,
                                toolCount = remote.toolCount,
                                createdAt = remote.createdAt?.toDate()?.time ?: System.currentTimeMillis(),
                            )
                        )
                    } else if (
                        local.name != remote.name ||
                        local.url != remote.url ||
                        local.authMode != remote.resolvedAuthMode().name
                    ) {
                        repository.upsertServer(
                            local.copy(
                                name = remote.name,
                                url = remote.url,
                                authMode = remote.resolvedAuthMode().name,
                                protocolVersion = remote.protocolVersion ?: local.protocolVersion,
                                serverInfoName = remote.serverInfoName ?: local.serverInfoName,
                                serverInfoVersion = remote.serverInfoVersion ?: local.serverInfoVersion,
                            )
                        )
                    }
                }
            }
        }

        viewModelScope.launch {
            cloudRepository.observeAgentMessages().collect { messages ->
                if (!initialAgentHydrated && messages.isNotEmpty()) {
                    initialAgentHydrated = true
                    agentController.hydrateHistory(messages)
                }
            }
        }
    }

    fun selectTab(tab: AppTab) {
        _uiState.update { it.copy(activeTab = tab) }
    }

    fun selectServer(serverId: String) {
        _uiState.update { it.copy(selectedServerId = serverId) }
    }

    fun consumeSnackbar() {
        _uiState.update { it.copy(snackbarMessage = null) }
    }

    fun consumeOpenAuthUrl() {
        _uiState.update { it.copy(openAuthUrlEvent = null) }
    }

    fun resetProbe() {
        _uiState.update { it.copy(probeState = ProbeUiState.Idle) }
    }

    fun probeUrl(serverUrl: String) {
        if (serverUrl.isBlank()) return
        _uiState.update { it.copy(probeState = ProbeUiState.Probing) }
        viewModelScope.launch {
            val result = oauthManager.probeAndDiscover(
                serverUrl = serverUrl.trim(),
                onLog = { exchange ->
                    repository.recordLog(
                        serverId = "probe",
                        serverName = serverUrl.trim(),
                        exchange = exchange,
                    )
                },
            )
            _uiState.update { it.copy(probeState = ProbeUiState.Done(result)) }
        }
    }

    fun saveServer(
        existingId: String?,
        name: String,
        url: String,
        authMode: AuthMode,
        bearerTokenInput: String,
        oauthScopeInput: String,
    ) {
        val cleanName = name.trim()
        val cleanUrl = url.trim().trimEnd('/')
        if (cleanName.isBlank() || (!cleanUrl.startsWith("https://") && !cleanUrl.startsWith("http://"))) {
            showMessage("Enter a valid server name and http(s) URL.")
            return
        }

        viewModelScope.launch {
            val id = existingId ?: UUID.randomUUID().toString()
            val existing = existingId?.let { repository.getServerById(it) }
            val entity = McpServerEntity(
                id = id,
                name = cleanName,
                url = cleanUrl,
                authMode = authMode.name,
                sessionId = if (existing?.url == cleanUrl) existing.sessionId else null,
                lastStatus = when {
                    existing != null && existing.url == cleanUrl && existing.authMode == authMode.name -> existing.lastStatus
                    authMode == AuthMode.OAUTH_PKCE -> ConnectionStatus.AUTH_REQUIRED.name
                    else -> ConnectionStatus.DISCONNECTED.name
                },
                lastError = null,
                protocolVersion = existing?.protocolVersion,
                serverInfoName = existing?.serverInfoName,
                serverInfoVersion = existing?.serverInfoVersion,
                toolCount = existing?.toolCount ?: 0,
                lastConnectedAt = existing?.lastConnectedAt,
                createdAt = existing?.createdAt ?: System.currentTimeMillis(),
            )
            repository.upsertServer(entity)
            cloudRepository.upsertServerProfile(entity)
            if (authMode == AuthMode.BEARER_TOKEN) {
                if (bearerTokenInput.isNotBlank()) {
                    tokenStore.saveBearerToken(id, bearerTokenInput)
                }
            }
            if (authMode == AuthMode.OAUTH_PKCE) {
                tokenStore.saveOAuthScope(id, oauthScopeInput.takeIf { it.isNotBlank() })
            }
            _uiState.update { it.copy(selectedServerId = id, probeState = ProbeUiState.Idle) }
            showMessage(if (existingId == null) "Added $cleanName" else "Updated $cleanName")
        }
    }

    fun getStoredBearerMask(serverId: String): Boolean =
        !tokenStore.getBearerToken(serverId).isNullOrBlank()

    fun getStoredOAuthScope(serverId: String): String =
        tokenStore.getOAuthScope(serverId).orEmpty()

    fun deleteServer(server: McpServerEntity) {
        viewModelScope.launch {
            repository.deleteServer(server.id)
            cloudRepository.deleteServerProfile(server.id)
            tokenStore.clearAllForServer(server.id)
            if (_uiState.value.pendingOAuth?.serverId == server.id) {
                tokenStore.savePendingOAuthSession(null)
                _uiState.update { it.copy(pendingOAuth = null) }
            }
            _uiState.update { current ->
                current.copy(
                    toolsByServer = current.toolsByServer - server.id,
                    tokenInspection = current.tokenInspection?.takeUnless { it.serverId == server.id },
                )
            }
            showMessage("Removed ${server.name}")
        }
    }

    fun disconnectServer(server: McpServerEntity) {
        viewModelScope.launch {
            tokenStore.clearTokensForServer(server.id)
            if (AuthMode.fromName(server.authMode) == AuthMode.BEARER_TOKEN) {
                tokenStore.saveBearerToken(server.id, "")
            }
            val nextStatus = if (AuthMode.fromName(server.authMode) == AuthMode.OAUTH_PKCE) {
                ConnectionStatus.AUTH_REQUIRED
            } else {
                ConnectionStatus.DISCONNECTED
            }
            repository.updateConnectionState(
                id = server.id,
                status = nextStatus,
                error = null,
                sessionId = null,
                protocolVersion = server.protocolVersion,
                serverInfoName = server.serverInfoName,
                serverInfoVersion = server.serverInfoVersion,
                toolCount = 0,
                lastConnectedAt = server.lastConnectedAt,
            )
            repository.getServerById(server.id)?.let { cloudRepository.upsertServerProfile(it) }
            _uiState.update { current ->
                current.copy(
                    toolsByServer = current.toolsByServer - server.id,
                    tokenInspection = null,
                )
            }
            showMessage("Disconnected from ${server.name}")
        }
    }

    fun connectOrAuthorize(server: McpServerEntity) {
        val mode = AuthMode.fromName(server.authMode)
        viewModelScope.launch {
            if (mode == AuthMode.OAUTH_PKCE) {
                val existingToken = tokenStore.getToken(server.id)
                if (existingToken == null) {
                    startOAuthFlowInternal(server)
                    return@launch
                }
                if (existingToken.isExpired()) {
                    val refreshed = tryRefreshToken(server)
                    if (!refreshed) {
                        startOAuthFlowInternal(server)
                        return@launch
                    }
                }
            }
            connectWithCurrentCredentials(server)
        }
    }

    fun startOAuthFlow(server: McpServerEntity) {
        viewModelScope.launch {
            startOAuthFlowInternal(server)
        }
    }

    private suspend fun startOAuthFlowInternal(server: McpServerEntity) {
        setBusy(server.id, true)
        repository.updateConnectionState(
            id = server.id,
            status = ConnectionStatus.CONNECTING,
            error = null,
            sessionId = null,
            protocolVersion = server.protocolVersion,
            serverInfoName = server.serverInfoName,
            serverInfoVersion = server.serverInfoVersion,
            toolCount = server.toolCount,
            lastConnectedAt = server.lastConnectedAt,
        )

        try {
            val probe = oauthManager.probeAndDiscover(
                serverUrl = server.url,
                onLog = { repository.recordLog(server.id, server.name, it) },
            )
            val authMeta = probe.oauthMetadata
                ?: throw IllegalStateException(
                    "No OAuth 2.0 metadata found for ${server.url}. Switch auth mode to Bearer Token if it uses a static key."
                )

            val scope = tokenStore.getOAuthScope(server.id)
                ?: authMeta.scopesSupported.takeIf { it.isNotEmpty() }?.joinToString(" ")

            val cachedClient = tokenStore.getClientRegistration(server.id)
            val registration = if (cachedClient != null && cachedClient.redirectUri == OAuthManager.DEFAULT_REDIRECT_URI) {
                cachedClient
            } else {
                val regEndpoint = authMeta.registrationEndpoint
                    ?: throw IllegalStateException("Server does not advertise Dynamic Client Registration (registration_endpoint).")
                oauthManager.registerClient(
                    registrationEndpoint = regEndpoint,
                    redirectUri = OAuthManager.DEFAULT_REDIRECT_URI,
                    scope = scope,
                    onLog = { repository.recordLog(server.id, server.name, it) },
                ).also { tokenStore.saveClientRegistration(server.id, it) }
            }

            tokenStore.saveTokenEndpoint(server.id, authMeta.tokenEndpoint)

            val verifier = PkceHelper.generateCodeVerifier()
            val challenge = PkceHelper.generateCodeChallengeS256(verifier)
            val state = PkceHelper.generateState()

            val authUrl = oauthManager.buildAuthorizationUrl(
                authorizationEndpoint = authMeta.authorizationEndpoint,
                clientId = registration.clientId,
                redirectUri = registration.redirectUri,
                state = state,
                codeChallenge = challenge,
                scope = tokenStore.getOAuthScope(server.id),
                resource = server.url,
            )

            val pending = PendingOAuthSession(
                serverId = server.id,
                serverName = server.name,
                serverUrl = server.url,
                state = state,
                codeVerifier = verifier,
                redirectUri = registration.redirectUri,
                clientId = registration.clientId,
                clientSecret = registration.clientSecret,
                tokenEndpoint = authMeta.tokenEndpoint,
                resource = server.url,
                authorizationUrl = authUrl,
            )
            tokenStore.savePendingOAuthSession(pending)
            repository.updateConnectionState(
                id = server.id,
                status = ConnectionStatus.AUTH_REQUIRED,
                error = "Complete browser sign-in to authorize.",
                sessionId = null,
                protocolVersion = server.protocolVersion,
                serverInfoName = server.serverInfoName,
                serverInfoVersion = server.serverInfoVersion,
                toolCount = server.toolCount,
                lastConnectedAt = server.lastConnectedAt,
            )
            _uiState.update { it.copy(pendingOAuth = pending, openAuthUrlEvent = authUrl) }
        } catch (e: Exception) {
            repository.updateConnectionState(
                id = server.id,
                status = ConnectionStatus.ERROR,
                error = e.message ?: "OAuth discovery failed",
                sessionId = null,
                protocolVersion = server.protocolVersion,
                serverInfoName = server.serverInfoName,
                serverInfoVersion = server.serverInfoVersion,
                toolCount = server.toolCount,
                lastConnectedAt = server.lastConnectedAt,
            )
            showMessage(e.message ?: "OAuth initialization failed")
        } finally {
            setBusy(server.id, false)
        }
    }

    fun reopenPendingAuthBrowser() {
        val url = _uiState.value.pendingOAuth?.authorizationUrl ?: return
        _uiState.update { it.copy(openAuthUrlEvent = url) }
    }

    fun cancelPendingOAuth() {
        tokenStore.savePendingOAuthSession(null)
        _uiState.update { it.copy(pendingOAuth = null) }
    }

    fun handleOAuthRedirectUri(uri: Uri) {
        handleOAuthCallbackInput(uri.toString())
    }

    fun handleOAuthCallbackInput(rawInput: String) {
        val pending = _uiState.value.pendingOAuth ?: tokenStore.getPendingOAuthSession()
        if (pending == null) {
            showMessage("No active OAuth session waiting for a callback.")
            return
        }

        val parsed = PkceHelper.parseCallbackInput(rawInput)
        if (!parsed.error.isNullOrBlank()) {
            val errMsg = listOfNotNull(parsed.error, parsed.errorDescription).joinToString(": ")
            tokenStore.savePendingOAuthSession(null)
            _uiState.update { it.copy(pendingOAuth = null) }
            showMessage("OAuth rejected: $errMsg")
            return
        }

        val code = parsed.code
        if (code.isNullOrBlank()) {
            showMessage("Could not find an authorization code in that input.")
            return
        }

        // Validate CSRF state whenever the callback contained one
        if (!parsed.state.isNullOrBlank() && parsed.state != pending.state) {
            showMessage("OAuth state mismatch. Please restart sign-in.")
            return
        }

        viewModelScope.launch {
            setBusy(pending.serverId, true)
            try {
                val token = oauthManager.exchangeCodeForToken(
                    tokenEndpoint = pending.tokenEndpoint,
                    code = code,
                    redirectUri = pending.redirectUri,
                    clientId = pending.clientId,
                    codeVerifier = pending.codeVerifier,
                    clientSecret = pending.clientSecret,
                    resource = pending.resource,
                    onLog = { repository.recordLog(pending.serverId, pending.serverName, it) },
                )
                tokenStore.saveToken(pending.serverId, token)
                tokenStore.savePendingOAuthSession(null)
                _uiState.update { it.copy(pendingOAuth = null) }

                val server = repository.getServerById(pending.serverId)
                if (server != null) {
                    connectWithCurrentCredentials(server, allowAutoRefresh = false)
                } else {
                    showMessage("OAuth token saved.")
                }
            } catch (e: Exception) {
                repository.updateConnectionState(
                    id = pending.serverId,
                    status = ConnectionStatus.ERROR,
                    error = e.message ?: "Token exchange failed",
                    sessionId = null,
                    protocolVersion = null,
                    serverInfoName = null,
                    serverInfoVersion = null,
                    toolCount = 0,
                    lastConnectedAt = null,
                )
                showMessage(e.message ?: "Token exchange failed")
            } finally {
                setBusy(pending.serverId, false)
            }
        }
    }

    fun refreshToolsForServer(server: McpServerEntity) {
        viewModelScope.launch {
            connectWithCurrentCredentials(server)
        }
    }

    private suspend fun connectWithCurrentCredentials(
        server: McpServerEntity,
        allowAutoRefresh: Boolean = true,
    ) {
        setBusy(server.id, true)
        repository.updateConnectionState(
            id = server.id,
            status = ConnectionStatus.CONNECTING,
            error = null,
            sessionId = server.sessionId,
            protocolVersion = server.protocolVersion,
            serverInfoName = server.serverInfoName,
            serverInfoVersion = server.serverInfoVersion,
            toolCount = server.toolCount,
            lastConnectedAt = server.lastConnectedAt,
        )

        val bearerToken = getEffectiveBearerToken(server)
        try {
            val initResult = mcpClient.initialize(
                serverUrl = server.url,
                bearerToken = bearerToken,
                onLog = { repository.recordLog(server.id, server.name, it) },
            )
            val tools = mcpClient.listTools(
                serverId = server.id,
                serverUrl = server.url,
                bearerToken = bearerToken,
                sessionId = initResult.sessionId,
                onLog = { repository.recordLog(server.id, server.name, it) },
            )
            repository.updateConnectionState(
                id = server.id,
                status = ConnectionStatus.CONNECTED,
                error = null,
                sessionId = initResult.sessionId,
                protocolVersion = initResult.protocolVersion,
                serverInfoName = initResult.serverName,
                serverInfoVersion = initResult.serverVersion,
                toolCount = tools.size,
                lastConnectedAt = System.currentTimeMillis(),
            )
            repository.getServerById(server.id)?.let { cloudRepository.upsertServerProfile(it) }
            _uiState.update { current ->
                current.copy(
                    toolsByServer = current.toolsByServer + (server.id to tools),
                    selectedServerId = server.id,
                )
            }
            showMessage("Connected to ${initResult.serverName} (${tools.size} tools)")
        } catch (e: McpAuthException) {
            if (allowAutoRefresh && AuthMode.fromName(server.authMode) == AuthMode.OAUTH_PKCE && tryRefreshToken(server)) {
                connectWithCurrentCredentials(server, allowAutoRefresh = false)
                return
            }
            repository.updateConnectionState(
                id = server.id,
                status = ConnectionStatus.AUTH_REQUIRED,
                error = e.message ?: "Authentication required",
                sessionId = null,
                protocolVersion = server.protocolVersion,
                serverInfoName = server.serverInfoName,
                serverInfoVersion = server.serverInfoVersion,
                toolCount = 0,
                lastConnectedAt = server.lastConnectedAt,
            )
            showMessage("Auth required for ${server.name}: ${e.message}")
        } catch (e: Exception) {
            repository.updateConnectionState(
                id = server.id,
                status = ConnectionStatus.ERROR,
                error = e.message ?: "Connection failed",
                sessionId = null,
                protocolVersion = server.protocolVersion,
                serverInfoName = server.serverInfoName,
                serverInfoVersion = server.serverInfoVersion,
                toolCount = server.toolCount,
                lastConnectedAt = server.lastConnectedAt,
            )
            showMessage(e.message ?: "Connection failed")
        } finally {
            setBusy(server.id, false)
        }
    }

    private suspend fun tryRefreshToken(server: McpServerEntity): Boolean {
        val currentToken = tokenStore.getToken(server.id) ?: return false
        val refreshToken = currentToken.refreshToken ?: return false
        val client = tokenStore.getClientRegistration(server.id) ?: return false
        val tokenEndpoint = tokenStore.getTokenEndpoint(server.id) ?: return false

        return try {
            val newToken = oauthManager.refreshAccessToken(
                tokenEndpoint = tokenEndpoint,
                refreshToken = refreshToken,
                clientId = client.clientId,
                clientSecret = client.clientSecret,
                resource = server.url,
                onLog = { repository.recordLog(server.id, server.name, it) },
            )
            tokenStore.saveToken(
                server.id,
                newToken.copy(refreshToken = newToken.refreshToken ?: refreshToken),
            )
            true
        } catch (_: Exception) {
            false
        }
    }

    fun forceRefreshToken(serverId: String) {
        viewModelScope.launch {
            val server = repository.getServerById(serverId) ?: return@launch
            setBusy(serverId, true)
            val ok = tryRefreshToken(server)
            setBusy(serverId, false)
            if (ok) {
                inspectTokens(server)
                showMessage("Token refreshed.")
            } else {
                showMessage("Unable to refresh token. Sign in again.")
            }
        }
    }

    fun openToolRunner(tool: McpTool) {
        _uiState.update {
            it.copy(
                activeTool = tool,
                toolCallResult = null,
                toolCallError = null,
                isExecutingTool = false,
            )
        }
    }

    fun closeToolRunner() {
        _uiState.update {
            it.copy(
                activeTool = null,
                toolCallResult = null,
                toolCallError = null,
                isExecutingTool = false,
            )
        }
    }

    fun executeTool(tool: McpTool, argumentsJson: JSONObject) {
        viewModelScope.launch {
            val server = repository.getServerById(tool.serverId) ?: return@launch
            _uiState.update { it.copy(isExecutingTool = true, toolCallError = null, toolCallResult = null) }
            runToolInternal(server, tool, argumentsJson, allowAutoRefresh = true)
        }
    }

    private suspend fun runToolInternal(
        server: McpServerEntity,
        tool: McpTool,
        argumentsJson: JSONObject,
        allowAutoRefresh: Boolean,
    ) {
        try {
            val result = mcpClient.callTool(
                serverUrl = server.url,
                bearerToken = getEffectiveBearerToken(server),
                sessionId = server.sessionId,
                toolName = tool.name,
                argumentsJson = argumentsJson,
                onLog = { repository.recordLog(server.id, server.name, it) },
            )
            _uiState.update { it.copy(isExecutingTool = false, toolCallResult = result) }
        } catch (e: McpAuthException) {
            if (allowAutoRefresh && AuthMode.fromName(server.authMode) == AuthMode.OAUTH_PKCE && tryRefreshToken(server)) {
                runToolInternal(server, tool, argumentsJson, allowAutoRefresh = false)
                return
            }
            _uiState.update {
                it.copy(
                    isExecutingTool = false,
                    toolCallError = "Authentication expired (HTTP 401). Reconnect to sign in again.",
                )
            }
        } catch (e: Exception) {
            _uiState.update {
                it.copy(
                    isExecutingTool = false,
                    toolCallError = e.message ?: "Tool call failed",
                )
            }
        }
    }

    fun inspectTokens(server: McpServerEntity) {
        val mode = AuthMode.fromName(server.authMode)
        val oauthTok = tokenStore.getToken(server.id)
        val staticBearer = tokenStore.getBearerToken(server.id)
        val client = tokenStore.getClientRegistration(server.id)
        val hasToken = when (mode) {
            AuthMode.OAUTH_PKCE -> oauthTok != null
            AuthMode.BEARER_TOKEN -> !staticBearer.isNullOrBlank()
            AuthMode.NONE -> false
        }
        val masked = when (mode) {
            AuthMode.OAUTH_PKCE -> oauthTok?.maskedAccessToken() ?: "None"
            AuthMode.BEARER_TOKEN -> staticBearer?.let {
                if (it.length <= 12) "••••••••" else "${it.take(6)}••••••${it.takeLast(4)}"
            } ?: "None"
            AuthMode.NONE -> "Not required"
        }
        val curlSnippet = if (hasToken) {
            "curl -H \"Authorization: Bearer \$TOKEN\" -H \"Accept: application/json, text/event-stream\" -H \"Content-Type: application/json\" -d '{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\",\"params\":{}}' ${server.url}"
        } else {
            "curl -i ${server.url}"
        }

        _uiState.update {
            it.copy(
                tokenInspection = TokenInspection(
                    serverId = server.id,
                    serverName = server.name,
                    serverUrl = server.url,
                    authMode = mode,
                    hasAccessToken = hasToken,
                    maskedAccessToken = masked,
                    hasRefreshToken = !oauthTok?.refreshToken.isNullOrBlank(),
                    expiresAtEpochMs = oauthTok?.expiresAtEpochMs,
                    scope = oauthTok?.scope ?: tokenStore.getOAuthScope(server.id),
                    clientId = client?.clientId,
                    curlSnippet = curlSnippet,
                )
            )
        }
    }

    fun dismissTokenInspection() {
        _uiState.update { it.copy(tokenInspection = null) }
    }

    fun getRawBearerTokenForCopy(serverId: String): String? {
        val server = _uiState.value.servers.firstOrNull { it.id == serverId } ?: return null
        return getEffectiveBearerToken(server)
    }

    fun clearLogs() {
        viewModelScope.launch {
            repository.clearLogs()
            showMessage("Protocol logs cleared.")
        }
    }

    fun setAgentRole(role: AgentRole) = agentController.setRole(role)
    fun setAgentAutoRun(enabled: Boolean) = agentController.setAutoRun(enabled)
    fun sendAgentPrompt(prompt: String) = agentController.sendPrompt(prompt)
    fun stopAgent() = agentController.stop()
    fun approveAgentTools() = agentController.approvePendingBatch()
    fun denyAgentTools() = agentController.denyPendingBatch()
    fun clearAgentChat() = agentController.clearChat()

    private suspend fun executeMcpToolForAgent(
        serverName: String,
        toolName: String,
        argsJson: JSONObject,
    ): JSONObject {
        val server = _uiState.value.servers.firstOrNull { it.name == serverName }
            ?: throw IllegalStateException("Server '$serverName' is no longer available.")
        return try {
            val result = mcpClient.callTool(
                serverUrl = server.url,
                bearerToken = getEffectiveBearerToken(server),
                sessionId = server.sessionId,
                toolName = toolName,
                argumentsJson = argsJson,
                onLog = { repository.recordLog(server.id, server.name, it) },
            )
            JSONObject(result.rawJson).apply {
                put("isError", result.isError)
            }
        } catch (e: McpAuthException) {
            if (AuthMode.fromName(server.authMode) == AuthMode.OAUTH_PKCE && tryRefreshToken(server)) {
                val result = mcpClient.callTool(
                    serverUrl = server.url,
                    bearerToken = getEffectiveBearerToken(server),
                    sessionId = server.sessionId,
                    toolName = toolName,
                    argumentsJson = argsJson,
                    onLog = { repository.recordLog(server.id, server.name, it) },
                )
                JSONObject(result.rawJson).apply { put("isError", result.isError) }
            } else {
                throw e
            }
        }
    }

    private fun getEffectiveBearerToken(server: McpServerEntity): String? =
        when (AuthMode.fromName(server.authMode)) {
            AuthMode.OAUTH_PKCE -> tokenStore.getToken(server.id)?.accessToken
            AuthMode.BEARER_TOKEN -> tokenStore.getBearerToken(server.id)
            AuthMode.NONE -> null
        }

    private fun setBusy(serverId: String, busy: Boolean) {
        _uiState.update { current ->
            current.copy(
                busyServerIds = if (busy) current.busyServerIds + serverId else current.busyServerIds - serverId
            )
        }
    }

    private fun showMessage(message: String) {
        _uiState.update { it.copy(snackbarMessage = message) }
    }
}
