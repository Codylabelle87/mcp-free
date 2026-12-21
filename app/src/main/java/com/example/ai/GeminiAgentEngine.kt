package com.example.ai

import android.util.Log
import com.example.data.model.McpTool
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.Content
import com.google.firebase.ai.type.FunctionCallPart
import com.google.firebase.ai.type.FunctionDeclaration
import com.google.firebase.ai.type.FunctionResponsePart
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.Tool
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import org.json.JSONArray
import org.json.JSONObject

private const val TAG = "GeminiAgentEngine"
private const val PRIMARY_MODEL = "gemini-4-hydrogen"
private const val FALLBACK_MODEL = "gemini-3.5-flash-lite"
private const val PRIMARY_TIMEOUT_MS = 25_000L
private const val FALLBACK_TIMEOUT_MS = 35_000L

private val TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:429|503|504)\\b")
private val NON_TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:400|401|403)\\b")
private val TRANSIENT_SERVER_ERROR_PHRASES = listOf(
    "unavailable",
    "overloaded",
    "high demand",
    "resource exhausted",
    "resource_exhausted",
    "quota",
    "rate limit",
    "too many requests",
    "deadline exceeded",
)

enum class AgentRole(val label: String, val directive: String) {
    CO_PILOT(
        label = "Co-Pilot",
        directive = "Collaborate directly with the user. Explain plans briefly, chain MCP and device tools to get real data and complete tasks, and clearly report results.",
    ),
    PLANNER(
        label = "Planner",
        directive = "Act as an architectural planner. Inspect available state with read-only tools first, outline a concrete step-by-step plan, and only invoke write actions when explicitly requested.",
    ),
    OPERATOR(
        label = "Operator",
        directive = "Act as a terse, high-signal operator. Go straight to the most direct tool calls, summarize outputs crisply, and highlight any errors or next steps.",
    ),
}

data class BoundMcpTool(
    val functionName: String,
    val serverName: String,
    val tool: McpTool,
)

data class AgentStepOutput(
    val text: String,
    val functionCalls: List<FunctionCallPart>,
    val modelContent: Content?,
    val usedModel: String,
)

data class AgentToolBundle(
    val tools: List<Tool>,
    val mcpLookup: Map<String, BoundMcpTool>,
)

object GeminiAgentEngine {

    fun buildToolBundle(
        mcpTools: List<Pair<String, McpTool>>,
    ): AgentToolBundle {
        val declarations = mutableListOf<FunctionDeclaration>()
        val lookup = mutableMapOf<String, BoundMcpTool>()
        val usedNames = mutableSetOf<String>()

        // Built-in Play Creator Program compliant Android device tools
        DeviceActions.toolSpecs.forEach { spec ->
            usedNames.add(spec.name)
            declarations.add(buildDeviceDeclaration(spec))
        }

        // Dynamic function declarations from connected MCP servers
        mcpTools.take(40).forEachIndexed { idx, (serverName, tool) ->
            val fnName = sanitizeFunctionName("mcp_${tool.name}", idx, usedNames)
            usedNames.add(fnName)
            lookup[fnName] = BoundMcpTool(
                functionName = fnName,
                serverName = serverName,
                tool = tool,
            )
            declarations.add(buildMcpDeclaration(fnName, serverName, tool))
        }

        return AgentToolBundle(
            tools = if (declarations.isEmpty()) emptyList() else listOf(Tool.functionDeclarations(declarations)),
            mcpLookup = lookup,
        )
    }

