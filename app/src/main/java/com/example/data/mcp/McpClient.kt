package com.example.data.mcp

import com.example.data.model.JsonPrettyFormatter
import com.example.data.model.McpInitializeResult
import com.example.data.model.McpTool
import com.example.data.model.ProtocolExchangeLog
import com.example.data.model.ToolCallResult
import com.example.data.model.ToolContentBlock
import com.example.data.model.ToolProperty
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

class McpAuthException(
    message: String,
    val wwwAuthenticate: String? = null,
) : IOException(message)

class McpRpcException(
    message: String,
    val statusCode: Int = 0,
    val rpcCode: Int? = null,
) : IOException(message)

class McpClient(
    private val httpClient: OkHttpClient = defaultHttpClient(),
) {
    private val requestIdCounter = AtomicLong(1L)

    companion object {
        const val MCP_PROTOCOL_VERSION = "2025-03-26"
        const val CLIENT_NAME = "MCP Bridge Android"
        const val CLIENT_VERSION = "1.0.0"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()

        /**
         * Extracts the JSON-RPC payload from either a standard JSON response body
         * or a Streamable HTTP text/event-stream (SSE) body.
         */
        fun extractJsonRpcPayload(rawBody: String, contentType: String?, expectedId: Long? = null): String {
            val trimmed = rawBody.trim()
            if (trimmed.isEmpty()) return ""
            val isSse = contentType?.contains("text/event-stream", ignoreCase = true) == true ||
                trimmed.startsWith("event:") ||
                trimmed.startsWith("data:")
            if (!isSse) return trimmed

            val dataEvents = mutableListOf<String>()
            val currentDataLines = mutableListOf<String>()

            fun flushEvent() {
                if (currentDataLines.isNotEmpty()) {
                    val joined = currentDataLines.joinToString("\n").trim()
                    if (joined.startsWith("{") || joined.startsWith("[")) {
                        dataEvents.add(joined)
                    }
                    currentDataLines.clear()
                }
            }

            trimmed.lineSequence().forEach { line ->
                when {
                    line.isBlank() -> flushEvent()
                    line.startsWith("data:") -> currentDataLines.add(line.removePrefix("data:").trimStart())
                }
            }
            flushEvent()

            if (dataEvents.isEmpty()) return trimmed

            if (expectedId != null) {
                dataEvents.firstOrNull { eventJson ->
                    try {
                        val obj = JSONObject(eventJson)
                        obj.has("id") && obj.optLong("id", -1L) == expectedId
                    } catch (_: Exception) {
                        false
                    }
                }?.let { return it }
            }

            return dataEvents.lastOrNull { eventJson ->
                try {
                    val obj = JSONObject(eventJson)
                    obj.has("result") || obj.has("error")
                } catch (_: Exception) {
                    false
                }
            } ?: dataEvents.last()
        }

        fun parseToolSchemaProperties(inputSchema: JSONObject?): List<ToolProperty> {
            if (inputSchema == null) return emptyList()
            val requiredSet = mutableSetOf<String>()
            inputSchema.optJSONArray("required")?.let { reqArr ->
                for (i in 0 until reqArr.length()) {
                    reqArr.optString(i).takeIf { it.isNotBlank() }?.let(requiredSet::add)
                }
            }

            val propsObj = inputSchema.optJSONObject("properties") ?: return emptyList()
            val result = mutableListOf<ToolProperty>()
            val keys = propsObj.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val prop = propsObj.optJSONObject(key) ?: continue
                val type = when {
                    prop.has("type") && prop.opt("type") is String -> prop.optString("type", "string")
                    prop.optJSONArray("type") != null -> {
                        val arr = prop.optJSONArray("type")!!
                        (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { s -> s != "null" && s.isNotBlank() } }
                            .firstOrNull() ?: "string"
                    }
                    prop.has("properties") -> "object"
                    prop.has("items") -> "array"
                    else -> "string"
                }
                val enums = buildList {
                    prop.optJSONArray("enum")?.let { arr ->
                        for (i in 0 until arr.length()) {
                            arr.optString(i).takeIf { it.isNotBlank() }?.let(::add)
                        }
                    }
                }
                val defaultVal = if (prop.has("default") && !prop.isNull("default")) {
                    prop.opt("default")?.toString()
                } else {
                    null
                }
                result.add(
                    ToolProperty(
                        name = key,
                        type = type,
                        description = prop.optString("description", ""),
                        required = requiredSet.contains(key),
                        enumValues = enums,
                        defaultValue = defaultVal,
                    )
                )
            }
            return result.sortedWith(compareByDescending<ToolProperty> { it.required }.thenBy { it.name })
        }
    }

    suspend fun initialize(
        serverUrl: String,
        bearerToken: String?,
        onLog: suspend (ProtocolExchangeLog) -> Unit = {},
    ): McpInitializeResult = withContext(Dispatchers.IO) {
        val params = JSONObject().apply {
            put("protocolVersion", MCP_PROTOCOL_VERSION)
            put("capabilities", JSONObject())
            put(
                "clientInfo",
                JSONObject().apply {
                    put("name", CLIENT_NAME)
                    put("version", CLIENT_VERSION)
                }
            )
        }
        val response = executeRpc(
            serverUrl = serverUrl,
            method = "initialize",
            params = params,
            bearerToken = bearerToken,
            sessionId = null,
            onLog = onLog,
        )

        val result = response.json.optJSONObject("result")
            ?: throw McpRpcException("Missing result in initialize response", response.statusCode)
        val serverInfo = result.optJSONObject("serverInfo")
        val initResult = McpInitializeResult(
            protocolVersion = result.optString("protocolVersion", MCP_PROTOCOL_VERSION),
            serverName = serverInfo?.optString("name").orEmpty().ifBlank { "MCP Server" },
            serverVersion = serverInfo?.optString("version").orEmpty(),
            sessionId = response.sessionId,
            rawJson = response.rawJson,
        )

        // Best-effort initialized notification required by MCP spec
        try {
            sendNotification(
                serverUrl = serverUrl,
                method = "notifications/initialized",
                bearerToken = bearerToken,
                sessionId = initResult.sessionId,
                onLog = onLog,
            )
        } catch (_: Exception) {
            // Some stateless servers return 202/204/404 for notifications; ignore
        }

        initResult
    }

    suspend fun listTools(
        serverId: String,
        serverUrl: String,
        bearerToken: String?,
        sessionId: String?,
        onLog: suspend (ProtocolExchangeLog) -> Unit = {},
    ): List<McpTool> = withContext(Dispatchers.IO) {
        val allTools = mutableListOf<McpTool>()
        var cursor: String? = null
        var pages = 0

        do {
            val params = JSONObject().apply {
                if (!cursor.isNullOrBlank()) put("cursor", cursor)
            }
            val response = executeRpc(
                serverUrl = serverUrl,
                method = "tools/list",
                params = params,
                bearerToken = bearerToken,
                sessionId = sessionId,
                onLog = onLog,
            )
            val result = response.json.optJSONObject("result")
                ?: throw McpRpcException("Missing result in tools/list response", response.statusCode)
            val toolsArray = result.optJSONArray("tools") ?: JSONArray()
            for (i in 0 until toolsArray.length()) {
                val item = toolsArray.optJSONObject(i) ?: continue
                val name = item.optString("name")
                if (name.isBlank()) continue
                val schema = item.optJSONObject("inputSchema")
                val props = parseToolSchemaProperties(schema)
                allTools.add(
                    McpTool(
                        serverId = serverId,
                        name = name,
                        description = item.optString("description", "").trim(),
                        inputSchemaRaw = schema?.toString(2) ?: "{}",
                        properties = props,
                        requiredCount = props.count { it.required },
                    )
                )
            }
            cursor = result.optString("nextCursor").takeIf { it.isNotBlank() }
            pages++
        } while (cursor != null && pages < 10)

        allTools.sortedBy { it.name }
    }

    suspend fun callTool(
        serverUrl: String,
        bearerToken: String?,
        sessionId: String?,
        toolName: String,
        argumentsJson: JSONObject,
        onLog: suspend (ProtocolExchangeLog) -> Unit = {},
    ): ToolCallResult = withContext(Dispatchers.IO) {
        val params = JSONObject().apply {
            put("name", toolName)
            put("arguments", argumentsJson)
        }
        val response = executeRpc(
            serverUrl = serverUrl,
            method = "tools/call",
            params = params,
            bearerToken = bearerToken,
            sessionId = sessionId,
            onLog = onLog,
        )

        val result = response.json.optJSONObject("result")
        val isError = result?.optBoolean("isError", false) ?: response.json.has("error")
        val blocks = buildList {
            val contentArr = result?.optJSONArray("content")
            if (contentArr != null && contentArr.length() > 0) {
                for (i in 0 until contentArr.length()) {
                    val block = contentArr.optJSONObject(i) ?: continue
                    val type = block.optString("type", "text")
                    val text = when (type) {
                        "text" -> block.optString("text", block.toString(2))
                        "resource" -> block.optJSONObject("resource")?.toString(2) ?: block.toString(2)
                        else -> block.toString(2)
                    }
                    add(ToolContentBlock(type = type, text = text))
                }
            } else if (result?.has("structuredContent") == true) {
                add(ToolContentBlock(type = "json", text = result.opt("structuredContent")?.toString().orEmpty()))
            }
        }

        ToolCallResult(
            toolName = toolName,
            isError = isError,
            blocks = blocks,
            rawJson = JsonPrettyFormatter.format(response.rawJson),
            statusCode = response.statusCode,
            durationMs = response.durationMs,
        )
    }

    private data class RpcResponse(
        val json: JSONObject,
        val rawJson: String,
        val statusCode: Int,
        val durationMs: Long,
        val sessionId: String?,
    )

    private suspend fun executeRpc(
        serverUrl: String,
        method: String,
        params: JSONObject,
        bearerToken: String?,
        sessionId: String?,
        onLog: suspend (ProtocolExchangeLog) -> Unit,
    ): RpcResponse {
        val id = requestIdCounter.getAndIncrement()
        val payload = JSONObject().apply {
            put("jsonrpc", "2.0")
            put("id", id)
            put("method", method)
            put("params", params)
        }
        val reqStr = payload.toString()
        val start = System.currentTimeMillis()

        val request = Request.Builder()
            .url(serverUrl)
            .header("Accept", "application/json, text/event-stream")
            .header("Content-Type", "application/json")
            .apply {
                if (!bearerToken.isNullOrBlank()) header("Authorization", "Bearer $bearerToken")
                if (!sessionId.isNullOrBlank()) header("Mcp-Session-Id", sessionId)
            }
            .post(reqStr.toRequestBody(JSON_MEDIA_TYPE))
            .build()

        val (code, contentType, respSessionId, wwwAuth, rawBody) = try {
            httpClient.newCall(request).execute().use { resp ->
                HttpCallResult(
                    code = resp.code,
                    contentType = resp.header("Content-Type"),
                    sessionId = resp.header("Mcp-Session-Id"),
                    wwwAuth = resp.header("WWW-Authenticate"),
                    body = resp.body?.string().orEmpty(),
                )
            }
        } catch (e: Exception) {
            val dur = System.currentTimeMillis() - start
            onLog(
                ProtocolExchangeLog(
                    method = method,
                    requestBody = JsonPrettyFormatter.format(reqStr),
                    responseBody = e.message ?: "Network error",
                    statusCode = 0,
                    durationMs = dur,
                    isError = true,
                )
            )
            throw McpRpcException("Network error calling $method: ${e.message}")
        }

        val dur = System.currentTimeMillis() - start
        val extracted = extractJsonRpcPayload(rawBody, contentType, id)

        if (code == 401) {
            val desc = PkceHelperSafe.extractErrorDescription(wwwAuth, rawBody)
            onLog(
                ProtocolExchangeLog(
                    method = method,
                    requestBody = JsonPrettyFormatter.format(reqStr),
                    responseBody = buildString {
                        if (!wwwAuth.isNullOrBlank()) appendLine("WWW-Authenticate: $wwwAuth")
                        if (rawBody.isNotBlank()) append(rawBody)
                    }.ifBlank { "HTTP 401 Unauthorized" },
                    statusCode = code,
                    durationMs = dur,
                    isError = true,
                )
            )
            throw McpAuthException(desc, wwwAuth)
        }

        if (code !in 200..299) {
            onLog(
                ProtocolExchangeLog(
                    method = method,
                    requestBody = JsonPrettyFormatter.format(reqStr),
                    responseBody = rawBody.ifBlank { "HTTP $code" },
                    statusCode = code,
                    durationMs = dur,
                    isError = true,
                )
            )
            throw McpRpcException("HTTP $code calling $method: ${rawBody.take(200)}", code)
        }

        val json = try {
            JSONObject(extracted)
        } catch (e: Exception) {
            onLog(
                ProtocolExchangeLog(
                    method = method,
                    requestBody = JsonPrettyFormatter.format(reqStr),
                    responseBody = rawBody.ifBlank { "Empty response" },
                    statusCode = code,
                    durationMs = dur,
                    isError = true,
                )
            )
            throw McpRpcException("Invalid JSON-RPC response from $method: ${e.message}", code)
        }

        val rpcError = json.optJSONObject("error")
        val isRpcError = rpcError != null
        onLog(
            ProtocolExchangeLog(
                method = method,
                requestBody = JsonPrettyFormatter.format(reqStr),
                responseBody = JsonPrettyFormatter.format(extracted),
                statusCode = code,
                durationMs = dur,
                isError = isRpcError,
            )
        )

        if (rpcError != null) {
            throw McpRpcException(
                message = rpcError.optString("message", "RPC Error"),
                statusCode = code,
                rpcCode = rpcError.optInt("code"),
            )
        }

        return RpcResponse(
            json = json,
            rawJson = extracted,
            statusCode = code,
            durationMs = dur,
            sessionId = respSessionId ?: sessionId,
        )
    }

    private suspend fun sendNotification(
        serverUrl: String,
        method: String,
        bearerToken: String?,
        sessionId: String?,
        onLog: suspend (ProtocolExchangeLog) -> Unit,
    ) {
        val payload = JSONObject().apply {
            put("jsonrpc", "2.0")
            put("method", method)
        }
        val reqStr = payload.toString()
        val start = System.currentTimeMillis()
        val request = Request.Builder()
            .url(serverUrl)
            .header("Accept", "application/json, text/event-stream")
            .header("Content-Type", "application/json")
            .apply {
                if (!bearerToken.isNullOrBlank()) header("Authorization", "Bearer $bearerToken")
                if (!sessionId.isNullOrBlank()) header("Mcp-Session-Id", sessionId)
            }
            .post(reqStr.toRequestBody(JSON_MEDIA_TYPE))
            .build()

        httpClient.newCall(request).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            onLog(
                ProtocolExchangeLog(
                    method = method,
                    requestBody = JsonPrettyFormatter.format(reqStr),
                    responseBody = body.ifBlank { "HTTP ${resp.code}" },
                    statusCode = resp.code,
                    durationMs = System.currentTimeMillis() - start,
                    isError = resp.code >= 400 && resp.code != 404 && resp.code != 405,
                )
            )
        }
    }

    private data class HttpCallResult(
        val code: Int,
        val contentType: String?,
        val sessionId: String?,
        val wwwAuth: String?,
        val body: String,
    )

    private object PkceHelperSafe {
        fun extractErrorDescription(wwwAuth: String?, body: String): String {
            try {
                val json = JSONObject(body)
                val desc = json.optString("error_description")
                if (desc.isNotBlank()) return desc
                val err = json.optString("error")
                if (err.isNotBlank()) return err
            } catch (_: Exception) {
                // ignore
            }
            val headerDesc = com.example.data.oauth.PkceHelper.extractWwwAuthParam(wwwAuth, "error_description")
            if (!headerDesc.isNullOrBlank()) return headerDesc
            return "Authentication required (HTTP 401)"
        }
    }
}
