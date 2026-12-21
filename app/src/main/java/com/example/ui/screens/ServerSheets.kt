package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material.icons.rounded.Radar
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import com.example.R
import com.example.data.db.McpServerEntity
import com.example.data.model.AuthMode
import com.example.ui.ProbeUiState
import com.example.ui.TokenInspection
import com.example.ui.components.CodeBlockCard
import com.example.ui.theme.MonoBodyStyle
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddEditServerSheet(
    editingServer: McpServerEntity?,
    initialScope: String,
    hasExistingBearer: Boolean,
    probeState: ProbeUiState,
    onProbe: (String) -> Unit,
    onDismiss: () -> Unit,
    onSave: (name: String, url: String, authMode: AuthMode, bearerToken: String, scope: String) -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val coroutineScope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current
    var name by remember(editingServer?.id) { mutableStateOf(editingServer?.name.orEmpty()) }
    var url by remember(editingServer?.id) { mutableStateOf(editingServer?.url.orEmpty()) }
    var authMode by remember(editingServer?.id) {
        mutableStateOf(editingServer?.let { AuthMode.fromName(it.authMode) } ?: AuthMode.OAUTH_PKCE)
    }
    var bearerToken by remember(editingServer?.id) { mutableStateOf("") }
    var showToken by remember { mutableStateOf(false) }
    var oauthScope by remember(editingServer?.id) { mutableStateOf(initialScope) }

    fun dismissSmoothly(after: () -> Unit = onDismiss) {
        focusManager.clearFocus(force = true)
        coroutineScope.launch {
            try {
                sheetState.hide()
            } finally {
                after()
            }
        }
    }

    ModalBottomSheet(
        onDismissRequest = {
            focusManager.clearFocus(force = true)
            onDismiss()
        },
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = if (editingServer == null) "Add MCP Server" else "Edit MCP Server",
                    style = MaterialTheme.typography.headlineSmall,
                )
                IconButton(onClick = { dismissSmoothly() }) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = stringResource(R.string.action_close),
                    )
                }
            }

            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text("Display Name") },
                placeholder = { Text("e.g. Webflow Beta MCP") },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("server_name_input"),
            )

            OutlinedTextField(
                value = url,
                onValueChange = { url = it },
                label = { Text("Server Endpoint URL") },
                placeholder = { Text("https://mcp.example.com/mcp") },
                singleLine = true,
                textStyle = MonoBodyStyle,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("server_url_input"),
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedButton(
                    onClick = { onProbe(url) },
                    enabled = url.startsWith("http") && probeState !is ProbeUiState.Probing,
                    modifier = Modifier.testTag("probe_url_button"),
                ) {
                    if (probeState is ProbeUiState.Probing) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.Radar,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(stringResource(R.string.action_probe))
                }
                Text(
                    text = "Detects HTTP 401 & OAuth metadata",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            AnimatedVisibility(visible = probeState is ProbeUiState.Done) {
                val done = probeState as? ProbeUiState.Done
                if (done != null) {
                    val result = done.result
                    val ok = result.isReachable && result.statusCode in 200..499
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = if (ok) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.errorContainer,
                        border = BorderStroke(
                            1.dp,
                            if (result.oauthMetadata != null) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.outline,
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Icon(
                                    imageVector = if (result.oauthMetadata != null) Icons.Rounded.CheckCircle else Icons.Rounded.Warning,
                                    contentDescription = null,
                                    tint = if (result.oauthMetadata != null) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(16.dp),
                                )
                                Text(
                                    text = result.summary,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                            }
                            result.oauthMetadata?.let { meta ->
                                Text(
                                    text = "auth: ${meta.authorizationEndpoint}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                meta.registrationEndpoint?.let { reg ->
                                    Text(
                                        text = "dcr:  $reg",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            Text(
                text = "AUTHENTICATION MODE",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                AuthMode.entries.forEach { mode ->
                    FilterChip(
                        selected = authMode == mode,
                        onClick = { authMode = mode },
                        label = {
                            Text(
                                text = when (mode) {
                                    AuthMode.OAUTH_PKCE -> "OAuth PKCE"
                                    AuthMode.BEARER_TOKEN -> "Bearer"
                                    AuthMode.NONE -> "Open"
                                },
                                maxLines = 1,
                            )
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                            selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        ),
                        modifier = Modifier.testTag("auth_mode_${mode.name.lowercase()}"),
                    )
                }
            }

            AnimatedVisibility(visible = authMode == AuthMode.BEARER_TOKEN) {
                OutlinedTextField(
                    value = bearerToken,
                    onValueChange = { bearerToken = it },
                    label = {
                        Text(if (hasExistingBearer) "Bearer Token (leave blank to keep)" else "Bearer Token / API Key")
                    },
                    placeholder = { Text("Stored encrypted in Android Keystore") },
                    singleLine = true,
                    textStyle = MonoBodyStyle,
                    visualTransformation = if (showToken) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { showToken = !showToken }) {
                            Icon(
                                imageVector = if (showToken) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                contentDescription = stringResource(R.string.cd_toggle_visibility),
                            )
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("bearer_token_input"),
                )
            }

            AnimatedVisibility(visible = authMode == AuthMode.OAUTH_PKCE) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(
                        value = oauthScope,
                        onValueChange = { oauthScope = it },
                        label = { Text("OAuth Scope Override (optional)") },
                        placeholder = { Text("Leave blank for server default") },
                        singleLine = true,
                        textStyle = MonoBodyStyle,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("oauth_scope_input"),
                    )
                    Text(
                        text = "Uses Dynamic Client Registration + PKCE S256 with redirect URI mcpbridge://oauth/callback",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedButton(
                    onClick = { dismissSmoothly() },
                    modifier = Modifier.weight(1f),
                ) {
                    Text(stringResource(R.string.action_cancel))
                }
                Button(
                    onClick = {
                        dismissSmoothly {
                            onSave(name, url, authMode, bearerToken, oauthScope)
                        }
                    },
                    enabled = name.isNotBlank() && (url.startsWith("https://") || url.startsWith("http://")),
                    modifier = Modifier
                        .weight(1.4f)
                        .testTag("save_server_button"),
                ) {
                    Text(stringResource(R.string.action_save))
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TokenInspectionSheet(
    inspection: TokenInspection,
    onCopyBearerToken: () -> Unit,
    onCopyCurl: () -> Unit,
    onForceRefresh: () -> Unit,
    onDisconnect: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val coroutineScope = rememberCoroutineScope()
    val expiryText = remember(inspection.expiresAtEpochMs) {
        inspection.expiresAtEpochMs?.let { exp ->
            SimpleDateFormat("MMM d, HH:mm:ss", Locale.getDefault()).format(Date(exp))
        } ?: "Not specified"
    }

    fun dismissSmoothly(after: () -> Unit = onDismiss) {
        coroutineScope.launch {
            try {
                sheetState.hide()
            } finally {
                after()
            }
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = inspection.serverName,
                        style = MaterialTheme.typography.headlineSmall,
                    )
                    Text(
                        text = inspection.authMode.label,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                IconButton(onClick = { dismissSmoothly() }) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = stringResource(R.string.action_close),
                    )
                }
            }

            Surface(
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    MetaRow("Access Token", inspection.maskedAccessToken)
                    if (inspection.authMode == AuthMode.OAUTH_PKCE) {
                        MetaRow("Refresh Token", if (inspection.hasRefreshToken) "Stored (Keystore)" else "None")
                        MetaRow("Expires", expiryText)
                        MetaRow("Client ID", inspection.clientId ?: "Not registered")
                        MetaRow("Redirect URI", inspection.redirectUri)
                        inspection.scope?.let { MetaRow("Scope", it) }
                    }
                }
            }

            if (inspection.hasAccessToken) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Button(
                        onClick = onCopyBearerToken,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("copy_bearer_token_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ContentCopy,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Copy Token")
                    }
                    if (inspection.hasRefreshToken) {
                        OutlinedButton(
                            onClick = onForceRefresh,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("force_refresh_token_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Refresh")
                        }
                    }
                }
            }

            CodeBlockCard(
                title = "curl command",
                content = inspection.curlSnippet,
                onCopy = onCopyCurl,
                accentColor = MaterialTheme.colorScheme.tertiary,
                testTag = "copy_curl_button",
            )

            if (inspection.hasAccessToken) {
                OutlinedButton(
                    onClick = { dismissSmoothly(onDisconnect) },
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.5f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("disconnect_server_button"),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.LinkOff,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Disconnect & Clear Stored Token")
                }
            }
        }
    }
}

@Composable
private fun MetaRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(end = 12.dp),
        )
        Text(
            text = value,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
fun PasteOAuthCallbackDialog(
    onSubmit: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var input by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        title = { Text("Paste OAuth Callback") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Paste the full mcpbridge://oauth/callback?code=... URL from your browser address bar, or just the authorization code.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    placeholder = { Text("mcpbridge://oauth/callback?code=...") },
                    minLines = 3,
                    maxLines = 5,
                    textStyle = MonoBodyStyle,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("oauth_callback_input"),
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onSubmit(input) },
                enabled = input.isNotBlank(),
                modifier = Modifier.testTag("submit_oauth_callback_button"),
            ) {
                Text("Exchange Token")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        },
    )
}