    private fun buildDeviceDeclaration(spec: DeviceToolSpec): FunctionDeclaration {
        val params = mutableMapOf<String, Schema>()
        when (spec.name) {
            "device_list_apps" -> params["query"] = Schema.string(description = "Optional substring filter by app name or package name")
            "device_open_app" -> {
                params["app_name"] = Schema.string(description = "Display name of the app to launch (e.g., Chrome, Spotify, Calendar)")
                params["package_name"] = Schema.string(description = "Exact Android package name if known")
                params["uri"] = Schema.string(description = "Optional deep-link URI to pass to the app")
            }
            "device_open_url" -> {
                params["url"] = Schema.string(description = "Full http:// or https:// URL to open")
                params["package_name"] = Schema.string(description = "Optional target browser/app package name")
            }
            "device_open_settings" -> {
                params["screen"] = Schema.enumeration(
                    values = listOf(
                        "general", "wifi", "bluetooth", "display", "sound", "battery",
                        "apps", "app_details", "network", "location", "security",
                        "storage", "notifications", "date", "airplane", "accessibility", "developer",
                    ),
                    description = "Android settings screen to open",
                )
                params["package_name"] = Schema.string(description = "Optional package name for app_details or notifications")
            }
            "device_set_alarm" -> {
                params["hour"] = Schema.integer(description = "Hour in 24-hour format (0-23)")
                params["minute"] = Schema.integer(description = "Minute (0-59)")
                params["label"] = Schema.string(description = "Optional alarm label")
                params["days"] = Schema.array(Schema.string(), description = "Optional weekdays (sun, mon, tue, wed, thu, fri, sat)")
                params["skip_ui"] = Schema.boolean(description = "Set true to skip opening the Clock UI")
            }
            "device_set_timer" -> {
                params["seconds"] = Schema.integer(description = "Timer duration in seconds (1-86400)")
                params["label"] = Schema.string(description = "Optional timer label")
                params["skip_ui"] = Schema.boolean(description = "Set true to skip opening the Clock UI")
            }
            "device_create_calendar_event" -> {
                params["title"] = Schema.string(description = "Event title")
                params["start_iso"] = Schema.string(description = "Optional start time (YYYY-MM-DDTHH:mm or YYYY-MM-DD)")
                params["end_iso"] = Schema.string(description = "Optional end time (YYYY-MM-DDTHH:mm)")
                params["location"] = Schema.string(description = "Optional event location")
                params["description"] = Schema.string(description = "Optional event notes")
                params["all_day"] = Schema.boolean(description = "Whether the event is all day")
            }
            "device_compose_sms" -> {
                params["phone_number"] = Schema.string(description = "Recipient phone number")
                params["message"] = Schema.string(description = "SMS message body")
            }
            "device_dial_number" -> params["phone_number"] = Schema.string(description = "Phone number to pre-fill in the dialer")
            "device_open_maps" -> {
                params["query"] = Schema.string(description = "Place name, address, or search term")
                params["navigate"] = Schema.boolean(description = "Set true to start turn-by-turn navigation")
            }
            "device_web_search" -> params["query"] = Schema.string(description = "Web search query")
            "device_open_media_search" -> {
                params["query"] = Schema.string(description = "Song, artist, video, or playlist query")
                params["package_name"] = Schema.string(description = "Optional media app package name")
            }
            "device_open_camera" -> params["mode"] = Schema.enumeration(
                values = listOf("photo", "video"),
                description = "Camera capture mode",
            )
            "device_control_volume" -> {
                params["stream"] = Schema.enumeration(
                    values = listOf("music", "ring", "alarm", "notification"),
                    description = "Audio stream to inspect or modify",
                )
                params["percent"] = Schema.integer(description = "Target volume percentage (0-100)")
                params["adjust"] = Schema.enumeration(
                    values = listOf("up", "down", "mute", "unmute"),
                    description = "Relative volume adjustment",
                )
            }
            "device_discover_controllable_apps" -> {
                params["capability"] = Schema.enumeration(
                    values = AppCapability.entries.map { it.name },
                    description = "Optional capability contract filter",
                )
                params["query"] = Schema.string(description = "Optional substring filter by app name or package")
                params["only_rich_apps"] = Schema.boolean(description = "Set true to exclude launch-only apps and return only apps accepting action intents")
            }
            "device_inspect_app_contracts" -> {
                params["app_name"] = Schema.string(description = "App display name to inspect")
                params["package_name"] = Schema.string(description = "Exact Android package name to inspect")
            }
            "device_create_note" -> {
                params["title"] = Schema.string(description = "Optional note title")
                params["text"] = Schema.string(description = "Note body text")
                params["package_name"] = Schema.string(description = "Optional target note app package name")
            }
            "device_process_text" -> {
                params["text"] = Schema.string(description = "Text to hand off to a PROCESS_TEXT app handler")
                params["package_name"] = Schema.string(description = "Optional target app package name")
            }
            "device_share_text" -> {
                params["text"] = Schema.string(description = "Text payload to share or send to an app")
                params["title"] = Schema.string(description = "Optional share sheet title")
                params["package_name"] = Schema.string(description = "Optional target app package name supporting SHARE_TEXT")
            }
            "device_copy_clipboard" -> {
                params["text"] = Schema.string(description = "Text to copy into the Android clipboard")
                params["label"] = Schema.string(description = "Optional clipboard label")
            }
            "device_compose_email" -> {
                params["to"] = Schema.string(description = "Recipient email address")
                params["subject"] = Schema.string(description = "Email subject")
                params["body"] = Schema.string(description = "Email body text")
            }
        }
        val optional = params.keys.filterNot { spec.requiredParams.contains(it) }
        return FunctionDeclaration(
            name = spec.name,
            description = spec.description,
            parameters = params,
            optionalParameters = optional,
        )
    }

