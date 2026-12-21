package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.ai.AgentChatEntry
import com.example.ai.AgentRole
import com.example.ai.AgentUiState
import com.example.ai.DeviceActions
import com.example.ai.PendingToolBatch
import com.example.ai.ToolCallStatus
import com.example.ui.components.CodeBlockCard
import com.example.ui.theme.AmberWarn
import com.example.ui.theme.AmberWarnContainer

private val StarterPrompts = listOf(
    "Scan all apps I can control without Accessibility",
    "List apps that accept notes or shared text",
    "Set a 5-minute timer called Coffee",
    "Check my battery, network & media volume",
)

@Composable
fun AgentScreen(
    state: AgentUiState,
    mcpToolCount: Int,
    connectedServerCount: Int,
    onSelectRole: (AgentRole) -> Unit,
    onToggleAutoRun: (Boolean) -> Unit,
    onSendPrompt: (String) -> Unit,
    onStop: () -> Unit,
    onApproveBatch: () -> Unit,
    onDenyBatch: () -> Unit,
    onClearChat: () -> Unit,
    onCopyText: (String, String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var inputText by remember { mutableStateOf("") }
    var showControllableApps by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()

    LaunchedEffect(state.entries.size, state.entries.lastOrNull()?.let { (it as? AgentChatEntry.AssistantMessage)?.text?.length }) {
        if (state.entries.isNotEmpty()) {
            listState.animateScrollToItem(state.entries.lastIndex)
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .imePadding(),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 760.dp),
        ) {
            AgentHeaderControls(
                role = state.role,
                autoRun = state.autoRunTools,
                mcpToolCount = mcpToolCount,
                connectedServerCount = connectedServerCount,
                hasEntries = state.entries.isNotEmpty(),
                onSelectRole = onSelectRole,
                onToggleAutoRun = onToggleAutoRun,
                onOpenControllableApps = { showControllableApps = true },
                onClearChat = onClearChat,
            )

            LazyColumn(
                state = listState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                contentPadding = PaddingValues(top = 8.dp, bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (state.entries.isEmpty()) {
                    item(key = "agent_welcome") {
                        AgentEmptyWelcome(
                            mcpToolCount = mcpToolCount,
                            onSelectPrompt = { prompt ->
                                onSendPrompt(prompt)
                            },
                        )
                    }
                } else {
                    items(items = state.entries, key = { it.id }) { entry ->
                        when (entry) {
                            is AgentChatEntry.UserMessage -> UserBubble(entry)
                            is AgentChatEntry.AssistantMessage -> AssistantBubble(entry)
                            is AgentChatEntry.ToolTrace -> ToolTraceCard(entry, onCopyText)
                            is AgentChatEntry.ErrorCard -> ErrorBubble(entry)
                        }
                    }
                }

                state.pendingApproval?.let { batch ->
                    item(key = "approval_bar") {
                        ApprovalCard(
                            batch = batch,
                            onApprove = onApproveBatch,
                            onDeny = onDenyBatch,
                        )
                    }
                }
            }

            AgentComposerBar(
                inputText = inputText,
                isRunning = state.isRunning,
                isAwaitingApproval = state.pendingApproval != null,
                onInputChange = { inputText = it },
                onSend = {
                    val text = inputText.trim()
                    if (text.isNotEmpty()) {
                        inputText = ""
                        onSendPrompt(text)
                    }
                },
                onStop = onStop,
            )
        }
    }

    if (showControllableApps) {
        ControllableAppsSheet(
            onAskGemini = { prompt -> onSendPrompt(prompt) },
            onDismiss = { showControllableApps = false },
        )
    }
}

@Composable
private fun AgentHeaderControls(
    role: AgentRole,
    autoRun: Boolean,
    mcpToolCount: Int,
    connectedServerCount: Int,
    hasEntries: Boolean,
    onSelectRole: (AgentRole) -> Unit,
    onToggleAutoRun: (Boolean) -> Unit,
    onOpenControllableApps: () -> Unit,
    onClearChat: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.background)
            .padding(horizontal = 16.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer,
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.AutoAwesome,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.size(13.dp),
                        )
                        Text(
                            text = "Gemini",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                        )
                    }
                }
                Text(
                    text = "$mcpToolCount MCP · ${DeviceActions.toolSpecs.size} device tools · $connectedServerCount srv",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                    onClick = onOpenControllableApps,
                    modifier = Modifier.testTag("open_controllable_apps_button"),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.PhoneAndroid,
                            contentDescription = "Inspect controllable apps",
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(14.dp),
                        )
                        Text(
                            text = "Apps",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                    }
                }
                if (hasEntries) {
                    IconButton(
                        onClick = onClearChat,
                        modifier = Modifier.testTag("agent_clear_chat_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = stringResource(R.string.cd_new_chat),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                AgentRole.entries.forEach { option ->
                    FilterChip(
                        selected = role == option,
                        onClick = { onSelectRole(option) },
                        label = { Text(option.label, maxLines = 1) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                            selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        ),
                        modifier = Modifier.testTag("agent_role_${option.name.lowercase()}"),
                    )
                }
            }

            Spacer(modifier = Modifier.width(8.dp))

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = if (autoRun) "Auto" else "Confirm",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (autoRun) AmberWarn else MaterialTheme.colorScheme.tertiary,
                )
                Switch(
                    checked = autoRun,
                    onCheckedChange = onToggleAutoRun,
                    modifier = Modifier.testTag("agent_autorun_switch"),
                )
            }
        }
    }
}

