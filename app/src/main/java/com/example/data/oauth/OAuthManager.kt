package com.example.data.oauth

import com.example.data.model.OAuthAuthServerMetadata
import com.example.data.model.OAuthClientRegistration
import com.example.data.model.OAuthProtectedResourceMetadata
import com.example.data.model.OAuthTokenRecord
import com.example.data.model.ProtocolExchangeLog
import com.example.data.model.ServerProbeResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

class OAuthException(message: String, val statusCode: Int = 0) : IOException(message)

class OAuthManager(
    private val httpClient: OkHttpClient = defaultHttpClient(),
) {
    companion object {
        const val DEFAULT_REDIRECT_URI = "mcpbridge://oauth/callback"
        const val CLIENT_NAME = "MCP Bridge Android"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
    }

    suspend fun probeAndDiscover(
        serverUrl: String,
        onLog: suspend (ProtocolExchangeLog) -> Unit = {},
    ): ServerProbeResult = withContext(Dispatchers.IO) {
        val parsed = serverUrl.trim().toHttpUrlOrNull()
            ?: return@withContext ServerProbeResult(
                statusCode = 0,
                summary = "Invalid URL. Must start with https:// or http://",
                isReachable = false,
            )

        val start = System.currentTimeMillis()
        val request = Request.Builder()
            .url(parsed)
            .header("Accept", "application/json, text/event-stream")
            .get()
            .build()

        val (statusCode, wwwAuth, bodyText) = try {
            httpClient.newCall(request).execute().use { resp ->
                Triple(resp.code, resp.header("WWW-Authenticate"), resp.body?.string().orEmpty())
            }
        } catch (e: Exception) {
            val dur = System.currentTimeMillis() - start
            onLog(
                ProtocolExchangeLog(
                    method = "probe",
                    requestBody = "GET $parsed",
                    responseBody = e.message ?: "Network error",
                    statusCode = 0,
                    durationMs = dur,
                    isError = true,
                )
            )
            return@withContext ServerProbeResult(
                statusCode = 0,
                summary = "Network error: ${e.message ?: "Unable to reach host"}",
                isReachable = false,
            )
        }

        val probeDuration = System.currentTimeMillis() - start
        val resourceMetaHeader = PkceHelper.extractWwwAuthParam(wwwAuth, "resource_metadata")

        onLog(
            ProtocolExchangeLog(
                method = "probe",
                requestBody = "GET $parsed",
                responseBody = buildString {
                    if (!wwwAuth.isNullOrBlank()) appendLine("WWW-Authenticate: $wwwAuth")
                    if (bodyText.isNotBlank()) append(bodyText.take(1200))
                }.ifBlank { "HTTP $statusCode" },
                statusCode = statusCode,
                durationMs = probeDuration,
                isError = statusCode >= 500,
            )
        )

        val (resourceMeta, authMeta) = try {
            discoverOAuthMetadata(parsed.toString(), resourceMetaHeader, onLog)
        } catch (_: Exception) {
            null to null
        }

        val summary = when {
            statusCode == 401 && authMeta != null -> buildString {
                append("HTTP 401 — OAuth 2.0 discovered")
                if (authMeta.registrationEndpoint != null) append(" • DCR supported")
                if (authMeta.codeChallengeMethodsSupported.contains("S256")) append(" • PKCE S256")
            }
            statusCode == 401 -> "HTTP 401 — Auth required (no OAuth metadata found; try Bearer Token)"
            statusCode in 200..299 -> "HTTP $statusCode — Endpoint reachable (no auth challenge on GET)"
            statusCode == 405 -> "HTTP 405 — Endpoint expects POST JSON-RPC" + if (authMeta != null) " • OAuth ready" else ""
            else -> "HTTP $statusCode" + if (authMeta != null) " • OAuth metadata found" else ""
        }

        ServerProbeResult(
            statusCode = statusCode,
            wwwAuthenticate = wwwAuth,
            resourceMetadataUrl = resourceMetaHeader ?: resourceMeta?.resource,
            oauthMetadata = authMeta,
            supportsDcr = authMeta?.registrationEndpoint != null,
            supportsPkceS256 = authMeta?.codeChallengeMethodsSupported?.contains("S256") == true,
            summary = summary,
            isReachable = true,
        )
    }

    suspend fun discoverOAuthMetadata(
        serverUrl: String,
        hintResourceMetadataUrl: String? = null,
        onLog: suspend (ProtocolExchangeLog) -> Unit = {},
    ): Pair<OAuthProtectedResourceMetadata?, OAuthAuthServerMetadata> = withContext(Dispatchers.IO) {
        val parsed = serverUrl.trim().toHttpUrlOrNull()
            ?: throw OAuthException("Invalid server URL: $serverUrl")

        val origin = "${parsed.scheme}://${parsed.host}" +
            if ((parsed.scheme == "https" && parsed.port == 443) || (parsed.scheme == "http" && parsed.port == 80)) ""
            else ":${parsed.port}"

        val encodedPath = parsed.encodedPath.trimEnd('/')
        val resourceCandidates = buildList {
            if (!hintResourceMetadataUrl.isNullOrBlank()) add(hintResourceMetadataUrl)
            if (encodedPath.isNotEmpty()) {
                add("$origin/.well-known/oauth-protected-resource$encodedPath")
            }
            add("$origin/.well-known/oauth-protected-resource")
        }.distinct()

        var protectedResource: OAuthProtectedResourceMetadata? = null
        for (candidate in resourceCandidates) {
            val json = fetchJsonOrNull("oauth/resource-metadata", candidate, onLog) ?: continue
            val servers = json.optJSONArray("authorization_servers")?.toStringList().orEmpty()
            if (servers.isNotEmpty()) {
                protectedResource = OAuthProtectedResourceMetadata(
                    resource = json.optString("resource", serverUrl),
                    authorizationServers = servers,
                    scopesSupported = json.optJSONArray("scopes_supported")?.toStringList().orEmpty(),
                    bearerMethodsSupported = json.optJSONArray("bearer_methods_supported")?.toStringList().orEmpty(),
                )
                break
            }
        }

        val authBaseCandidates = buildList {
            protectedResource?.authorizationServers?.forEach { base ->
                val clean = base.trimEnd('/')
                add("$clean/.well-known/oauth-authorization-server")
                add("$clean/.well-known/openid-configuration")
            }
            add("$origin/.well-known/oauth-authorization-server")
            add("$origin/.well-known/openid-configuration")
        }.distinct()

        for (candidate in authBaseCandidates) {
            val json = fetchJsonOrNull("oauth/auth-server-metadata", candidate, onLog) ?: continue
            val authEndpoint = json.optString("authorization_endpoint")
            val tokenEndpoint = json.optString("token_endpoint")
            if (authEndpoint.isNotBlank() && tokenEndpoint.isNotBlank()) {
                val meta = OAuthAuthServerMetadata(
                    issuer = json.optString("issuer", origin),
                    authorizationEndpoint = authEndpoint,
                    tokenEndpoint = tokenEndpoint,
                    registrationEndpoint = json.optString("registration_endpoint").takeIf { it.isNotBlank() },
                    revocationEndpoint = json.optString("revocation_endpoint").takeIf { it.isNotBlank() },
                    codeChallengeMethodsSupported = json.optJSONArray("code_challenge_methods_supported")?.toStringList().orEmpty(),
                    grantTypesSupported = json.optJSONArray("grant_types_supported")?.toStringList().orEmpty(),
                    tokenEndpointAuthMethodsSupported = json.optJSONArray("token_endpoint_auth_methods_supported")?.toStringList().orEmpty(),
                    scopesSupported = json.optJSONArray("scopes_supported")?.toStringList().orEmpty(),
                )
                return@withContext protectedResource to meta
            }
        }

        throw OAuthException("Could not discover OAuth 2.0 metadata for $serverUrl")
    }

    suspend fun registerClient(
        registrationEndpoint: String,
        redirectUri: String = DEFAULT_REDIRECT_URI,
        scope: String? = null,
        onLog: suspend (ProtocolExchangeLog) -> Unit = {},
    ): OAuthClientRegistration = withContext(Dispatchers.IO) {
        val payload = JSONObject().apply {
            put("client_name", CLIENT_NAME)
            put("redirect_uris", JSONArray().put(redirectUri))
            put("grant_types", JSONArray().put("authorization_code").put("refresh_token"))
            put("response_types", JSONArray().put("code"))
            put("token_endpoint_auth_method", "none")
            if (!scope.isNullOrBlank()) {
                put("scope", scope.trim())
            }
        }

        val reqBodyStr = payload.toString()
        val start = System.currentTimeMillis()
        val request = Request.Builder()
            .url(registrationEndpoint)
            .header("Accept", "application/json")
            .post(reqBodyStr.toRequestBody(JSON_MEDIA_TYPE))
            .build()

        val (code, respBody) = try {
            httpClient.newCall(request).execute().use { resp ->
                resp.code to resp.body?.string().orEmpty()
            }
        } catch (e: Exception) {
            onLog(
                ProtocolExchangeLog(
                    method = "oauth/register",
                    requestBody = reqBodyStr,
                    responseBody = e.message ?: "Network error",
                    statusCode = 0,
                    durationMs = System.currentTimeMillis() - start,
                    isError = true,
                )
            )
            throw OAuthException("Dynamic Client Registration failed: ${e.message}")
        }

        val duration = System.currentTimeMillis() - start
        val isError = code !in 200..299
        onLog(
            ProtocolExchangeLog(
                method = "oauth/register",
                requestBody = reqBodyStr,
                responseBody = respBody,
                statusCode = code,
                durationMs = duration,
                isError = isError,
            )
        )

        if (isError) {
            throw OAuthException("Client registration failed (HTTP $code): ${extractErrorMessage(respBody)}", code)
        }

        val json = JSONObject(respBody)
        val clientId = json.optString("client_id")
        if (clientId.isBlank()) {
            throw OAuthException("Registration response missing client_id", code)
        }
        OAuthClientRegistration(
            clientId = clientId,
            clientSecret = json.optString("client_secret").takeIf { it.isNotBlank() },
            redirectUri = redirectUri,
            tokenEndpointAuthMethod = json.optString("token_endpoint_auth_method", "none"),
        )
    }

    fun buildAuthorizationUrl(
        authorizationEndpoint: String,
        clientId: String,
        redirectUri: String,
        state: String,
        codeChallenge: String,
        scope: String? = null,
        resource: String? = null,
    ): String {
        val base = authorizationEndpoint.toHttpUrlOrNull()
            ?: throw OAuthException("Invalid authorization endpoint: $authorizationEndpoint")
        return base.newBuilder().apply {
            addQueryParameter("response_type", "code")
            addQueryParameter("client_id", clientId)
            addQueryParameter("redirect_uri", redirectUri)
            addQueryParameter("state", state)
            addQueryParameter("code_challenge", codeChallenge)
            addQueryParameter("code_challenge_method", "S256")
            if (!scope.isNullOrBlank()) {
                addQueryParameter("scope", scope.trim())
            }
            if (!resource.isNullOrBlank()) {
                addQueryParameter("resource", resource.trim())
            }
        }.build().toString()
    }

    suspend fun exchangeCodeForToken(
        tokenEndpoint: String,
        code: String,
        redirectUri: String,
        clientId: String,
        codeVerifier: String,
        clientSecret: String? = null,
        resource: String? = null,
        onLog: suspend (ProtocolExchangeLog) -> Unit = {},
    ): OAuthTokenRecord = withContext(Dispatchers.IO) {
        val form = FormBody.Builder()
            .add("grant_type", "authorization_code")
            .add("code", code)
            .add("redirect_uri", redirectUri)
            .add("client_id", clientId)
            .add("code_verifier", codeVerifier)
            .apply {
                if (!clientSecret.isNullOrBlank()) add("client_secret", clientSecret)
                if (!resource.isNullOrBlank()) add("resource", resource)
            }
            .build()

        val logRequest = "grant_type=authorization_code&client_id=$clientId&redirect_uri=$redirectUri&code=[REDACTED]&code_verifier=[REDACTED]"
        executeTokenRequest(tokenEndpoint, form, logRequest, "oauth/token", onLog)
    }

    suspend fun refreshAccessToken(
        tokenEndpoint: String,
        refreshToken: String,
        clientId: String,
        clientSecret: String? = null,
        resource: String? = null,
        onLog: suspend (ProtocolExchangeLog) -> Unit = {},
    ): OAuthTokenRecord = withContext(Dispatchers.IO) {
        val form = FormBody.Builder()
            .add("grant_type", "refresh_token")
            .add("refresh_token", refreshToken)
            .add("client_id", clientId)
            .apply {
                if (!clientSecret.isNullOrBlank()) add("client_secret", clientSecret)
                if (!resource.isNullOrBlank()) add("resource", resource)
            }
            .build()

        val logRequest = "grant_type=refresh_token&client_id=$clientId&refresh_token=[REDACTED]"
        executeTokenRequest(tokenEndpoint, form, logRequest, "oauth/refresh", onLog)
    }

    private suspend fun executeTokenRequest(
        tokenEndpoint: String,
        form: FormBody,
        redactedRequestLog: String,
        methodLabel: String,
        onLog: suspend (ProtocolExchangeLog) -> Unit,
    ): OAuthTokenRecord {
        val start = System.currentTimeMillis()
        val request = Request.Builder()
            .url(tokenEndpoint)
            .header("Accept", "application/json")
            .post(form)
            .build()

        val (statusCode, respBody) = try {
            httpClient.newCall(request).execute().use { resp ->
                resp.code to resp.body?.string().orEmpty()
            }
        } catch (e: Exception) {
            onLog(
                ProtocolExchangeLog(
                    method = methodLabel,
                    requestBody = redactedRequestLog,
                    responseBody = e.message ?: "Network error",
                    statusCode = 0,
                    durationMs = System.currentTimeMillis() - start,
                    isError = true,
                )
            )
            throw OAuthException("Token request failed: ${e.message}")
        }

        val duration = System.currentTimeMillis() - start
        val isError = statusCode !in 200..299
        val sanitizedResp = if (isError) respBody else redactTokenResponse(respBody)
        onLog(
            ProtocolExchangeLog(
                method = methodLabel,
                requestBody = redactedRequestLog,
                responseBody = sanitizedResp,
                statusCode = statusCode,
                durationMs = duration,
                isError = isError,
            )
        )

        if (isError) {
            throw OAuthException("Token error (HTTP $statusCode): ${extractErrorMessage(respBody)}", statusCode)
        }

        val json = JSONObject(respBody)
        val accessToken = json.optString("access_token")
        if (accessToken.isBlank()) {
            throw OAuthException("Token response missing access_token", statusCode)
        }
        val expiresInSec = if (json.has("expires_in")) json.optLong("expires_in", -1L) else -1L
        return OAuthTokenRecord(
            accessToken = accessToken,
            refreshToken = json.optString("refresh_token").takeIf { it.isNotBlank() },
            tokenType = json.optString("token_type", "Bearer"),
            expiresAtEpochMs = if (expiresInSec > 0) System.currentTimeMillis() + (expiresInSec * 1000L) else null,
            scope = json.optString("scope").takeIf { it.isNotBlank() },
        )
    }

    private suspend fun fetchJsonOrNull(
        methodLabel: String,
        url: String,
        onLog: suspend (ProtocolExchangeLog) -> Unit,
    ): JSONObject? {
        val start = System.currentTimeMillis()
        val request = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .get()
            .build()

        return try {
            httpClient.newCall(request).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                val ok = resp.isSuccessful && body.trimStart().startsWith("{")
                onLog(
                    ProtocolExchangeLog(
                        method = methodLabel,
                        requestBody = "GET $url",
                        responseBody = if (body.isNotBlank()) body.take(2000) else "HTTP ${resp.code}",
                        statusCode = resp.code,
                        durationMs = System.currentTimeMillis() - start,
                        isError = !ok && resp.code != 404,
                    )
                )
                if (ok) JSONObject(body) else null
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun extractErrorMessage(body: String): String {
        return try {
            val json = JSONObject(body)
            val err = json.optString("error")
            val desc = json.optString("error_description")
            listOf(err, desc).filter { it.isNotBlank() }.joinToString(": ").ifBlank { body.take(180) }
        } catch (_: Exception) {
            body.take(180).ifBlank { "Unknown error" }
        }
    }

    private fun redactTokenResponse(body: String): String {
        return try {
            val json = JSONObject(body)
            if (json.has("access_token")) json.put("access_token", "[STORED_IN_KEYSTORE]")
            if (json.has("refresh_token")) json.put("refresh_token", "[STORED_IN_KEYSTORE]")
            json.toString(2)
        } catch (_: Exception) {
            "[TOKEN RESPONSE REDACTED]"
        }
    }

    private fun JSONArray.toStringList(): List<String> = buildList {
        for (i in 0 until length()) {
            optString(i).takeIf { it.isNotBlank() }?.let(::add)
        }
    }
}