    private fun buildMcpDeclaration(
        functionName: String,
        serverName: String,
        tool: McpTool,
    ): FunctionDeclaration {
        val params = mutableMapOf<String, Schema>()
        val optional = mutableListOf<String>()
        tool.properties.forEach { prop ->
            val desc = prop.description.ifBlank { "${prop.name} (${prop.type})" }
            val schema = when {
                prop.enumValues.isNotEmpty() -> Schema.enumeration(prop.enumValues, desc)
                prop.type == "integer" -> Schema.integer(desc)
                prop.type == "number" -> Schema.double(desc)
                prop.type == "boolean" -> Schema.boolean(desc)
                prop.type == "array" -> Schema.array(Schema.string(), desc)
                else -> Schema.string(
                    description = if (prop.type == "object") "$desc (JSON string)" else desc
                )
            }
            params[prop.name] = schema
            if (!prop.required) optional.add(prop.name)
        }
        val description = "[MCP server: $serverName, tool: ${tool.name}] ${tool.description}".take(400)
        return FunctionDeclaration(
            name = functionName,
            description = description,
            parameters = params,
            optionalParameters = optional,
        )
    }

    private fun sanitizeFunctionName(raw: String, index: Int, used: Set<String>): String {
        val cleaned = raw.lowercase()
            .replace(Regex("[^a-z0-9_]+"), "_")
            .trim('_')
            .ifBlank { "tool_$index" }
        var candidate = cleaned.take(58)
        if (!candidate.first().isLetter() && candidate.first() != '_') {
            candidate = "t_$candidate".take(58)
        }
        var suffix = 1
        while (used.contains(candidate)) {
            candidate = "${cleaned.take(52)}_$suffix"
            suffix++
        }
        return candidate
    }

    suspend fun generateTurn(
        history: List<Content>,
        role: AgentRole,
        connectedServerSummaries: List<String>,
        toolBundle: AgentToolBundle,
        onStreamText: (String) -> Unit,
    ): AgentStepOutput {
        val systemText = buildSystemInstruction(role, connectedServerSummaries)

        return runWithFallback(
            systemText = systemText,
            tools = toolBundle.tools,
        ) { model, modelName ->
            val response = if (history.isEmpty()) {
                throw IllegalArgumentException("Agent history cannot be empty.")
            } else {
                val collectedText = StringBuilder()
                val collectedCalls = mutableListOf<FunctionCallPart>()
                var lastContent: Content? = null

                model.generateContentStream(history).collect { chunk ->
                    val delta = chunk.text
                    if (!delta.isNullOrEmpty()) {
                        collectedText.append(delta)
                        onStreamText(collectedText.toString())
                    }
                    val calls = chunk.functionCalls
                    if (calls.isNotEmpty()) {
                        collectedCalls.addAll(calls)
                    }
                    chunk.candidates.firstOrNull()?.content?.let { c ->
                        lastContent = c
                    }
                }

                // Reconstruct a single model Content with all parts if streaming split text and function calls
                val finalModelContent = when {
                    collectedCalls.isNotEmpty() -> content("model") {
                        if (collectedText.isNotEmpty()) text(collectedText.toString())
                        collectedCalls.forEach { part(it) }
                    }
                    lastContent != null -> lastContent
                    collectedText.isNotEmpty() -> content("model") { text(collectedText.toString()) }
                    else -> null
                }

                AgentStepOutput(
                    text = collectedText.toString(),
                    functionCalls = collectedCalls,
                    modelContent = finalModelContent,
                    usedModel = modelName,
                )
            }
            response
        }
    }

    fun buildFunctionResponseContent(
        functionName: String,
        resultJson: JSONObject,
    ): Content = content("function") {
        part(FunctionResponsePart(functionName, resultJson.toKotlinxJsonObject()))
    }

    fun functionCallArgsToOrgJson(args: Map<String, JsonElement>): JSONObject {
        val obj = JSONObject()
        args.forEach { (k, v) ->
            obj.put(k, v.toOrgValue())
        }
        return obj
    }

