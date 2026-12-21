package com.example.ai

import android.app.Application
import android.util.Log
import com.example.data.model.JsonPrettyFormatter
import com.example.data.model.McpTool
import com.google.firebase.ai.type.Content
import com.google.firebase.ai.type.content
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

private const val TAG = "McpAgentController"
private const val MAX_AGENT_STEPS = 8

class McpAgentController(
    private val application: Application,
    private val scope: CoroutineScope,
    private val connectedServersProvider: () -> List<String>,
    private val mcpToolsProvider: () -> List<Pair<String, McpTool>>,
    private val executeMcpTool: suspend (serverId: String, toolName: String, argsJson: JSONObject) -> JSONObject,
    private val onPersistMessage: (id: String, role: String, text: String, model: String?) -> Unit = { _, _, _, _ -> },
    private val onClearMessages: () -> Unit = {},
) {
    private val _state = MutableStateFlow(AgentUiState())
    val state: StateFlow<AgentUiState> = _state.asStateFlow()

    private val conversationHistory = mutableListOf<Content>()
    private var activeJob: Job? = null

    fun setRole(role: AgentRole) {
        _state.update { it.copy(role = role) }
    }

    fun setAutoRun(enabled: Boolean) {
        _state.update { it.copy(autoRunTools = enabled) }
    }

    fun hydrateHistory(messages: List<com.example.data.firebase.CloudAgentMessage>) {
        if (messages.isEmpty() || _state.value.entries.isNotEmpty() || _state.value.isRunning) return
        conversationHistory.clear()
        val entries = messages.mapNotNull { msg ->
            val clean = msg.text.trim()
            if (clean.isEmpty()) return@mapNotNull null
            val ts = msg.createdAt?.toDate()?.time ?: System.currentTimeMillis()
            if (msg.role == "ASSISTANT") {
                conversationHistory.add(content("model") { text(clean) })
                AgentChatEntry.AssistantMessage(
                    id = msg.id.ifBlank { UUID.randomUUID().toString() },
                    text = clean,
                    model = msg.model.orEmpty(),
                    isStreaming = false,
                    timestamp = ts,
                )
            } else {
                conversationHistory.add(content("user") { text(clean) })
                AgentChatEntry.UserMessage(
                    id = msg.id.ifBlank { UUID.randomUUID().toString() },
                    text = clean,
                    timestamp = ts,
                )
            }
        }
        if (entries.isNotEmpty()) {
            _state.update { it.copy(entries = entries) }
        }
    }

    fun clearChat() {
        activeJob?.cancel()
        conversationHistory.clear()
        _state.update {
            AgentUiState(role = it.role, autoRunTools = it.autoRunTools)
        }
        onClearMessages()
    }

    fun stop() {
        activeJob?.cancel()
        activeJob = null
        _state.update { current ->
            current.copy(
                isRunning = false,
                pendingApproval = null,
                entries = current.entries.map { entry ->
                    when {
                        entry is AgentChatEntry.AssistantMessage && entry.isStreaming -> entry.copy(isStreaming = false)
                        entry is AgentChatEntry.ToolTrace &&
                            (entry.status == ToolCallStatus.RUNNING || entry.status == ToolCallStatus.AWAITING_APPROVAL) ->
                            entry.copy(status = ToolCallStatus.DENIED, resultSummary = "Stopped by user")
                        else -> entry
                    }
                },
            )
        }
    }

    fun sendPrompt(prompt: String) {
        val clean = prompt.trim()
        if (clean.isEmpty() || _state.value.isRunning || _state.value.pendingApproval != null) return

        val userMsgId = UUID.randomUUID().toString()
        conversationHistory.add(content("user") { text(clean) })
        _state.update {
            it.copy(
                isRunning = true,
                entries = it.entries + AgentChatEntry.UserMessage(id = userMsgId, text = clean),
            )
        }
        onPersistMessage(userMsgId, "USER", clean, null)

        val bundle = GeminiAgentEngine.buildToolBundle(mcpToolsProvider())
        activeJob = scope.launch {
            runAgentLoop(toolBundle = bundle, remainingSteps = MAX_AGENT_STEPS)
        }
    }

    fun approvePendingBatch() {
        val batch = _state.value.pendingApproval ?: return
        _state.update { it.copy(pendingApproval = null, isRunning = true) }
        activeJob = scope.launch {
            executeBatchAndContinue(batch, approved = true)
        }
    }

    fun denyPendingBatch() {
        val batch = _state.value.pendingApproval ?: return
        _state.update { it.copy(pendingApproval = null, isRunning = true) }
        activeJob = scope.launch {
            executeBatchAndContinue(batch, approved = false)
        }
    }

    private suspend fun runAgentLoop(toolBundle: AgentToolBundle, remainingSteps: Int) {
        if (remainingSteps <= 0) {
            appendError("Reached max tool-chaining depth ($MAX_AGENT_STEPS steps). Send a follow-up prompt to continue.")
            _state.update { it.copy(isRunning = false) }
            return
        }

        val assistantId = UUID.randomUUID().toString()
        _state.update {
            it.copy(
                entries = it.entries + AgentChatEntry.AssistantMessage(
                    id = assistantId,
                    text = "",
                    model = _state.value.activeModelLabel,
                    isStreaming = true,
                )
            )
        }

        try {
            val step = GeminiAgentEngine.generateTurn(
                history = conversationHistory.toList(),
                role = _state.value.role,
                connectedServerSummaries = connectedServersProvider(),
                toolBundle = toolBundle,
                onStreamText = { partial ->
                    updateAssistant(assistantId, partial, isStreaming = true)
                },
            )

            _state.update { it.copy(activeModelLabel = step.usedModel) }

            if (step.text.isNotBlank()) {
                updateAssistant(assistantId, step.text, model = step.usedModel, isStreaming = false)
                onPersistMessage(assistantId, "ASSISTANT", step.text, step.usedModel)
            } else {
                // Remove empty placeholder bubble if Gemini only emitted tool calls
                _state.update { current ->
                    current.copy(entries = current.entries.filterNot { it.id == assistantId })
                }
            }

            step.modelContent?.let { conversationHistory.add(it) }

            if (step.functionCalls.isEmpty()) {
                if (step.text.isBlank()) {
                    appendError("Model returned an empty response.")
                }
                _state.update { it.copy(isRunning = false) }
                return
            }

            val pendingCalls = step.functionCalls.map { call ->
                val bound = toolBundle.mcpLookup[call.name]
                val isDevice = bound == null && DeviceActions.isDeviceTool(call.name)
                val argsJson = GeminiAgentEngine.functionCallArgsToOrgJson(call.args)
                val displayName = bound?.tool?.name ?: call.name
                val sourceLabel = when {
                    bound != null -> "MCP · ${bound.serverName}"
                    isDevice -> "Android Device"
                    else -> "Unknown Tool"
                }
                val traceId = UUID.randomUUID().toString()
                PendingToolCall(
                    traceId = traceId,
                    callPart = call,
                    displayName = displayName,
                    sourceLabel = sourceLabel,
                    isDeviceAction = isDevice,
                    argsJson = argsJson,
                )
            }

            val newTraces = pendingCalls.map { pc ->
                AgentChatEntry.ToolTrace(
                    id = pc.traceId,
                    functionName = pc.callPart.name,
                    displayName = pc.displayName,
                    sourceLabel = pc.sourceLabel,
                    isDeviceAction = pc.isDeviceAction,
                    argsPretty = JsonPrettyFormatter.format(pc.argsJson.toString()),
                    status = if (_state.value.autoRunTools) ToolCallStatus.RUNNING else ToolCallStatus.AWAITING_APPROVAL,
                )
            }

            val batch = PendingToolBatch(
                toolBundle = toolBundle,
                calls = pendingCalls,
                remainingSteps = remainingSteps - 1,
            )

            _state.update { current ->
                current.copy(entries = current.entries + newTraces)
            }

            if (_state.value.autoRunTools) {
                executeBatchAndContinue(batch, approved = true)
            } else {
                _state.update { it.copy(isRunning = false, pendingApproval = batch) }
            }
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "Gemini agent timed out after fallback", e)
            removeEmptyAssistant(assistantId)
            appendError("Gemini timed out after retry. Check connectivity and try again.")
            _state.update { it.copy(isRunning = false) }
        } catch (e: CancellationException) {
            removeEmptyAssistant(assistantId)
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Gemini agent failed", e)
            removeEmptyAssistant(assistantId)
            appendError(e.localizedMessage ?: "Gemini agent error.")
            _state.update { it.copy(isRunning = false) }
        }
    }

    private suspend fun executeBatchAndContinue(batch: PendingToolBatch, approved: Boolean) {
        if (!approved) {
            batch.calls.forEach { pc ->
                updateTrace(
                    traceId = pc.traceId,
                    status = ToolCallStatus.DENIED,
                    summary = "Denied by user",
                    raw = null,
                )
                conversationHistory.add(
                    GeminiAgentEngine.buildFunctionResponseContent(
                        functionName = pc.callPart.name,
                        resultJson = JSONObject().put("error", "User denied execution of ${pc.displayName}."),
                    )
                )
            }
            runAgentLoop(batch.toolBundle, batch.remainingSteps)
            return
        }

        for (pc in batch.calls) {
            updateTrace(pc.traceId, ToolCallStatus.RUNNING, summary = "Executing…", raw = null)
            val responseJson = if (pc.isDeviceAction) {
                val res = DeviceActions.execute(application, pc.callPart.name, pc.argsJson)
                updateTrace(
                    traceId = pc.traceId,
                    status = if (res.success) ToolCallStatus.SUCCEEDED else ToolCallStatus.FAILED,
                    summary = res.summary,
                    raw = res.payload.toString(2),
                )
                res.payload
            } else {
                val bound = batch.toolBundle.mcpLookup[pc.callPart.name]
                if (bound == null) {
                    val err = JSONObject().put("error", "Tool ${pc.callPart.name} is not bound to any connected server.")
                    updateTrace(pc.traceId, ToolCallStatus.FAILED, "Tool not found", err.toString(2))
                    err
                } else {
                    try {
                        val coercedArgs = coerceJsonStringsForSchema(pc.argsJson, bound.tool)
                        val result = executeMcpTool(bound.serverName, bound.tool.name, coercedArgs)
                        val pretty = result.toString(2)
                        updateTrace(
                            traceId = pc.traceId,
                            status = if (result.optBoolean("isError", false)) ToolCallStatus.FAILED else ToolCallStatus.SUCCEEDED,
                            summary = if (result.optBoolean("isError", false)) "MCP tool returned error" else "Executed on ${bound.serverName}",
                            raw = pretty,
                        )
                        result
                    } catch (e: Exception) {
                        val err = JSONObject().put("error", e.message ?: "MCP execution failed")
                        updateTrace(pc.traceId, ToolCallStatus.FAILED, e.message ?: "Failed", err.toString(2))
                        err
                    }
                }
            }
            conversationHistory.add(
                GeminiAgentEngine.buildFunctionResponseContent(pc.callPart.name, responseJson)
            )
        }

        runAgentLoop(batch.toolBundle, batch.remainingSteps)
    }

    private fun coerceJsonStringsForSchema(args: JSONObject, tool: McpTool): JSONObject {
        val out = JSONObject(args.toString())
        tool.properties.filter { it.type == "object" || it.type == "array" }.forEach { prop ->
            val raw = out.opt(prop.name)
            if (raw is String) {
                val trimmed = raw.trim()
                try {
                    if (prop.type == "object" && trimmed.startsWith("{")) {
                        out.put(prop.name, JSONObject(trimmed))
                    } else if (prop.type == "array" && trimmed.startsWith("[")) {
                        out.put(prop.name, JSONArray(trimmed))
                    }
                } catch (_: Exception) {
                    // leave original string if unparseable
                }
            }
        }
        return out
    }

    private fun updateAssistant(
        id: String,
        text: String,
        model: String? = null,
        isStreaming: Boolean,
    ) {
        _state.update { current ->
            current.copy(
                entries = current.entries.map { entry ->
                    if (entry is AgentChatEntry.AssistantMessage && entry.id == id) {
                        entry.copy(
                            text = text,
                            model = model ?: entry.model,
                            isStreaming = isStreaming,
                        )
                    } else entry
                }
            )
        }
    }

    private fun removeEmptyAssistant(id: String) {
        _state.update { current ->
            current.copy(
                entries = current.entries.filterNot {
                    it is AgentChatEntry.AssistantMessage && it.id == id && it.text.isBlank()
                }
            )
        }
    }

    private fun updateTrace(
        traceId: String,
        status: ToolCallStatus,
        summary: String?,
        raw: String?,
    ) {
        _state.update { current ->
            current.copy(
                entries = current.entries.map { entry ->
                    if (entry is AgentChatEntry.ToolTrace && entry.id == traceId) {
                        entry.copy(
                            status = status,
                            resultSummary = summary ?: entry.resultSummary,
                            resultRaw = raw ?: entry.resultRaw,
                        )
                    } else entry
                }
            )
        }
    }

    private fun appendError(message: String) {
        _state.update { current ->
            current.copy(entries = current.entries + AgentChatEntry.ErrorCard(message = message))
        }
    }
}
