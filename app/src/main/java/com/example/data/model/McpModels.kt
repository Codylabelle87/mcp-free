package com.example.data.model

import org.json.JSONObject

enum class AuthMode(val label: String) {
    OAUTH_PKCE("OAuth PKCE"),
    BEARER_TOKEN("Bearer Token"),
    NONE("Open");

    companion object {
        fun fromName(raw: String?): AuthMode =
            entries.firstOrNull { it.name == raw } ?: OAUTH_PKCE
    }
}

enum class ConnectionStatus(val label: String) {
    DISCONNECTED("Disconnected"),
    CONNECTING("Connecting"),
    CONNECTED("Connected"),
    AUTH_REQUIRED("Auth Required"),
    ERROR("Error");

    companion object {
        fun fromName(raw: String?): ConnectionStatus =
            entries.firstOrNull { it.name == raw } ?: DISCONNECTED
    }
}

data class OAuthProtectedResourceMetadata(
    val resource: String,
    val authorizationServers: List<String>,
    val scopesSupported: List<String> = emptyList(),
    val bearerMethodsSupported: List<String> = emptyList(),
)

data class OAuthAuthServerMetadata(
    val issuer: String,
    val authorizationEndpoint: String,
    val tokenEndpoint: String,
    val registrationEndpoint: String? = null,
    val revocationEndpoint: String? = null,
    val codeChallengeMethodsSupported: List<String> = emptyList(),
    val grantTypesSupported: List<String> = emptyList(),
    val tokenEndpointAuthMethodsSupported: List<String> = emptyList(),
    val scopesSupported: List<String> = emptyList(),
)

data class OAuthClientRegistration(
    val clientId: String,
    val clientSecret: String? = null,
    val redirectUri: String,
    val tokenEndpointAuthMethod: String = "none",
)

data class OAuthTokenRecord(
    val accessToken: String,
    val refreshToken: String? = null,
    val tokenType: String = "Bearer",
    val expiresAtEpochMs: Long? = null,
    val scope: String? = null,
    val updatedAtEpochMs: Long = System.currentTimeMillis(),
) {
    fun isExpired(skewMs: Long = 60_000L): Boolean {
        val exp = expiresAtEpochMs ?: return false
        return System.currentTimeMillis() + skewMs >= exp
    }

    fun maskedAccessToken(): String {
        if (accessToken.length <= 12) return "••••••••"
        return "${accessToken.take(6)}••••••${accessToken.takeLast(4)}"
    }
}

data class PendingOAuthSession(
    val serverId: String,
    val serverName: String,
    val serverUrl: String,
    val state: String,
    val codeVerifier: String,
    val redirectUri: String,
    val clientId: String,
    val clientSecret: String? = null,
    val tokenEndpoint: String,
    val resource: String? = null,
    val authorizationUrl: String,
    val createdAtEpochMs: Long = System.currentTimeMillis(),
)

data class ServerProbeResult(
    val statusCode: Int,
    val wwwAuthenticate: String? = null,
    val resourceMetadataUrl: String? = null,
    val oauthMetadata: OAuthAuthServerMetadata? = null,
    val supportsDcr: Boolean = false,
    val supportsPkceS256: Boolean = false,
    val summary: String,
    val isReachable: Boolean,
)

data class ToolProperty(
    val name: String,
    val type: String,
    val description: String,
    val required: Boolean,
    val enumValues: List<String> = emptyList(),
    val defaultValue: String? = null,
)

data class McpTool(
    val serverId: String,
    val name: String,
    val description: String,
    val inputSchemaRaw: String,
    val properties: List<ToolProperty>,
    val requiredCount: Int,
)

data class ToolContentBlock(
    val type: String,
    val text: String,
)

data class ToolCallResult(
    val toolName: String,
    val isError: Boolean,
    val blocks: List<ToolContentBlock>,
    val rawJson: String,
    val statusCode: Int,
    val durationMs: Long,
)

data class McpInitializeResult(
    val protocolVersion: String,
    val serverName: String,
    val serverVersion: String,
    val sessionId: String?,
    val rawJson: String,
)

data class ProtocolExchangeLog(
    val method: String,
    val requestBody: String,
    val responseBody: String,
    val statusCode: Int,
    val durationMs: Long,
    val isError: Boolean,
)

object JsonPrettyFormatter {
    fun format(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        return try {
            when {
                trimmed.startsWith("{") -> JSONObject(trimmed).toString(2)
                trimmed.startsWith("[") -> org.json.JSONArray(trimmed).toString(2)
                else -> trimmed
            }
        } catch (_: Exception) {
            trimmed
        }
    }
}