    private fun buildSystemInstruction(role: AgentRole, connectedServerSummaries: List<String>): String =
        buildString {
            appendLine("You are the MCP Bridge Agent running natively inside an Android developer console.")
            appendLine("Role: ${role.label}. ${role.directive}")
            appendLine("Available capabilities:")
            appendLine("1. Built-in Android device tools (Play Creator Program compliant, no AccessibilityService or privileged permissions): ${DeviceActions.toolSpecs.joinToString { it.name }}.")
            appendLine("When asked to find every app you can control without Accessibility, call device_discover_controllable_apps (optionally with only_rich_apps=true or a capability filter) and present a crisp breakdown by contract.")
            appendLine("When asked to open or hand off text/notes to an app, call device_open_app, device_create_note, device_process_text, or device_share_text with package_name when known; inspect first with device_inspect_app_contracts if unsure.")
            appendLine("2. Remote MCP server tools connected via OAuth 2.0 PKCE or Bearer token.")
            appendLine("If asked to tap buttons inside arbitrary third-party app UIs or read other apps' screens, state clearly that Android Accessibility UI automation is disabled for Google Play Creator Program compliance, and use the closest available app-launch, deep-link, Intent, or MCP tool instead.")
            if (connectedServerSummaries.isEmpty()) {
                appendLine("Connected MCP servers: none currently connected. Tell the user they can connect Webflow Beta MCP or a custom server in the Servers tab.")
            } else {
                appendLine("Connected MCP servers:")
                connectedServerSummaries.forEach { appendLine("- $it") }
            }
        }

    private fun createModel(
        modelName: String,
        level: ThinkingLevel,
        systemText: String,
        tools: List<Tool>,
    ): GenerativeModel = Firebase.ai.generativeModel(
        modelName = modelName,
        generationConfig = generationConfig {
            thinkingConfig = thinkingConfig {
                thinkingLevel = level
            }
        },
        systemInstruction = content { text(systemText) },
        tools = tools.takeIf { it.isNotEmpty() },
    )

    private suspend fun <T> runWithFallback(
        systemText: String,
        tools: List<Tool>,
        block: suspend (GenerativeModel, String) -> T,
    ): T {
        val primary = createModel(PRIMARY_MODEL, ThinkingLevel.LOW, systemText, tools)
        try {
            return withTimeout(PRIMARY_TIMEOUT_MS) { block(primary, PRIMARY_MODEL) }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary model $PRIMARY_MODEL timed out after ${PRIMARY_TIMEOUT_MS}ms; falling back", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientAiFailure(e)) {
                throw e
            }
            Log.w(TAG, "Primary model $PRIMARY_MODEL hit transient error; falling back to $FALLBACK_MODEL", e)
        }
        val fallback = createModel(FALLBACK_MODEL, ThinkingLevel.MINIMAL, systemText, tools)
        return withTimeout(FALLBACK_TIMEOUT_MS) { block(fallback, FALLBACK_MODEL) }
    }

    private fun isTransientAiFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) return true
        if (e is ServerException) {
            val message = e.message.orEmpty().lowercase()
            if ("app check" in message || NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message)) {
                return false
            }
            return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message) ||
                TRANSIENT_SERVER_ERROR_PHRASES.any { phrase -> phrase in message }
        }
        return false
    }

    private fun JsonElement.toOrgValue(): Any = when (this) {
        is JsonNull -> JSONObject.NULL
        is JsonPrimitive -> when {
            isString -> content
            booleanOrNull != null -> booleanOrNull!!
            longOrNull != null -> longOrNull!!
            doubleOrNull != null -> doubleOrNull!!
            else -> content
        }
        is JsonObject -> JSONObject().apply {
            this@toOrgValue.forEach { (k, v) -> put(k, v.toOrgValue()) }
        }
        is JsonArray -> JSONArray().apply {
            this@toOrgValue.forEach { put(it.toOrgValue()) }
        }
    }

    private fun JSONObject.toKotlinxJsonObject(): JsonObject {
        val map = mutableMapOf<String, JsonElement>()
        keys().forEach { key ->
            map[key] = opt(key).toKotlinxJsonElement()
        }
        return JsonObject(map)
    }

    private fun Any?.toKotlinxJsonElement(): JsonElement = when (this) {
        null, JSONObject.NULL -> JsonNull
        is Boolean -> JsonPrimitive(this)
        is Number -> JsonPrimitive(this)
        is String -> JsonPrimitive(this)
        is JSONObject -> toKotlinxJsonObject()
        is JSONArray -> JsonArray(
            (0 until length()).map { idx -> opt(idx).toKotlinxJsonElement() }
        )
        else -> JsonPrimitive(toString())
    }
}
