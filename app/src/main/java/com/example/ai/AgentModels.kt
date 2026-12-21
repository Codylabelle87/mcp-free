package com.example.ai

import com.google.firebase.ai.type.FunctionCallPart
import org.json.JSONObject
import java.util.UUID

enum class ToolCallStatus {
    AWAITING_APPROVAL,
    RUNNING,
    SUCCEEDED,
    DENIED,
    FAILED,
}

sealed interface AgentChatEntry {
    val id: String

    data class UserMessage(
        override val id: String = UUID.randomUUID().toString(),
        val text: String,
        val timestamp: Long = System.currentTimeMillis(),
    ) : AgentChatEntry

    data class AssistantMessage(
        override val id: String = UUID.randomUUID().toString(),
        val text: String,
        val model: String = "",
        val isStreaming: Boolean = false,
        val timestamp: Long = System.currentTimeMillis(),
    ) : AgentChatEntry

    data class ToolTrace(
        override val id: String = UUID.randomUUID().toString(),
        val functionName: String,
        val displayName: String,
        val sourceLabel: String,
        val isDeviceAction: Boolean,
        val argsPretty: String,
        val status: ToolCallStatus,
        val resultSummary: String? = null,
        val resultRaw: String? = null,
    ) : AgentChatEntry

    data class ErrorCard(
        override val id: String = UUID.randomUUID().toString(),
        val message: String,
    ) : AgentChatEntry
}

data class PendingToolBatch(
    val toolBundle: AgentToolBundle,
    val calls: List<PendingToolCall>,
    val remainingSteps: Int,
)

data class PendingToolCall(
    val traceId: String,
    val callPart: FunctionCallPart,
    val displayName: String,
    val sourceLabel: String,
    val isDeviceAction: Boolean,
    val argsJson: JSONObject,
)

data class AgentUiState(
    val entries: List<AgentChatEntry> = emptyList(),
    val role: AgentRole = AgentRole.CO_PILOT,
    val autoRunTools: Boolean = false,
    val isRunning: Boolean = false,
    val activeModelLabel: String = "gemini-4-hydrogen",
    val pendingApproval: PendingToolBatch? = null,
)