@Composable
private fun AgentEmptyWelcome(
    mcpToolCount: Int,
    onSelectPrompt: (String) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.primaryContainer,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)),
            modifier = Modifier.size(60.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Rounded.AutoAwesome,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(28.dp),
                )
            }
        }
        Text(
            text = "Gemini MCP Agent",
            style = MaterialTheme.typography.headlineSmall,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
            text = if (mcpToolCount > 0) {
                "Ready with $mcpToolCount live MCP tools plus ${DeviceActions.toolSpecs.size} Android app & Intent actions (launch apps, timers, alarms, calendar, maps, SMS/dialer, media, camera, volume, clipboard). Tool calls pause for approval unless Auto is enabled."
            } else {
                "Ready with ${DeviceActions.toolSpecs.size} Android app & Intent actions (launch apps, timers, alarms, calendar, maps, SMS/dialer, media, camera, volume, clipboard). Connect an MCP server in Servers for remote tools."
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 12.dp),
        )
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            StarterPrompts.forEach { prompt ->
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onSelectPrompt(prompt) },
                ) {
                    Text(
                        text = prompt,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun UserBubble(entry: AgentChatEntry.UserMessage) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.End,
    ) {
        Surface(
            shape = RoundedCornerShape(18.dp, 18.dp, 4.dp, 18.dp),
            color = MaterialTheme.colorScheme.primaryContainer,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
            modifier = Modifier.widthIn(max = 310.dp),
        ) {
            Text(
                text = entry.text,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            )
        }
    }
}

@Composable
private fun AssistantBubble(entry: AgentChatEntry.AssistantMessage) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.Start,
    ) {
        Surface(
            shape = RoundedCornerShape(18.dp, 18.dp, 18.dp, 4.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            modifier = Modifier.widthIn(max = 340.dp),
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = entry.model.ifBlank { "gemini" }.uppercase(),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.secondary,
                    )
                    if (entry.isStreaming) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(10.dp),
                            strokeWidth = 1.5.dp,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
                Text(
                    text = entry.text.ifBlank { "Thinking…" },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
        }
    }
}

@Composable
private fun ToolTraceCard(
    trace: AgentChatEntry.ToolTrace,
    onCopyText: (String, String) -> Unit,
) {
    var expanded by remember(trace.id) { mutableStateOf(false) }
    val (statusColor, statusLabel) = when (trace.status) {
        ToolCallStatus.AWAITING_APPROVAL -> AmberWarn to "AWAITING APPROVAL"
        ToolCallStatus.RUNNING -> MaterialTheme.colorScheme.primary to "RUNNING"
        ToolCallStatus.SUCCEEDED -> MaterialTheme.colorScheme.tertiary to "DONE"
        ToolCallStatus.DENIED -> MaterialTheme.colorScheme.onSurfaceVariant to "DENIED"
        ToolCallStatus.FAILED -> MaterialTheme.colorScheme.error to "FAILED"
    }

    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, statusColor.copy(alpha = 0.45f)),
        modifier = Modifier
            .fillMaxWidth()
            .clickable { expanded = !expanded },
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(
                        imageVector = if (trace.isDeviceAction) Icons.Rounded.PhoneAndroid else Icons.Rounded.Build,
                        contentDescription = null,
                        tint = statusColor,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = trace.displayName,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    when (trace.status) {
                        ToolCallStatus.RUNNING -> CircularProgressIndicator(
                            modifier = Modifier.size(12.dp),
                            strokeWidth = 1.5.dp,
                            color = statusColor,
                        )
                        ToolCallStatus.SUCCEEDED -> Icon(Icons.Rounded.CheckCircle, null, tint = statusColor, modifier = Modifier.size(14.dp))
                        ToolCallStatus.DENIED -> Icon(Icons.Rounded.Block, null, tint = statusColor, modifier = Modifier.size(14.dp))
                        ToolCallStatus.FAILED -> Icon(Icons.Rounded.ErrorOutline, null, tint = statusColor, modifier = Modifier.size(14.dp))
                        ToolCallStatus.AWAITING_APPROVAL -> Icon(Icons.Rounded.VerifiedUser, null, tint = statusColor, modifier = Modifier.size(14.dp))
                    }
                    Text(
                        text = statusLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = statusColor,
                    )
                    Icon(
                        imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }

            Text(
                text = trace.resultSummary ?: trace.sourceLabel,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            AnimatedVisibility(visible = expanded) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Spacer(modifier = Modifier.height(2.dp))
                    CodeBlockCard(
                        title = "arguments",
                        content = trace.argsPretty,
                        onCopy = { onCopyText("Tool arguments", trace.argsPretty) },
                        accentColor = MaterialTheme.colorScheme.secondary,
                    )
                    trace.resultRaw?.let { raw ->
                        CodeBlockCard(
                            title = "result",
                            content = raw,
                            onCopy = { onCopyText("Tool result", raw) },
                            accentColor = statusColor,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ApprovalCard(
    batch: PendingToolBatch,
    onApprove: () -> Unit,
    onDeny: () -> Unit,
) {
    Surface(
        shape = MaterialTheme.shapes.large,
        color = AmberWarnContainer.copy(alpha = 0.85f),
        border = BorderStroke(1.dp, AmberWarn.copy(alpha = 0.7f)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("agent_approval_card"),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(Icons.Rounded.VerifiedUser, contentDescription = null, tint = AmberWarn, modifier = Modifier.size(18.dp))
                Text(
                    text = "Approve ${batch.calls.size} tool action${if (batch.calls.size > 1) "s" else ""}?",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Text(
                text = "Tap any trace card above to inspect exact JSON arguments before running.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.85f),
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedButton(
                    onClick = onDeny,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("agent_deny_tools_button"),
                ) {
                    Text("Deny", color = MaterialTheme.colorScheme.onSurface)
                }
                Button(
                    onClick = onApprove,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.tertiary,
                        contentColor = MaterialTheme.colorScheme.onTertiary,
                    ),
                    modifier = Modifier
                        .weight(1.4f)
                        .testTag("agent_approve_tools_button"),
                ) {
                    Text("Approve & Run")
                }
            }
        }
    }
}

@Composable
private fun ErrorBubble(entry: AgentChatEntry.ErrorCard) {
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.errorContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.5f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            text = entry.message,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onErrorContainer,
            modifier = Modifier.padding(12.dp),
        )
    }
}

@Composable
private fun AgentComposerBar(
    inputText: String,
    isRunning: Boolean,
    isAwaitingApproval: Boolean,
    onInputChange: (String) -> Unit,
    onSend: () -> Unit,
    onStop: () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = inputText,
                onValueChange = onInputChange,
                placeholder = { Text("Ask Gemini to plan or run tools…") },
                maxLines = 4,
                enabled = !isAwaitingApproval,
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier
                    .weight(1f)
                    .testTag("agent_prompt_input"),
            )
            if (isRunning) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.errorContainer,
                ) {
                    IconButton(
                        onClick = onStop,
                        modifier = Modifier.testTag("agent_stop_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Stop,
                            contentDescription = stringResource(R.string.cd_stop_agent),
                            tint = MaterialTheme.colorScheme.onErrorContainer,
                        )
                    }
                }
            } else {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = if (inputText.isNotBlank() && !isAwaitingApproval) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.surfaceContainerHigh,
                ) {
                    IconButton(
                        onClick = onSend,
                        enabled = inputText.isNotBlank() && !isAwaitingApproval,
                        modifier = Modifier.testTag("agent_send_button"),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.Send,
                            contentDescription = stringResource(R.string.cd_send_prompt),
                            tint = if (inputText.isNotBlank() && !isAwaitingApproval) MaterialTheme.colorScheme.onPrimary
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}
